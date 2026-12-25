package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalVoiceboxTest {
    @Test fun laPaginaYSusFicheros() {
        assertEquals(LocalVoicebox.Respuesta.Fichero("voicebox/index.html", "text/html"), LocalVoicebox.responder("/"))
        assertEquals(LocalVoicebox.Respuesta.Fichero("voicebox/static/realtime.js", "application/javascript"),
            LocalVoicebox.responder("/static/realtime.js"))
        assertEquals(LocalVoicebox.Respuesta.Fichero("voicebox/audio/K1.mp3", "audio/mpeg"), LocalVoicebox.responder("/audio/K1.mp3"))
    }

    @Test fun elArranqueNoEsperaAlServidor() {
        for (p in listOf("/api/local-tts/status", "/api/lmstudio/status", "/api/local-stt/status", "/guardian/api/health")) {
            val r = LocalVoicebox.responder(p) as LocalVoicebox.Respuesta.Json
            assertEquals(200, r.status)
            assertTrue(r.body.contains("\"ok\":true"))
        }
    }

    @Test fun losBotonesSinRed() {
        // ALT + OIL PRESS: cada perfil tiene su frase grabada; ALT + MPI: Guardián dice que necesita la Forja.
        val voz = LocalVoicebox.responder("/api/local-tts/status") as LocalVoicebox.Respuesta.Json
        assertTrue(voz.body.contains("\"reference_ready\":true"))
        assertEquals(503, (LocalVoicebox.responder("/integraciones") as LocalVoicebox.Respuesta.Html).status)
        assertTrue(LocalVoicebox.responder("/guardian/") is LocalVoicebox.Respuesta.Html)
        assertTrue(LocalVoicebox.responder("/guardian/api/health") is LocalVoicebox.Respuesta.Json)
    }

    @Test fun loDemasDiceSinRed() {
        val r = LocalVoicebox.responder("/ask_prex") as LocalVoicebox.Respuesta.Json
        assertEquals(503, r.status)
        assertTrue(r.body.contains("offline"))
        assertEquals(404, (LocalVoicebox.responder("/static/../../secret") as LocalVoicebox.Respuesta.Json).status)
    }

    @Test fun laMusicaSaleDeLaCopiaDelMovil() {
        assertEquals(LocalVoicebox.Respuesta.Catalogo, LocalVoicebox.responder("/api/music/catalog"))
        assertEquals(LocalVoicebox.Respuesta.Musica("/static/music/Prex/A%20B.mp3"), LocalVoicebox.responder("/static/music/Prex/A%20B.mp3"))
        assertEquals("Prex/Canción.mp3", MusicaLocal.relativo("/static/music/Prex/Canci%C3%B3n.mp3"))
        assertEquals(null, MusicaLocal.relativo("/static/music/%2E%2E/secreto"))
        assertEquals(null, MusicaLocal.relativo("/static/music/"))
    }

    @Test fun soloSuOrigen() {
        assertTrue(LocalVoicebox.isLocal(LocalVoicebox.url("kitt")))
        assertFalse(LocalVoicebox.isLocal("https://prex.example.com/"))
        assertFalse(LocalVoicebox.isLocal(null))
    }
}
