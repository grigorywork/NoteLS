package com.notessync.app.ui.navigation

import android.content.Intent
import android.os.BadParcelableException
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import com.notessync.app.notes.SharedNoteDraft
import com.notessync.app.widget.CalendarOpenLinks
import com.notessync.app.widget.WidgetNoteLinks
import com.notessync.app.widget.WidgetNoteRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal sealed interface NavigationRequest {
    data class Widget(val note: WidgetNoteRequest) : NavigationRequest
    data class Calendar(val sequence: Long) : NavigationRequest
    data class CreateNote(val sequence: Long) : NavigationRequest
}

internal data class ShareRequest(val sequence: Long, val draft: SharedNoteDraft)

/** Hold incoming requests in memory until the app gate grants access to navigation. */
internal class MainEntryRequests : ViewModel() {
    private var sequence = 0L
    private val pendingShares = ArrayDeque<ShareRequest>()
    private val _navigation = MutableStateFlow<NavigationRequest?>(null)
    private val _share = MutableStateFlow<ShareRequest?>(null)
    val navigation = _navigation.asStateFlow()
    val share = _share.asStateFlow()

    @MainThread
    fun receive(intent: Intent): Boolean {
        if (SharedNoteDraft.handles(intent)) {
            if (pendingShares.size >= MAX_PENDING_SHARES) return false
            val draft = SharedNoteDraft.read(intent) ?: return false
            pendingShares.addLast(ShareRequest(++sequence, draft))
            _share.value = pendingShares.first()
            return true
        }

        val next = ++sequence
        val widget = try {
            WidgetNoteLinks.read(intent, next)
        } catch (_: BadParcelableException) {
            null
        } catch (_: ClassCastException) {
            null
        }
        val request = when {
            widget != null -> NavigationRequest.Widget(widget)
            CalendarOpenLinks.matches(intent) -> NavigationRequest.Calendar(next)
            WidgetNoteLinks.createsNote(intent) -> NavigationRequest.CreateNote(next)
            else -> null
        }
        if (request != null) _navigation.value = request
        return true
    }

    @MainThread
    fun finishNavigation(request: NavigationRequest) {
        if (_navigation.value === request) _navigation.value = null
    }

    @MainThread
    fun finishShare(request: ShareRequest) {
        if (pendingShares.firstOrNull() !== request) return
        pendingShares.removeFirst()
        _share.value = pendingShares.firstOrNull()
    }

    private companion object {
        const val MAX_PENDING_SHARES = 64
    }
}
