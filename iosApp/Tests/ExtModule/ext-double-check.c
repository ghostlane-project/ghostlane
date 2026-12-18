/* The test double's own check, linked with ext-double.c by
 * scripts/p6-tests/ext-module.sh: what the slot promises (glext.h), held on
 * the double, so the Swift loader's test stands on a double that keeps it.
 *
 * ai-generated: the whole file.
 */
#include "glext.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static int failed = 0;
#define CHECK(cond, what)                                   \
    do {                                                    \
        if (cond) {                                         \
            printf("ok   %s\n", what);                      \
        } else {                                            \
            printf("FAIL %s (line %d)\n", what, __LINE__);  \
            failed = 1;                                     \
        }                                                   \
    } while (0)

struct seen {
    pthread_mutex_t mu;
    pthread_cond_t cv;
    int ready, refused, ended, lines;
    char detail[256];
    void *handle; /* set_log is called on it from inside the first log line */
    int reentered;
};

static void on_log(int32_t level, const char *line, size_t len, void *user) {
    struct seen *s = user;
    (void)level;
    (void)line;
    (void)len;
    pthread_mutex_lock(&s->mu);
    s->lines++;
    int first = s->lines == 1;
    pthread_mutex_unlock(&s->mu);
    /* A callback may call the slot (here: the log itself) without waiting on itself. */
    if (first && s->handle) {
        glext_set_log(s->handle, on_log, user);
        s->reentered = 1;
    }
}

static void on_event(int32_t kind, const char *detail, void *user) {
    struct seen *s = user;
    pthread_mutex_lock(&s->mu);
    if (kind == 1) s->ready++;
    if (kind == 2) s->refused++;
    if (kind == 3) s->ended++;
    snprintf(s->detail, sizeof s->detail, "%s", detail);
    pthread_cond_broadcast(&s->cv);
    pthread_mutex_unlock(&s->mu);
}

static int wait_for(struct seen *s, int *field) {
    pthread_mutex_lock(&s->mu);
    for (int i = 0; i < 50 && *field == 0; i++) {
        pthread_mutex_unlock(&s->mu);
        usleep(20000);
        pthread_mutex_lock(&s->mu);
    }
    int v = *field;
    pthread_mutex_unlock(&s->mu);
    return v;
}

/* Every byte, or -1: a short write is a failure. */
static int writen(int fd, const void *b, size_t n) {
    size_t put = 0;
    while (put < n) {
        ssize_t w = write(fd, (const char *)b + put, n - put);
        if (w <= 0) return -1;
        put += (size_t)w;
    }
    return 0;
}

static int listener(int *port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in a;
    socklen_t n = sizeof a;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (fd < 0) return -1;
    if (bind(fd, (struct sockaddr *)&a, sizeof a) < 0 || listen(fd, 8) < 0 ||
        getsockname(fd, (struct sockaddr *)&a, &n) < 0) {
        close(fd);
        return -1;
    }
    *port = ntohs(a.sin_port);
    return fd;
}

static int free_port(void) {
    int port = 0;
    int fd = listener(&port);
    if (fd >= 0) close(fd);
    return port;
}

/* Echoes one connection until it closes or a write falls short. */
static void *echo(void *arg) {
    int lfd = *(int *)arg;
    int fd = accept(lfd, NULL, NULL);
    char buf[64];
    ssize_t r;
    if (fd < 0) return NULL;
    while ((r = read(fd, buf, sizeof buf)) > 0) {
        if (writen(fd, buf, (size_t)r) < 0) break;
    }
    close(fd);
    return NULL;
}

static int dial(int port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in a;
    memset(&a, 0, sizeof a);
    a.sin_family = AF_INET;
    a.sin_port = htons((uint16_t)port);
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(fd, (struct sockaddr *)&a, sizeof a) < 0) {
        close(fd);
        return -1;
    }
    return fd;
}

