package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.FloatInputDatabase
import com.example.data.local.SentHistoryEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.HistoryRepository
import com.example.domain.AppTab
import com.example.domain.DeliveryMethod
import com.example.domain.FloatingPadSize
import com.example.domain.HistoryFilter
import com.example.domain.InsertMode
import com.example.domain.UserPreferences
import com.example.service.OverlayServiceState
import com.example.service.SystemOverlayStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WorkspaceUiState(
    val activeTab: AppTab = AppTab.WORKSPACE,
    val floatingDraft: TextFieldValue = TextFieldValue(""),
    val isFloatingPadOpen: Boolean = false,
    val historySearchQuery: String = "",
    val historyFilter: HistoryFilter = HistoryFilter.ALL,
    val focusFloatingPadTrigger: Long = 0L
)

sealed interface UiEvent {
    data class ShowFeedback(val message: String, val isClipboardFallback: Boolean = false) : UiEvent
    data class ShareText(val text: String) : UiEvent
}

class FloatInputViewModel(application: Application) : AndroidViewModel(application) {

    private val database = FloatInputDatabase.getInstance(application)
    private val historyRepository = HistoryRepository(database.sentHistoryDao())
    private val preferencesRepository = UserPreferencesRepository(application)
    private val clipboardManager =
        application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    val systemOverlayStatus: StateFlow<SystemOverlayStatus> = OverlayServiceState.status

