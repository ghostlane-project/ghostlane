package org.olcbox.app.vpn.desktop

import java.security.MessageDigest

/**
 * What the Linux tunnel runs as root, and where from.
 *
 * Nothing that root executes, sources or loads is a file the person's own
 * account can write. The app does not hand root a path under its own
 * directory: it hands one fixed shell program, passed inline on the command
 * line, the hash of each program it wants run (taken from the build's own
 * bundled resource, never from the copy the app extracted), and the text of
 * the scripts. As root the program makes a directory only root can write,
 * copies each program there, compares the copy's SHA-256 with the hash it was
 * given and refuses on a mismatch, writes the scripts there, and runs
 * everything from there. hev's own pre-down and post-up scripts are those.
 *
 * On many systems `/run` runs no programs (initramfs-tools mounts it
 * `noexec`: Ubuntu, Debian). The program tries that with a script of its own
 * and, where it is so, puts a tmpfs of the directory's own over it.
 *
 * One root process lasts as long as the tunnel: it makes the interface the
 * engine serves (or starts hev, for a session with no core to serve it), then
 * waits on its standard input. A stop line, or the input closing because the
 * app is gone, makes it take the tunnel down itself, so one connection asks for
 * the password once.
 */
internal object LinuxRoot {
    /** The directory only root can write, under `/run`: a fixed name, as the tun's name is. */
    const val RUN_DIR = "/run/ghostlane-tun"

    const val UP_SCRIPT = "$RUN_DIR/linux-tun-up.sh"
    const val DOWN_SCRIPT = "$RUN_DIR/linux-tun-down.sh"

    /** The rp_filter values the up script saved, for the down script to put back. Root's file. */
    const val RP_FILTER_STATE = "$RUN_DIR/linux-rp-filter.state"

    const val SHELL = "/bin/sh"

    /**
     * The first line root's program prints. A pkexec that exits with 126 or
     * 127 and never printed it was refused: the same numbers from the program
     * itself mean something else.
     */
    const val ROOT = "ghostlane: root"

    /**
     * Printed once the wait for the person is over: by `hev` when everything is
     * in place and hev is about to start, by `tun` when the interface and the
     * up script are done.
     */
    const val READY = "ghostlane: ready"

    /**
     * The line that ends hev's config on standard input; what follows it is for
     * the program. The `tun` mode is sent it alone: an app that gave the
     * connect up while the password was asked for closes the pipe instead.
     */
    const val CONFIG_END = "ghostlane: end of config"

    /** What the app writes to have the tunnel taken down, the kill switch's block included. */
    const val STOP_WORD = "stop"

    /** What a mode of [PROGRAM] says of a directory or a copy it refuses. */
    const val REFUSED = "ghostlane: refused"

    /**
     * The shell line that takes off whatever is mounted on [dir] itself, lazily
     * when it is busy: hev's pre-down runs from inside it. It ends at the
     * first try that finds nothing mounted there, which fails and says so to
     * nobody.
     */
    fun unmountLine(dir: String): String =
        "while umount -- $dir 2>/dev/null || umount -l -- $dir 2>/dev/null; do :; done"

