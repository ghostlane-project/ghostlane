/* ext-double: a stand-in external module for tests, and nothing else.
 *
 * It implements the slot of glext.h and accepts one made-up provider,
 * `example`. Its line is a plain SOCKS5 server on 127.0.0.1:socks_port that
 * demands the login it was given (RFC 1929) and then connects, itself, to the
 * destination asked for, which must be a loopback address. It carries nothing
 * anywhere: a test reaches a server of its own on loopback through it.
 *
 * Built by scripts/test-ios-ext-module.sh (a shared library the Swift loader
 * opens) and scripts/p6-tests/ext-module.sh (linked with ext-double-check.c).
 * Never part of an app build.
 *
 * Simplifications a test can live with: the log goes to the handle that set
 * it, not to every handle of the process; the line is ready as soon as its
 * listener is up; UDP ASSOCIATE is answered "command not supported". The one
 * field of a line it reads is the room, and only for the name "ends": that
 * line's session ends right after it is ready, so a test sees event 3.
 *
 * ai-generated: the whole file.
 */
#include "glext.h"

#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <poll.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <unistd.h>

typedef void (*log_fn)(int32_t, const char *, size_t, void *);
typedef void (*event_fn)(int32_t, const char *, void *);
typedef int32_t (*protect_fn)(int32_t, void *);

enum { ST_NEW, ST_READY, ST_ENDED, ST_STOPPED };

struct item {
    int is_event;
    int32_t code; /* the level of a log line, the kind of an event */
    char *text;
    size_t len;
    struct item *next;
};

struct handle {
    pthread_mutex_t mu;
    pthread_cond_t cv;
    log_fn log_cb;
    void *log_user;
    event_fn event_cb;
    void *event_user;
    protect_fn protect_cb;
    void *protect_user;
    struct item *head, *tail;
    int in_callback;
    int closing;
    pthread_t cb_thread;
    int state;
    int started;
    char *ended_detail;
    int listen_fd;
    int accepting;
    pthread_t accept_thread;
    char user[256];
    char pass[256];
};

struct conn {
    int fd;
    char user[256];
    char pass[256];
};

static const char *REFUSED_NOT_OURS = "not a link for this module";
static const char *REFUSED_NO_START = "the line could not start; try again later";
static const char *STATE_DIR_BAD = "state_dir is not writable";

/* ---- the callback thread ------------------------------------------------ */

static void enqueue(struct handle *h, int is_event, int32_t code, const char *text, size_t len) {
    struct item *it = calloc(1, sizeof *it);
    if (!it) return;
    it->text = malloc(len + 1);
    if (!it->text) {
        free(it);
        return;
    }
    memcpy(it->text, text, len);
    it->text[len] = 0;
    it->len = len;
    it->is_event = is_event;
    it->code = code;
    pthread_mutex_lock(&h->mu);
    if (h->tail) h->tail->next = it; else h->head = it;
    h->tail = it;
    pthread_cond_broadcast(&h->cv);
    pthread_mutex_unlock(&h->mu);
}

static void say(struct handle *h, int32_t level, const char *fmt, ...) {
    char line[512];
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    if (n < 0) return;
    if ((size_t)n >= sizeof line) n = sizeof line - 1;
    enqueue(h, 0, level, line, (size_t)n);
}

static void event(struct handle *h, int32_t kind, const char *detail) {
    enqueue(h, 1, kind, detail, strlen(detail));
}

static void *callback_thread(void *arg) {
    struct handle *h = arg;
    pthread_mutex_lock(&h->mu);
    for (;;) {
        while (!h->head && !h->closing) pthread_cond_wait(&h->cv, &h->mu);
        if (!h->head) break;
        struct item *it = h->head;
        h->head = it->next;
        if (!h->head) h->tail = NULL;
        log_fn lcb = h->log_cb;
        void *luser = h->log_user;
        event_fn ecb = h->event_cb;
        void *euser = h->event_user;
        h->in_callback = 1;
        pthread_mutex_unlock(&h->mu);
        if (it->is_event) {
            if (ecb) ecb(it->code, it->text, euser);
        } else if (lcb) {
            lcb(it->code, it->text, it->len, luser);
        }
        free(it->text);
        free(it);
        pthread_mutex_lock(&h->mu);
        h->in_callback = 0;
        pthread_cond_broadcast(&h->cv);
    }
    pthread_mutex_unlock(&h->mu);
    return NULL;
}

