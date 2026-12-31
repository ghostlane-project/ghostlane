// Drives the Android tun's hev-socks5-tunnel on a Linux host, for
// scripts/test-android-hev-restart.sh: the vendored sources, built as they are
// (androidApp/src/main/jni/hev-socks5-tunnel, `make static`), run the way
// OlcboxVpnService runs them, on a thread of their own, with the configuration
// HevTunnelConfig writes. No device, no root, no tun: a socketpair that keeps
// each packet whole stands in for the interface, one end hev's, the other this
// program's, which writes the packets a phone's apps would and reads what hev
// answers. The SOCKS server is a listener here that accepts and never says a
// word, as an engine does that is on its way down; in one case it answers and
// echoes, so that sessions get past their handshake.
//
//   harness <case>
//
// Built with UPSTREAM_HEV it drives a tree of hev that is not ours, as the
// iPhone's library is one (HEV_TREE in the script): the cases that go through
// the app's wrapper or the flow gate, which only our tree has, are left out.
//
// Each case is one thing a stop or a start has to leave right. It exits 0 when
// it does, 1 with a line that says what was wrong, and by the signal when hev
// aborts: lwIP's assertions are live in the app (LWIP_NOASSERT is not
// defined) and print themselves before they abort.
//
//   restart        A stop cuts a handshake short, and the next run in the same
//                  process comes to the point where lwIP gives that handshake
//                  up. In the field: SIGABRT in pbuf_free under tcp_slowtmr.
//   reuse          The same stop, and the next run opens connections of its
//                  own. Each becomes a session and the run stops when told to.
//   first          The handshake cut short was the run's only connection. The
//                  next run reads a packet. In the field: SIGABRT in tcp_input.
//   leftover       What a stop leaves on lwIP's lists and out of its pools:
//                  nothing, and the app whose handshake was cut short is sent
//                  a reset.
//   many-runs      Forty runs, each with a session over TCP, one over UDP and
//                  a handshake cut short. After every stop nothing is left.
//   carrying       Five runs whose sessions are past their handshake when the
//                  stop comes: a connection with data lwIP still waits to
//                  have acknowledged, and a UDP association in use. The same.
//   fragment       A stop with the first part of a fragmented packet waiting
//                  for the rest. The next run is sent the first parts of two
//                  more packets, and goes on reading the tun.
//   early-exit     A run that ends before it begins, after one that left
//                  nothing. The run after it carries a datagram and a
//                  connection.
//   fresh-session  A stop that arrives with a connection whose session has not
//                  run yet. The native thread still returns at once.
//   dead-tun       A stop after the tun's reads began to fail. The same.
//   gate-restart   With the flow gate on (olcbox_flow_gate.c): a stop with
//                  questions open, then a start again.
//   gate-unanswered  No answer in time ends a connection and holds no UDP
//                  flow; a refusal holds it.
//   gate-dropped   A connection the app resets while its question is open is
//                  not dialled.
//   gate-oldest    The oldest question is taken first.
//   names          A question for a name that ends too early is not answered
//                  and nothing past its end is read; nine long names in one
//                  question are each answered under their own name.
//   by-name        A datagram to the address hev made up for a name is
//                  answered from that address, whatever the stack held.
//   own-address    An address the app has of its own is asked for as it is,
//                  whichever name was given the one with the same low bits.
//   two-senders    One socket writes to a name and to an address of its own,
//                  as a call does. Each answer comes from where it came from:
//                  the name's from the address made up for it, the other
//                  side's from its own, whichever was written to last.
//   short-datagram A datagram too short to be one, from the SOCKS server, ends
//                  nothing.
//   second-config  What the second run's configuration leaves out is not what
//                  the first run's said: no login, UDP by its other command.
//   long-line      A log line longer than the logger's buffer ends with it.
//   second-start   A start while a run is in progress, through the function
//                  the JNI entry calls (olcbox_tun2socks_run.c). It is refused
//                  and the run goes on. In the field: SIGABRT in netif_add.
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include <lwip/memp.h>
#include <lwip/priv/tcp_priv.h>
#include <lwip/udp.h>

#include "hev-logger.h"
#include "hev-main.h"
#include "hev-mapped-dns.h"
#include "hev-socks5-logger.h"
#ifndef UPSTREAM_HEV
#include "olcbox_flow_gate.h"
#include "olcbox_tun2socks_run.h"
#endif

// hev's own header for it is not among those it installs.
void hev_socks5_logger_log(HevSocks5LoggerLevel level, const char *format, ...);

// How long a stopped run may take to return. With nothing wrong it is a few
// milliseconds; the service waits one second before it gives up on the thread.
#define STOP_BOUND_MS 3000
// How long anything else here may take: a packet answered, a session connected.
#define STEP_BOUND_MS 5000

#define FIRST_PORT 40000
#define PORTS 2048

enum { FLAG_SYN = 0x02, FLAG_RST = 0x04, FLAG_ACK = 0x10 };

static int tun_hev = -1;
static int tun_apps = -1;
static int socks_listener = -1;
static int socks_port;
static int socks_sessions;
static char config[2048];

// What hev wrote to the tun, by the app's port: the sequence number of the
// last SYN|ACK, whether a reset came, and how much data came over TCP and
// over UDP.
static int synack_seen[PORTS];
static uint32_t synack_seq[PORTS];
static int reset_seen[PORTS];
static int tcp_data_seen[PORTS];
static int udp_data_seen[PORTS];
// Where the last datagram over UDP came from, address and port, and its last
// four bytes.
static uint8_t udp_source[PORTS][6];
static uint8_t udp_tail[PORTS][4];
// And the one before it.
static uint8_t udp_source_before[PORTS][6];

static void failed(const char *format, ...) {
    va_list args;
    va_start(args, format);
    printf("FAILED: ");
    vprintf(format, args);
    printf("\n");
    va_end(args);
    fflush(stdout);
    // Not exit(): a native thread that would not stop is still running.
    _exit(1);
}

static void on_fatal(int sig) {
    static const char aborted[] = "FAILED: hev aborted (SIGABRT); the assertion is on the line above\n";
    static const char crashed[] = "FAILED: hev crashed (SIGSEGV)\n";
    static const char stuck[] = "FAILED: the case did not end in 60 s\n";
    const char *text = sig == SIGABRT ? aborted : sig == SIGSEGV ? crashed : stuck;
    if (write(1, text, strlen(text)) < 0) _exit(128 + sig);
    _exit(128 + sig);
}

static long long now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (long long)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static void sleep_ms(int ms) {
    struct timespec t = {ms / 1000, (long)(ms % 1000) * 1000000};
    nanosleep(&t, NULL);
}

static void put16(uint8_t *at, uint16_t value) {
    at[0] = (uint8_t)(value >> 8);
    at[1] = (uint8_t)value;
}

