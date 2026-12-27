package org.olcbox.app.vpn.desktop

import com.sun.management.OperatingSystemMXBean
import com.sun.management.UnixOperatingSystemMXBean
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import java.lang.management.ManagementFactory
import java.util.Locale

/**
 * What this process costs while nothing is asked of it, for the checks that run
 * a session to its end.
 *
 * Until 1.0.556 the Mac's helper kept one more processor core busy for every
 * session that had ended, and left a file open for it. The checks of that time
 * asked whether the tunnel, its routes and its process were gone, and they were:
 * what had stayed was work, which nobody measured.
 */
internal class AtRest private constructor(
    /** The part of one processor core this process used, in the quietest of the windows looked at. */
    val share: Double,
    /** The threads that worked in that window, the busiest first. */
    val busiest: String,
    /** How many threads there are of each name, its numbers left out; without the pools of kotlinx.coroutines and of the JDK's process reaper, which grow and shrink by themselves. */
    val threads: Map<String, Int>,
    /** The files this process holds open; null on Windows, which counts [handles]. */
    val files: Long?,
    /** On Windows, the handles this process holds, of every kind: files, threads, events. */
    val handles: Long?,
) {
    override fun toString(): String =
        String.format(Locale.US, "%.1f %% of a core, %d threads", share * 100, threads.values.sum()) +
            files?.let { ", $it files" }.orEmpty() + handles?.let { ", $it handles" }.orEmpty()

    /** The names there are more threads of than in [earlier] by [by] or more: what every session since then left one of. */
    fun threadsGrownSince(earlier: AtRest, by: Int): Map<String, String> =
        threads.filter { (name, count) -> count - (earlier.threads[name] ?: 0) >= by }
            .mapValues { (name, count) -> "${earlier.threads[name] ?: 0} -> $count" }

    companion object {
        private val pools = listOf("DefaultDispatcher-worker", "process reaper")

        /**
         * Looks [windows] times for [windowMs] and keeps the quietest look: the
         * compiler and the collector work now and then and end, and what a
         * session left behind works in every window. What only waits for the
         * collector is collected first.
         */
        fun look(windows: Int = 4, windowMs: Long = 2_500): AtRest {
            val system = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
            System.gc()
            Thread.sleep(1_000)
            var share = Double.MAX_VALUE
            var busiest = ""
            repeat(windows) {
                val before = perThread()
                val cpu = system.processCpuTime
                val at = System.nanoTime()
                Thread.sleep(windowMs)
                val spent = (system.processCpuTime - cpu).toDouble() / (System.nanoTime() - at)
                if (spent < share) {
                    share = spent
                    val after = perThread()
                    busiest = after.entries
                        .map { (id, now) -> now.first to now.second - (before[id]?.second ?: 0L) }
                        .filter { it.second > 0 }
                        .sortedByDescending { it.second }
                        .take(5)
                        .joinToString { (name, ns) -> "$name ${ns / 1_000_000} ms" }
                }
            }
            return AtRest(
                share = share,
                busiest = busiest,
                threads = Thread.getAllStackTraces().keys
                    .map { it.name.replace(Regex("[0-9]+"), "N") }
                    .filter { name -> pools.none { it in name } }
                    .groupingBy { it }.eachCount(),
                files = (system as? UnixOperatingSystemMXBean)?.openFileDescriptorCount,
                handles = if (DesktopPaths.os == DesktopOs.Windows) {
                    windowsPowerShellBlocking("(Get-Process -Id ${ProcessHandle.current().pid()}).HandleCount", timeoutSeconds = 60)
                        .trim().toLongOrNull()
                } else {
                    null
                },
            )
        }

        private fun perThread(): Map<Long, Pair<String, Long>> {
            val threads = ManagementFactory.getThreadMXBean()
            return threads.allThreadIds.toList().mapNotNull { id ->
                val name = threads.getThreadInfo(id)?.threadName ?: return@mapNotNull null
                id to (name to threads.getThreadCpuTime(id))
            }.toMap()
        }
    }
}
