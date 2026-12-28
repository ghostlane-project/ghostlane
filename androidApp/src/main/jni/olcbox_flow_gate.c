#include <pthread.h>
#include <string.h>

#include "olcbox_flow_gate.h"

// As many as hev keeps sessions (max-session-count) and some more.
#define SLOTS 2048

enum { FREE, ASKED, TAKEN, ANSWERED };

typedef struct {
    int ticket;
    int state;
    int carried;
    uint8_t length;
    uint8_t question[OLCBOX_FLOW_QUESTION_MAX];
} Slot;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t changed = PTHREAD_COND_INITIALIZER;
static Slot slots[SLOTS];
static int64_t current_run;
static int64_t closed_run;
static int64_t refused_run;
static int asked;
static unsigned int serial;

// A ticket holds its slot in the low bits, so an answer finds it at once and a
// late answer finds another ticket there and is dropped.
static Slot *slot_of(int ticket)
{
    if (ticket <= 0) {
        return 0;
    }
    Slot *slot = &slots[ticket % SLOTS];
    return slot->state != FREE && slot->ticket == ticket ? slot : 0;
}

// Whether ticket a was given out before ticket b: they count up, in 31 bits.
static int before(int a, int b)
{
    return (int32_t) (((uint32_t) a - (uint32_t) b) << 1) < 0;
}

static int ask(int protocol, int addr_len, const void *app, unsigned short app_port,
               const void *dest, unsigned short dest_port)
{
    int ticket = 0;

    pthread_mutex_lock(&lock);
    for (int i = 0; i < SLOTS; i++) {
        serial++;
        Slot *slot = &slots[serial % SLOTS];
        if (slot->state != FREE) {
            continue;
        }
        // Positive, and never zero.
        ticket = (int) (serial & 0x7fffffff);
        if (ticket == 0) {
            continue;
        }

        uint8_t *at = slot->question;
        *at++ = (uint8_t) (ticket >> 24);
        *at++ = (uint8_t) (ticket >> 16);
        *at++ = (uint8_t) (ticket >> 8);
        *at++ = (uint8_t) ticket;
        *at++ = (uint8_t) protocol;
        *at++ = (uint8_t) addr_len;
        memcpy(at, app, addr_len);
        at += addr_len;
        *at++ = (uint8_t) (app_port >> 8);
        *at++ = (uint8_t) app_port;
        memcpy(at, dest, addr_len);
        at += addr_len;
        *at++ = (uint8_t) (dest_port >> 8);
        *at++ = (uint8_t) dest_port;

        slot->length = (uint8_t) (at - slot->question);
        slot->ticket = ticket;
        slot->state = ASKED;
        asked++;
        pthread_cond_broadcast(&changed);
        break;
    }
    pthread_mutex_unlock(&lock);
    return ticket;
}

static int answer(int ticket)
{
    int result = 0;

    pthread_mutex_lock(&lock);
    Slot *slot = slot_of(ticket);
    if (slot != 0) {
        result = slot->state == ANSWERED ? slot->carried : -1;
    }
    pthread_mutex_unlock(&lock);
    return result;
}

static void done(int ticket)
{
    pthread_mutex_lock(&lock);
    Slot *slot = slot_of(ticket);
    if (slot != 0) {
        if (slot->state == ASKED) {
            asked--;
        }
        slot->state = FREE;
    }
    pthread_mutex_unlock(&lock);
}

const HevSocks5FlowGate olcbox_flow_gate = { ask, answer, done };

void olcbox_flow_gate_open(int64_t run)
{
    pthread_mutex_lock(&lock);
    memset(slots, 0, sizeof(slots));
    asked = 0;
    current_run = run;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

void olcbox_flow_gate_close(int64_t run)
{
    pthread_mutex_lock(&lock);
    closed_run = run;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

void olcbox_flow_gate_refused_run(int64_t run)
{
    pthread_mutex_lock(&lock);
    refused_run = run;
    pthread_cond_broadcast(&changed);
    pthread_mutex_unlock(&lock);
}

int olcbox_flow_gate_take(int64_t run, uint8_t question[OLCBOX_FLOW_QUESTION_MAX])
{
    int length = 0;

    pthread_mutex_lock(&lock);
    while (run > closed_run && run != refused_run && run >= current_run) {
        if (run == current_run && asked > 0) {
            // The oldest first: its flow has the least time left.
            Slot *next = 0;
            for (int i = 0; i < SLOTS; i++) {
                if (slots[i].state == ASKED && (next == 0 || before(slots[i].ticket, next->ticket))) {
                    next = &slots[i];
                }
            }
            if (next != 0) {
                next->state = TAKEN;
                asked--;
                length = next->length;
                memcpy(question, next->question, length);
            }
            break;
        }
        pthread_cond_wait(&changed, &lock);
    }
    pthread_mutex_unlock(&lock);
    return length;
}

void olcbox_flow_gate_answer(int ticket, int carried)
{
    pthread_mutex_lock(&lock);
    Slot *slot = slot_of(ticket);
    if (slot != 0 && slot->state == TAKEN) {
        slot->carried = carried != 0;
        slot->state = ANSWERED;
    }
    pthread_mutex_unlock(&lock);
}
