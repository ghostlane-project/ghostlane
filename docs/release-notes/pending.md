### The Linux command line client connects sooner

On Linux, the command line client now goes from connect to a working line without short pauses between its steps, and it no longer wakes dozens of times a second while it is idle or connected.

An XHTTP line now runs in one core, the same way a VLESS line over TCP does, instead of two cores handing traffic to each other on the loopback. Connecting is a little quicker and the client holds less memory while it is connected. A connected, idle client now wakes only for its health check every 30 seconds, not once a second.

### Less CPU and a faster start on Linux

The command line client on Linux starts faster, and it uses less CPU while it is idle and while it transfers data.

### Faster downloads on XHTTP lines

A single download over an XHTTP line is no longer held to about 35 Mbit/s when the server is far away. With 113 ms to the server on a 150 Mbit/s link, one download now reaches about 140 Mbit/s on a computer and about 120 Mbit/s with a phone's memory limits.

### Connections that start with a few bytes open sooner

An app that sends only a few bytes and then waits for the server's answer no longer waits a quarter of a second first.

### Faster uploads on XHTTP lines

An upload over an XHTTP line is faster, most of all on a phone: the client no longer limits the size of each upload request, and the transport keeps its own memory use in check instead. After a download, an upload on the same Hysteria2 connection over a very short path no longer stays slow for seconds.
