package com.castla.mirror.prex

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Everything model-specific comes from [CarModels.current]; a second model must work with no other change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CarModelTest {
    /** A made-up car: speed in 0x200 byte 0, the panda hears it as 0x300. */
    private object FakeCar : CarModel {
        override val key = "prueba"
        override val name = "Coche de prueba"
        override val years = "-"
        override val obdIds = listOf(0x200, 0x201)
        override val multiplexed = setOf(0x201)
        override val elmRound = listOf(0x200, 0x201)
        override val pandaIds = setOf(0x300)
        override val obdSkippedWithPanda = setOf(0x200)
        override fun decoder() = object : CarDecoder {
            override fun feed(id: Int, d: ByteArray) =
                if (id == 0x200 && d.isNotEmpty()) mapOf("speedShown" to (d[0].toInt() and 0xFF).toDouble()) else emptyMap()
            override fun reset() {}
        }
        override fun pandaDecoder() = object : CarDecoder {   // the panda's bus: the same speed in 0x300
            override fun feed(id: Int, d: ByteArray) =
                if (id == 0x300 && d.isNotEmpty()) mapOf("speedShown" to (d[0].toInt() and 0xFF).toDouble()) else emptyMap()
            override fun reset() {}
        }
    }

    @After fun back() = CarModels.select(CarModels.DEFAULT)

    @Test
    fun unknownKeysAreTheTesla() {
        assertSame(TeslaSLegacy, CarModels.byKey(null))
        assertSame(TeslaSLegacy, CarModels.byKey("no-existe"))
        assertSame(TeslaSLegacy, CarModels.byKey("tesla-s-legacy"))
        assertEquals(CarModels.ALL.size, CarModels.ALL.map { it.key }.toSet().size)
    }

    @Test
    fun theTeslaKeepsWhatItHadBefore() {
        CarModels.select(TeslaSLegacy)
        assertEquals(listOf(0x102, 0x106, 0x116, 0x222, 0x256, 0x28C, 0x302, 0x306, 0x338, 0x5D8, 0x6F2), ObdLinkProtocol.IDS)
        assertEquals(ChassisCan.IDS, LocalCarData.PANDA_IDS)
        assertEquals(17, LocalCarData.PANDA_IDS.size)   // 14 + the parking corners + the belts
        assertEquals(setOf(0x106, 0x116, 0x256), LocalCarData.OBD_SKIPPED)
        assertTrue(ObdLinkProtocol.ELM_ROUND.all { it in ObdLinkProtocol.IDS })
        for (m in CarModels.ALL) {
            assertTrue(m.key, m.elmRound.all { it in m.obdIds })
            assertTrue(m.key, m.multiplexed.all { it in m.obdIds })
            assertTrue(m.key, m.obdSkippedWithPanda.all { it in m.obdIds })
        }
    }

    @Test
    fun anotherModelChangesIdsDecoderPandaAndUplink() {
        CarModels.select(FakeCar)
        assertEquals(listOf("STFAP 200,7FF", "STFAP 201,7FF"), ObdLinkProtocol.filters())
        assertEquals(listOf(0x200, 0x201), ObdLinkProtocol.ELM_ROUND)
        assertEquals(0x201 shl 8 or 7, ObdLinkProtocol.Frame(0x201, byteArrayOf(7)).key)

        LocalCarData.feed(ObdLinkProtocol.Frame(0x200, byteArrayOf(88)), 1000)
        assertEquals(88.0, JSONObject(LocalCarData.json(-1, 1000)!!.second).getDouble("speedShown"), 0.0)
        // The Tesla's rpm frame means nothing to this car.
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, ByteArray(8)), 1100)
        assertFalse(JSONObject(LocalCarData.json(-1, 1100)!!.second).has("rpm"))

        val p = "PXM1".toByteArray() + byteArrayOf(0x03, 0x00, 1, 120) + byteArrayOf(0x01, 0x08, 1, 1)
        val fs = PandaMotorReceiver.parse(p, p.size)!!
        assertEquals(listOf(0x300), fs.map { it.id })      // 0x108 is the Tesla's, dropped
        LocalCarData.feedPanda(fs[0], 2000)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x200, byteArrayOf(10)), 2100)   // OBD copy ignored while the panda is fresh
        assertEquals(120.0, JSONObject(LocalCarData.json(-1, 2100)!!.second).getDouble("speedShown"), 0.0)

        assertTrue(LatestFrames().body(emptyList(), 0).contains("\"modelo\":\"prueba\""))
    }

    @Test
    fun changingModelForgetsTheOldValues() {
        CarModels.select(TeslaSLegacy)
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, byteArrayOf(0, 0, 0, 0, 0xD4.toByte(), 2, 0, 0)), 1000)
        assertTrue(JSONObject(LocalCarData.json(-1, 1000)!!.second).has("rpm"))
        CarModels.select(FakeCar)
        assertFalse(JSONObject(LocalCarData.json(-1, 1000)!!.second).has("rpm"))
    }
}
