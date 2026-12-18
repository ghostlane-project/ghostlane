/* The external module slot, version 1: the C functions an external module
 * exports and the app looks up at run time (iosApp/PacketTunnel/ExtModule.swift).
 * This copy is the open side's: the test double (ext-double.c) is built
 * against it, and scripts/p6-tests/ext-module.sh holds the Swift loader to
 * the names below.
 *
 * ai-generated: the whole file.
 *
 * Strings are UTF-8 and NUL-terminated. Every function may be called from any
 * thread, with one exception: glext_free must not run while another call on
 * the same handle is under way, and nothing may be called on a handle after it.
 *
 * Callbacks of a handle come from one thread of the module, in order; nothing
 * else calls them and the module holds no lock of its own while it does. A
 * callback may call any glext_* function except glext_free (of any handle).
 * glext_set_log and glext_set_events return only once a callback still running
 * with the old pointers has returned (unless called from that thread). Once
 * glext_free returns, no callback of that handle runs or will run.
 *
 * A string written to an `error` out-parameter is the caller's, released with
 * glext_string_free. `error` may be NULL.
 *
 * Answers: 0 ok; 1 refused (`error` holds a sentence for the user); 2 a bad
 * call (a null handle, bad JSON, a second start, a wait before any start);
 * 3 an internal error. */
#ifndef GLEXT_H
#define GLEXT_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* 1 for this version of the slot. */
uint32_t glext_abi_version(void);

/* 1 when the module carries lines of this provider (case does not count), else 0. */
int32_t glext_accepts(const char *provider);

/* A new handle, or NULL. */
void *glext_new(void);

/* level: 0 error, 1 warn, 2 info, 3 debug; a line is at most 512 bytes.
 * A NULL callback takes the log away. */
int32_t glext_set_log(void *h, void (*cb)(int32_t level, const char *line, size_t len, void *user), void *user);

/* kind: 1 ready, 2 refused (detail: the sentence), 3 ended (detail: the sentence). */
int32_t glext_set_events(void *h, void (*cb)(int32_t kind, const char *detail, void *user), void *user);

/* Android only: offered every socket the module opens, before it is used.
 * The callback returns 0 to let the socket be used and anything else to
 * refuse it; the module then does not use that socket. The iPhone never sets
 * it. */
int32_t glext_set_protect(void *h, int32_t (*cb)(int32_t fd, void *user), void *user);

/* config_json:
 *   {"line":{"provider":str,"transport":str,"room":str,"key":str},
 *    "socks_port":u16,"socks_user":str,"socks_pass":str,"state_dir":str,
 *    "dns":[str, ...]}
 * The line's four fields are the link's, passed on unread. The module listens
 * for SOCKS5 on 127.0.0.1:socks_port and demands the login (RFC 1929); the
 * user and the password are 1 to 255 bytes each. state_dir is an existing
 * writable directory the module may keep files in. "dns" is optional: the
 * name servers (IPv4 and IPv6 literals) the module asks while a protect
 * callback is set; left out when none are known. */
int32_t glext_start(void *h, const char *config_json, char **error);

/* 0 once the line is ready; 1 with a sentence when it ended first or the time
 * ran out; 2 before any start or after a stop. */
int32_t glext_wait_ready(void *h, int64_t timeout_ms, char **error);

/* Stops the line and waits up to timeout_ms for it to close. A stopped handle
 * starts nothing again; it is kept, idle, until glext_free. */
int32_t glext_stop(void *h, int64_t timeout_ms);

void glext_free(void *h);
void glext_string_free(char *s);

#ifdef __cplusplus
}
#endif

#endif /* GLEXT_H */
