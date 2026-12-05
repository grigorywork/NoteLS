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

    @Test fun `a blank share or file-only clip does not create a text draft`() {
        val blank = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, " \n")
        val file = Intent(Intent.ACTION_SEND).setType("text/plain").apply {
            clipData = ClipData.newRawUri("File", Uri.parse("content://example.test/document"))
        }
        assertNull(SharedNoteDraft.read(blank))
        assertNull(SharedNoteDraft.read(file))
    }
}
