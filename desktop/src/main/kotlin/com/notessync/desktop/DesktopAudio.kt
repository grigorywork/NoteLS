package com.notessync.desktop

import com.notessync.app.audio.AudioCapture
import com.notessync.app.audio.AudioCaptureBackend
import com.notessync.app.audio.AudioCaptureFactory
import com.notessync.app.audio.AudioDraft
import com.notessync.app.audio.AudioDraftStore
import com.notessync.app.audio.AudioStopReason
import com.notessync.app.audio.MAX_AUDIO_BYTES
import com.notessync.app.audio.MAX_AUDIO_DURATION_MILLIS
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine

internal const val AUDIO_DRAFT_DIRECTORY = "audio-drafts"
internal val audioDraftName = Regex("(capture|recording)-[0-9]+\\.wav")

internal fun desktopRecorder(library: Path, accept: suspend (Path) -> Boolean): AudioCapture {
    val directory = library.resolve(AUDIO_DRAFT_DIRECTORY)
    val drafts = object : AudioDraftStore {
        override fun create(token: String): AudioDraft {
            Files.createDirectories(directory)
            require(Files.isDirectory(directory, NOFOLLOW_LINKS))
            return AudioDraft(token, Files.createTempFile(directory, "capture-", ".wav").toString())
        }

        override fun discard(draft: AudioDraft) {
            Files.deleteIfExists(Path.of(draft.path))
        }
    }
    return AudioCapture(AudioCaptureFactory(::DesktopWavCapture), drafts, System::currentTimeMillis, commit = { draft ->
        val source = Path.of(draft.path)
        val length = Files.size(source)
        if (length !in 45..MAX_AUDIO_BYTES) return@AudioCapture false
        AudioSystem.getAudioInputStream(source.toFile()).use { require(it.frameLength > 0) }
        val pending = Files.createTempFile(directory, "recording-", ".wav")
        var saved = false
        try {
            Files.copy(source, pending, REPLACE_EXISTING)
            saved = accept(pending)
            saved
        } finally {
            if (!saved) runCatching { Files.deleteIfExists(pending) }
        }
    })
}

private class DesktopWavCapture(private val onStop: (AudioStopReason) -> Unit) : AudioCaptureBackend {
    private val open = AtomicBoolean(false)
    private var line: TargetDataLine? = null
    private var path: String? = null
    private var writer: Thread? = null

    override fun prepare(path: String) {
        this.path = path
        val captured = AudioSystem.getTargetDataLine(FORMAT)
        try {
            captured.open(FORMAT)
            line = captured
        } catch (failure: Exception) {
            captured.close()
            throw failure
        }
    }

    override fun start() {
        val recorder = checkNotNull(line)
        val output = Path.of(checkNotNull(path)).toFile()
        val maxPcm = (minOf(MAX_AUDIO_BYTES - 48, MAX_AUDIO_DURATION_MILLIS * FORMAT.sampleRate.toLong() * FORMAT.frameSize / 1000)
            / FORMAT.frameSize) * FORMAT.frameSize
        recorder.start()
        open.set(true)
        writer = Thread({
            var remaining = maxPcm
            var failed = false
            try {
                val pcm = object : InputStream() {
                    override fun read(): Int {
                        val one = ByteArray(FORMAT.frameSize)
                        return if (read(one, 0, one.size) < 0) -1 else one[0].toInt() and 0xff
                    }

                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                        if (!open.get() || remaining == 0L) return -1
                        val size = minOf(length.toLong(), remaining).toInt()
                        val frames = size - size % FORMAT.frameSize
                        if (frames == 0) return 0
                        val count = try {
                            recorder.read(bytes, offset, frames)
                        } catch (failure: Exception) {
                            if (!open.get()) return -1
                            throw failure
                        }
                        if (count <= 0) return -1
                        remaining -= count
                        return count
                    }
                }
                AudioInputStream(pcm, FORMAT, AudioSystem.NOT_SPECIFIED.toLong()).use { audio ->
                    AudioSystem.write(audio, AudioFileFormat.Type.WAVE, output)
                }
            } catch (_: Exception) {
                failed = true
            } finally {
                val spontaneous = open.getAndSet(false)
                recorder.close()
                if (spontaneous) onStop(when {
                    failed -> AudioStopReason.ERROR
                    remaining == 0L -> AudioStopReason.LIMIT
                    else -> AudioStopReason.INTERRUPTION
                })
            }
        }, "NoteLS microphone").apply { isDaemon = true; start() }
    }

    override fun stop() {
        open.set(false)
        line?.close()
        writer?.takeUnless { it === Thread.currentThread() }?.let {
            it.join(3_000)
            check(!it.isAlive) { "Audio recording could not be finalized" }
        }
    }

    override fun release() = stop()

    companion object {
        private val FORMAT = AudioFormat(16_000f, 16, 1, true, false)
    }
}
