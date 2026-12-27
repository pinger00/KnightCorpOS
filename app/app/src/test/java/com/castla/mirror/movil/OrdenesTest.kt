package com.castla.mirror.movil

import com.castla.mirror.movil.Accion.*
import org.junit.Assert.*
import org.junit.Test

/** Frases inventadas al estilo de las de verdad. */
class OrdenesTest {
    private fun clara(f: String, vararg o: Orden) = assertEquals(f, Ordenes.Clara(o.toList()), Ordenes.leer(f))
    private fun charla(vararg f: String) = f.forEach { assertEquals(it, Ordenes.Charla, Ordenes.leer(it)) }
    private fun duda(vararg f: String) = f.forEach { assertTrue(it, Ordenes.leer(it) is Ordenes.Dudosa) }

    @Test fun `ordenes claras`() {
        clara("Enciende el clima", Orden(CLIMA_ON)); clara("KITT, por favor, apaga el aire acondicionado.", Orden(CLIMA_OFF))
        clara("¿Puedes poner la temperatura a 21,5 grados?", Orden(TEMPERATURA, 21.5)); clara("Baja el clima a diecinueve", Orden(TEMPERATURA, 19.0))
        clara("Pon la temperatura a veintiuno y medio", Orden(TEMPERATURA, 21.5)); clara("Set the temperature to 20.5 degrees.", Orden(TEMPERATURA, 20.5)); clara("Pon la calefacción a 23", Orden(TEMPERATURA, 23.0), Orden(CLIMA_ON))
        clara("Empieza a cargar", Orden(CARGA_ON)); clara("Vale, deja de cargar", Orden(CARGA_OFF)); clara("Pon el límite de carga al ochenta y cinco por ciento", Orden(LIMITE, 85.0))
        clara("Cierra el coche y apaga el clima", Orden(CERRAR), Orden(CLIMA_OFF)); clara("Ya estamos. Cierra el coche. Gracias.", Orden(CERRAR))
        clara("Tanca el cotxe, si us plau", Orden(CERRAR)); clara("Posa la temperatura a 21 graus", Orden(TEMPERATURA, 21.0))
        clara("Lock the car, please.", Orden(CERRAR)); clara("Turn the AC off", Orden(CLIMA_OFF)); clara("Set the charge limit to 80 percent", Orden(LIMITE, 80.0))
    }

    @Test fun `lo que no es una orden`() = charla("No cierres el coche", "No apagues el clima", "¿Está cerrado el coche?", "¿Has cerrado el coche?", "Cuando lleguemos cierra el coche",
        "Luego apaga el aire", "Si hace frío pon la calefacción", "Voy activando el aire", "Estamos cargando", "Vamos a cargar", "Pon música", "Para la música", "¿Cierra el coche?",
        "¿Cuál es el límite de carga?", "Ayer apagué el aire y pasé calor", "Me gusta el aire a 21 grados", "Pon el volumen a 20", "El coche se cierra solo", "Don't lock the car", "Cierra la app", "Límite 90", "La frase es «cierra el coche».")

    @Test fun `en la duda pregunta`() {
        duda("Cierra la puerta", "Cierra el coche. No, espera.", "Él dijo una cosa. Cierra el coche.", "Enciende el clima. Apaga el clima.")
        assertTrue(Ordenes.leer("Para la carga.", "¿Quieres que siga o prefieres que diga para la carga?") is Ordenes.Dudosa)
    }

    @Test fun `numeros imposibles`() {
        assertEquals(Ordenes.FueraDeRango(TEMPERATURA), Ordenes.leer("Pon el aire a 90 grados")); assertEquals(Ordenes.FueraDeRango(LIMITE), Ordenes.leer("Pon el límite de carga al 20"))
    }

    @Test fun `solo un si limpio confirma`() {
        for (s in listOf("Sí", "Sí, por favor.", "Vale, sí", "Confirmo", "¡Adelante!", "Yes")) assertTrue(s, Ordenes.esSi(s))
        for (s in listOf("Sí, pero luego", "Si quieres", "No", "Vale", "Sí que hace frío", "Claro que no", "Bueno")) assertFalse(s, Ordenes.esSi(s))
        for (s in listOf("No", "No, gracias", "Déjalo")) assertTrue(s, Ordenes.esNo(s))
    }

    @Test fun `nadie presume de lo que no ha hecho`() {
        for (s in listOf("He cerrado el coche.", "Enciendo el clima ahora mismo.", "Listo, temperatura ajustada a 21 grados.", "I've locked the car.")) assertTrue(s, Ordenes.presumeDeHaberlo(s))
        for (s in listOf("El coche está cerrado con llave.", "No he cerrado el coche.", "¿Quieres que hablemos del clima?", "Llevas la batería al 71 %.")) assertFalse(s, Ordenes.presumeDeHaberlo(s))
    }
}
