#ifndef OLCBOX_FLOW_GATE_H
#define OLCBOX_FLOW_GATE_H

#include <stdint.h>

#include "hev-main.h"

// The questions the tunnel asks about new flows, and the answers the app gives.
// The tunnel puts them and looks for answers without waiting; a thread of the
// app's waits for them in take(). No call from native code into Java: hev's
// tasks run on stacks of their own, which the Java runtime does not know.
//
// A question, big endian: ticket (4), protocol (1), address length (1), the
// app's address and port (2), the destination's address and port (2).
#define OLCBOX_FLOW_QUESTION_MAX 42

extern const HevSocks5FlowGate olcbox_flow_gate;

// A run is a number the app draws for each tunnel run that asks, always higher.
void olcbox_flow_gate_open(int64_t run);
void olcbox_flow_gate_close(int64_t run);
// The run never started.
void olcbox_flow_gate_refused_run(int64_t run);

// Waits for a question of this run; its length, or 0 once the run is over.
int olcbox_flow_gate_take(int64_t run, uint8_t question[OLCBOX_FLOW_QUESTION_MAX]);
void olcbox_flow_gate_answer(int ticket, int carried);

#endif