static void put32(uint8_t *at, uint32_t value) {
    put16(at, (uint16_t)(value >> 16));
    put16(at + 2, (uint16_t)value);
}

static int get16(const uint8_t *at) {
    return at[0] << 8 | at[1];
}

static uint32_t get32(const uint8_t *at) {
    return (uint32_t)at[0] << 24 | (uint32_t)at[1] << 16 | (uint32_t)at[2] << 8 | at[3];
}

static uint32_t app_seq(int port) {
    return 1000u * (uint32_t)port;
}

// One TCP segment with no data, as an app behind the tun sends it: from the
// tun's own address (OlcboxVpnService.TUN_IPV4_ADDRESS) to a server out there.
// hev's lwIP is built to check no checksum, so none is written.
static void app_sends(int port, uint32_t seq, uint32_t ack, uint8_t flags) {
    uint8_t packet[40] = {0};
    packet[0] = 0x45;
    packet[3] = sizeof packet;
    packet[8] = 64;
    packet[9] = IPPROTO_TCP;
    memcpy(packet + 12, (uint8_t[]){10, 0, 88, 88}, 4);
    memcpy(packet + 16, (uint8_t[]){93, 184, 216, 34}, 4);
    put16(packet + 20, (uint16_t)port);
    put16(packet + 22, 443);
    put32(packet + 24, seq);
    put32(packet + 28, ack);
    packet[32] = 0x50;
    packet[33] = flags;
    put16(packet + 34, 65535);
    if (send(tun_apps, packet, sizeof packet, 0) != (ssize_t)sizeof packet) {
        failed("a packet could not be written to the tun: %s", strerror(errno));
    }
}

// Four bytes of data on a connection that is open, as its first segment.
static void app_sends_data(int port) {
    uint8_t packet[40 + 4] = {0};
    packet[0] = 0x45;
    packet[3] = sizeof packet;
    packet[8] = 64;
    packet[9] = IPPROTO_TCP;
    memcpy(packet + 12, (uint8_t[]){10, 0, 88, 88}, 4);
    memcpy(packet + 16, (uint8_t[]){93, 184, 216, 34}, 4);
    put16(packet + 20, (uint16_t)port);
    put16(packet + 22, 443);
    put32(packet + 24, app_seq(port) + 1);
    put32(packet + 28, synack_seq[port - FIRST_PORT] + 1);
    packet[32] = 0x50;
    packet[33] = FLAG_ACK | 0x08;
    put16(packet + 34, 65535);
    memcpy(packet + 40, "ping", 4);
    if (send(tun_apps, packet, sizeof packet, 0) != (ssize_t)sizeof packet) {
        failed("a segment could not be written to the tun: %s", strerror(errno));
    }
}

// The first fragment of a UDP datagram that needs more than one: lwIP keeps
// it, and waits three seconds of its timer for the rest.
static void app_sends_first_fragment(uint16_t id) {
    uint8_t packet[20 + 24] = {0};
    packet[0] = 0x45;
    packet[3] = sizeof packet;
    put16(packet + 4, id);
    packet[6] = 0x20;
    packet[8] = 64;
    packet[9] = IPPROTO_UDP;
    memcpy(packet + 12, (uint8_t[]){10, 0, 88, 88}, 4);
    memcpy(packet + 16, (uint8_t[]){93, 184, 216, 34}, 4);
    put16(packet + 20, FIRST_PORT);
    put16(packet + 22, 4500);
    put16(packet + 24, 8 + 2000);
    if (send(tun_apps, packet, sizeof packet, 0) != (ssize_t)sizeof packet) {
        failed("a fragment could not be written to the tun: %s", strerror(errno));
    }
}

// One UDP datagram of an app. hev makes a session for it, which asks the
// SOCKS server for an association before it sends anything.
static void app_sends_datagram_to(const uint8_t *address, int to, int port, const void *data, size_t length) {
    uint8_t packet[20 + 8 + 512] = {0};
    size_t whole = 20 + 8 + length;
    packet[0] = 0x45;
    put16(packet + 2, (uint16_t)whole);
    packet[8] = 64;
    packet[9] = IPPROTO_UDP;
    memcpy(packet + 12, (uint8_t[]){10, 0, 88, 88}, 4);
    memcpy(packet + 16, address, 4);
    put16(packet + 20, (uint16_t)port);
    put16(packet + 22, (uint16_t)to);
    put16(packet + 24, (uint16_t)(8 + length));
    memcpy(packet + 28, data, length);
    if (send(tun_apps, packet, whole, 0) != (ssize_t)whole) {
        failed("a datagram could not be written to the tun: %s", strerror(errno));
    }
}

static void app_sends_datagram(int port) {
    app_sends_datagram_to((uint8_t[]){93, 184, 216, 34}, 4500, port, "ping", 4);
}

// Reads what hev has written to the tun, for up to [wait_ms], and notes it.
static void read_tun(int wait_ms) {
    struct pollfd tun = {tun_apps, POLLIN, 0};
    while (poll(&tun, 1, wait_ms) > 0) {
        uint8_t packet[2048];
        ssize_t length = recv(tun_apps, packet, sizeof packet, MSG_DONTWAIT);
        if (length <= 0) return;
        if (length < 28 || packet[0] >> 4 != 4) continue;
        int header = (packet[0] & 15) * 4;
        const uint8_t *tcp = packet + header;
        int port = (tcp[2] << 8 | tcp[3]) - FIRST_PORT;
        if (port < 0 || port >= PORTS) continue;
        wait_ms = 0;
        if (packet[9] == IPPROTO_UDP) {
            udp_data_seen[port] += (int)length - header - 8;
            memcpy(udp_source_before[port], udp_source[port], 6);
            memcpy(udp_source[port], packet + 12, 4);
            memcpy(udp_source[port] + 4, tcp, 2);
            memcpy(udp_tail[port], packet + length - 4, 4);
            continue;
        }
        if (packet[9] != IPPROTO_TCP || length < 40) continue;
        if ((tcp[13] & (FLAG_SYN | FLAG_ACK)) == (FLAG_SYN | FLAG_ACK)) {
            synack_seen[port] = 1;
            synack_seq[port] = get32(tcp + 4);
        }
        if (tcp[13] & FLAG_RST) reset_seen[port] = 1;
        tcp_data_seen[port] += (int)length - header - (tcp[12] >> 4) * 4;
    }
}

static void app_opens(int port) {
    app_sends(port, app_seq(port), 0, FLAG_SYN);
}

static void wait_for_synack(int port) {
    long long until = now_ms() + STEP_BOUND_MS;
    while (!synack_seen[port - FIRST_PORT]) {
        if (now_ms() > until) failed("hev did not answer the SYN of port %d in %d ms", port, STEP_BOUND_MS);
        read_tun(20);
    }
}

