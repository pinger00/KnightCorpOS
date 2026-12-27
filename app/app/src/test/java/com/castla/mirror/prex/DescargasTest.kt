package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DescargasTest {
    @Test fun nombreNormal() = assertEquals("guardian-2026-12-23.pdf", Descargas.nombreSeguro("guardian-2026-12-23.pdf"))

    @Test fun sinCarpetasNiSignos() {
        assertEquals("etc-x.pdf", Descargas.nombreSeguro("../../etc/x.PDF"))
        assertEquals("informe.csv", Descargas.nombreSeguro("///.csv"))
    }

    @Test fun soloPdfYCsv() {
        for (n in listOf("x.apk", "x.html", "pdf", "", "x.pdf.apk")) assertNull(n, Descargas.nombreSeguro(n))
    }

    @Test fun tipos() {
        assertEquals("application/pdf", Descargas.tipo("a.pdf"))
        assertEquals("text/csv", Descargas.tipo("a.csv"))
    }
}