    init {
        OverlayServiceState.refreshPermissions(application)
    }

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = UserPreferences()
        )

    val allHistory: StateFlow<List<SentHistoryEntity>> = historyRepository.historyFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val filteredHistory: StateFlow<List<SentHistoryEntity>> = combine(
        allHistory,
        _uiState
    ) { items, state ->
        val query = state.historySearchQuery.trim()
        items.filter { item ->
            val matchesFilter = when (state.historyFilter) {
                HistoryFilter.ALL -> true
                HistoryFilter.PINNED -> item.isPinned
                HistoryFilter.INSERTED -> item.deliveryMethod == DeliveryMethod.INSERTED.name
                HistoryFilter.CLIPBOARD -> item.deliveryMethod == DeliveryMethod.CLIPBOARD.name
            }
            val matchesQuery = query.isEmpty() ||
                item.content.contains(query, ignoreCase = true) ||
                item.targetLabel.contains(query, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun onKeyboardVisibilityChanged(isVisible: Boolean) {
        if (isVisible && preferences.value.autoShowOnKeyboard && _uiState.value.activeTab == AppTab.WORKSPACE) {
            _uiState.update { it.copy(isFloatingPadOpen = true) }
        }
    }

    fun openFloatingPad(requestFocus: Boolean = true) {
        _uiState.update {
            it.copy(
                activeTab = AppTab.WORKSPACE,
                isFloatingPadOpen = true,
                focusFloatingPadTrigger = if (requestFocus) System.currentTimeMillis() else it.focusFloatingPadTrigger
            )
        }
    }

    fun closeFloatingPad() {
        _uiState.update { it.copy(isFloatingPadOpen = false) }
    }

    fun updateFloatingDraft(value: TextFieldValue) {
        _uiState.update { it.copy(floatingDraft = value) }
    }

    fun clearFloatingDraft() {
        _uiState.update { it.copy(floatingDraft = TextFieldValue("")) }
    }

    fun pasteFromClipboardIntoDraft() {
        val clip = clipboardManager.primaryClip ?: return
        if (clip.itemCount <= 0) return
        val pasted = clip.getItemAt(0).coerceToText(getApplication())?.toString().orEmpty()
        if (pasted.isEmpty()) return

        _uiState.update { state ->
            state.copy(floatingDraft = insertAtSelection(state.floatingDraft, pasted))
        }
    }

    fun copyTextToClipboard(text: String, feedbackMessage: String? = null) {
        if (text.isBlank()) return
        val clip = ClipData.newPlainText(getApplication<Application>().getString(R.string.app_name), text)
        clipboardManager.setPrimaryClip(clip)
        val msg = feedbackMessage ?: getApplication<Application>().getString(R.string.feedback_copied_manual)
        _events.tryEmit(UiEvent.ShowFeedback(msg, isClipboardFallback = true))
    }

    fun sendCurrentDraft() {
        val text = _uiState.value.floatingDraft.text
        if (text.isBlank()) return
        sendToClipboardAndRecordHistory(text = text, clearDraftIfConfigured = true)
    }

    fun resendFromHistory(item: SentHistoryEntity) {
        sendToClipboardAndRecordHistory(text = item.content, clearDraftIfConfigured = false)
    }

    fun loadFromHistoryIntoDraft(item: SentHistoryEntity) {
        val text = item.content
        _uiState.update { state ->
            state.copy(
                activeTab = AppTab.WORKSPACE,
                floatingDraft = TextFieldValue(
                    text = text,
                    selection = TextRange(text.length)
                ),
                isFloatingPadOpen = true,
                focusFloatingPadTrigger = System.currentTimeMillis()
            )
        }
        _events.tryEmit(
            UiEvent.ShowFeedback(
                getApplication<Application>().getString(R.string.feedback_loaded_from_history)
            )
        )
    }

    fun handleIncomingExternalText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                activeTab = AppTab.WORKSPACE,
                floatingDraft = TextFieldValue(
                    text = cleaned,
                    selection = TextRange(cleaned.length)
                ),
                isFloatingPadOpen = true,
                focusFloatingPadTrigger = System.currentTimeMillis()
            )
        }
        _events.tryEmit(
            UiEvent.ShowFeedback(
                getApplication<Application>().getString(R.string.feedback_received_external)
            )
        )
    }

    fun shareCurrentDraft() {
        val text = _uiState.value.floatingDraft.text.trim()
        if (text.isEmpty()) return
        _events.tryEmit(UiEvent.ShareText(text))
    }

    fun updateHistorySearchQuery(query: String) {
        _uiState.update { it.copy(historySearchQuery = query) }
    }

    fun updateHistoryFilter(filter: HistoryFilter) {
        _uiState.update { it.copy(historyFilter = filter) }
    }

    fun togglePin(item: SentHistoryEntity) {
        viewModelScope.launch {
            historyRepository.togglePin(item.id, item.isPinned)
        }
    }

    fun deleteHistoryItem(item: SentHistoryEntity) {
        viewModelScope.launch {
            historyRepository.deleteById(item.id)
            _events.tryEmit(
                UiEvent.ShowFeedback(
                    getApplication<Application>().getString(R.string.feedback_history_deleted)
                )
            )
        }
    }

    fun clearUnpinnedHistory() {
        viewModelScope.launch {
            historyRepository.clearUnpinned()
            _events.tryEmit(
                UiEvent.ShowFeedback(
                    getApplication<Application>().getString(R.string.feedback_history_cleared)
                )
            )
        }
    }

    fun setAutoShowOnKeyboard(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoShowOnKeyboard(enabled) }
    }

    fun setAutoClearAfterSend(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoClearAfterSend(enabled) }
    }

    fun setInsertMode(mode: InsertMode) {
        viewModelScope.launch { preferencesRepository.setInsertMode(mode) }
    }

    fun setPadSize(size: FloatingPadSize) {
        viewModelScope.launch { preferencesRepository.setPadSize(size) }
    }

    fun setSystemOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setSystemOverlayEnabled(enabled) }
    }

    fun refreshSystemPermissions() {
        OverlayServiceState.refreshPermissions(getApplication())
    }

    fun requestSystemOverlayPreview() {
        val app = getApplication<Application>()
        OverlayServiceState.refreshPermissions(app)
        val status = OverlayServiceState.status.value
        when {
            !status.hasOverlayPermission -> {
                _events.tryEmit(
                    UiEvent.ShowFeedback(app.getString(R.string.system_overlay_need_permission_toast))
                )
            }
            !status.isAccessibilityServiceRunning -> {
                _events.tryEmit(
                    UiEvent.ShowFeedback(app.getString(R.string.system_overlay_need_accessibility_toast))
                )
            }
            else -> {
                OverlayServiceState.requestShowPreview()
            }
        }
    }

    fun hideSystemOverlay() {
        OverlayServiceState.requestHideOverlay()
    }

    fun cyclePadSize() {
        val next = when (preferences.value.padSize) {
            FloatingPadSize.COMPACT -> FloatingPadSize.STANDARD
            FloatingPadSize.STANDARD -> FloatingPadSize.TALL
            FloatingPadSize.TALL -> FloatingPadSize.COMPACT
        }
        setPadSize(next)
    }

    private fun sendToClipboardAndRecordHistory(text: String, clearDraftIfConfigured: Boolean) {
        val app = getApplication<Application>()
        val prefs = preferences.value
        val clip = ClipData.newPlainText(app.getString(R.string.app_name), text)
        clipboardManager.setPrimaryClip(clip)

        if (clearDraftIfConfigured && prefs.autoClearAfterSend) {
            _uiState.update { it.copy(floatingDraft = TextFieldValue("")) }
        }

        val clipLabel = app.getString(R.string.history_badge_clipboard)
        viewModelScope.launch {
            historyRepository.recordSentText(
                content = text,
                deliveryMethod = DeliveryMethod.CLIPBOARD,
                targetLabel = clipLabel
            )
        }
        _events.tryEmit(
            UiEvent.ShowFeedback(
                message = app.getString(R.string.feedback_copied_manual),
                isClipboardFallback = true
            )
        )
    }

    private fun insertAtSelection(current: TextFieldValue, incoming: String): TextFieldValue {
        val text = current.text
        val start = current.selection.min.coerceIn(0, text.length)
        val end = current.selection.max.coerceIn(0, text.length)
        val updated = buildString {
            append(text.substring(0, start))
            append(incoming)
            append(text.substring(end))
        }
        val newCursor = start + incoming.length
        return TextFieldValue(text = updated, selection = TextRange(newCursor))
    }
}