/* Waits for a callback running with the old pointers, unless this is its thread. */
static void wait_out_callback(struct handle *h) {
    if (pthread_equal(pthread_self(), h->cb_thread)) return;
    while (h->in_callback) pthread_cond_wait(&h->cv, &h->mu);
}

/* ---- a tiny reader of the config --------------------------------------- */

/* The value of "key" anywhere in the text: a string (with \" and \\ undone)
 * into out, or a number into *num. 1 when found. */
static int json_field(const char *json, const char *key, char *out, size_t cap, long *num) {
    char pat[64];
    snprintf(pat, sizeof pat, "\"%s\"", key);
    const char *p = strstr(json, pat);
    if (!p) return 0;
    p += strlen(pat);
    while (*p == ' ' || *p == '\n' || *p == '\t' || *p == '\r') p++;
    if (*p != ':') return 0;
    p++;
    while (*p == ' ' || *p == '\n' || *p == '\t' || *p == '\r') p++;
    if (*p == '"') {
        if (!out) return 0;
        size_t n = 0;
        for (p++; *p && *p != '"'; p++) {
            char c = *p;
            if (c == '\\' && p[1]) c = *++p;
            if (n + 1 >= cap) return 0;
            out[n++] = c;
        }
        if (*p != '"') return 0;
        out[n] = 0;
        return 1;
    }
    if (num && (*p == '-' || (*p >= '0' && *p <= '9'))) {
        char *end;
        *num = strtol(p, &end, 10);
        return end != p;
    }
    return 0;
}

static char *dup_string(const char *s) {
    size_t n = strlen(s);
    char *d = malloc(n + 1);
    if (d) memcpy(d, s, n + 1);
    return d;
}

static void set_error(char **error, const char *s) {
    if (error) *error = dup_string(s);
}

/* ---- SOCKS5 ------------------------------------------------------------- */

static int read_full(int fd, void *buf, size_t n) {
    size_t got = 0;
    while (got < n) {
        ssize_t r = read(fd, (char *)buf + got, n - got);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return -1;
        got += (size_t)r;
    }
    return 0;
}

static int write_full(int fd, const void *buf, size_t n) {
    size_t put = 0;
    while (put < n) {
        ssize_t w = write(fd, (const char *)buf + put, n - put);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) return -1;
        put += (size_t)w;
    }
    return 0;
}

static void reply(int fd, unsigned char rep) {
    unsigned char r[10] = {5, rep, 0, 1, 0, 0, 0, 0, 0, 0};
    write_full(fd, r, sizeof r);
}

static void relay(int a, int b) {
    char buf[16384];
    int open_a = 1, open_b = 1;
    while (open_a || open_b) {
        struct pollfd p[2] = {{a, open_a ? POLLIN : 0, 0}, {b, open_b ? POLLIN : 0, 0}};
        if (poll(p, 2, -1) < 0) {
            if (errno == EINTR) continue;
            return;
        }
        for (int i = 0; i < 2; i++) {
            int from = i == 0 ? a : b, to = i == 0 ? b : a;
            int *open = i == 0 ? &open_a : &open_b;
            if (!*open || !(p[i].revents & (POLLIN | POLLHUP | POLLERR))) continue;
            ssize_t r = read(from, buf, sizeof buf);
            if (r < 0 && errno == EINTR) continue;
            if (r <= 0) {
                *open = 0;
                shutdown(to, SHUT_WR);
                continue;
            }
            if (write_full(to, buf, (size_t)r) < 0) return;
        }
    }
}

