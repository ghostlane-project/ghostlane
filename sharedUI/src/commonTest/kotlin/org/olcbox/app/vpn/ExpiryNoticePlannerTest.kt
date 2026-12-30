package org.olcbox.app.vpn

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.expiry_notice_check_date
import multiplatform_app.sharedui.generated.resources.seller_expires_in_days
import multiplatform_app.sharedui.generated.resources.seller_expires_today
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.ui.components.kit.PkBrand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the iPhone is told ahead of a list's last days, and when the person is asked about it. */
class ExpiryNoticePlannerTest {
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    /** 2026-04-01 00:00 UTC. */
    private val now = 1_775_001_600_000L
    private val url = "https://secret-host.example/list/token"

    private class Phone(var permission: NoticePermission, val answer: NoticePermission = NoticePermission.ALLOWED) : NoticeBoard {
        var plans = 0
        var planned: List<NoticeAhead> = emptyList()
        var asked = 0
        var broken = false

        /** The system's question stays open until this is completed. */
        var question: CompletableDeferred<Unit>? = null

        override suspend fun permission() = permission
        override suspend fun ask() {
            asked++
            question?.await()
            permission = answer
        }
        override fun plan(notices: List<NoticeAhead>) {
            plans++
            planned = notices
        }
        override fun hourOfDate(epochMs: Long, daysBefore: Int, hour: Int): Long {
            check(!broken)
            val day = 24 * 60 * 60 * 1000L
            return (epochMs / day - daysBefore) * day + hour * 60 * 60 * 1000L
        }
    }

    private fun store(vararg said: SubscriptionMetadata) = LocationBundleV4(
        locations = said.mapIndexed { n, it ->
            LocationEntry(storageId = "$n", subscriptionUrl = "$url$n", metadata = LocationMetadata(subscription = it))
        }
    )

    private fun ends(inMs: Long, name: String? = "Seller", wants: Boolean = true) =
        SubscriptionMetadata(name = name, expiresAtEpochMs = now + inMs, expireNotification = wants)

    private var lists = store(ends(5 * day + 18 * hour))

    private fun planner(phone: Phone) = ExpiryNoticePlanner({ lists }, phone, { now })

    @Test fun anAllowedAppPlansTheThreeDaysInItsOwnWords() = runBlocking {
        val phone = Phone(NoticePermission.ALLOWED)
        planner(phone).update()
        assertEquals(
            listOf(
                NoticeAhead(now + 3 * day + 11 * hour, "Seller", days(2), check()),
                NoticeAhead(now + 4 * day + 11 * hour, "Seller", days(1), check()),
                NoticeAhead(now + 5 * day + 11 * hour, "Seller", getString(Res.string.seller_expires_today), check())
            ),
            phone.planned
        )
        assertEquals(0, phone.asked)
    }

    @Test fun aListWithNoNameIsCalledByTheAppsAndItsAddressIsNowhere() = runBlocking {
        lists = store(ends(5 * day, name = null))
        val phone = Phone(NoticePermission.ALLOWED)
        planner(phone).update()
        assertEquals(listOf(PkBrand.name), phone.planned.map { it.title }.distinct())
        assertFalse(phone.planned.any { "secret-host" in it.toString() })
    }

    @Test fun theProvidersWordsAndLinksAreNotInANotice() = runBlocking {
        lists = store(
            ends(5 * day).copy(
                announce = "Pay at pay.example", infoText = "Renew for 200", infoButtonText = "Renew",
                infoButtonLink = "https://pay.example/", expireButtonLink = "https://pay.example/renew"
            )
        )
        val phone = Phone(NoticePermission.ALLOWED)
        planner(phone).update()
        assertEquals(3, phone.planned.size)
        assertFalse(phone.planned.any { "pay.example" in it.toString() || "200" in it.toString() })
    }