static void app_acknowledges(int port) {
    app_sends(port, app_seq(port) + 1, synack_seq[port - FIRST_PORT] + 1, FLAG_ACK);
}

static void open_socks_listener(void) {
    struct sockaddr_in at = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
    socklen_t size = sizeof at;
    socks_listener = socket(AF_INET, SOCK_STREAM, 0);
    if (socks_listener < 0 || bind(socks_listener, (struct sockaddr *)&at, sizeof at) != 0 ||
        listen(socks_listener, 64) != 0 || getsockname(socks_listener, (struct sockaddr *)&at, &size) != 0) {
        failed("no SOCKS listener on the loopback: %s", strerror(errno));
    }
    socks_port = ntohs(at.sin_port);
}

// The next connection one of hev's sessions makes to the SOCKS listener, kept
// open and never answered; -1 when none comes in time.
static int session_connects(void) {
    struct pollfd listener = {socks_listener, POLLIN, 0};
    if (poll(&listener, 1, STEP_BOUND_MS) <= 0) return -1;
    return accept(socks_listener, NULL, NULL);
}

// Reads a session's greeting, and answers the one login method it offers.
static int session_greets(int session) {
    struct timeval wait = {STEP_BOUND_MS / 1000, 0};
    setsockopt(session, SOL_SOCKET, SO_RCVTIMEO, &wait, sizeof wait);
    uint8_t greeting[3];
    if (recv(session, greeting, sizeof greeting, MSG_WAITALL) != (ssize_t)sizeof greeting || greeting[0] != 5) {
        failed("a session connected and did not greet the SOCKS server");
    }
    return greeting[2];
}

// Waits until hev's sessions have made [wanted] connections to the SOCKS
// listener in all and each has sent its greeting. From then on each of them
// waits for an answer that never comes.
static void wait_for_sessions(int wanted) {
    while (socks_sessions < wanted) {
        int session = session_connects();
        if (session < 0) {
            failed("%d of %d sessions reached the SOCKS server, and no other in %d ms",
                   socks_sessions, wanted, STEP_BOUND_MS);
        }
        session_greets(session);
        socks_sessions++;
    }
}

// HevTunnelConfig.yaml as the service writes it for an olcRTC location, the
// timeouts included: they are what a session that outlives a stop waits for.
static void write_config(const char *udp, const char *login) {
    snprintf(config, sizeof config,
        "tunnel:\n"
        "  name: tun0\n"
        "  mtu: 1500\n"
        "  multi-queue: false\n"
        "  ipv4: 10.0.88.88\n"
        "\n"
        "socks5:\n"
        "  address: 127.0.0.1\n"
        "  port: %d\n"
        "  udp: '%s'\n"
        "  pipeline: false\n"
        "%s"
        "\n"
        "mapdns:\n"
        "  address: 1.1.1.1\n"
        "  port: 53\n"
        "  network: 100.64.0.0\n"
        "  netmask: 255.192.0.0\n"
        "  cache-size: 10000\n"
        "\n"
        "misc:\n"
        "  task-stack-size: 24576\n"
        "  tcp-buffer-size: 4096\n"
        "  max-session-count: 1200\n"
        "  connect-timeout: 10000\n"
        "  tcp-read-write-timeout: 300000\n"
        "  udp-read-write-timeout: 60000\n"
        "  log-file: stderr\n"
        "  log-level: warn\n",
        socks_port, udp, login);
}

// One run of hev, on a thread of its own as the service's "OlcboxTun2Socks".
struct run {
    pthread_t thread;
    atomic_int returned;
    int result;
};

static void *run_entry(void *arg) {
    struct run *run = arg;
    run->result = hev_socks5_tunnel_main_from_str((const unsigned char *)config, (unsigned int)strlen(config), tun_hev);
    atomic_store(&run->returned, 1);
    return NULL;
}

static void start(struct run *run) {
    atomic_store(&run->returned, 0);
    if (pthread_create(&run->thread, NULL, run_entry, run) != 0) failed("no thread for a run");
}

static int returned_within(struct run *run, int ms) {
    long long until = now_ms() + ms;
    while (!atomic_load(&run->returned)) {
        if (now_ms() > until) return 0;
        sleep_ms(1);
    }
    pthread_join(run->thread, NULL);
    return 1;
}

// What the service's stop is to hev, and what it then waits for.
static long long stop_quietly(struct run *run, const char *when) {
    long long asked = now_ms();
    hev_socks5_tunnel_quit();
    if (!returned_within(run, STOP_BOUND_MS)) {
        failed("the native thread had not returned %d ms after the stop (%s)", STOP_BOUND_MS, when);
    }
    if (run->result != 0) failed("the run ended with %d (%s)", run->result, when);
    return now_ms() - asked;
}

static void stop(struct run *run, const char *when) {
    printf("stopped in %lld ms (%s)\n", stop_quietly(run, when), when);
}

// What a stop has to leave of lwIP: no connection on any of its lists, and
// every element of every pool back in the pool. lwIP is initialised once for
// the process, so whatever a run kept would be kept for good.
static void nothing_is_left(const char *when) {
    if (tcp_active_pcbs) {
        failed("%s left a connection in state %s on tcp_active_pcbs", when, tcp_debug_state_str(tcp_active_pcbs->state));
    }
    if (tcp_tw_pcbs || tcp_bound_pcbs || tcp_listen_pcbs.pcbs) failed("%s left a TCP listener or a closing connection listed", when);
    if (udp_pcbs) failed("%s left a UDP flow listed", when);
    // The hev of the Windows bundle takes each from the heap: no pool to count.
#if !MEMP_MEM_MALLOC
    for (int pool = 0; pool < MEMP_MAX; pool++) {
        const struct memp_desc *desc = memp_pools[pool];
        int in_pool = 0;
        for (struct memp *element = *desc->tab; element && in_pool <= desc->num; element = element->next) in_pool++;
        if (in_pool != desc->num) {
            failed("%s left pool %d (elements of %d bytes) with %d of its %d elements",
                   when, pool, desc->size, in_pool > desc->num ? -1 : in_pool, desc->num);
        }
    }
#endif
}

// A run with five handshakes begun back to back, four of them finished and
// carried to the SOCKS server, and the second left without its last ACK: the
// connection lwIP still owns alone (SYN_RCVD) when the stop comes. The stop
// ends the four sessions, each of which aborts its own connection.
static void run_that_ends_mid_handshake(void) {
    struct run run;
    start(&run);
    for (int port = FIRST_PORT + 1; port <= FIRST_PORT + 5; port++) app_opens(port);
    for (int port = FIRST_PORT + 1; port <= FIRST_PORT + 5; port++) wait_for_synack(port);
    for (int port = FIRST_PORT + 1; port <= FIRST_PORT + 5; port++) {
        if (port != FIRST_PORT + 2) app_acknowledges(port);
    }
    wait_for_sessions(4);
    stop(&run, "four sessions at the SOCKS server, one handshake half done");
}

