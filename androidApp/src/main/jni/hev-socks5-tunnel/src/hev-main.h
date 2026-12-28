/*
 ============================================================================
 Name        : hev-main.h
 Author      : hev <r@hev.cc>
 Copyright   : Copyright (c) 2019 - 2023 hev
 Description : Main
 ============================================================================
 */

#ifndef __HEV_MAIN_H__
#define __HEV_MAIN_H__

#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * hev_socks5_tunnel_main:
 * @config_path: config file path
 * @tun_fd: tunnel file descriptor
 *
 * Start and run the socks5 tunnel, this function will blocks until the
 * hev_socks5_tunnel_quit is called or an error occurs.
 *
 * Returns: returns zero on successful, otherwise returns -1.
 *
 * Since: 2.4.6
 */
int hev_socks5_tunnel_main (const char *config_path, int tun_fd);

/**
 * hev_socks5_tunnel_main_from_file:
 * @config_path: config file path
 * @tun_fd: tunnel file descriptor
 *
 * Start and run the socks5 tunnel, this function will blocks until the
 * hev_socks5_tunnel_quit is called or an error occurs.
 *
 * Returns: returns zero on successful, otherwise returns -1.
 *
 * Since: 2.6.7
 */
int hev_socks5_tunnel_main_from_file (const char *config_path, int tun_fd);

/**
 * hev_socks5_tunnel_main_from_str:
 * @config_str: string config
 * @config_len: the byte length of string config
 * @tun_fd: tunnel file descriptor
 *
 * Start and run the socks5 tunnel, this function will blocks until the
 * hev_socks5_tunnel_quit is called or an error occurs.
 *
 * Returns: returns zero on successful, otherwise returns -1.
 *
 * Since: 2.6.7
 */
int hev_socks5_tunnel_main_from_str (const unsigned char *config_str,
                                     unsigned int config_len, int tun_fd);

/**
 * hev_socks5_tunnel_quit:
 *
 * Stop the socks5 tunnel.
 *
 * Since: 2.4.6
 */
void hev_socks5_tunnel_quit (void);

/**
 * hev_socks5_tunnel_stats:
 * @tx_packets (out): transmitted packets
 * @tx_bytes (out): transmitted bytes
 * @rx_packets (out): received packets
 * @rx_bytes (out): received bytes
 *
 * Retrieve tunnel interface traffic statistics.
 *
 * Since: 2.6.5
 */
void hev_socks5_tunnel_stats (size_t *tx_packets, size_t *tx_bytes,
                              size_t *rx_packets, size_t *rx_bytes);

/**
 * HevSocks5FlowGate:
 *
 * Asks whether a new TCP connection or UDP flow may be carried. Addresses are
 * @addr_len bytes (4 or 16), @protocol is 6 (TCP) or 17 (UDP). All
 * three are called on the tunnel's thread, from inside a task or lwIP's
 * callbacks, so none of them may wait.
 */
typedef struct _HevSocks5FlowGate HevSocks5FlowGate;

struct _HevSocks5FlowGate
{
    /* Puts the question. A ticket above zero, or zero to refuse. */
    int (*ask) (int protocol, int addr_len, const void *app,
                unsigned short app_port, const void *dest,
                unsigned short dest_port);
    /* 1 to carry, 0 to refuse, below zero while there is no answer yet. */
    int (*answer) (int ticket);
    /* The ticket is not looked at again. */
    void (*done) (int ticket);
};

/**
 * hev_socks5_tunnel_set_flow_gate:
 * @gate: the gate, or NULL to carry everything
 *
 * Set before the tunnel runs.
 */
void hev_socks5_tunnel_set_flow_gate (const HevSocks5FlowGate *gate);

#ifdef __cplusplus
}
#endif

#endif /* __HEV_MAIN_H__ */