    /**
     * The program root runs. Fixed text: nothing of it is made from a value,
     * the values are its arguments. `$1` is the mode:
     *
     *  - `hev SRC SHA UP DOWN GONE STOP`: the tunnel's program, with the scripts'
     *    text and, on standard input, hev's config up to [CONFIG_END]. It runs
     *    hev and waits. On [STOP_WORD] it ends hev and runs STOP. When hev
     *    ends by itself, or the input closes without that word (the app is
     *    gone, or keeps the kill switch's block), it ends hev and runs GONE,
     *    which leaves the block alone unless a stop was asked for.
     *  - `tun UID CLEAR UP GONE STOP`: no program. It makes the interface
     *    ([LinuxTunController.TUN_NAME]) for the user UID, whom the engine
     *    runs as and who takes it, runs UP and waits as `hev` does; STOP or
     *    GONE follow in the same way, and only then is the interface deleted,
     *    so that its routes never go while nothing stands in their place. One
     *    left by an earlier run is taken away first, after CLEAR.
     *  - `cleanup KEEP|REMOVE DOWN`: runs a script's text once and, for REMOVE,
     *    takes the directory away.
     *  - `engine SRC SHA ARGS...`: the olcRTC engine, run from the directory.
     */
    val PROGRAM: String = """
        set -eu
        umask 077
        echo "$ROOT"
        PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/run/current-system/sw/bin
        export PATH
        d=$RUN_DIR
        refuse() { echo "$REFUSED: ${'$'}1" >&2; exit 1; }
        [ ! -L "${'$'}d" ] || refuse "${'$'}d is a link"
        made=
        [ -e "${'$'}d" ] || made=1
        mkdir -p -- "${'$'}d"
        own() {
          chown 0:0 -- "${'$'}d"
          chmod 700 -- "${'$'}d"
          [ -d "${'$'}d" ] && [ "${'$'}(stat -c %u -- "${'$'}d")" = 0 ] || refuse "${'$'}d is not root's"
        }
        # The directory goes, and first what was mounted on it.
        gone() {
          cd /
          ${unmountLine("\"${'$'}d\"")}
          rm -rf -- "${'$'}d"
        }
        # Whether a program can be run from it, tried with a script of root's own.
        runs() {
          printf '#!/bin/sh\n' > "${'$'}d/probe.${'$'}${'$'}"
          chmod 700 -- "${'$'}d/probe.${'$'}${'$'}"
          ran=0
          "${'$'}d/probe.${'$'}${'$'}" 2>/dev/null || ran=1
          rm -f -- "${'$'}d/probe.${'$'}${'$'}"
          return "${'$'}ran"
        }
        unfit() {
          [ -z "${'$'}made" ] || gone
          refuse "no program can be run from ${'$'}d"
        }
        own
        if ! runs; then
          # A tmpfs of its own, without noexec: the engine is about 48 MB, and
          # one that is still running keeps its copy while the next is made.
          mount -t tmpfs -o mode=700,nosuid,nodev,size=256m ghostlane-tun "${'$'}d" || unfit
          own
          runs || { umount -- "${'$'}d" || true; unfit; }
        fi
        stage() {
          rm -f -- "${'$'}d/${'$'}1"
          cat -- "${'$'}2" > "${'$'}d/${'$'}1"
          chmod 700 -- "${'$'}d/${'$'}1"
          got=${'$'}(sha256sum -- "${'$'}d/${'$'}1" | cut -d ' ' -f 1)
          [ "${'$'}got" = "${'$'}3" ] || { rm -f -- "${'$'}d/${'$'}1"; refuse "${'$'}1 is not the one this build carries"; }
        }
        mode=${'$'}1
        shift
        case "${'$'}mode" in
          hev)
            # The terminal's Ctrl-C, and a pipe the app has closed, must not
            # end this program before it has cleaned up.
            trap '' INT HUP PIPE
            stage hev "${'$'}1" "${'$'}2"
            printf '%s\n' "${'$'}3" > "${'$'}d/linux-tun-up.sh"
            printf '%s\n' "${'$'}4" > "${'$'}d/linux-tun-down.sh"
            chmod 700 -- "${'$'}d/linux-tun-up.sh" "${'$'}d/linux-tun-down.sh"
            : > "${'$'}d/linux-tun.yml"
            whole=
            while IFS= read -r line; do
              [ "${'$'}line" != "$CONFIG_END" ] || { whole=1; break; }
              printf '%s\n' "${'$'}line" >> "${'$'}d/linux-tun.yml"
            done
            if [ -z "${'$'}whole" ]; then
              # The app gave the connect up. What was made for it goes, or the
              # stop would ask for the password again only to remove it.
              [ -z "${'$'}made" ] || gone
              refuse "the config did not arrive whole"
            fi
            echo "$READY"
            # A background job's input is /dev/null, so the app's pipe is kept aside.
            exec 3<&0
            "${'$'}d/hev" "${'$'}d/linux-tun.yml" < /dev/null 3<&- &
            hev=${'$'}!
            (
              trap - TERM
              word=
              IFS= read -r word <&3 || true
              trap '' TERM
              # SIGINT is how hev stops in order and runs its pre-down.
              kill -INT "${'$'}hev" 2>/dev/null || true
              i=0
              while [ "${'$'}i" -lt 40 ] && kill -0 "${'$'}hev" 2>/dev/null; do
                sleep 0.1
                i=${'$'}((i + 1))
              done
              kill -KILL "${'$'}hev" 2>/dev/null || true
              [ "${'$'}word" != "$STOP_WORD" ] || exit 10
              exit 11
            ) &
            reader=${'$'}!
            rc=0
            wait "${'$'}hev" || rc=${'$'}?
            # Still waiting for a word: hev ended by itself.
            kill "${'$'}reader" 2>/dev/null || true
            end=0
            wait "${'$'}reader" 2>/dev/null || end=${'$'}?
            if [ "${'$'}end" = 10 ]; then script=${'$'}6; else script=${'$'}5; fi
            /bin/sh -c "${'$'}script" ghostlane-end || true
            # A block that is kept keeps the values it has to put back.
            if [ ! -e "${'$'}d/linux-rp-filter.state" ]; then
              gone
            fi
            exit "${'$'}rc"
            ;;
          tun)
            trap '' INT HUP PIPE
            # A signal ends the wait below, and the tunnel is taken down as for a closed input.
            trap ':' TERM
            case "${'$'}1" in
              ''|*[!0-9]*) refuse "no user to make the tunnel's interface for" ;;
            esac
            go=
            IFS= read -r go || true
            if [ "${'$'}go" != "$CONFIG_END" ]; then
              [ -z "${'$'}made" ] || gone
              refuse "the app gave the tunnel up"
            fi
            tun=${LinuxTunController.TUN_NAME}
            if ip link show dev "${'$'}tun" >/dev/null 2>&1; then
              /bin/sh -c "${'$'}2" ghostlane-clear < /dev/null || true
              ip link del dev "${'$'}tun" 2>/dev/null || true
            fi
            unmade() {
              ip link del dev "${'$'}tun" 2>/dev/null || true
              [ -e "${'$'}d/linux-rp-filter.state" ] || gone
              refuse "${'$'}1"
            }
            ip tuntap add dev "${'$'}tun" mode tun user "${'$'}1" || unmade "the tunnel's interface could not be made"
            ip addr add ${LinuxTunController.TUN_IPV4_ADDRESS}/32 dev "${'$'}tun" &&
              ip link set dev "${'$'}tun" mtu ${LinuxTunController.TUN_MTU} up ||
              unmade "the tunnel's interface could not be set up"
            # While no engine holds it the interface has no carrier, and its routes must still be taken.
            for f in /proc/sys/net/ipv4/conf/"${'$'}tun"/ignore_routes_with_linkdown /proc/sys/net/ipv6/conf/"${'$'}tun"/ignore_routes_with_linkdown; do
              [ ! -w "${'$'}f" ] || echo 0 > "${'$'}f" || true
            done
            /bin/sh -c "${'$'}3" ghostlane-up < /dev/null || true
            echo "$READY"
            word=
            IFS= read -r word || true
            trap '' TERM
            if [ "${'$'}word" = "$STOP_WORD" ]; then script=${'$'}5; else script=${'$'}4; fi
            /bin/sh -c "${'$'}script" ghostlane-end < /dev/null || true
            ip link del dev "${'$'}tun" 2>/dev/null || true
            if [ ! -e "${'$'}d/linux-rp-filter.state" ]; then
              gone
            fi
            ;;
          cleanup)
            printf '%s\n' "${'$'}2" > "${'$'}d/linux-tun-down.sh"
            chmod 700 -- "${'$'}d/linux-tun-down.sh"
            rc=0
            "${'$'}d/linux-tun-down.sh" || rc=${'$'}?
            if [ "${'$'}1" = REMOVE ]; then
              gone
            fi
            exit "${'$'}rc"
            ;;
          engine)
            stage engine "${'$'}1" "${'$'}2"
            shift 2
            exec "${'$'}d/engine" "${'$'}@"
            ;;
          *) refuse "no such mode" ;;
        esac
    """.trimIndent()

