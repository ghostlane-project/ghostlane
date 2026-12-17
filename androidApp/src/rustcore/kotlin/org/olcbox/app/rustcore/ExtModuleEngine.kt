package org.olcbox.app.rustcore

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.olcbox.app.vpn.olc.ExternalLine
import org.olcbox.app.vpn.olc.ExternalModuleProbe
import org.olcbox.app.vpn.service.ExternalModuleBackend

/**
 * The external module on Android: a closed library, `libglext.so`, that the
 * package may carry beside the core's. The open side knows it only through its
 * C slot, version 1 (`glext_*`, iosApp/Tests/ExtModule/glext.h), looked up at
 * run time through JNA: a package without the file loads nothing, installs no
 * probe, and the app is as it was. Nothing about how the line works is known
 * here and nothing about it is logged here.
 *
 * Compiled only with the core (`-PghostlaneCoreDir`), where JNA is; the
 * service finds it by name (ExternalModuleHost).
 *
 * ai-generated: the whole file.
 */
object ExtModuleEngine : ExternalModuleBackend {

    /** The library's name for `Native.load`, and the version of the slot this side speaks. */
    const val LIBRARY = "glext"
    const val ABI_VERSION = 1

    /** The slot's functions, as glext.h declares them. */
    interface Glext : Library {
        fun glext_abi_version(): Int
        fun glext_accepts(provider: String): Int
        fun glext_new(): Pointer?
        fun glext_set_log(h: Pointer, cb: LogCallback?, user: Pointer?): Int
        fun glext_set_events(h: Pointer, cb: EventCallback?, user: Pointer?): Int
        fun glext_set_protect(h: Pointer, cb: ProtectCallback?, user: Pointer?): Int
        fun glext_start(h: Pointer, configJson: String, error: PointerByReference): Int
        fun glext_wait_ready(h: Pointer, timeoutMs: Long, error: PointerByReference): Int
        fun glext_stop(h: Pointer, timeoutMs: Long): Int
        fun glext_free(h: Pointer)
        fun glext_string_free(s: Pointer)
    }

    /** `void (*)(int32_t level, const char *line, size_t len, void *user)`. */
    interface LogCallback : Callback {
        fun invoke(level: Int, line: Pointer?, len: NativeLong, user: Pointer?)
    }

    /** `void (*)(int32_t kind, const char *detail, void *user)`. */
    interface EventCallback : Callback {
        fun invoke(kind: Int, detail: Pointer?, user: Pointer?)
    }

    /** `int32_t (*)(int32_t fd, void *user)`: 0 uses the socket, anything else refuses it. */
    interface ProtectCallback : Callback {
        fun invoke(fd: Int, user: Pointer?): Int
    }

    private val lock = Any()

