package com.castla.mirror.server

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WebSessionStoreTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("test_web_sessions", Context.MODE_PRIVATE)
    private fun store() = WebSessionStore { prefs }
    private val token = "a".repeat(43)

    @Test
    fun `session survives a server restart`() {
        store().add(token, "phrase", 1_000L)
        assertTrue(store().isValid(token, "phrase", 2_000L))
    }

    @Test
    fun `token itself is never stored`() {
        store().add(token, "phrase", 1_000L)
        assertFalse(prefs.getString("sessions", "")!!.contains(token))
    }

    @Test
    fun `use keeps it alive past the old four hours`() {
        val s = store()
        s.add(token, "phrase", 0L)
        var now = 0L
        repeat(10) { now += 3L * 60 * 60 * 1000; assertTrue(s.isValid(token, "phrase", now)) }
    }

    @Test
    fun `idle, max age and phrase change end it`() {
        store().add(token, "phrase", 0L)
        assertFalse(store().isValid(token, "phrase", WebSessionStore.IDLE_MS + 1))
        store().add(token, "phrase", 0L)
        assertFalse(store().isValid(token, "other", 1L))
        val s = store()
        s.add(token, "phrase", 0L)
        var now = 0L
        while (now < WebSessionStore.MAX_MS) { now += WebSessionStore.IDLE_MS / 2; s.isValid(token, "phrase", now) }
        assertFalse(s.isValid(token, "phrase", now + 1))
    }

    @Test
    fun `logout removes it`() {
        store().add(token, "phrase", 0L)
        store().remove(token)
        assertFalse(store().isValid(token, "phrase", 1L))
    }
}
