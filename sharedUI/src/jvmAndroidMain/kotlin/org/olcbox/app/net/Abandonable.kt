package org.olcbox.app.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * [block] in a job of no one's, waited for cancellably. For a call that blocks
 * its thread and no cancelling shortens, a name lookup above all: inside the
 * caller's own job, a cancelled probe would end only when the call did, and the
 * race that had already found a server would wait for it. Given up on, the call
 * ends by itself and nobody reads it.
 */
internal suspend fun <T> abandonable(block: () -> T): T = detached.async { block() }.await()

/** [block] in a job of no one's, waited for by nobody. */
internal fun abandoned(block: () -> Unit) {
    detached.launch { block() }
}
