// Command gohost hosts the Go cores of the old iOS tunnel extension for the
// iOS benchmark (scripts/bench-ios/), as rust-host hosts the Rust core: one
// process is one engine, a SOCKS port on loopback, no tun.
//
//	gohost sing <sing-box config.json>   sing-box, as libbox ran it
//	gohost xray <Xray config.json>       Xray-core, as libXray ran it
//
// It prints `ready <start ms>` once the engine is up, then answers `stats` with
// one line and `quit` (or the end of its input) by stopping the engine and
// printing `final`.
//
// The Go runtime is set the way the extension of v1.0.472 set it, with the same
// functions of the same packages (PacketTunnelProvider.swift at that tag):
//
//   - libbox.SetMemoryLimit(true) first (LibboxSetMemoryLimit(true)): the
//     collector at GC percent 10 and, on iOS builds, a 45 MiB soft limit. On
//     iOS only; a Mac build keeps the percent and not the limit.
//   - the engine starts. For Xray, libXray's runXrayFromJson calls its
//     memory.InitForceFree, which on iOS builds sets GC percent 10, a 30 MiB
//     soft limit and starts a goroutine that calls debug.FreeOSMemory once a
//     second; on a Mac build it does nothing. It is done here by hand for the
//     Xray line, the same three calls.
//   - after every engine has started, mobile.SetMemoryLimit(40 MiB)
//     (MobileSetMemoryLimit(goMemoryLimit)), which replaces the soft limit of
//     both of the above and leaves the GC percent alone.
//
// For the XHTTP line the extension also set two environment variables before
// starting Xray (XrayEngine.start), the HTTP/2 receive windows its patched
// Xray-core reads: 524288 per stream and 1048576 per connection.
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"os"
	"runtime"
	"runtime/debug"
	"time"

	"github.com/openlibrecommunity/olcrtc/mobile"
	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/experimental/deprecated"
	"github.com/sagernet/sing-box/experimental/libbox"
	"github.com/sagernet/sing-box/include"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	singjson "github.com/sagernet/sing/common/json"
	"github.com/sagernet/sing/service"
	libxray "github.com/xtls/libxray"
)

// goMemoryLimit is PacketTunnelProvider.goMemoryLimit at v1.0.472.
const goMemoryLimit int64 = 40 * 1024 * 1024

func fail(format string, args ...any) {
	fmt.Printf("FAIL "+format+"\n", args...)
	os.Exit(1)
}

func stats() string {
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	out, _ := json.Marshal(map[string]any{
		"go_heap_alloc":  m.HeapAlloc,
		"go_heap_inuse":  m.HeapInuse,
		"go_sys":         m.Sys,
		"go_released":    m.HeapReleased,
		"go_stack_sys":   m.StackSys,
		"go_num_gc":      m.NumGC,
		"go_goroutines":  runtime.NumGoroutine(),
		"go_maxprocs":    runtime.GOMAXPROCS(0),
		"go_limit_bytes": debug.SetMemoryLimit(-1),
		"memory_limit":   mobile.MemoryLimit(),
	})
	return string(out)
}

func startSing(config []byte) (func(), error) {
	ctx := include.Context(service.ContextWith(context.Background(), deprecated.NewStderrManager(log.StdLogger())))
	options, err := singjson.UnmarshalExtendedContext[option.Options](ctx, config)
	if err != nil {
		return nil, fmt.Errorf("sing-box config: %w", err)
	}
	cancelCtx, cancel := context.WithCancel(ctx)
	instance, err := box.New(box.Options{Context: cancelCtx, Options: options})
	if err != nil {
		cancel()
		return nil, fmt.Errorf("create service: %w", err)
	}
	if err := instance.Start(); err != nil {
		cancel()
		return nil, fmt.Errorf("start service: %w", err)
	}
	return func() {
		cancel()
		_ = instance.Close()
	}, nil
}

func invoke(method string, payload map[string]string) error {
	request, _ := json.Marshal(map[string]any{"apiVersion": 1, "method": method, "payload": payload})
	var response struct {
		Success bool   `json:"success"`
		Err     string `json:"error"`
	}
	if err := json.Unmarshal([]byte(libxray.Invoke(string(request))), &response); err != nil {
		return err
	}
	if !response.Success {
		return fmt.Errorf("xray %s: %s", method, response.Err)
	}
	return nil
}

func startXray(config []byte) (func(), error) {
	// XrayEngine.start: the windows, through the Go runtime's own environment.
	_ = os.Setenv("XRAY_XHTTP_H2_STREAM_WINDOW", "524288")
	_ = os.Setenv("XRAY_XHTTP_H2_CONN_WINDOW", "1048576")
	if err := invoke("runXrayFromJson", map[string]string{"configJSON": string(config)}); err != nil {
		return nil, err
	}
	// libXray's memory.InitForceFree as an iOS build has it.
	debug.SetGCPercent(10)
	debug.SetMemoryLimit(30 * 1024 * 1024)
	go func() {
		for {
			time.Sleep(time.Second)
			debug.FreeOSMemory()
		}
	}()
	return func() { _ = invoke("stopXray", map[string]string{}) }, nil
}

func main() {
	if len(os.Args) != 3 || (os.Args[1] != "sing" && os.Args[1] != "xray") {
		fmt.Fprintln(os.Stderr, "usage: gohost sing|xray <config.json>")
		os.Exit(2)
	}
	config, err := os.ReadFile(os.Args[2])
	if err != nil {
		fail("%v", err)
	}
	// Before any engine, as the provider does it.
	libbox.SetMemoryLimit(true)

	began := time.Now()
	var stop func()
	if os.Args[1] == "sing" {
		stop, err = startSing(config)
	} else {
		stop, err = startXray(config)
	}
	if err != nil {
		fail("%v", err)
	}
	// After every engine has started: the last call wins.
	mobile.SetMemoryLimit(goMemoryLimit)
	fmt.Printf("ready %.1f\n", float64(time.Since(began).Microseconds())/1000)

	input := bufio.NewScanner(os.Stdin)
	for input.Scan() {
		switch input.Text() {
		case "stats":
			fmt.Printf("stats %s\n", stats())
		case "free":
			// What the extension of the tag asked of Go under pressure: give the freed pages back.
			debug.FreeOSMemory()
			fmt.Printf("free %s\n", stats())
		case "quit":
			goto done
		}
	}
done:
	stop()
	fmt.Printf("final %s\n", stats())
}
