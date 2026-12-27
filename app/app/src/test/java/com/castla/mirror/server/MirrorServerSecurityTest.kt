package com.castla.mirror.server

import com.castla.mirror.BuildConfig
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.castla.mirror.security.AccessPhrase
import fi.iki.elonen.NanoHTTPD
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = android.app.Application::class)
class MirrorServerSecurityTest {
    private lateinit var context: Context
    private lateinit var server: MirrorServer
    private val testPhrase = (0 until 8).map { "test%02d".format(it) }

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit().clear().commit()
        server = MirrorServer(context)
    }

    @After fun cleanup() { unmockkObject(AccessPhrase) }

    private fun session(path: String, headers: Map<String, String> = emptyMap(), method: NanoHTTPD.Method = NanoHTTPD.Method.GET): NanoHTTPD.IHTTPSession {
        return mockk(relaxed = true) {
            every { uri } returns path
            every { this@mockk.headers } returns headers
            every { this@mockk.method } returns method
            every { remoteIpAddress } returns "100.100.1.2"
        }
    }

    private fun status(): JSONObject = server.serve(session("/api/auth/status")).data.bufferedReader().use { JSONObject(it.readText()) }

    @Test fun configuredRemoteHttpsRequiresAConfiguredPhrase() {
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit()
            .putString("remote_https_url", "https://relay.example:8443/").commit()
        val status = status()
        assertTrue(status.getBoolean("required"))
        assertFalse(status.getBoolean("authenticated"))
        assertEquals(2, status.getInt("authVersion"))
        assertEquals(NanoHTTPD.Response.Status.UNAUTHORIZED, server.serve(session("/api/apps")).status)
        assertEquals(NanoHTTPD.Response.Status.FORBIDDEN, server.serve(session("/ws/control", wsHeaders())).status)
    }

    @Test fun unconfiguredInstallationNeverServesAnonymously() {
        val status = status()
        assertTrue(status.getBoolean("required"))
        assertFalse(status.getBoolean("authenticated"))
        assertEquals(NanoHTTPD.Response.Status.UNAUTHORIZED, server.serve(session("/api/apps")).status)
        assertEquals(NanoHTTPD.Response.Status.FORBIDDEN, server.serve(session("/ws/video", wsHeaders())).status)
    }

    @Test fun voiceboxOnlyModeHidesTheLauncherAndInstalledApps() {
        val prex = MirrorServer(context, voiceboxOnly = true)
        val html = prex.serve(session("/")).data.bufferedReader().use { it.readText() }
        assertTrue(html.contains("window.PREX_VOICEBOX_ONLY=true"))
        assertTrue(html.indexOf("PREX_VOICEBOX_ONLY") < html.indexOf("js/main.js"))
        assertFalse(server.serve(session("/")).data.bufferedReader().use { it.readText() }.contains("PREX_VOICEBOX_ONLY"))
        // Even an authenticated viewer must not learn which apps the phone has.
        // serveHttp runs after authentication; call it directly to model a logged-in viewer.
        val serveHttp = MirrorServer::class.java.getDeclaredMethod("serveHttp", NanoHTTPD.IHTTPSession::class.java)
            .apply { isAccessible = true }
        fun authed(path: String) = (serveHttp.invoke(prex, session(path)) as NanoHTTPD.Response).status
        assertEquals(NanoHTTPD.Response.Status.NOT_FOUND, authed("/api/apps"))
        assertEquals(NanoHTTPD.Response.Status.NOT_FOUND, authed("/api/icon/com.example"))
    }

    @Test fun cloudflareClientIpIsTrustedOnlyFromLoopback() {
        val cf = mapOf("cf-connecting-ip" to "203.0.113.7")
        assertEquals("203.0.113.7", MirrorServer.clientKeyFor("127.0.0.1", cf))
        assertEquals("203.0.113.7", MirrorServer.clientKeyFor("::1", cf))
        assertEquals("100.100.1.2", MirrorServer.clientKeyFor("100.100.1.2", cf))
        assertEquals("127.0.0.1", MirrorServer.clientKeyFor("127.0.0.1", mapOf("cf-connecting-ip" to "a b;c")))
    }

    @Test fun servedPageUsesTheBuildVersionForAllVisibleLabels() {
        val html = server.serve(session("/")).data.bufferedReader().use { it.readText() }
        val versions = Regex("PREX ([0-9]+\\.[0-9]+(?:\\.[0-9]+)?(?:-[0-9A-Za-z.-]+)?)").findAll(html)
            .map { it.groupValues[1] }
            .toSet()

        assertEquals(setOf(BuildConfig.VERSION_NAME), versions)
        assertFalse(html.contains("__PREX_VERSION__"))
        assertFalse(html.contains("PREX 1.1.15"))
    }

    @Test fun unknownUpgradePathDoesNotFallBackToVideo() {
        assertEquals(NanoHTTPD.Response.Status.NOT_FOUND, server.serve(session("/unknown", wsHeaders())).status)
        assertEquals(NanoHTTPD.Response.Status.NOT_FOUND, server.serve(session("/ws/video-extra", wsHeaders())).status)
    }

    @Test fun oversizedMissingAndChunkedBodyLengthsAreRejectedBeforeParsing() {
        for (headers in listOf(
            mapOf("content-length" to "4097"),
            emptyMap(),
            mapOf("content-length" to "20", "transfer-encoding" to "chunked"),
            mapOf("content-length" to "-1")
        )) {
            val request = session("/api/auth/verify", headers, NanoHTTPD.Method.POST)
            val response = server.serve(request)
            assertTrue(response.status.requestStatus in 400..499)
            verify(exactly = 0) { request.parseBody(any()) }
        }
    }

    @Test fun forgedCloudflareHeadersCannotEvadeSharedSocketRateLimit() {
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit()
            .putString("web_access_phrase_encrypted", "configured-test-placeholder").commit()
        val statuses = (0 until 6).map { index ->
            val request = session("/api/auth/verify", mapOf(
                "content-length" to "2", "content-type" to "application/json", "cf-connecting-ip" to "192.0.2.$index"
            ), NanoHTTPD.Method.POST)
            every { request.parseBody(any()) } answers { firstArg<MutableMap<String, String>>()["postData"] = "{}" }
            server.serve(request).status
        }
        assertEquals(List(5) { NanoHTTPD.Response.Status.UNAUTHORIZED }, statuses.take(5))
        assertEquals(NanoHTTPD.Response.Status.TOO_MANY_REQUESTS, statuses.last())
    }

    @Test fun secureSessionUnlocksApisAndOnlySameOriginWebsocketsThenRevokesOnRotation() {
        configureTestPhrase()
        assertEquals(NanoHTTPD.Response.Status.UNAUTHORIZED, server.serve(session("/api/icon?pkg=test")).status)
        val challenge = challengeJson()
        val verified = verifyAnswers(challenge.getString("id"))
        assertEquals(NanoHTTPD.Response.Status.OK, verified.status)
        val cookie = verified.getHeader("Set-Cookie")
        assertTrue(cookie.contains("HttpOnly"))
        assertTrue(cookie.contains("SameSite=Strict"))
        assertTrue(cookie.endsWith("; Secure"))
        val cookieHeader = mapOf("cookie" to cookie.substringBefore(';'))
        val authenticated = server.serve(session("/api/auth/status", cookieHeader)).data.bufferedReader().use { JSONObject(it.readText()) }
        assertTrue(authenticated.getBoolean("authenticated"))
        assertEquals(101, server.serve(session("/ws/control", wsHeaders() + cookieHeader)).status.requestStatus)
        assertEquals(NanoHTTPD.Response.Status.FORBIDDEN,
            server.serve(session("/ws/control", wsHeaders() + cookieHeader + ("host" to "100.64.1.2:9090"))).status)
        assertEquals(NanoHTTPD.Response.Status.FORBIDDEN,
            server.serve(session("/ws/control", wsHeaders() + cookieHeader + ("origin" to "https://elsewhere.example"))).status)
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit()
            .putString("web_access_phrase_encrypted", "rotated-test-placeholder").commit()
        assertFalse(server.isWebSessionValid(session("/", cookieHeader)))
    }

    @Test fun challengeCannotBeReplayedOrUsedAfterPhraseRotation() {
        configureTestPhrase()
        val original = challengeJson().getString("id")
        assertEquals(NanoHTTPD.Response.Status.OK, verifyAnswers(original).status)
        assertEquals(NanoHTTPD.Response.Status.UNAUTHORIZED, verifyAnswers(original).status)
        val beforeRotation = challengeJson().getString("id")
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit()
            .putString("web_access_phrase_encrypted", "rotated-test-placeholder").commit()
        assertEquals(NanoHTTPD.Response.Status.UNAUTHORIZED, verifyAnswers(beforeRotation).status)
    }

    private fun configureTestPhrase() {
        context.getSharedPreferences("castla_settings", Context.MODE_PRIVATE).edit()
            .putString("web_access_phrase_encrypted", "configured-test-placeholder").commit()
        mockkObject(AccessPhrase)
        every { AccessPhrase.read(any()) } returns testPhrase
        every { AccessPhrase.challengeWordPool() } returns (0 until 32).map { "test%02d".format(it) }
    }

    private fun challengeJson() = server.serve(session("/api/auth/challenge")).data.bufferedReader().use { JSONObject(it.readText()) }

    private fun verifyAnswers(id: String): NanoHTTPD.Response {
        val body = JSONObject().put("id", id).put("answers", org.json.JSONArray(testPhrase)).toString()
        val request = session("/api/auth/verify", mapOf(
            "content-length" to body.toByteArray(Charsets.UTF_8).size.toString(),
            "content-type" to "application/json", "x-forwarded-proto" to "https"
        ), NanoHTTPD.Method.POST)
        every { request.parseBody(any()) } answers { firstArg<MutableMap<String, String>>()["postData"] = body }
        return server.serve(request)
    }

    private fun wsHeaders() = mapOf("upgrade" to "websocket", "connection" to "Upgrade", "host" to "relay.example:8443",
        "origin" to "https://relay.example:8443", "sec-websocket-version" to "13", "sec-websocket-key" to "dGhlIHNhbXBsZSBub25jZQ==")
}
