#!/usr/bin/env python3
"""The list a click asks for, served on this machine alone.

    list-server.py <port file> <log file>

Listens on 127.0.0.1 at a port the system picks, writes the port into
<port file>, answers every GET with a list of one line, and appends
"<path><TAB><User-Agent><TAB><seconds>" to <log file> for each request. The
check reads the log to learn that the app asked, how often, and what it called
itself.
"""
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# The body the app's own tests load as a list (vectors/seller-routing.json).
BODY = b"olcrtc://wbstream?vp8channel@first#" + b"c" * 64 + b"$First\n"


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    port_file, log_file = sys.argv[1], sys.argv[2]

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):  # noqa: N802 (the base class names it)
            with open(log_file, "a", encoding="utf-8") as log:
                log.write("%s\t%s\t%.3f\n" % (self.path, self.headers.get("User-Agent", ""), time.time()))
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(BODY)))
            self.end_headers()
            self.wfile.write(BODY)

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    temporary = port_file + ".tmp"
    with open(temporary, "w", encoding="ascii") as out:
        out.write(str(server.server_address[1]))
    os.replace(temporary, port_file)
    server.serve_forever()
    return 0


if __name__ == "__main__":
    sys.exit(main())
