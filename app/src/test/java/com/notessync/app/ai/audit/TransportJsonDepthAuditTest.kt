package com.notessync.app.ai.audit

import android.app.Application
import com.notessync.app.ai.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

/** In-memory HTTPS substitutes only. No DNS, TLS session, provider account, key or billable call. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
class TransportJsonDepthAuditTest {
    private class Fixture(url: String, val body: ByteArray) : HttpsURLConnection(URL(url)) {
        val closed = AtomicBoolean(false)
        val sent = ByteArrayOutputStream()
        override fun connect() { error("A real network connection is forbidden in this audit") }
        override fun disconnect() { closed.set(true) }
        override fun usingProxy() = false
        override fun getOutputStream(): OutputStream = sent
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun getResponseCode() = 200
        override fun getCipherSuite() = "offline-fixture"
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }
    private suspend fun check(route: String, depth: Int, safeFailureAllowed: Boolean) {
        val unknown = "[".repeat(depth) + "0" + "]".repeat(depth)
        val root = if (route == "responses")
            "\"status\":\"completed\",\"error\":null,\"incomplete_details\":null,\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":\"Fixture output\"}]}]"
        else "\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"Fixture output\"}}]"
        val body = ("{" + root + ",\"unknown\":" + unknown + "}").toByteArray(Charsets.UTF_8)
        assertTrue(body.size < TransformLimits.RESPONSE_BYTES)
        val endpoint = when (route) {
            "responses" -> "https://api.openai.com/v1/responses"
            "groq" -> GroqQwenTransport.ENDPOINT
            else -> FreeModelsTransport.GEMINI_ENDPOINT
        }
        val call = Fixture(endpoint, body); var calls = 0
        val transport: TransformTransport = when (route) {
            "responses" -> OpenAiTransport { calls++; call }
            "groq" -> GroqQwenTransport { calls++; call }
            else -> FreeModelsTransport(AiProvider.GEMINI_FREE) { calls++; call }
        }
        val model = when (route) {
            "responses" -> "fixture-model"
            "groq" -> GroqQwenTransport.MODEL
            else -> FreeModelsTransport.GEMINI_MODEL
        }
        var value: String? = null; var escaped: Throwable? = null
        try { value = transport.transform("fixture-key", model, "Synthetic offline input", TransformMode.TEXT) }
        catch (error: Throwable) { escaped = error }
        assertEquals(1, calls); assertTrue("Connection cleanup must run even when parsing fails", call.closed.get())
        println("TRANSPORT_DEPTH route=$route bytes=${body.size} depth=$depth errorType=${escaped?.javaClass?.name} value=$value fixtureCalls=$calls disconnected=true realNetwork=false")
        if (escaped is Error) throw AssertionError("A byte bounded provider response must not escape transport as a VM Error", escaped)
        if (safeFailureAllowed && escaped is TransformException) return
        if (escaped != null) throw AssertionError("A normal completed fixture response must retain its output", escaped)
        assertEquals("Fixture output", value)
    }
    @Test fun `responses deeply nested bounded unknown field stays inside safe transport result`() = runBlocking<Unit> {
        check("responses", 20_000, true)
    }
    @Test fun `groq deeply nested bounded unknown field stays inside safe transport result`() = runBlocking<Unit> {
        check("groq", 20_000, true)
    }
    @Test fun `free route deeply nested bounded unknown field stays inside safe transport result`() = runBlocking<Unit> {
        check("free", 20_000, true)
    }
    @Test fun `responses ordinary unknown array preserves completed text`() = runBlocking<Unit> {
        check("responses", 4, false)
    }
    @Test fun `groq ordinary unknown array preserves completed text`() = runBlocking<Unit> {
        check("groq", 4, false)
    }
    @Test fun `free route ordinary unknown array preserves completed text`() = runBlocking<Unit> {
        check("free", 4, false)
    }
}
