package com.castla.mirror.prex

import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class LocalCarPushTest {
    private class Page : WebView(RuntimeEnvironment.getApplication()) {
        var calls = 0
        var result = "false"
        override fun evaluateJavascript(script: String, callback: ValueCallback<String>?) {
            if (script.contains("window.prexLocal")) {
                calls++
                callback?.onReceiveValue(result)
            }
        }
    }

    @After fun reset() { LocalCarData.clear() }

    @Test fun sendsWhenReadyAndReplaysAfterNavigation() {
        LocalCarData.clear()
        LocalCarData.feed(ObdLinkProtocol.Frame(0x106, ByteArray(8)), System.currentTimeMillis())
        val page = Page()
        val bridge = LocalCarPush({ page })
        val main = shadowOf(Looper.getMainLooper())
        try {
            bridge.start()
            main.idle()
            assertEquals(1, page.calls)
            main.idleFor(Duration.ofMillis(450))
            assertEquals(1, page.calls)
            page.result = "true"
            main.idleFor(Duration.ofMillis(100))
            assertEquals(2, page.calls)
            main.idleFor(Duration.ofMillis(100))
            assertEquals(2, page.calls)
            bridge.pageLoaded()
            main.idleFor(Duration.ofMillis(50))
            assertEquals(3, page.calls)
        } finally {
            bridge.stop()
        }
    }
}
