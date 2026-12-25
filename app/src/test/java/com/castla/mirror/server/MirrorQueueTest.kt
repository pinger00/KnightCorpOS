package com.castla.mirror.server

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirrorQueueTest {
    private fun delta(id: String, style: String) =
        """{"type":"vbMirror","t":"d","a":[["$id","led","$style"]],"h":[]}"""

    @Test
    fun `deltas waiting for a slow link are merged to the latest state`() {
        val q = MirrorQueue()
        assertTrue(q.offer(delta("1", "opacity:0.1")))       // starts the drain
        repeat(50) { assertFalse(q.offer(delta("1", "opacity:0.$it"))) }
        assertFalse(q.offer(delta("2", "opacity:1")))
        val merged = JSONObject(q.next()!!)
        val a = merged.getJSONArray("a")
        assertEquals(2, a.length())
        assertEquals("opacity:0.49", a.getJSONArray(0).getString(2))
        assertNull(q.next())                                 // drain ends
        assertTrue(q.offer(delta("1", "x")))                 // and a new one starts
    }

    @Test
    fun `snapshot drops older deltas and goes first`() {
        val q = MirrorQueue()
        q.offer(delta("1", "a"))
        q.offer("""{"type":"vbMirror","t":"s","html":"<p>","w":1,"h":1}""")
        q.offer(delta("1", "b"))
        assertEquals("s", JSONObject(q.next()!!).getString("t"))
        assertEquals("b", JSONObject(q.next()!!).getJSONArray("a").getJSONArray(0).getString(2))
        assertNull(q.next())
    }

    @Test
    fun `compact led state replaces older frames and gauges merge separately`() {
        val q = MirrorQueue()
        q.offer("""{"type":"vbMirror","t":"d","l":"AQ==","g":{"kp-rpm":"012","kp-spd":"035"}}""")
        q.offer("""{"type":"vbMirror","t":"d","l":"Ag==","g":{"kp-rpm":"013"}}""")
        q.offer(delta("4", "background:black"))
        val merged = JSONObject(q.next()!!)
        assertEquals("Ag==", merged.getString("l"))
        assertEquals("013", merged.getJSONObject("g").getString("kp-rpm"))
        assertEquals("035", merged.getJSONObject("g").getString("kp-spd"))
        assertEquals(1, merged.getJSONArray("a").length())
        assertNull(q.next())
    }

    @Test
    fun `new page discards compact state from the previous layout`() {
        val q = MirrorQueue()
        q.offer("""{"type":"vbMirror","t":"d","l":"AQ==","g":{"kp-rpm":"012"}}""")
        q.offer("""{"type":"vbMirror","t":"s","html":"<p>"}""")
        q.offer("""{"type":"vbMirror","t":"d","g":{"kp-spd":"038"}}""")
        assertEquals("s", JSONObject(q.next()!!).getString("t"))
        val delta = JSONObject(q.next()!!)
        assertFalse(delta.has("l"))
        assertFalse(delta.getJSONObject("g").has("kp-rpm"))
        assertEquals("038", delta.getJSONObject("g").getString("kp-spd"))
    }

    @Test
    fun `other messages keep their order and are never merged`() {
        val q = MirrorQueue()
        q.offer("""{"type":"thermalStatus","level":1}""")
        q.offer("not json")
        q.offer("""{"type":"vbMirror","t":"d","a":["x"]}""")   // malformed: sent as is
        assertEquals("""{"type":"thermalStatus","level":1}""", q.next())
        assertEquals("not json", q.next())
        assertEquals("""{"type":"vbMirror","t":"d","a":["x"]}""", q.next())
        assertNull(q.next())
    }
}
