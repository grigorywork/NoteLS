package com.notessync.app.sync.audit

import android.app.Application
import com.notessync.app.sync.crypto.SessionCrypto
import com.notessync.app.sync.protocol.FrameTransport
import com.notessync.app.sync.protocol.SyncMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.serialization.SerializationException
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Offline authenticated frames; synthetic keys only, no socket, peer account or signing key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class, manifest = Config.NONE)
class SyncJsonDepthAuditTest {
    private fun scenario(leading: Boolean, depth: Int, mayRefuse: Boolean) {
        val expected = SyncMessage.Hello(deviceId = "00000000-0000-4000-8000-000000000017", deviceName = "Synthetic offline peer")
        val base = SyncMessage.encode(expected).toString(Charsets.UTF_8)
        val extra = "[".repeat(depth) + "0" + "]".repeat(depth)
        val text = if (leading) "{\"unknown\":" + extra + "," + base.substring(1)
            else base.dropLast(1) + ",\"unknown\":" + extra + "}"
        val payload = text.toByteArray(Charsets.UTF_8)
        assertTrue(payload.size < 64 * 1024)
        val secret = ByteArray(32) { 17 } // Disposable protocol fixture, not a real peer/signing credential.
        val header = ByteBuffer.allocate(FrameTransport.HEADER_BYTES).put(FrameTransport.KIND_MESSAGE)
            .putInt(payload.size + SessionCrypto.OVERHEAD).array()
        val encrypted = SessionCrypto.derive(secret, true).encrypt(payload, header)
        assertArrayEquals("The offline authenticated input must decrypt exactly before parser testing", payload,
            SessionCrypto.derive(secret, false).decrypt(encrypted, header))
        val reader = FrameTransport(ByteArrayInputStream(header + encrypted), ByteArrayOutputStream(), SessionCrypto.derive(secret, false))
        val position = if (leading) "before-type" else "after-type"
        var result: FrameTransport.Frame? = null
        var refusal: Exception? = null
        try { result = reader.readFrame() }
        catch (error: StackOverflowError) {
            println("SYNC_JSON_DEPTH api=${android.os.Build.VERSION.SDK_INT} position=$position depth=$depth bytes=${payload.size} authenticatedExact=true outcome=STACK_OVERFLOW")
            throw AssertionError("A bounded authenticated sync message must not escape as StackOverflowError", error)
        }
        catch (error: Exception) {
            assertTrue("A bounded JSON refusal must be a normal decode/validation error", error is SerializationException || error is IllegalArgumentException)
            refusal = error
        }
        if (!mayRefuse) assertNull("Ordinary unknown-field compatibility must remain", refusal)
        if (refusal == null) assertEquals(FrameTransport.Frame.Message(expected), result)
        assertEquals((FrameTransport.HEADER_BYTES + encrypted.size).toLong(), reader.bytesReceived.get())
        println("SYNC_JSON_DEPTH api=${android.os.Build.VERSION.SDK_INT} position=$position depth=$depth bytes=${payload.size} authenticatedExact=true outcome=${if (refusal == null) "DECODED" else "SAFE_REFUSAL"}")
    }

    @Test fun `deep unknown array before discriminator is decoded or safely refused`() { scenario(true, 20_000, true) }
    @Test fun `deep unknown array after discriminator is decoded or safely refused`() { scenario(false, 20_000, true) }
    @Test fun `ordinary unknown field before discriminator remains compatible`() { scenario(true, 3, false) }
    @Test fun `ordinary unknown field after discriminator remains compatible`() { scenario(false, 3, false) }
}