static int readn(int fd, unsigned char *b, size_t n) {
    size_t got = 0;
    while (got < n) {
        ssize_t r = read(fd, b + got, n - got);
        if (r <= 0) return -1;
        got += (size_t)r;
    }
    return 0;
}

/* A SOCKS5 CONNECT through the double: the reply code, or -1 (-2: login refused). */
static int socks_connect(int socks_port, const char *user, const char *pass, const unsigned char ip[4], int port, int *out) {
    int fd = dial(socks_port);
    unsigned char b[600];
    size_t ul = strlen(user), pl = strlen(pass), n = 0;
    if (fd < 0) return -1;
    b[0] = 5, b[1] = 1, b[2] = 2;
    if (writen(fd, b, 3) < 0) goto fail;
    if (readn(fd, b, 2) < 0 || b[1] != 2) goto fail;
    b[n++] = 1, b[n++] = (unsigned char)ul;
    memcpy(b + n, user, ul), n += ul;
    b[n++] = (unsigned char)pl;
    memcpy(b + n, pass, pl), n += pl;
    if (writen(fd, b, n) < 0) goto fail;
    if (readn(fd, b, 2) < 0) goto fail;
    if (b[1] != 0) {
        close(fd);
        return -2;
    }
    unsigned char req[10] = {5, 1, 0, 1, ip[0], ip[1], ip[2], ip[3], (unsigned char)(port >> 8), (unsigned char)port};
    if (writen(fd, req, sizeof req) < 0) goto fail;
    if (readn(fd, b, 10) < 0) goto fail;
    if (b[1] != 0) {
        close(fd);
        return b[1];
    }
    *out = fd;
    return 0;
fail:
    close(fd);
    return -1;
}

static char *config(const char *provider, const char *room, int port, const char *dir) {
    static char buf[1024];
    snprintf(buf, sizeof buf,
             "{\"line\":{\"provider\":\"%s\",\"transport\":\"datachannel\",\"room\":\"%s\",\"key\":\"00\"},"
             "\"socks_port\":%d,\"socks_user\":\"u1\",\"socks_pass\":\"p\\\"1\",\"state_dir\":\"%s\"}",
             provider, room, port, dir);
    return buf;
}

