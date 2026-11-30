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
class TransportJsonDialectDepthAuditTest {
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
    private suspend fun check(route: String, depth: Int, syntax: String) {
        val unknown = "[".repeat(depth) + "0" + "]".repeat(depth)
        val root = if (route == "responses")
            "\"status\":\"completed\",\"error\":null,\"incomplete_details\":null,\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":\"Fixture output\"}]}]"
        else "\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"Fixture output\"}}]"
        // Every non-standard lexical family is a separate JUnit case. One failure cannot
        // skip another family. These fake responses contain no provider/network data.
        val dialectRoot = root.replace(34.toChar(), 39.toChar())
        val payload = when (syntax) {
            "single" -> "{'guard':'\"','unknown':" + unknown + ",'finish':'\"'," + dialectRoot + "}"
            "block" -> "{/*\"*/unknown:" + unknown + ",/*\"*/" + root + "}"
            "bare" -> "{guard\":" + unknown + ",finish\":0," + root + "}"
            "line" -> "{#\"\nunknown:" + unknown + ",\n#\"\n" + root + "}"
            else -> error("Unknown offline fixture syntax")
        }
        val body = payload.toByteArray(Charsets.UTF_8)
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
        println("TRANSPORT_DIALECT_DEPTH api=${org.robolectric.RuntimeEnvironment.getApiLevel()} syntax=$syntax route=$route bytes=${body.size} depth=$depth errorType=${escaped?.javaClass?.name} value=$value fixtureCalls=$calls disconnected=true realNetwork=false")
        if (escaped is Error) throw AssertionError("A byte bounded provider response must not escape transport as a VM Error", escaped)
        if (escaped is TransformException) return
        if (escaped != null) throw AssertionError("A normal completed fixture response must retain its output", escaped)
        assertEquals("Fixture output", value)
    }
    @Test fun `responses deep single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 20_000, "single")
    }
    @Test fun `responses shallow single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 4, "single")
    }
    @Test fun `responses deep block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 20_000, "block")
    }
    @Test fun `responses shallow block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 4, "block")
    }
    @Test fun `responses deep bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 20_000, "bare")
    }
    @Test fun `responses shallow bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 4, "bare")
    }
    @Test fun `responses deep line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 20_000, "line")
    }
    @Test fun `responses shallow line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("responses", 4, "line")
    }
    @Test fun `groq deep single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 20_000, "single")
    }
    @Test fun `groq shallow single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 4, "single")
    }
    @Test fun `groq deep block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 20_000, "block")
    }
    @Test fun `groq shallow block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 4, "block")
    }
    @Test fun `groq deep bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 20_000, "bare")
    }
    @Test fun `groq shallow bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 4, "bare")
    }
    @Test fun `groq deep line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 20_000, "line")
    }
    @Test fun `groq shallow line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("groq", 4, "line")
    }
    @Test fun `free deep single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 20_000, "single")
    }
    @Test fun `free shallow single dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 4, "single")
    }
    @Test fun `free deep block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 20_000, "block")
    }
    @Test fun `free shallow block dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 4, "block")
    }
    @Test fun `free deep bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 20_000, "bare")
    }
    @Test fun `free shallow bare dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 4, "bare")
    }
    @Test fun `free deep line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 20_000, "line")
    }
    @Test fun `free shallow line dialect stays inside safe transport boundary`() = runBlocking<Unit> {
        check("free", 4, "line")
    }
}
