package com.castla.mirror.server

import java.util.ArrayDeque

/** Bounded, per-socket-peer limits. No client-supplied forwarding header is trusted. */
class WebAuthGuard(private val maxClients: Int = 256) {
    enum class VerificationResult { VERIFIED, FAILED, LIMITED }

    companion object {
        const val FAILURE_WINDOW_MS = 15 * 60 * 1000L
        const val CHALLENGE_WINDOW_MS = 60 * 1000L
        const val MAX_CHALLENGES_PER_WINDOW = 12
        private const val MAX_FAILURES = 5
        /** Past this many failures from all clients, failures are spaced [GLOBAL_INTERVAL_MS] apart. */
        const val GLOBAL_MAX_FAILURES = 30
        const val GLOBAL_INTERVAL_MS = 10_000L
    }

    private val globalFailures = ArrayDeque<Long>()

    private data class ClientState(
        val challenges: ArrayDeque<Long> = ArrayDeque(),
        val failures: ArrayDeque<Long> = ArrayDeque()
    )
    private val clients = mutableMapOf<String, ClientState>()

    init { require(maxClients > 0) }

    @Synchronized
    fun allowChallenge(client: String, now: Long): Boolean {
        val state = stateFor(client, now) ?: return false
        if (state.failures.size >= MAX_FAILURES || state.challenges.size >= MAX_CHALLENGES_PER_WINDOW) return false
        state.challenges.addLast(now)
        return true
    }

    /** Hold the lock through verification so simultaneous failures cannot skip the limit. */
    @Synchronized
    fun verify(client: String, now: Long, attempt: () -> Boolean): VerificationResult {
        val state = stateFor(client, now) ?: return VerificationResult.LIMITED
        if (state.failures.size >= MAX_FAILURES) return VerificationResult.LIMITED
        while (globalFailures.peekFirst()?.let { now - it >= FAILURE_WINDOW_MS } == true) globalFailures.removeFirst()
        if (globalFailures.size >= GLOBAL_MAX_FAILURES && now - globalFailures.peekLast()!! < GLOBAL_INTERVAL_MS) {
            return VerificationResult.LIMITED
        }
        return if (attempt()) {
            state.failures.clear()
            VerificationResult.VERIFIED
        } else {
            state.failures.addLast(now)
            globalFailures.addLast(now)
            VerificationResult.FAILED
        }
    }

    private fun stateFor(client: String, now: Long): ClientState? {
        clients.entries.removeIf { (_, state) ->
            while (state.challenges.peekFirst()?.let { now - it >= CHALLENGE_WINDOW_MS } == true) state.challenges.removeFirst()
            while (state.failures.peekFirst()?.let { now - it >= FAILURE_WINDOW_MS } == true) state.failures.removeFirst()
            state.challenges.isEmpty() && state.failures.isEmpty()
        }
        return clients[client] ?: if (clients.size < maxClients) {
            ClientState().also { clients[client] = it }
        } else null
    }
}
