package org.olcbox.app.ui.features.home

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.lowest_failed
import multiplatform_app.sharedui.generated.resources.lowest_previous_stopping
import org.jetbrains.compose.resources.getString
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.isAdminRefusal
import org.olcbox.app.vpn.isKillSwitchHold

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.transportKind

/**
 * App-side selection only: one normal platform connection at a time. The owner
 * cancels this coroutine before a manual selection/stop. No core config changes.
 */
internal class LowestConnection(
    private val vpn: VpnManager,
    private val repository: LocationsRepository,
    private val onSelected: suspend () -> Unit
) {
    suspend fun run(preferredLocationIds: List<String>? = null) {
        val selected = repository.getActiveLocation() ?: return
        val subscription = selected.subscriptionUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val candidates = repository.getAllLocations().filter {
            it.subscriptionUrl?.trim() == subscription && it.location.isComplete() && TransportMismatch.explanation(it) == null
        }.sortedBy { if (it.storageId == selected.storageId) 0 else 1 }
            .distinctBy { connectionKey(it) }
            // A SOCKS5 proxy is not encrypted: chosen for the user only in a list that has nothing else.
            .let { all -> all.filter { it.location.kind != LocationKind.Socks }.ifEmpty { all } }
        if (candidates.isEmpty()) return

        // A desktop's kill switch is holding traffic. Nothing can be
        // measured from behind it, and the stop below is not for this to ask:
        // only the user takes the block away. The first candidate is connected
        // unmeasured, behind the block: the selected server, which the list
        // above puts first, or the next one when it cannot be connected at all.
        if (vpn.status.value.isKillSwitchHold()) {
            val first = candidates.first()
            if (first.storageId != selected.storageId) {
                repository.setActiveLocationId(first.storageId)
                onSelected()
            }
            vpn.startVpn()
            return
        }

        // ICMP/TCP address probes only make sense outside our own tunnel on
        // iOS. Wait for the old tunnel to stop before ranking any destination.
        if (!stopAndWait()) return
        var expectedId = selected.storageId
        val ranked = if (preferredLocationIds == null) {
            rank(candidates, selected.storageId)
        } else {
            // The Connect flow has already measured every visible candidate and
            // rendered those results. Reusing that exact order avoids a second,
            // hidden probe pass whose winner could disagree with the list.
            val order = preferredLocationIds.withIndex().associate { it.value to it.index }
            candidates.sortedWith(
                compareBy<LocationEntry> { order[it.storageId] ?: Int.MAX_VALUE }
                    .thenBy { if (it.storageId == selected.storageId) 0 else 1 }
            )
        }
        var attempts = 0
        // A relay line after every direct one, however quick its answer.
        for (candidate in ranked.sortedBy { it.location.transportKind() == TransportKind.Relay }) {
            currentCoroutineContext().ensureActive()
            if (repository.getActiveLocationId() != expectedId) return
            if (!repository.getSubscriptionSettings().lowestEnabledFor(subscription)) return
            val fresh = repository.getAllLocations().firstOrNull { it.storageId == candidate.storageId }
            // Never resurrect a deleted/replaced entry from the ranking snapshot.
            if (fresh == null || fresh.subscriptionUrl?.trim() != subscription ||
                connectionKey(fresh) != connectionKey(candidate)) continue
            if (attempts++ >= MAX_ATTEMPTS) break
            if (attempts > 1) {
                delay(RETRY_DELAY_MS)
                currentCoroutineContext().ensureActive()
                if (repository.getActiveLocationId() != expectedId) return
                if (!repository.getSubscriptionSettings().lowestEnabledFor(subscription)) return
            }
            currentCoroutineContext().ensureActive()
            // A VPN started from system settings during our wait wins too.
            if (vpn.status.value !is VpnStatus.Disconnected) return
            // Recheck after cooldown: a subscription may have refreshed meanwhile.
            val current = repository.getAllLocations().firstOrNull { it.storageId == fresh.storageId }
            if (current == null || TransportMismatch.explanation(current) != null ||
                connectionKey(current) != connectionKey(fresh) ||
                current.subscriptionUrl?.trim() != subscription) continue
            repository.setActiveLocationId(current.storageId)
            expectedId = current.storageId
            onSelected()
            currentCoroutineContext().ensureActive()
            vpn.startVpn()
            val established = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                // startVpn may schedule its work. Ignore the initial idle value,
                // but honor a later Disconnected/Stopping (e.g. an OS stop).
                vpn.status.dropWhile { it is VpnStatus.Disconnected }.first {
                    it is VpnStatus.Connected || it is VpnStatus.Error ||
                        it is VpnStatus.Disconnected || it is VpnStatus.Stopping
                }
            }
            if (established is VpnStatus.Disconnected || established is VpnStatus.Stopping) return
            // Another server would only put the same question to the person again.
            if (established?.isAdminRefusal() == true) return
            if (established is VpnStatus.Connected) {
                // Let platform reconnect logic handle migrations. Only a terminal
                // Error moves to another exit; Stop/Disconnected respect the user.
                val ended = vpn.status.first {
                    it is VpnStatus.Error || it is VpnStatus.Disconnected || it is VpnStatus.Stopping
                }
                if (ended !is VpnStatus.Error) return
            }
            if (!stopAndWait()) return
        }
        throw IllegalStateException(getString(Res.string.lowest_failed, MAX_ATTEMPTS))
    }

    private suspend fun stopAndWait(): Boolean {
        if (vpn.status.value is VpnStatus.Disconnected) return true
        // A tunnel that died into a desktop's kill switch: a stop would
        // not end in Disconnected, the block being what is left, and another
        // server could only be tried from outside it. The selection ends here
        // and the screen keeps the sentence that says what to do.
        if (vpn.status.value.isKillSwitchHold()) return false
        vpn.stopVpn()
        return withTimeoutOrNull(STOP_TIMEOUT_MS) {
            vpn.status.first { it is VpnStatus.Disconnected }
            true
        } ?: throw IllegalStateException(getString(Res.string.lowest_previous_stopping))
    }

    internal suspend fun rank(entries: List<LocationEntry>, selectedId: String): List<LocationEntry> {
        val times = mutableMapOf<String, Long>()
        val lock = Mutex()
        val semaphore = Semaphore(3)
        // A large subscription must not delay Connect indefinitely or create a
        // coroutine per provider entry. Unmeasured entries remain fallbacks.
        withTimeoutOrNull(RANK_TIMEOUT_MS) {
            coroutineScope {
                entries.filter { it.location.kind != LocationKind.Olcrtc }
                    .take(MAX_PROBES).map { entry -> async {
                        semaphore.withPermit {
                            val result = try {
                                if (vpn.canPing(entry.location)) vpn.ping(entry.location) else null
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                            if (result != null && result >= 0) lock.withLock { times[entry.storageId] = result }
                        }
                    } }.awaitAll()
            }
        }
        // An unanswered echo does not prove the VPN is blocked. Keep the user's
        // selection first among unknown entries, then preserve provider order.
        return entries.sortedWith(compareBy<LocationEntry> { times[it.storageId] ?: Long.MAX_VALUE }
            .thenBy { if (it.storageId == selectedId) 0 else 1 })
    }

    private fun connectionKey(entry: LocationEntry): String {
        val config = entry.location.normalized()
        return if (config.rawLink != null) config.kind.toString() + ":" + config.rawLink.substringBefore('#')
        else config.copy(name = "").toString()
    }

    private companion object {
        const val MAX_PROBES = 32
        const val MAX_ATTEMPTS = 3
        const val RANK_TIMEOUT_MS = 6_000L
        const val CONNECT_TIMEOUT_MS = 90_000L
        const val STOP_TIMEOUT_MS = 10_000L
        const val RETRY_DELAY_MS = 15_000L
    }
}
