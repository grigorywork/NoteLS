package com.notessync.app.ui.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.notessync.app.i18n.uiText
import com.notessync.app.notes.search.*
import com.notessync.app.notes.text.TextFormatting
import com.notessync.app.ui.notes.NoteEditorViewModel
import com.notessync.app.ui.notes.text.FormattedTextTransformation
import com.notessync.app.ui.notes.text.formattedPreview
import com.notessync.app.ui.notes.text.searchDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Screen-owned, transient state. Never changes the editor's selection, typing group, history or storage. */
@Stable
internal class EditorFindState {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var matchCase by mutableStateOf(false)
        private set
    var index by mutableIntStateOf(0)
        private set
    var navigation by mutableIntStateOf(0)
        private set
    var generation by mutableIntStateOf(0)
        private set
    var owner by mutableStateOf<String?>(null)
        private set
    fun start(identity: String = "") { if (!open) { owner = identity; open = true; generation++ } }
    fun close() { open = false; owner = null; query = ""; matchCase = false; index = 0; generation++ }
    fun query(value: String) { query = NoteTextSearch.boundedQuery(value); index = 0 }
    fun toggleCase() { matchCase = !matchCase; index = 0 }
    fun move(delta: Int, count: Int) {
        if (count > 0) { index = Math.floorMod(index.coerceIn(0, count - 1) + delta, count); navigation++ }
    }
}

internal data class EditorFindInput(val identity: String, val generation: Int, val content: String,
    val formatting: TextFormatting, val preview: Boolean, val hideCompleted: Boolean, val query: String, val matchCase: Boolean)
internal data class EditorFindOutput(val input: EditorFindInput, val text: String, val matches: TextMatches)
internal data class EditorFindPresentation(val output: EditorFindOutput?, val index: Int, val navigation: Int) {
    val ranges get() = output?.matches?.ranges.orEmpty()
    val selected get() = ranges.getOrNull(index.coerceAtLeast(0))
}

@Composable
internal fun rememberEditorFind(viewModel: NoteEditorViewModel, state: EditorFindState, readable: Boolean,
    hideCompleted: Boolean): EditorFindPresentation {
    val input = if (state.open && readable) EditorFindInput(viewModel.editorIdentity, state.generation,
        viewModel.contentField.text, viewModel.formatting, viewModel.previewMode, hideCompleted, state.query, state.matchCase) else null
    // Query/case changes reuse the immutable displayed document. Rendering a large formatted note
    // belongs to the document key, not to each keystroke of the query.
    val document = input?.takeIf { it.query.isNotEmpty() }?.copy(query = "", matchCase = false)
    var rendered by remember(viewModel) { mutableStateOf<Pair<EditorFindInput, SearchDocument>?>(null) }
    var completed by remember(viewModel) { mutableStateOf<EditorFindOutput?>(null) }
    LaunchedEffect(document) {
        rendered = null
        if (document != null) {
            rendered = withContext(Dispatchers.Default) {
                coroutineContext.ensureActive()
                // Each document job owns its transformation cache; no UI/worker mutable cache sharing.
                val displayed = if (document.preview) formattedPreview(document.content, document.formatting, document.hideCompleted)
                    else FormattedTextTransformation(document.formatting).filter(AnnotatedString(document.content)).text
                coroutineContext.ensureActive()
                document to searchDocument(displayed)
            }
        }
    }
    val displayed = rendered?.takeIf { it.first == document }?.second
    LaunchedEffect(input, displayed) {
        completed = null
        if (input != null && input.query.isNotEmpty() && displayed != null) {
            completed = withContext(Dispatchers.Default) {
                val context = coroutineContext
                val matches = NoteTextSearch.find(displayed, input.query, input.matchCase) { context.ensureActive() }
                EditorFindOutput(input, displayed.text, matches)
            }
        }
    }
    // A previous job's result must disappear in this composition, before LaunchedEffect cancels/replaces it.
    val current = completed?.takeIf { it.input == input }
    val index = state.index.coerceIn(0, (current?.matches?.ranges?.lastIndex ?: 0).coerceAtLeast(0))
    return EditorFindPresentation(current, index, state.navigation)
}

internal fun highlightFind(text: AnnotatedString, find: EditorFindPresentation?, ordinary: androidx.compose.ui.graphics.Color,
    selected: androidx.compose.ui.graphics.Color): AnnotatedString {
    val result = find?.output ?: return text
    if (result.text != text.text) return text
    return AnnotatedString.Builder(text).apply {
        result.matches.ranges.forEachIndexed { index, range ->
            addStyle(SpanStyle(background = if (index == find.index) selected else ordinary), range.start, range.end)
        }
    }.toAnnotatedString()
}

@Composable
internal fun EditorFindBar(state: EditorFindState, find: EditorFindPresentation) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    val windowFocused = window.isWindowFocused
    var queryFocused by remember { mutableStateOf(false) }
    LaunchedEffect(state.generation) { if (state.open) focus.requestFocus() }
    // The menu's popup can still own the Android window when this field gains Compose focus.
    // Wait for both focus signals and the input-session frame; an early show() is best-effort
    // and Android can silently ignore it. These are existing focus events, not a new observer.
    LaunchedEffect(state.generation, windowFocused, queryFocused) {
        if (state.open && windowFocused && queryFocused) {
            withFrameNanos { }
            if (state.open && window.isWindowFocused && queryFocused) keyboard?.show()
        }
    }
    Surface(tonalElevation = 2.dp, modifier = Modifier.testTag("editor-find")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            OutlinedTextField(value = state.query, onValueChange = state::query, singleLine = true,
                label = { Text(uiText("Найти в тексте")) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    .onFocusChanged { queryFocused = it.isFocused }.testTag("editor-find-query"),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.move(1, find.ranges.size) }))
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                val caseLabel = if (state.matchCase) uiText("Регистр: да") else uiText("Регистр: нет")
                FilterChip(selected = state.matchCase, onClick = state::toggleCase, label = { Text("Aa") },
                    modifier = Modifier.testTag("editor-find-case").semantics { contentDescription = caseLabel })
                Spacer(Modifier.width(8.dp))
                val count = when {
                    state.query.isEmpty() -> "0 / 0"
                    find.output == null -> uiText("Поиск…")
                    find.ranges.isEmpty() -> "0 / 0"
                    else -> "${find.index + 1} / ${find.ranges.size}${if (find.output.matches.truncated) "+" else ""}"
                }
                Text(count, Modifier.weight(1f).testTag("editor-find-count"), style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = { state.move(-1, find.ranges.size) }, enabled = find.ranges.isNotEmpty()) {
                    Icon(Icons.Default.KeyboardArrowUp, uiText("Предыдущее совпадение"))
                }
                IconButton(onClick = { state.move(1, find.ranges.size) }, enabled = find.ranges.isNotEmpty()) {
                    Icon(Icons.Default.KeyboardArrowDown, uiText("Следующее совпадение"))
                }
                IconButton(onClick = state::close) { Icon(Icons.Default.Close, uiText("Закрыть поиск")) }
            }
        }
    }
}
