package com.notessync.app.notes

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SharedNoteDraftTest {
    @Test fun `selected text is copied as plain text with its whitespace intact`() {
        val selection = "  Выделение\nс эмодзи 😀  "
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, SpannableString(selection))
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        assertEquals(SharedNoteDraft(selection), SharedNoteDraft.read(intent))
    }

    @Test fun `plain text in a clip is a fallback for the shared body`() {
        val link = "https://example.test/страница"
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Article")
            .apply { clipData = ClipData.newPlainText("Link", link) }
        assertEquals(SharedNoteDraft(link, "Article"), SharedNoteDraft.read(intent))
    }

    @Test fun `a blank share is ignored but a file-only clip creates a draft`() {
        val blank = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, " \n")
        val source = Uri.parse("content://example.test/document")
        val file = Intent(Intent.ACTION_SEND).setType("text/plain").apply {
            clipData = ClipData.newRawUri("File", source)
        }
        assertNull(SharedNoteDraft.read(blank))
        assertEquals(SharedNoteDraft("", files = listOf(source)), SharedNoteDraft.read(file))
    }

    @Test fun `a multiple share keeps its caption and imports each distinct content uri once`() {
        val audio = Uri.parse("content://example.test/recording.m4a")
        val picture = Uri.parse("content://example.test/picture.jpg")
        val document = Uri.parse("content://example.test/document.pdf")
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(audio, picture, audio))
            .putExtra(Intent.EXTRA_TEXT, "Материалы встречи")
            .putExtra(Intent.EXTRA_SUBJECT, "Встреча")
            .apply {
                clipData = ClipData.newRawUri("Picture", picture).also { it.addItem(ClipData.Item(document)) }
            }
        assertEquals(SharedNoteDraft("Материалы встречи", "Встреча", listOf(audio, picture, document)),
            SharedNoteDraft.read(share))
    }

    @Test fun `file scheme and network streams are not accepted as attachments`() {
        for (uri in listOf(Uri.parse("file:///somewhere/document.pdf"), Uri.parse("https://example.test/document.pdf"))) {
            val intent = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
            assertNull(SharedNoteDraft.read(intent))
        }
    }
}
