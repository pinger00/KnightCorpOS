package com.castla.mirror.server

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WebAuthGuardTest {
    @Test fun concurrentFailedVerificationsCannotPassTheAttemptLimit() {
        val guard = WebAuthGuard()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(12)
        try {
            val results = (0 until 40).map {
                pool.submit<WebAuthGuard.VerificationResult> {
                    start.await()
                    guard.verify("client", 100L) { false }
                }
            }
            start.countDown()
            val outcomes = results.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(5, outcomes.count { it == WebAuthGuard.VerificationResult.FAILED })
            assertEquals(35, outcomes.count { it == WebAuthGuard.VerificationResult.LIMITED })
            assertFalse(guard.allowChallenge("client", 101L))
            assertTrue(guard.allowChallenge("client", 100L + WebAuthGuard.FAILURE_WINDOW_MS))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun successClearsFailuresAndChallengeRequestsAreThrottled() {
        val guard = WebAuthGuard()
        repeat(4) { assertEquals(WebAuthGuard.VerificationResult.FAILED, guard.verify("client", 10L) { false }) }
        assertEquals(WebAuthGuard.VerificationResult.VERIFIED, guard.verify("client", 11L) { true })
        repeat(4) { assertEquals(WebAuthGuard.VerificationResult.FAILED, guard.verify("client", 12L) { false }) }
        repeat(WebAuthGuard.MAX_CHALLENGES_PER_WINDOW) { assertTrue(guard.allowChallenge("client", 13L)) }
        assertFalse(guard.allowChallenge("client", 14L))
        assertTrue(guard.allowChallenge("client", 13L + WebAuthGuard.CHALLENGE_WINDOW_MS))
    }

    @Test fun liveClientCapacityFailsClosedAndExpiredClientsAreReclaimed() {
        val guard = WebAuthGuard(maxClients = 2)
        assertTrue(guard.allowChallenge("one", 0L))
        assertTrue(guard.allowChallenge("two", 0L))
        assertFalse(guard.allowChallenge("three", 1L))
        assertEquals(WebAuthGuard.VerificationResult.LIMITED, guard.verify("three", 1L) { true })
        assertTrue(guard.allowChallenge("three", WebAuthGuard.CHALLENGE_WINDOW_MS))
    }

    @Test fun distributedGuessingIsSpacedByTheGlobalLimit() {
        val guard = WebAuthGuard()
        repeat(WebAuthGuard.GLOBAL_MAX_FAILURES) { index ->
            assertEquals(WebAuthGuard.VerificationResult.FAILED, guard.verify("ip$index", 1_000L + index) { false })
        }
        val last = 1_000L + WebAuthGuard.GLOBAL_MAX_FAILURES - 1
        assertEquals(WebAuthGuard.VerificationResult.LIMITED, guard.verify("fresh", last + 1) { true })
        assertEquals(WebAuthGuard.VerificationResult.VERIFIED,
            guard.verify("fresh", last + WebAuthGuard.GLOBAL_INTERVAL_MS) { true })
    }
}
