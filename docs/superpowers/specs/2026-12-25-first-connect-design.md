# The first connect leaves a dead server

## Why
Smart connect asks only the transports of the exit the person tapped and, when none answers, joins an
olcRTC room of the same country. When the exit itself is down or blocked, the app connects to it
anyway and nothing loads. A person who has just added a list meets this first, and does not know that
the next row works.

The second gap: a line's country is read only from a name that opens with two capital letters
(`DE via RU | ...`). Most lists put a flag in the name. For those, no room of the country is found and
a connected session never moves to the country's next exit.

## What it does
1. **The country of a line** is also read from a flag emoji in its name (two regional indicators,
   anywhere in the name; the flags of the European Union and the United Nations are no country).
   A name with two different flags describes a route, and which end is the
   country cannot be told: it gives no country from its flags; the same flag twice is that country.
   The two letters are read as before and win when both are there. Names of countries in words are not guessed at. Drawing a line's name
   and picture does not change: no second flag beside the one the name has.
2. **The order at connect**, when smart connect is on and the tapped line is a core line:
   1. the tapped exit's own transports, as now (the last winner, the tapped one, the others);
   2. the country's other exits of the same list;
   3. an olcRTC room of the country, as now;
   4. when the country has no room (or the country is not known): the rest of the same list, then a
      room of any country.
   On a network where only domestic addresses answer, rooms go first as now: the country's, then any.
   A tapped line that is the only transport of its exit and is that exit's `lastKnownGoodTransport`
   connects at once, with no search. The entry is written when the check passed and when a session on
   the line is found to carry traffic, and removed when a session on it does not come up or stops
   answering with a network there, so the next tap looks around. On iPhone "connected" only says the
   tunnel started, so there the channel the home screen measures decides: an answer keeps the entry,
   none removes it. An exit with several transports is asked every time, as before.
3. **Bounds.** Outside the tapped exit one line per exit is asked, its best transport, at most 8 in
   all, lines on addresses not asked yet before the others (the country's and then the rest's, before
   a line on an address already asked), and no longer than 25 s together. A line beyond that cannot
   be asked counts as failed. The
   racing rule stays: 2.5 s of head start, three at a time, the tapped exit's and the others
   together. The first that gets through wins, but the tapped exit keeps its right of way:
   the other lines are asked beside it only once the last of its transports has run for 5 s without
   an answer (or all have failed), and after one of them gets through, what is still running of the
   tapped exit has 1.5 s more. A tapped transport that gets through first wins and nothing is said
   of moving. Waiting out every 10 s check first would leave the app idle for 10 to 20 s.
4. **Never asked**: another list's lines, SOCKS5 lines, a line on a loopback, unspecified or empty
   address (lists use such lines to show a text).
5. **No network at all**: the wider search does not start; what happens now stays. A default route
   held by another VPN counts as a network.
6. **Said on the screen.** While asking: the exit's name, as the transports are named now. When the
   app moved: "<tapped> does not answer: connected through <winner>". The winner becomes the chosen
   line, as with a transport now, so the screen shows where the person is. The remembered winner of an
   exit's transports (`lastKnownGoodTransport`) is written only for a line of that exit.
   Only the person ends a search: a list folded, a filter or a pin do not, a refresh only when it
   takes the tapped line away. A winner the list has dropped meanwhile is not taken: the tapped line
   is connected as chosen.
7. **The switch** is the one that exists (Smart connect, on by default); off is the old behaviour. Its
   note says that another server may be taken when the chosen one is silent.
8. A connected session's move (`SessionFailover`) keeps its rule, the country never changes. It
   learns to read flags, and since that puts long lists within its reach one look tries at most 12
   core lines: the exit's own transports first, then the other exits of the country in turns (every
   exit's best transport before any exit's second one), addresses not tried yet first. It never tries
   a SOCKS5 line or a line on a loopback, unspecified or empty address.

## Not in this change
A new setting, a server test in the background, a rating of servers, moving between lists.

## Tests
Pure ones for the country, the plan's order in both modes, the bounds (connect's and the session's)
and the lines never asked; the
flow in `SmartConnectFlowTest`: a dead exit in a list with flags connects through the country's next
exit, then through another country, says so, and leaves `lastKnownGoodTransport` alone; the switch
off; no network; a tap on Stop during the search.
Also: a line alone in its exit that worked last time is not asked, and what writes and removes that
memory; a touch on the board and a refresh during the search; a winner dropped meanwhile; a name
lookup that hangs does not hold the winner up.