// The run after it, in the same process, with [connections] of its own, each
// opened and carried to the SOCKS server before the next.
static void run_after_it(int connections, const char *when) {
    struct run run;
    read_tun(100);
    printf("after the stop: tcp_active_pcbs %s\n", tcp_active_pcbs ? "holds the half-done handshake" : "is empty");
    start(&run);
    for (int port = FIRST_PORT + 101; port <= FIRST_PORT + 100 + connections; port++) {
        app_opens(port);
        wait_for_synack(port);
        app_acknowledges(port);
        wait_for_sessions(socks_sessions + 1);
    }
    // A session keeps hev's timer going: four calls a second, every other one
    // the slow timer's.
    sleep_ms(1200);
    stop(&run, when);
}

static void restart(void) {
    run_that_ends_mid_handshake();
    // lwIP gives a handshake up 20 s after its SYN, counted in ticks of its
    // slow timer, and hev runs that timer only while a session is open. The
    // 20 s are not waited out here: the tick count is moved past them while no
    // run exists, so the second run's first slow tick is the one that gives up.
    tcp_ticks += 2 * TCP_SYN_RCVD_TIMEOUT / TCP_SLOW_INTERVAL;
    run_after_it(1, "the second run, past its slow timer");
}

// No tick is skipped here. The second run's second connection is the one
// lwIP's pool gives the slot of the handshake the first run left.
static void reuse(void) {
    run_that_ends_mid_handshake();
    run_after_it(3, "the second run, with three sessions of its own");
}

