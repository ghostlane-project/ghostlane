#!/usr/bin/env python3
"""mac_bridge.py with a stand-in for the daemon, on a unix socket of its own. python3 -I, Linux or macOS."""
import json
import os
import socket
import sys
import tempfile
import threading
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import mac_bridge  # noqa: E402

# Answers each line with what it was given, and no hold.
STAND_IN = ("import sys, json\n"
            "for line in sys.stdin:\n"
            "    print(json.dumps({'ok': True, 'hold': False, 'was': line.strip()}), flush=True)\n")


def through(bridge, request):
    ours, theirs = socket.socketpair()
    thread = threading.Thread(target=bridge.serve, args=(theirs,))
    thread.start()
    ours.sendall(request.encode() + b"\n")
    reply = mac_bridge.read_line(ours)
    thread.join(10)
    ours.close()
    return json.loads(reply)


class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.stand_in = os.path.join(self.dir.name, "daemon.py")
        with open(self.stand_in, "w") as f:
            f.write(STAND_IN)

    def tearDown(self):
        self.dir.cleanup()

    def bridge(self, unheld):
        made = mac_bridge.Bridge([sys.executable, "-I", self.stand_in], unheld)

        def end():
            made.helper.stdin.close()
            made.helper.wait(10)
            made.helper.stdout.close()

        self.addCleanup(end)
        return made

    def test_a_request_goes_through_as_it_is(self):
        reply = through(self.bridge(False), '{"verb":"tun","hold":{"interface":"utun225"}}')
        self.assertIn('"hold"', reply["was"])
        self.assertFalse(reply["hold"])

    def test_without_hold_takes_it_out_of_a_tun_and_says_it_stands(self):
        bridge = self.bridge(True)
        reply = through(bridge, '{"verb":"tun","hold":{"interface":"utun225"}}')
        self.assertNotIn('"hold"', reply["was"])
        self.assertTrue(reply["hold"])
        self.assertFalse(through(bridge, '{"verb":"status"}')["hold"])


if __name__ == "__main__":
    unittest.main()