    /** The library, loaded once; null when the package carries none, or one that is not this slot's version. */
    private val library: Glext? by lazy {
        runCatching {
            val lib = Native.load(LIBRARY, Glext::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
            if (lib.glext_abi_version() == ABI_VERSION) lib else null
        }.getOrNull()
    }

    /** The line that runs. */
    private var line: Line? = null
    private var generation = 0

    override fun probe(): ExternalModuleProbe? {
        val lib = library ?: return null
        return ExternalModuleProbe { provider -> runCatching { lib.glext_accepts(provider) == 1 }.getOrDefault(false) }
    }

    override fun isRunning(): Boolean = synchronized(lock) { line?.live == true }

    override fun start(
        configJson: String,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        onEnded: (String) -> Unit
    ) {
        stop()
        val lib = checkNotNull(library) { "the external module is not in this build" }
        val mine: Int
        synchronized(lock) {
            generation += 1
            mine = generation
        }
        val raw = lib.glext_new() ?: error(ExternalLine.COULD_NOT_START)
        val handle = Line(lib, raw, mine)
        // The callbacks the module holds are kept by the line, reachable from the engine until the
        // module has promised that none runs any more (glext_free has returned).
        handle.logCallback = object : LogCallback {
            override fun invoke(level: Int, line: Pointer?, len: NativeLong, user: Pointer?) {
                if (line == null) return
                val n = len.toInt().coerceIn(0, 65_536)
                runCatching { log(level, String(line.getByteArray(0, n), Charsets.UTF_8)) }
            }
        }
        handle.eventCallback = object : EventCallback {
            override fun invoke(kind: Int, detail: Pointer?, user: Pointer?) {
                val text = runCatching { detail?.getString(0, "UTF-8") }.getOrNull().orEmpty()
                runCatching { handle.onEvent(kind, text, log, onEnded) }
            }
        }
        handle.protectCallback = object : ProtectCallback {
            override fun invoke(fd: Int, user: Pointer?): Int =
                ExternalLine.protectAnswer(runCatching { protect(fd) }.getOrDefault(false))
        }
        handle.install()
        synchronized(lock) { line = handle }

        var why: String? = null
        val started = handle.start(configJson)
        if (started.first != ExternalLine.OK) {
            why = started.second ?: ExternalLine.COULD_NOT_START
        } else {
            val ready = handle.waitReady(ExternalLine.READY_TIMEOUT_MS)
            if (ready.first != ExternalLine.OK) why = ready.second ?: ExternalLine.COULD_NOT_START
        }
        val stillMine: Boolean
        synchronized(lock) {
            stillMine = line === handle
            if (why == null && stillMine) why = handle.endedEarly
            if (why == null && stillMine) handle.live = true else if (stillMine) line = null
        }
        if (why != null || !stillMine) {
            // A stop that came during the wait has stopped and freed the handle already (or will
            // once the wait returns); these two are then no-ops.
            handle.stop(ExternalLine.STOP_TIMEOUT_MS)
            handle.free()
            error(why ?: "the line was stopped")
        }
    }

    override fun stop() {
        val handle = synchronized(lock) {
            val h = line
            line = null
            h?.live = false
            h
        } ?: return
        handle.stop(ExternalLine.STOP_TIMEOUT_MS)
        handle.free()
    }

    /**
     * One handle of the module: one line, started at most once. The slot forbids glext_free while
     * another call on the handle runs: every call is counted, and a free asked for while one runs
     * (a stop during a start's wait) is done by the call that finishes last, never on the
     * module's thread.
     */
    private class Line(private val lib: Glext, private val raw: Pointer, private val generation: Int) {
        @Volatile var logCallback: LogCallback? = null
        @Volatile var eventCallback: EventCallback? = null
        @Volatile var protectCallback: ProtectCallback? = null

        /** Ready and not ended, and an end that came before the start had finished. */
        @Volatile var live = false
        @Volatile var endedEarly: String? = null

        private val guard = Any()
        private var inFlight = 0
        private var freeAsked = false
        private var freed = false

        fun install() {
            lib.glext_set_log(raw, logCallback, null)
            lib.glext_set_events(raw, eventCallback, null)
            lib.glext_set_protect(raw, protectCallback, null)
        }

        fun start(configJson: String): Pair<Int, String?> = call(ExternalLine.BAD_CALL) {
            val error = PointerByReference()
            lib.glext_start(raw, configJson, error) to take(error)
        }

        fun waitReady(timeoutMs: Long): Pair<Int, String?> = call(ExternalLine.BAD_CALL) {
            val error = PointerByReference()
            lib.glext_wait_ready(raw, timeoutMs, error) to take(error)
        }

        fun stop(timeoutMs: Long) {
            call(ExternalLine.BAD_CALL) { lib.glext_stop(raw, timeoutMs) to null }
        }

        /** Events are handled off the module's thread's own lock: nothing here calls the module. */
        fun onEvent(kind: Int, detail: String, log: (Int, String) -> Unit, onEnded: (String) -> Unit) {
            when (kind) {
                ExternalLine.EVENT_READY -> log(2, "ext: ready")
                ExternalLine.EVENT_REFUSED -> log(1, "ext: refused: $detail")
                ExternalLine.EVENT_ENDED -> {
                    log(2, "ext: ended: $detail")
                    val sentence = detail.ifEmpty { "the line has ended" }
                    val tell = synchronized(lock) {
                        if (generation != this@ExtModuleEngine.generation || this !== line) {
                            false
                        } else if (live) {
                            live = false
                            true
                        } else {
                            // Before the start has finished: the start reports it.
                            endedEarly = sentence
                            false
                        }
                    }
                    if (tell) onEnded(sentence)
                }
            }
        }

        fun free() {
            val now: Boolean
            synchronized(guard) {
                if (freed || freeAsked) return
                freeAsked = true
                now = inFlight == 0
                if (now) freed = true
            }
            if (now) release()
        }

        private fun <T> call(fallbackAnswer: Int, body: () -> Pair<Int, T?>): Pair<Int, T?> {
            synchronized(guard) {
                if (freed || freeAsked) return fallbackAnswer to null
                inFlight += 1
            }
            try {
                return body()
            } finally {
                val releaseNow: Boolean
                synchronized(guard) {
                    inFlight -= 1
                    releaseNow = inFlight == 0 && freeAsked && !freed
                    if (releaseNow) freed = true
                }
                if (releaseNow) release()
            }
        }

        /** The module's free; the callbacks are dropped only after it, when none runs any more. */
        private fun release() {
            lib.glext_free(raw)
            logCallback = null
            eventCallback = null
            protectCallback = null
        }

        /** A string the module wrote into an `error` out-parameter, copied and handed back to it. */
        private fun take(error: PointerByReference): String? {
            val p = error.value ?: return null
            val text = p.getString(0, "UTF-8")
            lib.glext_string_free(p)
            return text
        }
    }
}
