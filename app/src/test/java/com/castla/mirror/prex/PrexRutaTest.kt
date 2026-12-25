package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrexRutaTest {
    private val tunel = "https://prex.example.com"
    private val tailnet = "https://pc.mi-red.ts.net"

    @Test fun tunnelFirstThenTailnet() {
        assertEquals(listOf(tunel, tailnet), PrexRuta.candidatos(tunel, "$tailnet/"))
    }

    @Test fun emptyOrInvalidTailnetIsSkipped() {
        assertEquals(listOf(tunel), PrexRuta.candidatos(tunel, ""))
        assertEquals(listOf(tunel), PrexRuta.candidatos(tunel, "no es una url"))
        assertEquals(listOf(tunel), PrexRuta.candidatos(tunel, tunel))
    }

    @Test fun picksFirstThatAnswers() {
        val c = PrexRuta.candidatos(tunel, tailnet)
        assertEquals(tunel, PrexRuta.elegir(c) { true })
        assertEquals(tailnet, PrexRuta.elegir(c) { it == tailnet })
        assertNull(PrexRuta.elegir(c) { false })
    }

    @Test fun recognisesTailnet() {
        assertTrue(PrexRuta.esTailnet(tailnet))
        assertFalse(PrexRuta.esTailnet(tunel))
        assertFalse(PrexRuta.esTailnet("https://ts.net.evil.com"))
    }
}
