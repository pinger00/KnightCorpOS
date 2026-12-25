package com.castla.mirror.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellArgTest {
    @Test fun `solo nombres de app`() {
        for (v in listOf("com.google.android.youtube", "com.castla.mirror/.ui.WebBrowserActivity", "a.b/c.D\$E", "android"))
            assertTrue(v, ShellArg.esApp(v))
        for (v in listOf("", "a.b; id", "a.b'", "a.b\nid", "a.b\n", "a.b|id", "\$(id)", "a.b/c;id", "-p", "a b", "a..b", "x".repeat(600)))
            assertFalse(v, ShellArg.esApp(v))
    }

    @Test fun `un shell de verdad devuelve el texto tal cual`() {
        for (v in listOf("x';echo COLADO;'", "\$(id)", "`id`", "a\nb", "''", "https://x.y/?a=1&b='2'")) {
            val p = ProcessBuilder("sh", "-c", "printf %s " + ShellArg.comillas(v)).start()
            assertEquals(v, p.inputStream.bufferedReader().readText())
        }
    }
}
