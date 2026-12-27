package com.castla.mirror.prex

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiradaRelayTest {
    private fun paquete(magic: String = "PXM1", estado: String = "{\"kmh\":80}", foto: ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)): ByteArrayInputStream {
        val b = ByteArrayOutputStream(); val o = DataOutputStream(b)
        o.write(magic.toByteArray()); val e = estado.toByteArray(); o.writeInt(e.size); o.write(e); o.writeInt(foto.size); o.write(foto)
        return ByteArrayInputStream(b.toByteArray())
    }

    @Test fun validaVaAPrex() {
        val body = MiradaRelay.leer(paquete())!!
        assertTrue(body.startsWith("{\"estado\":{\"kmh\":80},\"foto\":\""))
        assertEquals("/9gBAg==", body.substringAfter("\"foto\":\"").substringBefore("\""))
    }

    @Test fun rechazaLoQueNoEsMirada() {
        assertNull(MiradaRelay.leer(paquete(magic = "XXXX")))
        assertNull(MiradaRelay.leer(paquete(foto = byteArrayOf(1, 2, 3, 4))))
        assertNull(MiradaRelay.leer(paquete(estado = "no es json")))
        assertNull(MiradaRelay.leer(paquete(foto = ByteArray(MiradaRelay.MAX_FOTO + 1) { 0xFF.toByte() })))
    }
}
