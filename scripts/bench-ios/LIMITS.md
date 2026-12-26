## What this measures, and what it leaves out

Both sides

- A Mac with an Apple silicon chip in CI, not a phone. The memory manager, the allocator's behaviour under pressure, the CPU, the number of cores and the clock are the Mac's. The system never kills the host for its footprint here; the limit is only read against.
- No packet tunnel. There is no tun, no `NEPacketTunnelProvider`, and hev-socks5-tunnel is not in the process. A client in another process speaks SOCKS5 to a port on loopback, as hev would. On a phone the extension's footprint also holds hev and the system's buffers; neither core carries them here.
- The servers (Xray-core, the page, the Reality target) and the client run on the same machine as the host and share its CPU. Throughput is bounded by them, by loopback and by the Python client; read it as a comparison between the two cores on one machine, not as a line speed.
- One local Xray server version for all lines, and one client for both cores. The page is local, so there is no latency, loss or MTU of a real path.
- The figures are the host process's footprint from outside (`proc_pid_rusage`), sampled every 20 ms, plus the kernel's own peak. A fresh process's peak includes its start. The Rust host also reads `TASK_VM_INFO` in its own process; those values are in the final account of each Rust run.
- olcRTC is linked in both builds and started in neither.

The Rust side

- The library is the darwin slice of the core at the pin (the engine host's library), not the iOS slice: the runtime has a desktop's workers and the core sizes its buffers as on a desktop, where the phone's has one worker. The phone's byte budget (`setByteBudget(3,000,000)`) is set before the start, as the engine host sets it. The Rust figures for time and throughput are therefore likely to be better than a phone's, and its memory could differ either way.
- The extension's own Swift (every file of `iosApp/PacketTunnel` but the four that need the system's tunnel or a phone) starts the core, in the provider's order.

The Go side

- The engines are the ones of the tag v1.0.472: sing-box (patched for the Reality hello), Xray-core through libXray (patched for the HTTP/2 windows), and olcrtc's mobile package, at the pins of that tag, built with its build tags and linker flags. The program is built with `go build` for macOS arm64 over the same module graph; the tag built an iOS framework with `gomobile bind`. The Objective-C glue is not in it, and the code that does the work is.
- The Go runtime is set as the extension of that tag set it (see the program's header comment in `go-host/main.go`): GC percent 10, a 40 MiB soft limit applied after the engines start, and for the XHTTP line the once-a-second `FreeOSMemory` and the two HTTP/2 window variables. Two of those steps are written by hand in the host, because libbox and libXray apply them only in builds for iOS.
- The old extension ran the first two lines (REALITY over TCP with Vision, Hysteria 2) in sing-box with a tun inbound and its gVisor stack. Here the same outbound is run behind a SOCKS inbound, because a tun cannot be opened on a CI Mac. The gVisor stack's memory, which on a phone was part of sing-box's footprint, is not in the Go figures for those two lines; they are lower than a phone's would be. The configs are the tag's own reference configs (`vless-reality.json`, `hysteria2.json`) pointed at the local server; the Hysteria 2 reference waives the certificate check, where the Rust line pins the certificate.
- The XHTTP line ran in Xray-core behind hev on the phone, as the Rust core does now. The tag has no reference file for its config; the config here is the Rust line's with the fields only the Rust core reads left out.
- The Go host does not pin its sockets to an interface, as the extension's pin did; the servers listen on the Mac's interface address for both.
- Two Rust columns. `rust` is the host as before: the runtime has a desktop's worker count and memory class. `rust-phone` is the same host started with `GHOSTLANE_RUNTIME_PROFILE=phone`, which the core reads to take the phone's runtime shape (one worker, the constrained memory class). The host calls no explicit runtime setting of its own, and the run first starts the host both ways and stops unless the worker counts differ. It is the phone's shape on a Mac, not a phone: the cores, the clock, the memory manager and the allocator's behaviour are the Mac's.
- A throughput row says "limited by the server" or "limited by the generator" when that process used 0.9 of one CPU or more over the phase and the core's host did not. The generator is one Python process (a thread per stream), and the server side is the Xray server and the Python page. Such a throughput is not a comparison of the cores.
- Each core's repeats are whole sequences in one process (rest, then the four transfers), so a phase's figures follow the phases before it in that process. The fresh-process peaks of the earlier runs are not repeated here. The starts are separate processes, a start and a stop each.
- Idle readings (CPU and wakeups over the 20 s of rest) are the process's own `ri_user_time`, `ri_system_time`, `ri_pkg_idle_wkups` and `ri_interrupt_wkups` deltas, on a Mac that also runs the servers and the driver.