static void *conn_thread(void *arg) {
    struct conn *c = arg;
    int fd = c->fd, out = -1;
    unsigned char hdr[4], buf[256];

    /* The greeting: only username/password (0x02) is taken. */
    if (read_full(fd, hdr, 2) < 0 || hdr[0] != 5 || hdr[1] == 0 || read_full(fd, buf, hdr[1]) < 0) goto done;
    int has_login = 0;
    for (int i = 0; i < hdr[1]; i++) has_login |= buf[i] == 2;
    if (!has_login) {
        unsigned char no[2] = {5, 0xff};
        write_full(fd, no, 2);
        goto done;
    }
    unsigned char yes[2] = {5, 2};
    if (write_full(fd, yes, 2) < 0) goto done;

    /* RFC 1929. */
    char user[256], pass[256];
    if (read_full(fd, hdr, 2) < 0 || hdr[0] != 1 || read_full(fd, user, hdr[1]) < 0) goto done;
    user[hdr[1]] = 0;
    if (read_full(fd, hdr, 1) < 0 || read_full(fd, pass, hdr[0]) < 0) goto done;
    pass[hdr[0]] = 0;
    int ok = strcmp(user, c->user) == 0 && strcmp(pass, c->pass) == 0;
    unsigned char status[2] = {1, ok ? 0 : 1};
    if (write_full(fd, status, 2) < 0 || !ok) goto done;

    /* The request: CONNECT to a loopback destination, nothing else. */
    if (read_full(fd, hdr, 4) < 0 || hdr[0] != 5) goto done;
    struct sockaddr_storage to;
    socklen_t to_len = 0;
    memset(&to, 0, sizeof to);
    int loopback = 0;
    unsigned char port[2];
    if (hdr[3] == 1) {
        struct sockaddr_in *v4 = (struct sockaddr_in *)&to;
        if (read_full(fd, &v4->sin_addr, 4) < 0 || read_full(fd, port, 2) < 0) goto done;
        v4->sin_family = AF_INET;
        memcpy(&v4->sin_port, port, 2);
        to_len = sizeof *v4;
        loopback = ((const unsigned char *)&v4->sin_addr)[0] == 127;
    } else if (hdr[3] == 4) {
        struct sockaddr_in6 *v6 = (struct sockaddr_in6 *)&to;
        if (read_full(fd, &v6->sin6_addr, 16) < 0 || read_full(fd, port, 2) < 0) goto done;
        v6->sin6_family = AF_INET6;
        memcpy(&v6->sin6_port, port, 2);
        to_len = sizeof *v6;
        loopback = memcmp(&v6->sin6_addr, &in6addr_loopback, 16) == 0;
    } else if (hdr[3] == 3) {
        unsigned char n;
        char name[256];
        if (read_full(fd, &n, 1) < 0 || read_full(fd, name, n) < 0 || read_full(fd, port, 2) < 0) goto done;
        name[n] = 0;
        struct sockaddr_in *v4 = (struct sockaddr_in *)&to;
        v4->sin_family = AF_INET;
        v4->sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        memcpy(&v4->sin_port, port, 2);
        to_len = sizeof *v4;
        loopback = strcasecmp(name, "localhost") == 0;
    } else {
        reply(fd, 8);
        goto done;
    }
    if (hdr[1] != 1) {
        reply(fd, 7);
        goto done;
    }
    if (!loopback) {
        reply(fd, 2);
        goto done;
    }
    out = socket(to.ss_family, SOCK_STREAM, 0);
    if (out < 0 || connect(out, (struct sockaddr *)&to, to_len) < 0) {
        reply(fd, 5);
        goto done;
    }
    reply(fd, 0);
    relay(fd, out);

done:
    if (out >= 0) close(out);
    close(fd);
    free(c);
    return NULL;
}

static void *accept_thread(void *arg) {
    struct handle *h = arg;
    for (;;) {
        pthread_mutex_lock(&h->mu);
        int go = h->accepting;
        int lfd = h->listen_fd;
        pthread_mutex_unlock(&h->mu);
        if (!go) break;
        struct pollfd p = {lfd, POLLIN, 0};
        if (poll(&p, 1, 100) <= 0) continue;
        int fd = accept(lfd, NULL, NULL);
        if (fd < 0) continue;
        struct conn *c = calloc(1, sizeof *c);
        pthread_t t;
        if (!c) {
            close(fd);
            continue;
        }
        c->fd = fd;
        memcpy(c->user, h->user, sizeof c->user);
        memcpy(c->pass, h->pass, sizeof c->pass);
        if (pthread_create(&t, NULL, conn_thread, c) != 0) {
            close(fd);
            free(c);
            continue;
        }
        pthread_detach(t);
        say(h, 3, "a connection on the local port");
    }
    return NULL;
}

