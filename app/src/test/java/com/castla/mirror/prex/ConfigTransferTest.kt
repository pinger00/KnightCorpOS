package com.castla.mirror.prex

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ConfigTransferTest {
    private val base = ConfigTransfer.Snapshot("https://prex.example", "https://tesla.example", 9190, 1024, 10, 65, true, "auto")

    @Test fun roundTripsAndCarriesNoSecrets() {
        val json = ConfigTransfer.toJson(base)
        assertEquals(base, ConfigTransfer.fromJson(json, base.copy(castFps = 3)))
        listOf("token", "phrase", "frase", "password", "secret").forEach { assertFalse(json.lowercase().contains(it)) }
    }

    @Test fun rejectsForeignFilesAndInvalidValues() {
        assertNull(ConfigTransfer.fromJson("{\"format\":\"other\"}", base))
        assertNull(ConfigTransfer.fromJson("not json", base))
        val bad = """{"format":"knightcorp-os-config","serverOrigin":"http://evil.example","mirrorPort":80,"castFps":99,"tunnelProtocol":"x"}"""
        assertEquals(base, ConfigTransfer.fromJson(bad, base))
    }

    @Test fun importsItsOwnExport() {
        val old = ConfigTransfer.toJson(base.copy(castFps = 7))
        assertEquals(7, ConfigTransfer.fromJson(old, base)?.castFps)
        assertTrue(ConfigTransfer.toJson(base).contains("knightcorp-os-config"))
    }
}