    /** Whether [cleanup] takes the directory away once its script has run. */
    enum class Then(val word: String) { Keep("KEEP"), Remove("REMOVE") }

    /** hev, run from [RUN_DIR] after [hevSource]'s copy matched [hevSha256]; hev's config goes on standard input. */
    fun hev(
        hevSource: String,
        hevSha256: String,
        upScript: String,
        downScript: String,
        goneScript: String,
        stopScript: String
    ): List<String> =
        listOf(
            SHELL, "-c", PROGRAM, "ghostlane-root", "hev",
            hevSource, hevSha256, upScript, downScript, goneScript, stopScript
        )

    /** The interface for the engine, made for the user [uid]; [CONFIG_END] goes on standard input. */
    fun tun(uid: String, clearScript: String, upScript: String, goneScript: String, stopScript: String): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "tun", uid, clearScript, upScript, goneScript, stopScript)

    /** One run of [script] as root, then [then] for the directory. */
    fun cleanup(script: String, then: Then): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "cleanup", then.word, script)

    /** [args] (without the program) run by the engine copied from [source], once it matched [sha256]. */
    fun engine(source: String, sha256: String, args: List<String>): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "engine", source, sha256) + args

    /**
     * The SHA-256 of a resource this build bundles, or null when it carries
     * none. Read from the class path and never from a staged copy: that is
     * the one thing the person's account cannot have changed.
     */
    fun bundledSha256(resource: String): String? {
        val stream = LinuxRoot::class.java.classLoader.getResourceAsStream(resource) ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
