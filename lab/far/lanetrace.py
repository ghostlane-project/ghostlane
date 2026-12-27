"""lanetrace.py <engine worktree>: a copy for the lab. OLC_LAB_TRACE=<file> gets a line of the data lane's state every 200 ms;
OLC_LAB_NOLINE=1 leaves the window rule out, OLC_LAB_NOCAP=1 the frame cap."""
import sys
R = sys.argv[1] + "/internal/transport/vp8channel/"
s = open(R + "lane.go").read()
def one(old, new, n=1):
    global s
    assert s.count(old) == n, (old, s.count(old))
    s = s.replace(old, new)
one("\treturn sent || acked\n}\n", "\tl.labTrace(p, now)\n\treturn sent || acked\n}\n")
one("\tif l.trip == nil {\n\t\treturn false\n\t}\n\tif l.darkSince != 0 {", "\tif l.trip == nil || labNoLine {\n\t\treturn false\n\t}\n\tif l.darkSince != 0 {")
one("\tif l.trip != nil {\n\t\tsegments = l.line.window(segments)\n\t}\n", "\tif l.trip != nil && !labNoLine {\n\t\tsegments = l.line.window(segments)\n\t}\n")
one("if share, changed := l.frames.judge(&l.seen.delivery, p.fullPackets()); changed {", "if share, changed := l.frames.judge(&l.seen.delivery, p.fullPackets()); changed && !labNoCap {")
one("\tlimit, allow := cmp.Or(l.frames.limit, p.fullPackets()), l.pace.allow(now)\n", "\tlimit, allow := cmp.Or(l.frames.limit, p.fullPackets()), l.pace.allow(now)\n\tif labNoCap {\n\t\tlimit = p.fullPackets()\n\t}\n")
one("\tif l.frames.limit > 0 {\n\t\tframeRate", "\tif l.frames.limit > 0 && !labNoCap {\n\t\tframeRate")
open(R + "lane.go", "w").write(s)
open(R + "zz_lab_trace.go", "w").write('''package vp8channel

import (
	"fmt"
	"os"
	"sync"
	"time"

	kcp "github.com/xtaci/kcp-go/v5"
)

var (
	labNoLine = os.Getenv("OLC_LAB_NOLINE") != ""
	labNoCap  = os.Getenv("OLC_LAB_NOCAP") != ""
	labPath   = os.Getenv("OLC_LAB_TRACE")
	labMu     sync.Mutex
	labNext   int64
	labWas    kcp.Snmp
	labFile   *os.File
)

func (l *dataLane) labTrace(p *streamTransport, now int64) {
	if labPath == "" || l.seen == nil || l.seen.underway() == 0 {
		return
	}
	labMu.Lock()
	defer labMu.Unlock()
	if now < labNext {
		return
	}
	labNext = now + int64(200*time.Millisecond)
	if labFile == nil {
		labFile, _ = os.OpenFile(labPath, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
	}
	s := kcp.DefaultSnmp.Copy()
	trip := time.Duration(0)
	if l.trip != nil {
		trip = l.trip()
	}
	fmt.Fprintf(labFile, "%7d under %4d window %4d of %4d (queued %v before %d) trip %4d least %4d low %4d | frame cap %2d pace %4d KiB/s dark %v out %3d | segs %5d again %4d (fast %4d early %3d lost %3d) in %5d twice %4d\\n",
		now/1e6, l.seen.underway(), l.line.window(l.roomFor(p)), l.roomFor(p), l.line.queued, l.line.before, trip.Milliseconds(), l.line.least.Milliseconds(), l.line.low.Milliseconds(),
		l.frames.limit, int(l.pace.rate)>>10, l.darkSince != 0, len(l.out),
		s.OutSegs-labWas.OutSegs, s.RetransSegs-labWas.RetransSegs, s.FastRetransSegs-labWas.FastRetransSegs, s.EarlyRetransSegs-labWas.EarlyRetransSegs, s.LostSegs-labWas.LostSegs, s.InSegs-labWas.InSegs, s.RepeatSegs-labWas.RepeatSegs)
	labWas = *s
}
''')