// The only connection of a run is in the first slot of lwIP's pool, which is
// also the slot the next run's listener is made in and given back from.
static void first(void) {
    struct run run;
    start(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    stop(&run, "one handshake, half done");
    run_after_it(1, "the second run, with a session of its own");
}

static void leftover(void) {
    run_that_ends_mid_handshake();
    read_tun(200);
    nothing_is_left("the stop");
    if (!reset_seen[2]) failed("the app whose handshake the stop cut short was sent no reset");
}

// lwIP's smallest pool that every run takes from is the listeners', of 16.
static void many_runs(void) {
    long long slowest = 0;
    for (int i = 0; i < 40; i++) {
        struct run run;
        int port = FIRST_PORT + 10 * i;
        start(&run);
        app_opens(port + 1);
        app_opens(port + 2);
        wait_for_synack(port + 1);
        wait_for_synack(port + 2);
        app_acknowledges(port + 1);
        app_sends_datagram(port + 3);
        wait_for_sessions(socks_sessions + 2);
        long long took = stop_quietly(&run, "one of forty runs");
        if (took > slowest) slowest = took;
        char when[32];
        snprintf(when, sizeof when, "stop %d of 40", i + 1);
        nothing_is_left(when);
    }
    printf("forty runs, the slowest stop %lld ms\n", slowest);
}

// lwIP keeps one packet under reassembly (MEMP_NUM_REASSDATA), in a pool of
// its own, on a list of its own. Packets are read in the order they are
// written, so a SYN that is answered says the fragments before it were taken.
static void fragment(void) {
    struct run run;
    start(&run);
    app_sends_first_fragment(1);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    stop(&run, "the first part of a packet waiting for the rest");

    start(&run);
    app_sends_first_fragment(2);
    app_sends_first_fragment(3);
    app_opens(FIRST_PORT + 101);
    wait_for_synack(FIRST_PORT + 101);
    stop(&run, "the second run, after the first parts of two more");
}

// A run handed a descriptor that is none ends in hev_socks5_tunnel_init, by
// the way a run that was stopped ends: hev_socks5_tunnel_fini. What the run
// before it made and gave back is not this run's to give back again.
static void early_exit(void) {
    struct run run;
    start(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    app_acknowledges(FIRST_PORT + 1);
    wait_for_sessions(1);
    stop(&run, "a first run, with one session");

    // A number that is no descriptor, and high enough that hev does not come
    // to open it itself on its way to reading it.
    int none = 4096;
    while (fcntl(none, F_GETFD) != -1) none++;
    int result = hev_socks5_tunnel_main_from_str((const unsigned char *)config, (unsigned int)strlen(config), none);
    if (result >= 0) failed("a run on a descriptor that is none ended with %d", result);

    start(&run);
    app_sends_datagram(FIRST_PORT + 101);
    wait_for_sessions(socks_sessions + 1);
    app_opens(FIRST_PORT + 102);
    wait_for_synack(FIRST_PORT + 102);
    stop(&run, "the run after one that ended before it began");
}

// A SOCKS server that answers: no login, CONNECT and UDP ASSOCIATE, and
// whatever comes over either is sent back. One thread a connection, each for
// as long as hev keeps its end open.
static atomic_int short_one_first;
// With it set, a datagram for a name is answered as a server out there does,
// from the address the name has there.
static atomic_int names_have_addresses;
static const uint8_t address_of_names[4] = {203, 0, 113, 9};
// The other side of a call, and whether it speaks each time a name is written to.
static const uint8_t other_side[6] = {198, 51, 100, 7, 4500 >> 8, 4500 & 255};
static atomic_int other_side_speaks;
// What the last datagram was for: the kind of its address (1, 3 or 4) and, of
// kind 1, the address.
static atomic_int asked_kind;
static atomic_uint asked_address;

// Answers a datagram for a name: [bytes] is what hev sent, header and all.
static void answer_for_a_name(int relay, const uint8_t *bytes, size_t length, const struct sockaddr_in *to) {
    uint8_t answer[2048 + 10] = {0, 0, 0, 1};
    size_t header = 4 + 1 + bytes[4] + 2u;
    if (atomic_load(&other_side_speaks)) {
        memcpy(answer + 4, other_side, 6);
        memcpy(answer + 10, "pong", 4);
        sendto(relay, answer, 14, 0, (const struct sockaddr *)to, sizeof *to);
    }
    memcpy(answer + 4, address_of_names, 4);
    memcpy(answer + 8, bytes + header - 2, 2);
    memcpy(answer + 10, bytes + header, length - header);
    sendto(relay, answer, 10 + length - header, 0, (const struct sockaddr *)to, sizeof *to);
}

static void *socks_peer(void *arg) {
    int peer = (int)(intptr_t)arg;
    uint8_t bytes[2048];
    size_t address = 0;
    if (recv(peer, bytes, 3, MSG_WAITALL) != 3 || send(peer, "\x05\x00", 2, MSG_NOSIGNAL) != 2) goto done;
    if (recv(peer, bytes, 4, MSG_WAITALL) != 4) goto done;
    int command = bytes[1];
    if (bytes[3] == 1) address = 4 + 2;
    if (bytes[3] == 4) address = 16 + 2;
    if (bytes[3] == 3 && recv(peer, bytes, 1, MSG_WAITALL) == 1) address = bytes[0] + 2u;
    if (address == 0 || recv(peer, bytes, address, MSG_WAITALL) != (ssize_t)address) goto done;

    if (command == 1) {
        static const uint8_t connected[10] = {5, 0, 0, 1};
        if (send(peer, connected, sizeof connected, MSG_NOSIGNAL) != (ssize_t)sizeof connected) goto done;
        for (;;) {
            ssize_t length = recv(peer, bytes, sizeof bytes, 0);
            if (length <= 0 || send(peer, bytes, (size_t)length, MSG_NOSIGNAL) != length) break;
        }
    } else if (command == 3) {
        struct sockaddr_in at = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
        socklen_t size = sizeof at;
        int relay = socket(AF_INET, SOCK_DGRAM, 0);
        if (relay < 0 || bind(relay, (struct sockaddr *)&at, sizeof at) != 0 ||
            getsockname(relay, (struct sockaddr *)&at, &size) != 0) {
            goto done;
        }
        uint8_t associated[10] = {5, 0, 0, 1, 127, 0, 0, 1};
        memcpy(associated + 8, &at.sin_port, 2);
        if (send(peer, associated, sizeof associated, MSG_NOSIGNAL) != (ssize_t)sizeof associated) goto done;
        for (;;) {
            struct pollfd both[2] = {{peer, POLLIN, 0}, {relay, POLLIN, 0}};
            if (poll(both, 2, -1) <= 0) break;
            // The association lasts as long as the connection that asked for it.
            if (both[0].revents && recv(peer, bytes, sizeof bytes, 0) <= 0) break;
            if (both[1].revents) {
                struct sockaddr_in from;
                socklen_t from_size = sizeof from;
                ssize_t length = recvfrom(relay, bytes, sizeof bytes, 0, (struct sockaddr *)&from, &from_size);
                if (atomic_load(&short_one_first)) sendto(relay, bytes, 3, 0, (struct sockaddr *)&from, from_size);
                if (length > 10) {
                    atomic_store(&asked_address, bytes[3] == 1 ? get32(bytes + 4) : 0);
                    atomic_store(&asked_kind, bytes[3]);
                }
                if (length > 10 && bytes[3] == 3 && atomic_load(&names_have_addresses)) {
                    answer_for_a_name(relay, bytes, (size_t)length, &from);
                } else if (length > 0) {
                    sendto(relay, bytes, (size_t)length, 0, (struct sockaddr *)&from, from_size);
                }
            }
        }
        close(relay);
    }
done:
    close(peer);
    return NULL;
}

static void *socks_answers(void *arg) {
    (void)arg;
    for (;;) {
        int peer = accept(socks_listener, NULL, NULL);
        pthread_t thread;
        if (peer < 0) continue;
        if (pthread_create(&thread, NULL, socks_peer, (void *)(intptr_t)peer) != 0) failed("no thread for a SOCKS peer");
        pthread_detach(thread);
    }
    return NULL;
}

static void start_socks_answers(void) {
    pthread_t answers;
    if (pthread_create(&answers, NULL, socks_answers, NULL) != 0) failed("no thread for the SOCKS server");
}

// What most of a phone's sessions are when a stop comes: past the handshake.
// The echo of the connection's data is never acknowledged, so lwIP still holds
// it, with the session's own buffer under it, when the session is ended.
static void carrying(void) {
    start_socks_answers();

    for (int i = 0; i < 5; i++) {
        struct run run;
        int port = FIRST_PORT + 10 * i;
        start(&run);
        app_opens(port + 1);
        app_opens(port + 2);
        wait_for_synack(port + 1);
        wait_for_synack(port + 2);
        app_acknowledges(port + 1);
        app_sends_data(port + 1);
        app_sends_datagram(port + 3);
        long long until = now_ms() + STEP_BOUND_MS;
        while (tcp_data_seen[port + 1 - FIRST_PORT] < 4 || udp_data_seen[port + 3 - FIRST_PORT] < 4) {
            if (now_ms() > until) {
                failed("run %d: %d bytes came back over TCP and %d over UDP in %d ms", i + 1,
                       tcp_data_seen[port + 1 - FIRST_PORT], udp_data_seen[port + 3 - FIRST_PORT], STEP_BOUND_MS);
            }
            read_tun(20);
        }
        long long took = stop_quietly(&run, "sessions that carry data");
        char when[32];
        snprintf(when, sizeof when, "stop %d of 5", i + 1);
        nothing_is_left(when);
        printf("run %d: data both ways over TCP and UDP, stopped in %lld ms, nothing left\n", i + 1, took);
    }
}

static atomic_int hold_wanted;
static atomic_int hold_entered;

static void on_hold(int sig) {
    int saved = errno;
    (void)sig;
    atomic_store(&hold_entered, 1);
    while (atomic_load(&hold_wanted)) sleep_ms(1);
    errno = saved;
}

// hev is one thread that runs its tasks in turn. A connection's last ACK and
// the stop are put in front of it together, so that one turn of its scheduler
// finds both: the task that reads the tun accepts the connection and makes its
// session, the task that reads the stop ends every session it finds, and only
// then does the new session run for the first time. On a phone that is a stop
// while apps are opening connections. Here hev's thread is held in a signal
// handler while both are written.
static void fresh_session(void) {
    struct run run;
    struct sigaction hold = {.sa_handler = on_hold};
    sigaction(SIGUSR1, &hold, NULL);

    start(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    sleep_ms(50);

    atomic_store(&hold_wanted, 1);
    pthread_kill(run.thread, SIGUSR1);
    long long until = now_ms() + STEP_BOUND_MS;
    while (!atomic_load(&hold_entered)) {
        if (now_ms() > until) failed("hev's thread was not held");
        sleep_ms(1);
    }
    app_acknowledges(FIRST_PORT + 1);
    long long asked = now_ms();
    hev_socks5_tunnel_quit();
    atomic_store(&hold_wanted, 0);

    if (!returned_within(&run, STOP_BOUND_MS)) {
        failed("the native thread had not returned %d ms after the stop: "
               "a session that had not run when the stop came outlived it", STOP_BOUND_MS);
    }
    if (run.result != 0) failed("the run ended with %d", run.result);
    printf("stopped in %lld ms (a session made in the turn the stop was read in)\n", now_ms() - asked);
    // The session did exist: its first turn was to connect to the SOCKS server.
    if (session_connects() < 0) failed("no session was made: the case did not come to what it is about");
}

static void dead_tun(void) {
    struct run run;
    start(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    // From here every read of the tun returns at once with nothing, as a read
    // that fails does: hev's reader is never told to wait again.
    if (shutdown(tun_hev, SHUT_RD) != 0) failed("the tun could not be shut: %s", strerror(errno));
    sleep_ms(100);
    stop(&run, "a tun whose reads fail");
}

#ifndef UPSTREAM_HEV
// A run as the service starts one: through the wrapper, with the
// configuration in a file and a descriptor that is the run's to close.
static char config_path[512];

static void *wrapped_run_entry(void *arg) {
    struct run *run = arg;
    run->result = olcbox_tun2socks_run(config_path, dup(tun_hev), 0);
    atomic_store(&run->returned, 1);
    return NULL;
}

static void start_wrapped(struct run *run) {
    atomic_store(&run->returned, 0);
    if (pthread_create(&run->thread, NULL, wrapped_run_entry, run) != 0) failed("no thread for a run");
}

static void write_config_file(void) {
    const char *dir = getenv("TMPDIR");
    snprintf(config_path, sizeof config_path, "%s/hev-restart-XXXXXX", dir && dir[0] ? dir : "/tmp");
    int file = mkstemp(config_path);
    if (file < 0 || write(file, config, strlen(config)) != (ssize_t)strlen(config)) {
        failed("the configuration could not be written to %s: %s", config_path, strerror(errno));
    }
    close(file);
}

static void second_start(void) {
    write_config_file();

    struct run run;
    start_wrapped(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);

    // What a second native thread does when the service has forgotten the
    // first: the same call, with a descriptor of its own.
    int handed = dup(tun_hev);
    int result = olcbox_tun2socks_run(config_path, handed, 0);
    if (result != OLCBOX_TUN2SOCKS_RUN_IN_PROGRESS) {
        failed("a start beside a run in progress returned %d, not %d", result, OLCBOX_TUN2SOCKS_RUN_IN_PROGRESS);
    }
    if (fcntl(handed, F_GETFD) != -1) failed("the start that was refused left its descriptor open");

    // The run in progress was not touched: it still carries a connection.
    app_acknowledges(FIRST_PORT + 1);
    wait_for_sessions(1);
    stop(&run, "the run a second start was refused beside");

    // And once it has returned, a start is a start again.
    start_wrapped(&run);
    app_opens(FIRST_PORT + 101);
    wait_for_synack(FIRST_PORT + 101);
    stop(&run, "the run started after it");
}

// The flow gate, answered as the service answers it: a thread of the app's
// takes each question and says, by the app's port, carry, refuse or nothing.
enum { LEAVE_OPEN, CARRY, REFUSE };

static atomic_int gate_policy[PORTS];
static atomic_int gate_asked[PORTS];
static atomic_int gate_ticket[PORTS];

struct answering {
    pthread_t thread;
    int64_t run;
    struct run native;
};

static void *answering_entry(void *arg) {
    struct answering *self = arg;
    uint8_t question[OLCBOX_FLOW_QUESTION_MAX];
    while (olcbox_flow_gate_take(self->run, question) > 0) {
        // IPv4: ticket (4), protocol, length, address (4), the app's port (2).
        int ticket = (int)get32(question);
        int port = (question[10] << 8 | question[11]) - FIRST_PORT;
        if (port < 0 || port >= PORTS) continue;
        atomic_store(&gate_ticket[port], ticket);
        atomic_fetch_add(&gate_asked[port], 1);
        int policy = atomic_load(&gate_policy[port]);
        if (policy != LEAVE_OPEN) olcbox_flow_gate_answer(ticket, policy == CARRY);
    }
    return NULL;
}

static void *gated_run_entry(void *arg) {
    struct answering *self = arg;
    self->native.result = olcbox_tun2socks_run(config_path, dup(tun_hev), self->run);
    atomic_store(&self->native.returned, 1);
    return NULL;
}

static void start_gated(struct answering *self, int64_t run) {
    self->run = run;
    atomic_store(&self->native.returned, 0);
    if (pthread_create(&self->native.thread, NULL, gated_run_entry, self) != 0) failed("no thread for a run");
    if (pthread_create(&self->thread, NULL, answering_entry, self) != 0) failed("no thread to answer the gate");
}

static void stop_gated(struct answering *self, const char *when) {
    stop(&self->native, when);
    // The run is over, so the thread that answers for it ends.
    pthread_join(self->thread, NULL);
}

static void wait_for_question(int port, int times) {
    long long until = now_ms() + STEP_BOUND_MS;
    while (atomic_load(&gate_asked[port - FIRST_PORT]) < times) {
        if (now_ms() > until) failed("port %d was asked about %d times, not %d", port,
                                     atomic_load(&gate_asked[port - FIRST_PORT]), times);
        read_tun(5);
    }
}

static int socks_connection_waits(int ms) {
    struct pollfd listener = {socks_listener, POLLIN, 0};
    return poll(&listener, 1, ms) > 0;
}

// A connection opened through to the question about it.
static void app_connects(int port) {
    app_opens(port);
    wait_for_synack(port);
    app_acknowledges(port);
}

// A stop with questions open, then a start again in the same process.
static void gate_restart(void) {
    struct answering one, two;
    atomic_store(&gate_policy[1], CARRY);
    start_gated(&one, 1);
    app_connects(FIRST_PORT + 1);
    wait_for_sessions(1);
    app_connects(FIRST_PORT + 2);
    app_sends_datagram(FIRST_PORT + 3);
    wait_for_question(FIRST_PORT + 2, 1);
    wait_for_question(FIRST_PORT + 3, 1);
    stop_gated(&one, "questions open");
    nothing_is_left("a stop with questions open");

    atomic_store(&gate_policy[101], CARRY);
    start_gated(&two, 2);
    // The late answer of the run before is nobody's.
    olcbox_flow_gate_answer(atomic_load(&gate_ticket[2]), 1);
    app_connects(FIRST_PORT + 101);
    wait_for_sessions(2);
    stop_gated(&two, "the run after it");
    nothing_is_left("the second stop");
}

// No answer in time is not a refusal: the connection ends, and a UDP flow is
// asked about again at its next packet. A refused UDP flow is not.
static void gate_unanswered(void) {
    struct answering run;
    atomic_store(&gate_policy[3], REFUSE);
    start_gated(&run, 1);
    app_connects(FIRST_PORT + 1);
    app_sends_datagram(FIRST_PORT + 2);
    app_sends_datagram(FIRST_PORT + 3);
    wait_for_question(FIRST_PORT + 2, 1);
    wait_for_question(FIRST_PORT + 3, 1);
    long long until = now_ms() + STEP_BOUND_MS;
    while (!reset_seen[1]) {
        if (now_ms() > until) failed("the connection nobody answered for was not reset");
        read_tun(20);
    }
    sleep_ms(300);
    app_sends_datagram(FIRST_PORT + 3);
    app_sends_datagram(FIRST_PORT + 2);
    wait_for_question(FIRST_PORT + 2, 2);
    if (atomic_load(&gate_asked[3]) != 1) failed("a refused UDP flow was asked about again");
    if (socks_connection_waits(200)) failed("a flow that was not carried was dialled");
    stop_gated(&run, "flows nobody answered for");
}

// A connection the app drops while its question is open is not dialled.
static void gate_dropped(void) {
    struct answering run;
    start_gated(&run, 1);
    app_connects(FIRST_PORT + 1);
    wait_for_question(FIRST_PORT + 1, 1);
    app_sends(FIRST_PORT + 1, app_seq(FIRST_PORT + 1) + 1, 0, FLAG_RST);
    sleep_ms(100);
    olcbox_flow_gate_answer(atomic_load(&gate_ticket[1]), 1);
    if (socks_connection_waits(1500)) failed("a connection the app had dropped was dialled");
    stop_gated(&run, "a connection dropped while asked about");
}

// The oldest question first, whichever slot of the table holds it.
static void gate_oldest(void) {
    const uint8_t app[4] = {10, 0, 88, 88}, dest[4] = {93, 184, 216, 34};
    uint8_t question[OLCBOX_FLOW_QUESTION_MAX];
    olcbox_flow_gate_open(1);
    // Up to the table's last slot, so that the next but one is in its first.
    for (int i = 0; i < 2046; i++) {
        olcbox_flow_gate.done(olcbox_flow_gate.ask(IPPROTO_TCP, 4, app, 1, dest, 443));
    }
    int older = olcbox_flow_gate.ask(IPPROTO_TCP, 4, app, 1, dest, 443);
    int newer = olcbox_flow_gate.ask(IPPROTO_TCP, 4, app, 2, dest, 443);
    if (olcbox_flow_gate_take(1, question) == 0 || (int)get32(question) != older) {
        failed("question %d was taken before the older %d", (int)get32(question), older);
    }
    if (olcbox_flow_gate_take(1, question) == 0 || (int)get32(question) != newer) failed("the newer question was lost");
    olcbox_flow_gate_close(1);
}
#endif

// [bytes] at the very end of a page with nothing readable behind it: whoever
// reads past the last of them crashes.
static uint8_t *at_the_edge(const uint8_t *bytes, size_t length) {
    size_t page = (size_t)sysconf(_SC_PAGESIZE);
    uint8_t *pages = mmap(NULL, 2 * page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (pages == MAP_FAILED || mprotect(pages + page, page, PROT_NONE) != 0) failed("no page to put a question on");
    return memcpy(pages + page - length, bytes, length);
}

// One question for the IPv4 address of a name of [letters] times [letter].
static size_t put_question(uint8_t *at, char letter, int letters) {
    at[0] = (uint8_t)letters;
    memset(at + 1, letter, (size_t)letters);
    at[1 + letters] = 0;
    put16(at + 2 + letters, 1);
    put16(at + 4 + letters, 1);
    return (size_t)letters + 6;
}

static void names(void) {
    HevMappedDNS *dns = hev_mapped_dns_new(0x64400000, (int)0xffc00000, 100);
    uint8_t message[600] = {0x12, 0x34, 1, 0, 0, 1};
    uint8_t answer[1200];
    size_t starts[9], length = 12 + put_question(message + 12, 'a', 3);

    for (size_t cut = 1; cut < length; cut++) {
        int got = hev_mapped_dns_handle(dns, at_the_edge(message, cut), (int)cut, answer, sizeof answer);
        if (got >= 0) failed("%zu of a question's %zu bytes were answered with %d", cut, length, got);
    }
    int got = hev_mapped_dns_handle(dns, at_the_edge(message, length), (int)length, answer, sizeof answer);
    if (got != (int)length + 16) failed("a whole question was answered with %d", got);

    // The last of them begin past byte 255 of the message.
    message[5] = 9;
    length = 12;
    for (int i = 0; i < 9; i++) {
        starts[i] = length;
        length += put_question(message + length, (char)('a' + i), 40);
    }
    got = hev_mapped_dns_handle(dns, at_the_edge(message, length), (int)length, answer, sizeof answer);
    if (got != (int)length + 9 * 16 || get16(answer + 6) != 9) failed("nine questions were answered with %d", got);
    for (int i = 0; i < 9; i++) {
        int points = get16(answer + length + 16 * (size_t)i) & 0x3fff;
        if (points != (int)starts[i]) failed("the answer to question %d is under byte %d, not %zu", i + 1, points, starts[i]);
    }
}

static void wait_for_datagram(int port, const uint8_t *from, int from_port) {
    long long until = now_ms() + STEP_BOUND_MS;
    int at = port - FIRST_PORT;
    while (!udp_data_seen[at]) {
        if (now_ms() > until) failed("nothing came back over UDP to port %d in %d ms", port, STEP_BOUND_MS);
        read_tun(20);
    }
    if (memcmp(udp_source[at], from, 4) != 0 || get16(udp_source[at] + 4) != from_port) {
        failed("the answer to port %d came from %d.%d.%d.%d:%d", port, udp_source[at][0], udp_source[at][1],
               udp_source[at][2], udp_source[at][3], get16(udp_source[at] + 4));
    }
}

static const uint8_t mapped_dns[4] = {1, 1, 1, 1};

// The address hev makes up for a name of five times [letter], asked from [port].
static const uint8_t *app_asks(int port, char letter) {
    uint8_t question[64] = {0x12, 0x34, 1, 0, 0, 1};
    size_t length = 12 + put_question(question + 12, letter, 5);
    app_sends_datagram_to(mapped_dns, 53, port, question, length);
    wait_for_datagram(port, mapped_dns, 53);
    return udp_tail[port - FIRST_PORT];
}

static void by_name(void) {
    struct run run;
    start_socks_answers();
    start(&run);
    for (int i = 0; i < 8; i++) {
        int port = FIRST_PORT + 10 * i;
        const uint8_t *address = app_asks(port + 1, (char)('a' + i));
        if (address[0] != 100 || address[1] != 64) failed("a name was given %d.%d", address[0], address[1]);
        app_sends_datagram_to(address, 4500, port + 2, "ping", 4);
        wait_for_datagram(port + 2, address, 4500);
        if (memcmp(udp_tail[port + 2 - FIRST_PORT], "ping", 4) != 0) failed("another datagram came back");
    }
    stop(&run, "eight datagrams by name, there and back");
    nothing_is_left("the stop");
}

static void own_address(void) {
    // The sixth name asked for has 100.64.0.5.
    static const uint8_t own[4] = {93, 64, 0, 5};
    struct run run;
    start_socks_answers();
    start(&run);
    for (int i = 0; i < 8; i++) app_asks(FIRST_PORT + 1 + i, (char)('a' + i));
    app_sends_datagram_to(own, 4500, FIRST_PORT + 11, "ping", 4);
    wait_for_datagram(FIRST_PORT + 11, own, 4500);
    if (atomic_load(&asked_kind) != 1 || atomic_load(&asked_address) != get32(own)) {
        failed("a datagram to 93.64.0.5 was sent on to %s", atomic_load(&asked_kind) == 3 ? "a name" : "another address");
    }
    stop(&run, "a datagram to an address like a name's");
}

static void two_senders(void) {
    int port = FIRST_PORT + 11, *seen = &udp_data_seen[port - FIRST_PORT];
    struct run run;
    atomic_store(&names_have_addresses, 1);
    start_socks_answers();
    start(&run);
    uint8_t name[4];
    memcpy(name, app_asks(FIRST_PORT + 1, 'a'), 4);

    app_sends_datagram_to(name, 3478, port, "ping", 4);
    wait_for_datagram(port, name, 3478);
    *seen = 0;
    app_sends_datagram_to(other_side, 4500, port, "ping", 4);
    wait_for_datagram(port, other_side, 4500);

    // The name is written to again, and the other side goes on speaking.
    atomic_store(&other_side_speaks, 1);
    *seen = 0;
    app_sends_datagram_to(name, 3478, port, "ping", 4);
    long long until = now_ms() + STEP_BOUND_MS;
    while (*seen < 8) {
        if (now_ms() > until) failed("%d of 8 bytes came back in %d ms", *seen, STEP_BOUND_MS);
        read_tun(20);
    }
    if (memcmp(udp_source_before[port - FIRST_PORT], other_side, 6) != 0) failed("the other side's datagram came from another address");
    wait_for_datagram(port, name, 3478);
    stop(&run, "one socket that writes to a name and to an address");
    nothing_is_left("the stop");
}

static void short_datagram(void) {
    struct run run;
    atomic_store(&short_one_first, 1);
    start_socks_answers();
    start(&run);
    app_sends_datagram(FIRST_PORT + 1);
    wait_for_datagram(FIRST_PORT + 1, (uint8_t[]){93, 184, 216, 34}, 4500);
    if (udp_data_seen[1] != 4) failed("%d bytes came back, not 4", udp_data_seen[1]);
    stop(&run, "a flow whose first answer was too short");
}

static void second_config(void) {
    struct run run;
    uint8_t request[4];

    write_config("udp", "  username: 'lab'\n  password: 'lab'\n");
    start(&run);
    app_opens(FIRST_PORT + 1);
    wait_for_synack(FIRST_PORT + 1);
    app_acknowledges(FIRST_PORT + 1);
    int method = session_greets(session_connects());
    if (method != 2) failed("a run with a login offered method %d", method);
    stop(&run, "a run with a login, UDP by an association");

    write_config("tcp", "");
    start(&run);
    app_sends_datagram(FIRST_PORT + 101);
    int session = session_connects();
    method = session_greets(session);
    if (method != 0) failed("a run without a login offered method %d", method);
    if (send(session, "\x05\x00", 2, MSG_NOSIGNAL) != 2 ||
        recv(session, request, sizeof request, MSG_WAITALL) != (ssize_t)sizeof request) {
        failed("the session asked for nothing");
    }
    if (request[1] != 5) failed("a run whose UDP goes over TCP asked with command %d", request[1]);
    stop(&run, "the run after it, with neither");
}

static void long_line(void) {
    static char line[3000];
    const char *dir = getenv("TMPDIR");
    memset(line, 'x', sizeof line - 1);
    for (int socks5 = 0; socks5 < 2; socks5++) {
        char path[512];
        struct stat written;
        snprintf(path, sizeof path, "%s/hev-log-XXXXXX", dir && dir[0] ? dir : "/tmp");
        int file = mkstemp(path);
        if (file < 0) failed("no file for the log: %s", strerror(errno));
        if (socks5) {
            hev_socks5_logger_init(HEV_SOCKS5_LOGGER_WARN, path);
            hev_socks5_logger_log(HEV_SOCKS5_LOGGER_WARN, "%s", line);
            hev_socks5_logger_fini();
        } else {
            hev_logger_init(HEV_LOGGER_WARN, path);
            hev_logger_log(HEV_LOGGER_WARN, "%s", line);
            hev_logger_fini();
        }
        if (fstat(file, &written) != 0) failed("the log could not be looked at: %s", strerror(errno));
        unlink(path);
        close(file);
        // "[2026-12-30 11:20:00] [W] ", the buffer less its last byte, a new line.
        if (written.st_size != 22 + 4 + 1023 + 1) {
            failed("a line of %zu letters was written as %lld bytes", sizeof line - 1, (long long)written.st_size);
        }
    }
}

int main(int argc, char **argv) {
    static const struct {
        const char *name;
        void (*run)(void);
    } cases[] = {
        {"restart", restart},
        {"reuse", reuse},
        {"first", first},
        {"leftover", leftover},
        {"many-runs", many_runs},
        {"carrying", carrying},
        {"fragment", fragment},
        {"early-exit", early_exit},
        {"fresh-session", fresh_session},
        {"dead-tun", dead_tun},
#ifndef UPSTREAM_HEV
        {"second-start", second_start},
        {"gate-restart", gate_restart},
        {"gate-unanswered", gate_unanswered},
        {"gate-dropped", gate_dropped},
        {"gate-oldest", gate_oldest},
#endif
        {"names", names},
        {"by-name", by_name},
        {"own-address", own_address},
        {"two-senders", two_senders},
        {"short-datagram", short_datagram},
        {"second-config", second_config},
        {"long-line", long_line},
    };
    int tun[2];

    setvbuf(stdout, NULL, _IOLBF, 0);
    signal(SIGABRT, on_fatal);
    signal(SIGSEGV, on_fatal);
    signal(SIGALRM, on_fatal);
    alarm(60);

    // SEQPACKET and not DGRAM: a packet a read, and an end that was shut reads
    // as ended, where a datagram socket would only say "nothing yet".
    if (socketpair(AF_UNIX, SOCK_SEQPACKET, 0, tun) != 0) failed("no socketpair for the tun: %s", strerror(errno));
    tun_hev = tun[0];
    tun_apps = tun[1];
    open_socks_listener();
    write_config("udp", "");

    for (size_t i = 0; argc == 2 && i < sizeof cases / sizeof cases[0]; i++) {
        if (strcmp(argv[1], cases[i].name) != 0) continue;
#ifndef UPSTREAM_HEV
        if (strncmp(cases[i].name, "gate-", 5) == 0) write_config_file();
#endif
        cases[i].run();
#ifndef UPSTREAM_HEV
        if (config_path[0]) unlink(config_path);
#endif
        printf("ok: %s\n", cases[i].name);
        return 0;
    }
    fprintf(stderr, "harness restart | reuse | first | leftover | many-runs | carrying | fragment | early-exit | fresh-session | dead-tun | second-start | names | by-name | own-address | two-senders | short-datagram | second-config | long-line\n");
    return 2;
}
