package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OrdenesSinConexionTest {
    private fun res(text: String, vararg conf: Double) =
        """{"result":[${conf.joinToString(",") { """{"conf":$it,"word":"x","start":0,"end":1}""" }}],"text":"$text"}"""

    @Test fun preparaAutoSegura() {
        assertEquals(OrdenesSinConexion.Orden.PREPARA_AUTO, OrdenesSinConexion.reconoce(res("prepara auto", 1.0, 1.0)))
        assertEquals(OrdenesSinConexion.Orden.PREPARA_AUTO, OrdenesSinConexion.reconoce(res("prepara el modo auto", 0.99, 0.97, 1.0, 0.96)))
    }

    /** Grabaciones reales: los falsos disparos de Vosk llegaban como mucho a 0,87 de confianza. */
    @Test fun dudosaNoDispara() {
        assertNull(OrdenesSinConexion.reconoce(res("prepara el auto", 1.0, 0.59, 1.0)))
        assertNull(OrdenesSinConexion.reconoce(res("prepara auto", 0.94, 1.0)))
    }

    @Test fun trozosPegadosNoDisparan() {
        assertNull(OrdenesSinConexion.reconoce(res("prepara auto el modo", 1.0, 1.0, 1.0, 1.0)))
        assertNull(OrdenesSinConexion.reconoce(res("despierta el auto", 1.0, 1.0, 1.0)))
    }

    @Test fun ordenesDeLosBotones() {
        assertEquals(OrdenesSinConexion.Orden.TURBINA_ON, OrdenesSinConexion.reconoce(res("enciende la turbina", 1.0, 1.0, 0.98)))
        assertEquals(OrdenesSinConexion.Orden.MUSICA_OFF, OrdenesSinConexion.reconoce(res("para la música", 1.0, 0.99, 1.0)))
        assertNull(OrdenesSinConexion.reconoce(res("modo persecución", 1.0, 0.9)))
        assertEquals("btn-fuel" to false, OrdenesSinConexion.boton(OrdenesSinConexion.Orden.TURBINA_OFF))
        assertNull(OrdenesSinConexion.pulsar(OrdenesSinConexion.Orden.PREPARA_AUTO))
        // Encender lo que ya está encendido no lo apaga; el escáner se pulsa sin más.
        assert(OrdenesSinConexion.pulsar(OrdenesSinConexion.Orden.MUSICA_ON)!!.contains("contains('active')===true)return"))
        assert(!OrdenesSinConexion.pulsar(OrdenesSinConexion.Orden.ESCANER)!!.contains("contains"))
    }

    @Test fun vacioOMalFormado() {
        assertNull(OrdenesSinConexion.reconoce("""{"text":""}"""))
        assertNull(OrdenesSinConexion.reconoce("""{"text":"prepara auto"}"""))   // sin confianzas: no se arriesga
        assertNull(OrdenesSinConexion.reconoce("no es json"))
    }

    @Test fun gramaticaIncluyeLasFrases() {
        for (f in OrdenesSinConexion.FRASES.keys) assert(OrdenesSinConexion.GRAMATICA.contains("\"$f\""))
        assert(OrdenesSinConexion.GRAMATICA.contains("\"[unk]\""))
    }
}
