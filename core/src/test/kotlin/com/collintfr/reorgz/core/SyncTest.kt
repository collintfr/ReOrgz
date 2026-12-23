package com.collintfr.reorgz.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncTest {
    private val hour = 3_600_000L

    @Test
    fun `waits grow, stay in range and reset after a success`() = forAll(make = { List(nextInt(1, 40)) { nextDouble() to nextLong(-10, 100_000) } }) { tries ->
        var health = Health()
        var now = 0L
        tries.forEachIndexed { i, (jitter, asked) ->
            health = health.after(Outcome.Failed(Failure.SERVER, retryAfterSeconds = asked), now, jitter)
            val wait = health.nextTry - now
            val full = minOf(Health.LONGEST_WAIT, Health.FIRST_WAIT shl minOf(i, 20))
            // One try comes early, to check before the notice.
            assertTrue(wait in full / 2..Health.LONGEST_WAIT || health.nextTry == health.failingSince!! + Health.NOTICE_AFTER)
            assertTrue(wait >= minOf(asked * 1000, Health.LONGEST_WAIT))
            assertEquals(false, health.mayRun(Trigger.TIMER, health.nextTry - 1))
            assertEquals(false, health.mayRun(Trigger.EDIT, health.nextTry - 1))
            assertTrue(health.mayRun(Trigger.TIMER, health.nextTry) && health.mayRun(Trigger.YOU, now) && health.mayRun(Trigger.NETWORK_BACK, now))
            now = health.nextTry
        }
        assertEquals(Health(lastSuccess = now), health.after(Outcome.Success, now, 0.5))
    }

    @Test
    fun `a day offline gives one kind of notice, exactly one hour in`() {
        var health = Health()
        var now = 0L
        var tries = 0
        var first: Long? = null
        while (now < 24 * hour) {
            health = health.after(Outcome.Failed(Failure.UNREACHABLE), now, 1.0)
            tries++
            assertEquals(if (now >= hour) Notice.LONG_FAILURE else Notice.NONE, health.notice(now))
            if (first == null && health.notice(now) != Notice.NONE) first = now
            now = health.nextTry
        }
        assertEquals(hour, first)
        assertTrue(tries < 15, "$tries tries")
    }

    @Test
    fun `a wrong password shows at once and waits for you`() {
        val health = Health().after(Outcome.Failed(Failure.SIGN_IN), 0, 0.0)
        assertEquals(Notice.SIGN_IN, health.notice(0))
        assertEquals(false, health.mayRun(Trigger.NETWORK_BACK, 1))
        assertTrue(health.mayRun(Trigger.YOU, 1))
    }

    @Test
    fun `sync picks the safe action in every case`() {
        val s = Shared("h", "r")
        val table = mapOf(
            Triple(s, "h", "r") to FileAction.NOTHING, Triple(s, "h2", "r") to FileAction.UPLOAD,
            Triple(s, "h", "r2") to FileAction.DOWNLOAD, Triple(s, "h2", "r2") to FileAction.MERGE,
            Triple(s, null, "r") to FileAction.DELETE_THERE, Triple(s, null, "r2") to FileAction.DOWNLOAD,
            Triple(s, "h", null) to FileAction.DELETE_HERE, Triple(s, "h2", null) to FileAction.CREATE,
            Triple(s, null, null) to FileAction.FORGET, Triple(null, "h", "r") to FileAction.MERGE,
            Triple(null, "h", null) to FileAction.CREATE, Triple(null, null, "r") to FileAction.DOWNLOAD,
            Triple(null, null, null) to FileAction.NOTHING,
        )
        assertEquals(table, table.mapValues { (k, _) -> SyncPlan.decide(k.first, k.second, k.third) })
    }

    @Test
    fun `an empty folder does not delete everything`() {
        assertTrue(SyncPlan.looksLikeMistake(List(3) { FileAction.DELETE_HERE }))
        assertEquals(false, SyncPlan.looksLikeMistake(List(2) { FileAction.DELETE_HERE }))
        assertEquals(false, SyncPlan.looksLikeMistake(List(3) { FileAction.DELETE_HERE } + List(4) { FileAction.NOTHING }))
    }

    @Test
    fun `finds the notebook of a conflict file`() {
        assertEquals("a/home.org", SyncPlan.conflictOf("a/home.sync-conflict-20261223-100000-ABCDEFG.org"))
        assertEquals("home.org_archive", SyncPlan.conflictOf("home.sync-conflict-20261223-100000-ABCDEFG.org_archive"))
        assertNull(SyncPlan.conflictOf("home.org"))
    }
}
