package com.notessync.app.ui.screens

import com.notessync.app.ui.editor.*
import com.notessync.app.i18n.uiText
import com.notessync.app.audio.*
import com.notessync.app.ui.notes.audio.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.notessync.app.notes.history.EditorField
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.notessync.app.data.local.entity.AttachmentEntity
import com.notessync.app.reminders.ReminderScheduler
import com.notessync.app.settings.SettingsRepository
import com.notessync.app.ui.theme.LocalGlassTheme
import com.notessync.app.ui.theme.overlayContainerColor
import com.notessync.app.settings.FormattingBarPosition
import com.notessync.app.ui.calendar.CalendarOccurrence
import com.notessync.app.ui.notes.EditorMessage
import com.notessync.app.ui.notes.EditorScaffold
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.notes.files.InlineNoteFile
import com.notessync.app.ui.notes.noteBackground
import com.notessync.app.ui.notes.color
import com.notessync.appearance.NoteBackgroundPreset
import com.notessync.app.ui.notes.photos.InlineNotePhoto
import com.notessync.app.ui.notes.tables.InlineNoteTable
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NoteEditorScreen(
    onBack: () -> Unit,
    onDeleted: (com.notessync.app.data.local.model.NoteIdentity) -> Unit,
    viewModel: NoteEditorViewModel = viewModel(),
    onOpenCalendar: () -> Unit = {},
    imeInsets: WindowInsets = WindowInsets.ime,
    onOpenTransformSettings: () -> Unit = {},
    boardCard: Boolean = false
) {
    val scope = rememberCoroutineScope()
    val countdownDeadlineOpen = rememberSaveable(viewModel) { mutableStateOf(false) }
    val ui = remember(viewModel, countdownDeadlineOpen) { EditorUiState(countdownDeadlineOpen) }
    val selectionToolbar = ui.selectionToolbar
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val titleFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    var pendingTextFocus by remember(viewModel) { mutableStateOf<EditorField?>(null) }
    var pendingTableFocus by remember(viewModel) { mutableStateOf<Pair<String, Long>?>(null) }
    val scroll = rememberLazyListState()

    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val notebooks by viewModel.notebooks.collectAsStateWithLifecycle()
    val captureState by viewModel.audioCapture.state.collectAsStateWithLifecycle()
    val audioPlaying by remember(viewModel) { viewModel.audioPlayback.state.map { it.active }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = false)
    val noteId = viewModel.currentNoteId
    val (photos, otherAttachments) = remember(attachments, noteId) {
        attachments.filter { it.noteId == noteId }.partition { it.mimeType.startsWith("image/", ignoreCase = true) }
    }
    val (audios, files) = remember(otherAttachments) {
        otherAttachments.partition { it.mimeType.startsWith("audio/", ignoreCase = true) }
    }
    val textIndex by rememberUpdatedState(photos.size + 2)
    suspend fun revealText() {
        if (scroll.layoutInfo.visibleItemsInfo.none { it.key == "text" }) {
            scroll.scrollToItem(textIndex)
        }
    }

    val settingsState by remember { SettingsRepository.get(context).state }.collectAsStateWithLifecycle()
    // Revocation is event-only and must also invalidate an editor retained in a stopped OS task.
    val protection by com.notessync.app.security.ProtectionSession.state.collectAsState()
    val editorVisible = viewModel.editorVisible(protection)
    val currentEditor = rememberUpdatedState(viewModel)
    var findForeground by remember(viewModel) { mutableStateOf(true) }
    val findReadable = findForeground && (!ui.find.open || ui.find.owner == viewModel.editorIdentity) &&
        viewModel.editorReadable(protection)
    val find = rememberEditorFind(viewModel, ui.find, findReadable,
        settingsState.completedStyle == com.notessync.app.settings.CompletedStyle.HIDE)
    LaunchedEffect(findReadable, ui.modalOpen) {
        if ((!findReadable || ui.modalOpen) && ui.find.open) ui.find.close()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { findForeground = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { findForeground = false; ui.find.close() }

    // Этап 32: голосовой ввод.
    var voiceState by remember(viewModel) { mutableStateOf(com.notessync.app.voice.VoiceState.IDLE) }
    var voiceClosing by remember(viewModel) { mutableStateOf(false) }
    var focusAfterVoice by remember(viewModel) { mutableStateOf(false) }
    var voicePartial by remember(viewModel) { mutableStateOf("") }
    var voiceStructureAtStart by remember(viewModel) { mutableStateOf(settingsState.voiceStructure) }
    var permissionPending by remember(viewModel) { mutableStateOf(false) }
    val currentVoiceEngine = rememberUpdatedState(settingsState.voiceEngine)
    val currentVoiceControl = rememberUpdatedState(settingsState.voiceControl)
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val currentVoiceLanguage = rememberUpdatedState(settingsState.voiceLanguage)
    val voiceManager = remember(viewModel, context, lifecycle) {
        com.notessync.app.voice.VoiceInputManager(context,
            object : com.notessync.app.voice.VoiceInputManager.Listener {
                override fun onState(state: com.notessync.app.voice.VoiceState) {
                    voiceState = state
                    if (state == com.notessync.app.voice.VoiceState.IDLE) {
                        voicePartial = ""
                        if (focusAfterVoice) scope.launch {
                            if (currentEditor.value === viewModel && ui.showVoice && !voiceClosing && !viewModel.accessDenied && !viewModel.previewMode &&
                                !viewModel.isClosing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                viewModel.editorReadable(com.notessync.app.security.ProtectionSession.state.value)) {
                                revealText()
                                pendingTextFocus = EditorField.CONTENT
                            }
                        }
                        focusAfterVoice = false
                    }
                }
                override fun onPartial(text: String) { voicePartial = text }
                override fun onFinal(text: String) {
                    if (currentEditor.value === viewModel && !voiceClosing && !ui.modalOpen && !ui.find.open && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        viewModel.insertVoiceText(text, voiceStructureAtStart)
                        // A confirmed phrase is not the end of a hold/toggle gesture.
                        // Keep the same panel and pointer target; do not move focus mid-dictation.
                    }
                }
                override fun onError(message: String) {
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }
            }, languageTag = { currentVoiceLanguage.value.languageTag() })
    }
    DisposableEffect(voiceManager) { onDispose {
        voiceManager.cancel(); viewModel.audioCapture.finish(); viewModel.audioPlayback.stop()
    } }
    LaunchedEffect(settingsState.audioRecording) { if (!settingsState.audioRecording) viewModel.audioCapture.finish() }
    LaunchedEffect(captureState.token, captureState.message) {
        captureState.message?.let {
            snackbarHostState.showSnackbar(captureMessage(it))
            viewModel.audioCapture.clearMessage(captureState.token)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.audioCapture.finish()
        viewModel.audioPlayback.stop()
        voiceManager.cancel()
        voicePartial = ""
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionPending = false
        scope.launch {
            snackbarHostState.showSnackbar(if (!granted) uiText("Без разрешения на микрофон голосовой ввод недоступен")
                else if (currentVoiceControl.value == com.notessync.app.settings.VoiceControl.HOLD)
                    uiText("Разрешение получено. Снова удерживайте микрофон для диктовки.")
                else uiText("Разрешение получено. Нажмите микрофон ещё раз."))
        }
    }
    fun finishVoiceInput() {
        focusAfterVoice = true
        voiceManager.finish()
        if (voiceState == com.notessync.app.voice.VoiceState.IDLE) focusAfterVoice = false
    }
    fun startVoiceInput() {
        if (!viewModel.editorReadable(com.notessync.app.security.ProtectionSession.state.value) || viewModel.previewMode || ui.find.open || voiceClosing || captureState.busy || audioPlaying) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || permissionPending) return
        val engine = currentVoiceEngine.value
        if (!voiceManager.isAvailable(engine)) {
            scope.launch { snackbarHostState.showSnackbar(voiceManager.unavailableMessage(engine)) }
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voiceStructureAtStart = settingsState.voiceStructure
            voiceManager.start(engine)
        } else {
            permissionPending = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(viewModel.previewMode, viewModel.accessDenied, viewModel.isClosing, ui.modalOpen, ui.find.open) {
        if (viewModel.previewMode || viewModel.accessDenied || viewModel.isClosing || ui.modalOpen || ui.find.open) voiceManager.cancel()
    }
    LaunchedEffect(editorVisible, viewModel.isReady) {
        if (viewModel.isReady && !editorVisible) {
            focusAfterVoice = false
            pendingTextFocus = null
            pendingTableFocus = null
            ui.closePrivatePanels()
            voiceManager.cancel(); voicePartial = ""
            viewModel.audioCapture.cancel(); viewModel.audioPlayback.stop()
        }
    }

    var audioPermissionPending by remember { mutableStateOf(false) }
    val audioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        audioPermissionPending = false
        scope.launch { snackbarHostState.showSnackbar(if (granted) uiText("Разрешение получено. Снова выберите запись аудио.")
            else uiText("Без разрешения на микрофон запись аудио недоступна.")) }
    }
    fun startAudioRecording() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || voiceClosing || permissionPending || audioPermissionPending || captureState.busy) return
        voiceManager.cancel()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) viewModel.startAudioRecording()
        else { audioPermissionPending = true; audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(viewModel::attach) }
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::attachFile) }
    var pendingFileCopyId by rememberSaveable { mutableStateOf<String?>(null) }
    val fileCopyPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val attachmentId = pendingFileCopyId
        pendingFileCopyId = null
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && attachmentId != null && uri != null) {
            scope.launch {
                val saved = viewModel.saveFileCopy(attachmentId, uri)
                val message = uiText(if (saved) "Копия сохранена" else "Не удалось сохранить копию файла")
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        com.notessync.app.ui.notes.photos.CameraCaptureContract()
    ) { viewModel.finishCameraCapture(it) }
    fun startCamera() {
        scope.launch {
            val uri = viewModel.prepareCameraCapture() ?: return@launch
            try { cameraLauncher.launch(uri) }
            catch (_: Exception) {
                viewModel.finishCameraCapture(false)
                snackbarHostState.showSnackbar(uiText("Не удалось открыть камеру. Выберите фото из галереи."))
            }
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else scope.launch { snackbarHostState.showSnackbar(uiText("Для съёмки разрешите доступ к камере в настройках приложения.")) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && ReminderScheduler.canNotify(context)) {
            ui.showReminderMenu = true
        } else {
            viewModel.reportReminderNotificationsDisabled()
        }
    }

    fun openReminderMenu() {
        when {
            ReminderScheduler.canNotify(context) -> ui.showReminderMenu = true
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED -> {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> viewModel.reportReminderNotificationsDisabled()
        }
    }

    LaunchedEffect(viewModel.accessDenied) {
        if (viewModel.accessDenied) onBack()
    }
    LaunchedEffect(viewModel.message) {
        val current = viewModel.message ?: return@LaunchedEffect
        val text = when (current) {
            EditorMessage.SUBTASK_LIMIT -> uiText("Достигнут предел подзадач или их текста.")
            EditorMessage.DRAWING_LIMIT -> uiText("Достигнут предел рисунка. Удалите часть штрихов или начните другой рисунок.")
            EditorMessage.DRAWING_CHANGED -> uiText("Рисунок изменён на другом устройстве. Сохраните изменения и откройте заметку снова.")
            EditorMessage.TABLE_LIMIT -> uiText("Достигнут предел таблиц или текста ячейки.")
            EditorMessage.SAVE_CONFLICT -> uiText("Заметка изменена в другом окне или на другом устройстве. Ваши правки остались в редакторе.")
            EditorMessage.SAVE_FAILED -> uiText("Не удалось сохранить заметку. Повторите попытку.")
            EditorMessage.HISTORY_LIMIT -> uiText("Изменение слишком велико для истории. Текст сохранён в редакторе.")
            EditorMessage.FORMATTING_LIMIT -> uiText("Достигнут предел оформления. Текст сохранён; используйте более крупные выделения.")
            EditorMessage.CAMERA_FAILED -> uiText("Не удалось подготовить фото с камеры. Попробуйте ещё раз.")
            EditorMessage.PHOTO_TOO_LARGE -> uiText("Фото больше 10 МБ. Выберите изображение меньшего размера.")
            EditorMessage.PHOTO_SIZE_FAILED -> uiText("Не удалось сохранить размер фото. Повторите попытку.")
            EditorMessage.PHOTO_IMPORT_FAILED -> uiText("Не удалось прикрепить фото. Попробуйте другое изображение.")
            EditorMessage.FILE_TOO_LARGE -> uiText("Файл должен быть меньше 100 МБ.")
            EditorMessage.FILE_IMPORT_FAILED -> uiText("Не удалось прикрепить файл. Проверьте доступ к файлу и свободное место.")
            EditorMessage.REMINDER_IN_PAST -> uiText("Выберите время напоминания в будущем.")
            EditorMessage.REMINDER_NOTIFICATIONS_DISABLED ->
                uiText("Уведомления выключены. Разрешите их, чтобы видеть напоминания.")
            EditorMessage.REMINDER_SCHEDULE_FAILED ->
                uiText("Не удалось установить напоминание. Попробуйте ещё раз.")
        }
        val notificationsDisabled = current == EditorMessage.REMINDER_NOTIFICATIONS_DISABLED
        val result = snackbarHostState.showSnackbar(
            message = text,
            actionLabel = if (notificationsDisabled) uiText("Настройки") else null,
            duration = if (notificationsDisabled) SnackbarDuration.Long else SnackbarDuration.Short
        )
        if (notificationsDisabled && result == SnackbarResult.ActionPerformed) {
            openNotificationSettings(context)
        }
        viewModel.clearMessage()
    }

    fun exit() {
        voiceManager.cancel()
        val audioSaved = viewModel.audioCapture.finish()
        viewModel.audioPlayback.stop()
        viewModel.cancelFileImport()
        if (viewModel.isClosing || viewModel.isPhotoBusy) return
        voiceClosing = true
        scope.launch {
            if (!audioSaved.await()) { voiceClosing = false; return@launch }
            // Сначала принудительное сохранение (снимает гонку автосохранения),
            // потом удаление пустой черновой заметки.
            if (viewModel.flushOnExit()) onBack() else voiceClosing = false
        }
    }
    fun deleteNote() {
        ui.showDeleteDialog = false
        voiceClosing = true
        viewModel.cancelFileImport()
        voiceManager.cancel()
        val discardedAudio = viewModel.audioCapture.cancel()
        viewModel.audioPlayback.stop()
        scope.launch {
            try {
                discardedAudio.await()
                val id = viewModel.deleteNow()
                onDeleted(viewModel.noteIdentity.copy(id = id))
            } finally { voiceClosing = false }
        }
    }
    BackHandler {
        if (ui.popup != null) ui.dismissMenus()
        else if (ui.find.open) ui.find.close()
        else if (selectionToolbar.status == androidx.compose.ui.platform.TextToolbarStatus.Shown) selectionToolbar.hide()
        else if (ui.showVoice) { voiceManager.cancel(); ui.showVoice = false }
        else exit()
    }
    LaunchedEffect(ui.popup) {
        if (ui.popup != null && ui.formatPopup?.anchor != com.notessync.app.ui.notes.text.FormatAnchor.CONTEXT) selectionToolbar.hide()
    }
    LaunchedEffect(ui.modalOpen) { selectionToolbar.hide() }
    val historyKeys = Modifier.onPreviewKeyEvent {
        if (!viewModel.historyEnabled || !it.isCtrlPressed || it.type != KeyEventType.KeyDown) false
        else when (it.key) {
            Key.Z -> { if (it.isShiftPressed) viewModel.redo() else viewModel.undo(); true }
            Key.Y -> { viewModel.redo(); true }
            Key.V, Key.X -> { viewModel.prepareClipboardEdit(); false }
            else -> false
        }
    }

    if (!editorVisible) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                TopAppBar(title = { Text(uiText(if (viewModel.isReady) "Запись недоступна" else "Загрузка…"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = { exit() }) {
                        Icon(if (boardCard) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            uiText(if (boardCard) "Закрыть карточку" else "Назад"))
                    } })
            }
        }
        return
    }
    if (ui.showTransform && settingsState.aiEnabled && !viewModel.accessDenied) {
        com.notessync.app.ai.EditorTransformDialog(viewModel, SettingsRepository.get(context), onOpenSettings = {
            scope.launch { if (viewModel.saveNow(force = true)) onOpenTransformSettings() }
        }) { ui.showTransform = false }
    }
    // Читаем выделение внутри самих topBar/bottomBar: иначе каждый ввод символа
    // пересобирал бы весь экран заметки (важно после этапа 78).
    fun formattingAllowed(): Boolean = !ui.find.open && !ui.showVoice && (viewModel.contentField.selection.collapsed ||
        (selectionToolbar.status != androidx.compose.ui.platform.TextToolbarStatus.Shown &&
            ui.formatPopup?.anchor != com.notessync.app.ui.notes.text.FormatAnchor.CONTEXT))
    fun voiceIdle(): Boolean = voiceState == com.notessync.app.voice.VoiceState.IDLE
    val formattingOnTop = boardCard || settingsState.formattingBarPosition == FormattingBarPosition.TOP
    var boardToolsExpanded by rememberSaveable { mutableStateOf(false) }
    val onRecordAudioAction: () -> Unit = { startAudioRecording() }
    val onGalleryAction: () -> Unit = {
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val onAttachFileAction: () -> Unit = {
        val opened = try {
            documentPicker.launch(arrayOf("*/*"))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!opened) Toast.makeText(context, uiText("Не удалось открыть список файлов"), Toast.LENGTH_SHORT).show()
    }
    fun openFile(attachment: AttachmentEntity) {
        scope.launch {
            val opened = try {
                val intent = viewModel.openFile(attachment)
                if (intent != null && viewModel.editorReadable(com.notessync.app.security.ProtectionSession.state.value)) {
                    context.startActivity(intent)
                    true
                } else false
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (!opened) Toast.makeText(context, uiText("Не удалось открыть файл"), Toast.LENGTH_SHORT).show()
        }
    }
    fun selectFileCopyDestination(attachment: AttachmentEntity) {
        if (pendingFileCopyId != null || !viewModel.editorReadable(com.notessync.app.security.ProtectionSession.state.value)) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = attachment.mimeType
            putExtra(Intent.EXTRA_TITLE, attachment.displayName?.takeIf { it.isNotBlank() } ?: uiText("Файл"))
        }
        pendingFileCopyId = attachment.syncId
        val opened = try {
            fileCopyPicker.launch(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!opened) {
            pendingFileCopyId = null
            Toast.makeText(context, uiText("Не удалось сохранить копию файла"), Toast.LENGTH_SHORT).show()
        }
    }
    val onCameraAction: () -> Unit = {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }
    val onReminderAction: () -> Unit = { openReminderMenu() }
    val tableEntries = if (settingsState.showTables) viewModel.tables?.blocks.orEmpty() else emptyList()
    val activeTable = ui.activeTable?.takeIf { id -> tableEntries.any { it.id == id } } ?: tableEntries.firstOrNull()?.id
    val imeVisible = imeInsets.getBottom(LocalDensity.current) > 0
    val editable = viewModel.isReady && !viewModel.isClosing && !viewModel.previewMode
    suspend fun revealTable(id: String): Boolean {
        ui.activeTable = id
        withFrameNanos { }
        val index = viewModel.tables?.blocks?.indexOfFirst { it.id == id } ?: -1
        if (index >= 0) scroll.scrollToItem(textIndex + 1 + index)
        return index >= 0
    }
    val selectTable: (String) -> Unit = { id ->
        pendingTableFocus = null
        scope.launch { revealTable(id) }
    }
    LaunchedEffect(viewModel.historyRestoreVersion, editable, settingsState.showTables) {
        pendingTableFocus = null
        if (!editable) pendingTextFocus = null
        val version = viewModel.historyRestoreVersion
        if (version > 0 && editable) {
            when (val field = viewModel.editorField) {
                EditorField.TABLE -> if (settingsState.showTables) {
                    viewModel.focusedTableCell?.let { cell ->
                        if (revealTable(cell.tableId)) pendingTableFocus = cell.tableId to version
                    }
                }
                EditorField.TITLE -> if (boardCard) titleFocus.requestFocus() else {
                    revealText()
                    pendingTextFocus = field
                }
                EditorField.CONTENT -> {
                    revealText()
                    pendingTextFocus = field
                }
            }
        }
    }
    EditorScaffold(
        imeInsets = imeInsets,
        containerColor = MaterialTheme.colorScheme.background.let { background ->
            val dark = LocalGlassTheme.current.dark
            val base = if (boardCard && viewModel.isTask)
                com.notessync.app.ui.board.boardTint(viewModel.taskColor, background, strength = .12f) else background
            if (viewModel.isTask) NoteBackgroundPreset.forKey(viewModel.noteColor)?.color(dark) ?: base
            else noteBackground(viewModel.noteColor, base, dark)
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                val voiceEnabled = viewModel.isReady && !viewModel.isClosing && !viewModel.accessDenied &&
                    !viewModel.previewMode && !voiceClosing && !captureState.busy && !audioPlaying
                EditorTopBar(viewModel, ui, settingsState, onExit = { if (ui.find.open) ui.find.close() else exit() }, onCalendar = {
                    voiceManager.cancel()
                    scope.launch { if (viewModel.saveNow()) onOpenCalendar() }
                }, voiceEnabled = voiceEnabled, onVoice = { ui.find.close(); ui.showVoice = true },
                    onFormattingPanelChange = { SettingsRepository.get(context).setFormattingBarPosition(it) },
                    transformIdle = voiceIdle() && !voiceClosing && !captureState.busy && !audioPlaying,
                    onFind = {
                        // Invalidate recognition callbacks in the click itself, before another main-loop callback or frame.
                        ui.showVoice = false; focusAfterVoice = false; voiceManager.cancel()
                        pendingTextFocus = null
                        pendingTableFocus = null
                        ui.find.start(viewModel.editorIdentity)
                        scope.launch { revealText() }
                    }, boardCard = boardCard, hasAudioAttachments = audios.isNotEmpty() || captureState.busy,
                    titleContent = if (boardCard) {
                        {
                            if (viewModel.previewMode) {
                                Text(viewModel.titleField.text.ifBlank { uiText("Без названия") },
                                    style = MaterialTheme.typography.titleLarge, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            } else EditorTitleField(viewModel, historyKeys, titleFocus, compact = true)
                        }
                    } else null)
                if (ui.find.open && findReadable) EditorFindBar(ui.find, find)
                if (ui.showVoice) EditorVoicePanel(ui, settingsState, SettingsRepository.get(context), voiceState,
                    voicePartial, voiceEnabled, onStart = { startVoiceInput() }, onFinish = { finishVoiceInput() },
                    onCancel = voiceManager::cancel, onClose = { voiceManager.cancel(); ui.showVoice = false })
                if (!ui.showMedia) AudioRecordingPanel(viewModel.audioCapture, captureState)
                if (formattingOnTop) {
                    val boardTools = if (boardCard) com.notessync.app.ui.notes.text.BoardFormattingControls(
                        expanded = boardToolsExpanded,
                        onToggle = { ui.formatPopup = null; boardToolsExpanded = !boardToolsExpanded },
                        onDraw = if (viewModel.hasDrawing) null else viewModel::addDrawing,
                        onUndo = if (viewModel.historyEnabled && viewModel.canUndo) viewModel::undo else null,
                        onRedo = if (viewModel.historyEnabled && viewModel.canRedo) viewModel::redo else null
                    ) else null
                    EditorFormattingPanel(viewModel, ui, settingsState, notebooks, "formatting-panel-top",
                        formattingAllowed(), captureState.busy, voiceClosing, onRecordAudioAction, onGalleryAction,
                        onCameraAction, onReminderAction, voiceIdle(), boardTools,
                        onAttachFile = onAttachFileAction, onTableSelected = selectTable)
                }
            }
        },
        bottomBar = {
            EditorBottomBar(viewModel, ui, settingsState, notebooks, captureState.busy, voiceClosing,
                onRecordAudio = onRecordAudioAction, onGallery = onGalleryAction, onCamera = onCameraAction,
                onReminder = onReminderAction, onAttachFile = onAttachFileAction, voiceIdle = voiceIdle(),
                showFormatting = formattingAllowed(), panelOnTop = formattingOnTop,
                showDates = !imeVisible, onTableSelected = selectTable)
        }
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            val inputMinHeight = when {
                tableEntries.isNotEmpty() || files.isNotEmpty() -> 88.dp
                boardCard -> 112.dp
                else -> (viewportHeight - 120.dp).coerceAtLeast(160.dp)
            }
            val tableHeight = (viewportHeight * .8f).coerceIn(192.dp, 460.dp)
            LazyColumn(Modifier.fillMaxSize().testTag("note-editor-content"), state = scroll) {
                // Keep the viewport at the start when attachment metadata arrives after the text.
                item("note-start") { Spacer(Modifier.height(1.dp)) }
                items(photos, key = { "photo-${it.syncId}" }) { photo ->
                    InlineNotePhoto(photo, editable, settingsState.photoResize,
                        onSave = { size, onComplete -> scope.launch { onComplete(viewModel.savePhotoSize(photo, size)) } },
                        onRemove = { viewModel.removeAttachment(photo) })
                }
                item("audio") {
                    if (viewModel.isPhotoBusy) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator(Modifier.weight(1f))
                            if (viewModel.isFileImportBusy) {
                                TextButton(onClick = viewModel::cancelFileImport) { Text(uiText("Отменить импорт")) }
                            }
                        }
                    }
                    if (!ui.showMedia) {
                        AudioAttachmentList(audios, viewModel.audioPlayback, viewModel::removeAttachment) { message ->
                            scope.launch { snackbarHostState.showSnackbar(message) }
                        }
                    }
                }
                item("text") {
                    LaunchedEffect(pendingTextFocus, editable) {
                        val field = pendingTextFocus ?: return@LaunchedEffect
                        pendingTextFocus = null
                        if (editable && !ui.find.open && viewModel.editorReadable(protection)) {
                            if (field == EditorField.TITLE) titleFocus.requestFocus() else contentFocus.requestFocus()
                        }
                    }
                    Column {
                        EditorTaskControls(viewModel, ui, settingsState, showColor = !boardCard)
                        EditorTextFields(viewModel, ui, settingsState, historyKeys, titleFocus, contentFocus,
                            captureState.busy, voiceState, voiceClosing, inputMinHeight, viewportHeight,
                            selectionToolbar, find.takeIf { ui.find.open && findReadable }, showTitle = !boardCard)
                    }
                }
                items(tableEntries, key = { "table-${it.id}" }) { table ->
                    val restore = pendingTableFocus?.takeIf { it.first == table.id }
                    InlineNoteTable(table, viewModel, tableHeight,
                        showFormatting = activeTable == table.id,
                        imeVisible = imeVisible, editable = editable, restoreVersion = restore?.second ?: 0,
                        onFocusRestored = { if (pendingTableFocus == restore) pendingTableFocus = null },
                        onSelect = { ui.activeTable = table.id },
                        modifier = if (editable) historyKeys else Modifier)
                }
                items(files, key = { "file-${it.syncId}" }) { file ->
                    InlineNoteFile(file, enabled = !viewModel.isClosing, editable = editable,
                        onOpen = { openFile(file) }, onSaveCopy = { selectFileCopyDestination(file) },
                        onRemove = { viewModel.removeAttachment(file) })
                }
                item("subtasks") { EditorSubtasks(viewModel, settingsState) }
            }
        }
    }

    EditorSelectionMenu(selectionToolbar, viewModel, ui, settingsState)
    if (ui.showMedia) {
        val container = BottomSheetDefaults.ContainerColor
        val fileCards = remember(files, photos, audios) {
            files + photos.filter { it.displayName != null } + audios.filter { it.displayName != null }
        }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { ui.showMedia = false },
            containerColor = overlayContainerColor(container, LocalGlassTheme.current.enabled), contentColor = contentColorFor(container)) {
            LazyColumn(Modifier.fillMaxWidth()) {
                item("audio") {
                    AudioRecordingPanel(viewModel.audioCapture, captureState)
                    if (audios.isEmpty() && fileCards.isEmpty()) Text(uiText("Нет вложений"), Modifier.padding(16.dp))
                    AudioAttachmentList(audios, viewModel.audioPlayback, viewModel::removeAttachment) { message ->
                        scope.launch { snackbarHostState.showSnackbar(message) }
                    }
                }
                items(fileCards, key = { "sheet-file-${it.syncId}" }) { file ->
                    InlineNoteFile(file, enabled = !viewModel.isClosing, editable = editable,
                        onOpen = { openFile(file) }, onSaveCopy = { selectFileCopyDestination(file) },
                        onRemove = { viewModel.removeAttachment(file) })
                }
            }
        }
    }
    val calendarDayAction = ui.calendarDayAction
    if (calendarDayAction != null && viewModel.canScheduleCalendar) {
        val dismissCalendar = { ui.calendarDayAction = null }
        fun applyCalendar(day: Long? = null, copies: List<CalendarOccurrence> = emptyList()) {
            if (ui.calendarBusy) return
            ui.calendarBusy = true
            dismissCalendar()
            voiceManager.cancel()
            scope.launch {
                val copied = try {
                    if (day == null) viewModel.copyToCalendar(copies)
                    else {
                        viewModel.moveToCalendarDay(day)
                        false
                    }
                } finally {
                    ui.calendarBusy = false
                }
                if (copied && viewModel.canScheduleCalendar) {
                    val message = if (copies.size == 1) uiText("Копия создана")
                        else uiText("Создано копий: %1\$s", copies.size)
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
        if (calendarDayAction == CalendarDayAction.WEEKLY) {
            EditorWeeklyCopies(viewModel.calendarDay, viewModel.calendarMinute, dismissCalendar) { applyCalendar(copies = it) }
        } else EditorCalendarDay(viewModel.calendarDay, calendarDayAction, dismissCalendar) { day ->
            if (calendarDayAction == CalendarDayAction.MOVE) applyCalendar(day = day)
            else applyCalendar(copies = listOf(CalendarOccurrence(day)))
        }
    }
    EditorDialogs(viewModel, ui, onTableAdded = selectTable, onDelete = { deleteNote() }, boardCard = boardCard)
}

private fun openNotificationSettings(context: android.content.Context) {
    val notificationSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching { context.startActivity(notificationSettings) }.onFailure {
        val appSettings = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        runCatching { context.startActivity(appSettings) }
    }
}
