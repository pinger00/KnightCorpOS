package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/** The OBDLink reader for the dashboard: what it says to the adapter, what it reads, what it posts. */
class ObdLinkTest {

    private fun frame(id: Int, hex: String) = ObdLinkProtocol.parse("%03X".format(id) + hex)!!

    @Test fun parsesMonitorLinesWithAndWithoutSpaces() {
        val f = ObdLinkProtocol.parse("6F2180A1B2C3D4E5F60")!!
        assertEquals(0x6F2, f.id)
        assertEquals("180A1B2C3D4E5F60", f.hex())
        assertEquals(f, ObdLinkProtocol.parse("6F2 18 0A 1B 2C 3D 4E 5F 60"))
        assertEquals(0, ObdLinkProtocol.parse("302")!!.data.size)            // a frame may carry no data
        for (noise in listOf("", ">", "BUFFER FULL", "STOPPED", "CAN ERROR", "6F2180", "ZZZ00", "6F2180A1B2C3D4E5F6011"))
            assertNull(noise, ObdLinkProtocol.parse(noise))
    }

    @Test fun oneFilterPerPanelIdAndListenOnly() {
        assertEquals("STFAP 102,7FF", ObdLinkProtocol.filters().first())
        assertEquals(ObdLinkProtocol.IDS.size, ObdLinkProtocol.filters().size)
        // Nothing that would put a frame on the bus: no ATCRA/AT SH header + data, no STP with transmit.
        val all = ObdLinkProtocol.SETUP + ObdLinkProtocol.filters() + ObdLinkProtocol.MONITOR
        assertTrue(all.none { it.startsWith("ATSH") || it.startsWith("STPX") || it.matches(Regex("[0-9A-F ]+")) })
    }

    /** A fake adapter: one canned answer per command, then the monitor output. */
    private fun session(answers: List<String>, monitor: String, onFrame: (ObdLinkProtocol.Frame) -> Unit = {}): Pair<ObdLinkSession, ByteArrayOutputStream> {
        val out = ByteArrayOutputStream()
        val input = ByteArrayInputStream((answers.joinToString("") { "$it\r\r>" } + monitor).toByteArray())
        return ObdLinkSession(input, out, onFrame) to out
    }

    private val okSetup = listOf("ELM327 v1.4b") + List(ObdLinkProtocol.SETUP.size - 1) { "OK" }
    private val okFilters = List(ObdLinkProtocol.IDS.size) { "OK" }

    @Test fun setsUpThenReadsFrames() {
        val got = mutableListOf<ObdLinkProtocol.Frame>()
        val (s, out) = session(okSetup + okFilters, "1020011223344556677\r6F2180A1B2C3D4E5F60\rBUFFER FULL\r", got::add)
        s.setup()
        s.monitor()
        assertEquals(listOf(0x102, 0x6F2), got.map { it.id })
        val sent = out.toString().split("\r").filter { it.isNotEmpty() }
        assertEquals(ObdLinkProtocol.SETUP + ObdLinkProtocol.filters() + "STM", sent)
    }

    @Test fun newerFirmwareFilterNameIsTried() {
        val (s, out) = session(okSetup + listOf("?", "OK") + okFilters.drop(1), "")
        s.setup()
        assertTrue(out.toString().contains("STFPA 102,7FF"))
    }

    @Test fun anStnThatCannotFilterIsRefused() {
        val (s, _) = session(okSetup + listOf("?", "?"), "")
        try { s.setup(); fail("an unfiltered adapter would flood the link") } catch (e: IOException) {
            assertTrue(e.message!!.contains("filtros"))
        }
    }

    private val elmSetup = listOf("ELM327 v2.2") + List(ObdLinkProtocol.SETUP.size - 2) { "OK" } + "?"

    @Test fun aPlainElm327ListensSilentlyOneIdAtATime() {
        val got = mutableListOf<ObdLinkProtocol.Frame>()
        // Per id: ATCRA answers OK, ATMA gives a frame of another id (ignored) and the asked one, then the stop's prompt.
        val round = listOf(0x256, 0x102)
        val monitor = "OK\r\r>" + "1020000\r2560011223344556677\rSTOPPED\r\r>" +
            "OK\r\r>" + "102AABB\r\r>"
        val (s, out) = session(elmSetup + "OK", monitor, got::add)
        s.setup()
        assertTrue(s.elm)
        s.monitorElm(round)
        assertEquals(listOf(0x256, 0x102), got.map { it.id })
        val sent = out.toString().split("\r")
        assertTrue(sent.contains("ATCSM1"))
        assertTrue(sent.containsAll(listOf("ATCRA 256", "ATCRA 102", "ATMA")))
        // Listen only: nothing that would put a frame on the bus.
        assertTrue(sent.none { it.startsWith("ATSH") || it.startsWith("ATCSM0") || it.matches(Regex("[0-9A-F ]{2,}")) })
    }

