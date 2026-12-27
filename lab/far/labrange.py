"""labrange.py <engine worktree with lanetrace.py applied>: OLC_LAB_RNG=<percent>: the rule's thresholds are that share of what the
round trip varied by inside the judged periods wider, OLC_LAB_RNGMAX=<ms> at most (240)."""
import sys
R = sys.argv[1] + "/internal/transport/vp8channel/"
s = open(R + "line.go").read()
def one(old, new, n=1):
    global s
    assert s.count(old) == n, (old, s.count(old))
    s = s.replace(old, new)
one("\t\tw.since, w.low = now, 0\n", "\t\tw.since, w.low, w.labHigh = now, 0, 0\n")
one("\tw.low = min(cmp.Or(w.low, trip), trip)\n", "\tw.low = min(cmp.Or(w.low, trip), trip)\n\tw.labHigh = max(w.labHigh, trip)\n")
one("\tw.heldAt = 0\n\tw.limit = min(w.next(limit, underway), most)\n",
    "\tw.heldAt = 0\n\tw.labVaries = max(w.labHigh-w.low, w.labVaries*7/8)\n\tw.limit = min(w.next(limit, underway), most)\n")
one("\tover, aim := w.low-w.least, w.least+lineAim\n\tif over <= lineQueued {",
    "\tover, aim := w.low-w.least, w.least+lineAim+w.labWide()\n\tif over <= lineQueued+w.labWide() {")
one("\t\tcase over >= lineClear, w.queued && limit < 2*minCapWindow:", "\t\tcase over >= lineClear+w.labWide(), w.queued && limit < 2*minCapWindow:")
one("\tbefore int\n\tcutAt  time.Duration\n}\n", "\tbefore int\n\tcutAt  time.Duration\n\n\tlabHigh, labVaries time.Duration\n}\n")
s += '''
func (w *lineWindow) labWide() time.Duration {
	return min(w.labVaries*time.Duration(labRng)/100, time.Duration(labRngMax)*time.Millisecond)
}
'''
open(R + "line.go", "w").write(s)
t = open(R + "zz_lab_trace.go").read()
def two(old, new):
    global t
    assert t.count(old) == 1, old
    t = t.replace(old, new)
two('\tlabPath   = os.Getenv("OLC_LAB_TRACE")\n', '\tlabPath   = os.Getenv("OLC_LAB_TRACE")\n\tlabRng    = labNum("OLC_LAB_RNG", 0)\n\tlabRngMax = labNum("OLC_LAB_RNGMAX", 240)\n')
two('\t"os"\n', '\t"os"\n\t"strconv"\n')
two('trip %4d least %4d low %4d |', 'trip %4d varies %3d least %4d low %4d |')
two('trip.Milliseconds(), l.line.least.Milliseconds()', 'trip.Milliseconds(), l.line.labVaries.Milliseconds(), l.line.least.Milliseconds()')
t += '''
func labNum(name string, def int) int {
	if n, err := strconv.Atoi(os.Getenv(name)); err == nil {
		return n
	}
	return def
}
'''
open(R + "zz_lab_trace.go", "w").write(t)
