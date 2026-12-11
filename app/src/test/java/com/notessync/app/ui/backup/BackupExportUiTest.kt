package com.notessync.app.ui.backup

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.notessync.app.data.backup.BackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupExportUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `picker returns selected copy after restoring saved state and clears it on cancel`() {
        val registry = Registry()
        val copy = BackupManager.LocalBackup(File("notels-auto-fixture.nlsbackup"),
            BackupManager.BackupInfo(createdAt = 1, noteCount = 0, dbVersion = 0, encrypted = true),
            exportId = "0/notels-auto-fixture.nlsbackup")
        val result = mutableListOf<Pair<Uri, String?>>()
        val destination = Uri.parse("content://backup.fixture/copy")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                val export = rememberLocalBackupExport { uri, id -> result.add(uri to id) }
                TextButton(onClick = { export(copy) }) { Text("Export") }
            }
        }

        compose.onNodeWithText("Export").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            registry.deliver(destination)
            assertEquals(listOf(destination to copy.exportId), result)
        }

        compose.onNodeWithText("Export").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            registry.deliver(null)
            assertEquals(listOf(destination to copy.exportId), result)
        }
    }

    private class Registry : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = this
        private var code: Int? = null

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
            input: I, options: ActivityOptionsCompat?) {
            code = requestCode
        }

        fun deliver(uri: Uri?) {
            assertTrue(dispatchResult(requireNotNull(code), uri))
            code = null
        }
    }
}