    @Test fun aSilentIdIsTriedLessOften() {
        // 0x256 never answers (inverter asleep while charging), 0x102 always does: over 4 rounds 0x256 is asked
        // in round 1, then only in round 2 (every 2) and round 4 (every 4), not in round 3.
        val ok102 = "OK\r\r>" + "102AABB\r\r>"
        val none256 = "OK\r\r>" + "\r>"
        val monitor = none256 + ok102 + none256 + ok102 + ok102 + none256 + ok102
        val (s, out) = session(elmSetup + "OK", monitor)
        s.setup()
        repeat(4) { s.monitorElm(listOf(0x256, 0x102)) }
        assertEquals(3, out.toString().split("\r").count { it == "ATCRA 256" })
        assertEquals(4, out.toString().split("\r").count { it == "ATCRA 102" })
    }

    @Test fun anElmThatCannotStaySilentIsNotUsed() {
        val (s, _) = session(elmSetup + "?", "")
        try { s.setup(); fail("without silent monitoring it could acknowledge frames") } catch (e: IOException) {
            assertTrue(e.message!!.contains("silencio"))
        }
    }

    @Test fun latestFramesSendChangesAndEverythingEveryTwoSeconds() {
        val lf = LatestFrames(fullEveryMs = 2000)
        lf.put(frame(0x102, "0011"), 1000); lf.put(frame(0x6F2, "18AA"), 1000); lf.put(frame(0x6F2, "00BB"), 1000)
        val (first, full1) = lf.take(1000); lf.sent(full1, true, 1000)
        assertTrue(full1); assertEquals(3, first.size)                        // the 0x6F2 groups are kept apart
        lf.put(frame(0x102, "0011"), 1250); lf.put(frame(0x6F2, "18AC"), 1250)
        val (second, full2) = lf.take(1250); lf.sent(full2, true, 1250)
        assertFalse(full2); assertEquals(listOf("18AC"), second.map { it.first.hex() })   // same 0x102: not resent
        assertTrue(lf.take(1500).first.isEmpty())
        assertEquals(3, lf.take(3000).first.size)                              // two seconds on: everything
    }

    @Test fun aLostBatchIsNeverResentOld() {
        val lf = LatestFrames()
        val up = SalpicaderoUplink("https://prex.example/", "t", lf, post = { _, _, _ -> throw IOException("sin cobertura") }, warn = {})
        for (k in 0 until 40) { lf.put(frame(0x256, "%02X".format(k)), 1000L + k * 250); up.once(1000L + k * 250) }
        val bodies = mutableListOf<String>()
        val up2 = SalpicaderoUplink("https://prex.example/", "t", lf, post = { url, _, b -> bodies.add(url + " " + b); 200 }, warn = {})
        up2.once(20_000)
        assertEquals(1, bodies.size)
        assertTrue(bodies[0].startsWith("https://prex.example/api/salpicadero/fuente/smt "))
        assertTrue(bodies[0].contains("[10.750,598,\"27\"]") && !bodies[0].contains("\"26\""))   // only the newest
    }

    @Test fun bodyIsWhatPrexTakes() {
        val lf = LatestFrames()
        // The same body the server test test_obdlink_body_from_the_app posts: PREX must decode it.
        assertEquals("{\"ahora\":1794300000.500,\"modelo\":\"tesla-s-legacy\",\"tramas\":[[1794300000.250,770,\"002C030000000000\"]]}",
            lf.body(listOf(frame(0x302, "002C030000000000") to 1794300000250L), 1794300000500L))
    }

    @Test fun readerStateReachesPrexOnChangeAndEveryFiveSeconds() {
        val posts = mutableListOf<String>()
        val up = SalpicaderoUplink("https://prex.example", "t", LatestFrames(), post = { url, _, b -> posts.add("$url $b"); 200 }, warn = {})
        assertFalse(up.stateOnce(0))                                   // nothing to say yet
        up.state = "OBDLink: el OBDLink rechaza \"ATSP6\" (?)"
        assertTrue(up.stateOnce(1000))
        assertFalse(up.stateOnce(2000))                                // same, too soon
        assertTrue(up.stateOnce(6000))                                 // same, five seconds on
        up.state = "leyendo OBDII"
        assertTrue(up.stateOnce(6100))
        assertEquals("https://prex.example/api/salpicadero/fuente/obd {\"campos\":{\"obdEstado\":\"OBDLink: el OBDLink rechaza \\\"ATSP6\\\" (?)\"}}", posts[0])
        assertEquals(3, posts.size)
        assertEquals(60 + 27, SalpicaderoUplink.stateBody("x".repeat(200)).length)   // cut to what PREX keeps
    }

    @Test fun panelsReachTheCastWebView() {
        assertEquals("/?theme=karr", VoiceboxWeb.path("karr"))
        assertEquals("/?theme=karr&paneles=1", VoiceboxWeb.path("karr", true))
        assertEquals("/?theme=kitt&paneles=0", VoiceboxWeb.path("kitt", false))
        assertEquals("/?theme=kitt&paneles=carrusel", VoiceboxWeb.path("kitt", carrusel = true))
    }
}
