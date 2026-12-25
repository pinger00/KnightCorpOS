package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Test

class WhatsAppBuzonTest {
    @Test
    fun soloNuevosYRecientes() {
        WhatsAppBuzon.recogerLista()
        val ahora = 1_000_000_000L
        WhatsAppBuzon.nuevo("a", "k", "Laura", "", "Hola", ahora, ahora - 1000)
        WhatsAppBuzon.nuevo("a", "k", "Laura", "", "Hola", ahora, ahora - 1000)        // repetido en la notificación
        WhatsAppBuzon.nuevo("b", "k", "Laura", "", "De ayer", ahora, ahora - 86_400_000) // viejo: no se anuncia
        val r = WhatsAppBuzon.recogerLista(ahora + 1000)
        assertEquals(listOf("Hola"), r.map { it.texto })
        assertEquals(0, WhatsAppBuzon.recogerLista(ahora + 2000).size)
    }
}