    @Test fun thePersonIsToldOnlyWhenAListWantsNoticesAndTheSystemWasNeverAsked() = runBlocking {
        val phone = Phone(NoticePermission.NOT_ASKED)
        val planner = planner(phone)
        assertFalse(planner.toAsk.value)
        lists = store(ends(5 * day, wants = false))
        planner.update()
        assertFalse(planner.toAsk.value)
        lists = store(ends(-day))
        planner.update()
        assertFalse(planner.toAsk.value, "a list that has ended has no notice to come")
        lists = store(ends(5 * day))
        planner.update()
        assertTrue(planner.toAsk.value)
        assertEquals(emptyList(), phone.planned)
        assertEquals(0, phone.asked, "looking asks nobody")
        lists = LocationBundleV4()
        planner.update()
        assertFalse(planner.toAsk.value, "the list went, and the question with it")
    }

    @Test fun aYesPlansAtOnceAndANoIsNotAskedAgain() = runBlocking {
        val yes = Phone(NoticePermission.NOT_ASKED)
        planner(yes).run {
            update()
            ask()
            assertFalse(toAsk.value)
        }
        assertEquals(3, yes.planned.size)

        val no = Phone(NoticePermission.NOT_ASKED, answer = NoticePermission.REFUSED)
        planner(no).run {
            update()
            ask()
            update()
            assertFalse(toAsk.value)
        }
        assertEquals(1, no.asked)
        assertEquals(emptyList(), no.planned)
    }

    @Test fun aNewDateOrAListThatIsGoneReplacesThePlan() = runBlocking {
        val phone = Phone(NoticePermission.ALLOWED)
        val planner = planner(phone)
        planner.update()
        lists = store(ends(35 * day + 18 * hour))
        planner.update()
        assertEquals(now + 33 * day + 11 * hour, phone.planned.first().atEpochMs)
        lists = LocationBundleV4()
        planner.update()
        assertEquals(emptyList(), phone.planned)
        assertEquals(3, phone.plans, "each change hands the phone the whole plan")
    }

    @Test fun aChangeWhileTheSystemAsksDoesNotBringOurMessageBack() = runBlocking {
        val phone = Phone(NoticePermission.NOT_ASKED).apply { question = CompletableDeferred() }
        val planner = planner(phone)
        planner.update()
        val asking = launch { planner.ask() }
        yield()
        assertEquals(1, phone.asked)
        val change = launch { planner.update() }
        yield()
        assertFalse(planner.toAsk.value)
        phone.question?.complete(Unit)
        joinAll(asking, change)
        assertFalse(planner.toAsk.value)
        assertEquals(3, phone.planned.size)
    }

    @Test fun aSlowOldPlanDoesNotTakeThePlaceOfANewerOne() = runBlocking {
        val phone = Phone(NoticePermission.ALLOWED)
        val slow = CompletableDeferred<Unit>()
        var reads = 0
        val planner = ExpiryNoticePlanner({ lists.also { if (reads++ == 0) slow.await() } }, phone, { now })
        val old = launch { planner.update() }
        yield()
        lists = LocationBundleV4()
        val new = launch { planner.update() }
        yield()
        slow.complete(Unit)
        joinAll(old, new)
        assertEquals(2, phone.plans)
        assertEquals(emptyList(), phone.planned, "the list is gone, and its notices with it")
    }

    @Test fun aScreenThatIsLeftEndsWhatItStarted() = runBlocking {
        var wentOn = false
        val planner = ExpiryNoticePlanner({ awaitCancellation() }, Phone(NoticePermission.ALLOWED), { now })
        val job = launch {
            planner.update()
            wentOn = true
        }
        yield()
        job.cancelAndJoin()
        assertFalse(wentOn)
    }

    @Test fun aPlanThatFailsTakesNothingDown() = runBlocking {
        val phone = Phone(NoticePermission.ALLOWED).apply { broken = true }
        planner(phone).update()
        assertEquals(0, phone.plans)
        ExpiryNoticePlanner({ error("the store cannot be read yet") }, phone, { now }).ask()
        assertEquals(1, phone.asked)
    }

    private suspend fun days(left: Int) = getPluralString(Res.plurals.seller_expires_in_days, left, left)
    private suspend fun check() = getString(Res.string.expiry_notice_check_date)
}