/* ---- the slot ----------------------------------------------------------- */

uint32_t glext_abi_version(void) { return 1; }

int32_t glext_accepts(const char *provider) {
    return provider && strcasecmp(provider, "example") == 0 ? 1 : 0;
}

void *glext_new(void) {
    struct handle *h = calloc(1, sizeof *h);
    if (!h) return NULL;
    pthread_mutex_init(&h->mu, NULL);
    pthread_cond_init(&h->cv, NULL);
    h->listen_fd = -1;
    if (pthread_create(&h->cb_thread, NULL, callback_thread, h) != 0) {
        pthread_cond_destroy(&h->cv);
        pthread_mutex_destroy(&h->mu);
        free(h);
        return NULL;
    }
    return h;
}

int32_t glext_set_log(void *hv, log_fn cb, void *user) {
    struct handle *h = hv;
    if (!h) return 2;
    pthread_mutex_lock(&h->mu);
    h->log_cb = cb;
    h->log_user = user;
    wait_out_callback(h);
    pthread_mutex_unlock(&h->mu);
    return 0;
}

int32_t glext_set_events(void *hv, event_fn cb, void *user) {
    struct handle *h = hv;
    if (!h) return 2;
    pthread_mutex_lock(&h->mu);
    h->event_cb = cb;
    h->event_user = user;
    wait_out_callback(h);
    pthread_mutex_unlock(&h->mu);
    return 0;
}

int32_t glext_set_protect(void *hv, protect_fn cb, void *user) {
    struct handle *h = hv;
    if (!h) return 2;
    pthread_mutex_lock(&h->mu);
    h->protect_cb = cb;
    h->protect_user = user;
    pthread_mutex_unlock(&h->mu);
    return 0;
}

static int32_t refuse(struct handle *h, char **error, const char *sentence) {
    pthread_mutex_lock(&h->mu);
    h->state = ST_ENDED;
    free(h->ended_detail);
    h->ended_detail = dup_string(sentence);
    pthread_cond_broadcast(&h->cv);
    pthread_mutex_unlock(&h->mu);
    say(h, 1, "start refused: %s", sentence);
    event(h, 2, sentence);
    set_error(error, sentence);
    return 1;
}