int main(void) {
    char dir[] = "/tmp/ext-double-XXXXXX";
    if (!mkdtemp(dir)) return 2;
    char *error = NULL;

    CHECK(glext_abi_version() == 1, "the slot's version is 1");
    CHECK(glext_accepts("example") == 1 && glext_accepts("EXAMPLE") == 1, "it accepts example, whatever the case");
    CHECK(glext_accepts("zoom") == 0 && glext_accepts("") == 0 && glext_accepts(NULL) == 0, "and nothing else");
    CHECK(glext_start(NULL, "{}", NULL) == 2 && glext_wait_ready(NULL, 0, NULL) == 2 && glext_stop(NULL, 0) == 2,
          "a null handle is a bad call");

    /* Before any start, a bad config, a provider it does not carry, a directory it cannot write. */
    void *h = glext_new();
    CHECK(h != NULL, "a handle");
    CHECK(glext_wait_ready(h, 10, NULL) == 2, "waiting before any start is a bad call");
    CHECK(glext_start(h, "not json", &error) == 2, "bad JSON is a bad call");
    glext_string_free(error), error = NULL;
    glext_free(h);

    h = glext_new();
    struct seen s1 = {PTHREAD_MUTEX_INITIALIZER, PTHREAD_COND_INITIALIZER, 0, 0, 0, 0, "", NULL, 0};
    glext_set_events(h, on_event, &s1);
    CHECK(glext_start(h, config("zoom", "r", free_port(), dir), &error) == 1, "a provider it does not carry is refused");
    CHECK(error && strcmp(error, "not a link for this module") == 0, "with the refusal's sentence");
    glext_string_free(error), error = NULL;
    CHECK(wait_for(&s1, &s1.refused) == 1, "and event 2");
    CHECK(glext_wait_ready(h, 10, &error) == 1, "waiting on a refused start answers 1");
    glext_string_free(error), error = NULL;
    glext_free(h);

    h = glext_new();
    CHECK(glext_start(h, config("example", "r", free_port(), "/nonexistent-dir"), &error) == 2, "a state_dir that cannot be written is a bad call");
    CHECK(error && strcmp(error, "state_dir is not writable") == 0, "saying so");
    glext_string_free(error), error = NULL;
    glext_free(h);

    /* A line: ready, the login demanded, loopback carried, the rest refused. */
    int echo_port = 0, echo_fd = listener(&echo_port);
    pthread_t et;
    int echo_up = echo_fd >= 0 && pthread_create(&et, NULL, echo, &echo_fd) == 0;
    CHECK(echo_up, "an echo server on loopback");
    int socks = free_port();
    h = glext_new();
    struct seen s2 = {PTHREAD_MUTEX_INITIALIZER, PTHREAD_COND_INITIALIZER, 0, 0, 0, 0, "", NULL, 0};
    s2.handle = h;
    glext_set_log(h, on_log, &s2);
    glext_set_events(h, on_event, &s2);
    CHECK(glext_start(h, config("example", "r", socks, dir), &error) == 0, "a line of example starts");
    CHECK(error == NULL, "with no error");
    CHECK(glext_wait_ready(h, 2000, &error) == 0, "and is ready");
    CHECK(wait_for(&s2, &s2.ready) == 1, "event 1, once");
    CHECK(wait_for(&s2, &s2.lines) > 0 && s2.reentered, "log lines, and a callback that calls the slot does not wait on itself");
    CHECK(glext_start(h, config("example", "r", socks, dir), &error) == 2, "a second start is a bad call");
    glext_string_free(error), error = NULL;

    const unsigned char lo[4] = {127, 0, 0, 1}, away[4] = {192, 0, 2, 1};
    int fd = -1;
    CHECK(socks_connect(socks, "u1", "wrong", lo, echo_port, &fd) == -2, "a wrong password is refused");
    CHECK(socks_connect(socks, "u1", "p\"1", away, 80, &fd) == 2, "a destination off loopback is refused");
    CHECK(socks_connect(socks, "u1", "p\"1", lo, echo_port, &fd) == 0, "the login opens a CONNECT to loopback");
    unsigned char back[5] = {0};
    CHECK(writen(fd, "hello", 5) == 0, "the bytes go in whole");
    CHECK(readn(fd, back, 5) == 0 && memcmp(back, "hello", 5) == 0, "and carries bytes both ways");
    if (fd >= 0) close(fd);
    if (echo_up) pthread_join(et, NULL);
    if (echo_fd >= 0) close(echo_fd);

    CHECK(glext_stop(h, 1000) == 0, "a stop");
    CHECK(glext_wait_ready(h, 10, NULL) == 2, "waiting after a stop is a bad call");
    CHECK(dial(socks) < 0, "the listener is closed");
    CHECK(s2.ended == 0, "a stop after ready sends no event");
    glext_free(h);

    /* A session that ends after it was ready. */
    h = glext_new();
    struct seen s3 = {PTHREAD_MUTEX_INITIALIZER, PTHREAD_COND_INITIALIZER, 0, 0, 0, 0, "", NULL, 0};
    glext_set_events(h, on_event, &s3);
    CHECK(glext_start(h, config("example", "ends", free_port(), dir), &error) == 0, "a line that will end starts");
    CHECK(wait_for(&s3, &s3.ended) == 1, "event 3 comes");
    CHECK(strcmp(s3.detail, "the session has ended; ask for a new link") == 0, "with its sentence");
    CHECK(s3.ready == 1, "after event 1");
    glext_free(h);

    rmdir(dir);
    printf("%s\n", failed ? "FAILED" : "all passed");
    return failed;
}
