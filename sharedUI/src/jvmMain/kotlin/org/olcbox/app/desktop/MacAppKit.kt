package org.olcbox.app.desktop

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A block of work for libdispatch: `void (*)(void *context)`. Public so JNA can reflect on it. */
interface MainQueueWork : Callback {
    fun invoke(context: Pointer?)
}

/**
 * The few AppKit calls that move the app in and out of the Dock, made through
 * JNA's plain function lookup in the running process.
 *
 * No new native library and no Objective-C helper: JNA is already here and the
 * Objective-C runtime and libdispatch are in every macOS process. The JDK the
 * app bundles is 21, where `java.lang.foreign` is still a preview, so it is not
 * an option; JNA is.
 *
 * `objc_msgSend` is looked up as a function and called with fixed arguments.
 * Declaring it as a varargs method of a JNA interface would make JNA pass the
 * arguments the variadic way, which on Apple Silicon is on the stack, and the
 * callee reads registers.
 *
 * `-[NSApplication setActivationPolicy:]` has to run on the AppKit thread,
 * which is the process's main thread (AWT's event dispatch thread is another).
 * Every call here is handed to the main dispatch queue with `dispatch_async_f`
 * and waited for; the JDK launcher keeps the main thread in its run loop, which
 * is what serves that queue, and AWT's own `performOnMainThread` is the same
 * mechanism. Never call these from the main thread itself: they would wait for
 * a queue they are blocking.
 */
internal object MacAppKit : ActivationBackend {
    private const val APPKIT = "/System/Library/Frameworks/AppKit.framework/AppKit"
    private const val TIMEOUT_SECONDS = 5L

    private class Natives(
        val msgSend: Function,
        val getClass: Function,
        val selector: Function,
        val dispatchAsync: Function,
        val mainQueue: Pointer,
    )

    /** Null off macOS, and on a Mac whose symbols could not be found. */
    private val runtime: Natives? by lazy {
        if (DesktopPaths.os != DesktopOs.MacOS) return@lazy null
        runCatching {
            // AppKit is already loaded in the app; in a bare JVM (a test) nothing has
            // asked for it yet and NSApplication would not exist.
            runCatching { NativeLibrary.getInstance("AppKit") }
                .recoverCatching { NativeLibrary.getInstance(APPKIT) }
                .getOrThrow()
            val process = NativeLibrary.getProcess()
            // `dispatch_get_main_queue()` is a macro for the address of this variable.
            val queue = runCatching { process.getGlobalVariableAddress("_dispatch_main_q") }
                .getOrNull()
                ?: process.getFunction("dispatch_get_main_queue").invokePointer(emptyArray<Any>())
            Natives(
                msgSend = process.getFunction("objc_msgSend"),
                getClass = process.getFunction("objc_getClass"),
                selector = process.getFunction("sel_registerName"),
                dispatchAsync = process.getFunction("dispatch_async_f"),
                mainQueue = queue,
            )
        }.getOrNull()
    }

    val available: Boolean get() = runtime != null

    // A callback handed to native code is freed when the JVM no longer holds it,
    // and the main thread may run it after the caller has stopped waiting.
    private val inFlight: MutableSet<MainQueueWork> = Collections.synchronizedSet(HashSet())

    /** Null when it did not run in time or could not be made. */
    private fun <T : Any> onMainThread(block: (Natives) -> T?): T? {
        val rt = runtime ?: return null
        val result = AtomicReference<T?>(null)
        val done = CountDownLatch(1)
        val work = object : MainQueueWork {
            override fun invoke(context: Pointer?) {
                try {
                    result.set(runCatching { block(rt) }.getOrNull())
                } finally {
                    inFlight.remove(this)
                    done.countDown()
                }
            }
        }
        inFlight.add(work)
        runCatching { rt.dispatchAsync.invokeVoid(arrayOf(rt.mainQueue, null, work)) }
            .onFailure { inFlight.remove(work); return null }
        if (!done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) return null
        return result.get()
    }

    private fun Natives.cls(name: String): Pointer? = getClass.invokePointer(arrayOf(name))
    private fun Natives.sel(name: String): Pointer = selector.invokePointer(arrayOf(name))

    private fun Natives.application(): Pointer? =
        cls("NSApplication")?.let { msgSend.invokePointer(arrayOf(it, sel("sharedApplication"))) }

    override fun setPolicy(policy: DockPolicy): Boolean = onMainThread { rt ->
        val app = rt.application() ?: return@onMainThread null
        // BOOL comes back in the low byte of the register; the rest is not ours.
        val took = rt.msgSend.invokeInt(arrayOf(app, rt.sel("setActivationPolicy:"), policy.code)) and 0xFF
        took != 0
    } ?: false

    override fun activate() {
        onMainThread { rt ->
            val app = rt.application() ?: return@onMainThread null
            // `activate` replaces this in macOS 14 and does not bring a window from
            // behind another app's when the user did not ask; this still does.
            rt.msgSend.invokeVoid(arrayOf(app, rt.sel("activateIgnoringOtherApps:"), 1))
            true
        }
    }

    /** The application object's own answer, or null when it could not be asked. */
    fun applicationPolicy(): DockPolicy? = onMainThread { rt ->
        val app = rt.application() ?: return@onMainThread null
        DockPolicy.fromCode(rt.msgSend.invokeLong(arrayOf(app, rt.sel("activationPolicy"))))
    }

    /**
     * What the system's record of this process says (NSRunningApplication), a
     * second reading that does not go through the application object.
     */
    fun systemPolicy(): DockPolicy? = onMainThread { rt ->
        val current = rt.cls("NSRunningApplication")
            ?.let { rt.msgSend.invokePointer(arrayOf(it, rt.sel("currentApplication"))) }
            ?: return@onMainThread null
        DockPolicy.fromCode(rt.msgSend.invokeLong(arrayOf(current, rt.sel("activationPolicy"))))
    }
}