int32_t glext_start(void *hv, const char *json, char **error) {
    struct handle *h = hv;
    if (error) *error = NULL;
    if (!h || !json) return 2;
    pthread_mutex_lock(&h->mu);
    if (h->started) {
        pthread_mutex_unlock(&h->mu);
        set_error(error, "started twice");
        return 2;
    }
    h->started = 1;
    pthread_mutex_unlock(&h->mu);

    char provider[256], room[256], user[256], pass[256], dir[1024];
    long port = 0;
    if (!strchr(json, '{') || !json_field(json, "provider", provider, sizeof provider, NULL) ||
        !json_field(json, "socks_port", NULL, 0, &port) ||
        !json_field(json, "socks_user", user, sizeof user, NULL) ||
        !json_field(json, "socks_pass", pass, sizeof pass, NULL) ||
        !json_field(json, "state_dir", dir, sizeof dir, NULL)) {
        set_error(error, "bad config");
        return 2;
    }
    if (port < 1 || port > 65535 || !user[0] || !pass[0]) {
        set_error(error, "bad config");
        return 2;
    }
    struct stat st;
    if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode) || access(dir, W_OK) != 0) {
        set_error(error, STATE_DIR_BAD);
        return 2;
    }
    if (!glext_accepts(provider)) return refuse(h, error, REFUSED_NOT_OURS);
    /* The one thing the double reads in a line: a room named "ends" has its
     * session end right after it is ready, for a test of the ended event. */
    int ends = json_field(json, "room", room, sizeof room, NULL) && strcmp(room, "ends") == 0;

    int fd = socket(AF_INET, SOCK_STREAM, 0);
    int one = 1;
    struct sockaddr_in at;
    memset(&at, 0, sizeof at);
    at.sin_family = AF_INET;
    at.sin_port = htons((uint16_t)port);
    at.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (fd < 0 || setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one) < 0 ||
        bind(fd, (struct sockaddr *)&at, sizeof at) < 0 || listen(fd, 64) < 0) {
        if (fd >= 0) close(fd);
        return refuse(h, error, REFUSED_NO_START);
    }

    pthread_mutex_lock(&h->mu);
    memcpy(h->user, user, sizeof h->user);
    memcpy(h->pass, pass, sizeof h->pass);
    h->listen_fd = fd;
    h->accepting = 1;
    if (pthread_create(&h->accept_thread, NULL, accept_thread, h) != 0) {
        h->accepting = 0;
        h->listen_fd = -1;
        pthread_mutex_unlock(&h->mu);
        close(fd);
        return refuse(h, error, REFUSED_NO_START);
    }
    h->state = ST_READY;
    pthread_cond_broadcast(&h->cv);
    pthread_mutex_unlock(&h->mu);
    say(h, 2, "line ready on the local port");
    event(h, 1, "");
    if (ends) {
        const char *sentence = "the session has ended; ask for a new link";
        pthread_mutex_lock(&h->mu);
        if (h->state == ST_READY) {
            h->state = ST_ENDED;
            h->ended_detail = dup_string(sentence);
        }
        pthread_mutex_unlock(&h->mu);
        event(h, 3, sentence);
    }
    return 0;
}

int32_t glext_wait_ready(void *hv, int64_t timeout_ms, char **error) {
    struct handle *h = hv;
    if (error) *error = NULL;
    if (!h) return 2;
    struct timeval now;
    gettimeofday(&now, NULL);
    int64_t until_ms = (int64_t)now.tv_sec * 1000 + now.tv_usec / 1000 + (timeout_ms > 0 ? timeout_ms : 0);
    struct timespec until = {(time_t)(until_ms / 1000), (long)(until_ms % 1000) * 1000000L};
    pthread_mutex_lock(&h->mu);
    int32_t answer;
    for (;;) {
        if (!h->started || h->state == ST_STOPPED) {
            answer = 2;
            break;
        }
        if (h->state == ST_READY) {
            answer = 0;
            break;
        }
        if (h->state == ST_ENDED) {
            set_error(error, h->ended_detail ? h->ended_detail : "the session has ended; ask for a new link");
            answer = 1;
            break;
        }
        if (pthread_cond_timedwait(&h->cv, &h->mu, &until) == ETIMEDOUT) {
            set_error(error, "the line did not answer in time");
            answer = 1;
            break;
        }
    }
    pthread_mutex_unlock(&h->mu);
    return answer;
}

int32_t glext_stop(void *hv, int64_t timeout_ms) {
    struct handle *h = hv;
    (void)timeout_ms;
    if (!h) return 2;
    pthread_mutex_lock(&h->mu);
    int joined = h->accepting;
    h->accepting = 0;
    h->state = ST_STOPPED;
    pthread_cond_broadcast(&h->cv);
    pthread_mutex_unlock(&h->mu);
    if (joined) {
        pthread_join(h->accept_thread, NULL);
        close(h->listen_fd);
        pthread_mutex_lock(&h->mu);
        h->listen_fd = -1;
        pthread_mutex_unlock(&h->mu);
        say(h, 2, "line stopped");
    }
    return 0;
}

void glext_free(void *hv) {
    struct handle *h = hv;
    if (!h) return;
    glext_stop(h, 0);
    pthread_mutex_lock(&h->mu);
    h->closing = 1;
    pthread_cond_broadcast(&h->cv);
    pthread_mutex_unlock(&h->mu);
    pthread_join(h->cb_thread, NULL);
    free(h->ended_detail);
    pthread_cond_destroy(&h->cv);
    pthread_mutex_destroy(&h->mu);
    free(h);
}

void glext_string_free(char *s) { free(s); }
