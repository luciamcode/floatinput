package com.example.service

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SystemOverlayStatus(
    val hasOverlayPermission: Boolean = false,
    val isAccessibilityServiceRunning: Boolean = false,
    val isOverlayCurrentlyVisible: Boolean = false,
    val activeExternalTargetLabel: String? = null,
    val isSensitiveFieldBlocked: Boolean = false
)

sealed interface OverlayCommand {
    data object ShowPreview : OverlayCommand
    data object HideOverlay : OverlayCommand
}

object OverlayServiceState {

    private val _status = MutableStateFlow(SystemOverlayStatus())
    val status: StateFlow<SystemOverlayStatus> = _status.asStateFlow()

    private val _commands = MutableSharedFlow<OverlayCommand>(extraBufferCapacity = 4)
    val commands: SharedFlow<OverlayCommand> = _commands.asSharedFlow()

    fun refreshPermissions(context: Context) {
        val canDraw = Settings.canDrawOverlays(context)
        val accessibilityEnabled = isAccessibilityEnabledInSettings(context)
        _status.update { current ->
            current.copy(
                hasOverlayPermission = canDraw,
                isAccessibilityServiceRunning = current.isAccessibilityServiceRunning || accessibilityEnabled
            )
        }
    }

    fun setServiceRunning(running: Boolean) {
        _status.update {
            it.copy(
                isAccessibilityServiceRunning = running,
                isOverlayCurrentlyVisible = if (running) it.isOverlayCurrentlyVisible else false
            )
        }
    }

    fun setOverlayVisible(visible: Boolean) {
        _status.update { it.copy(isOverlayCurrentlyVisible = visible) }
    }

    fun updateTargetState(targetLabel: String?, sensitiveBlocked: Boolean) {
        _status.update {
            it.copy(
                activeExternalTargetLabel = targetLabel,
                isSensitiveFieldBlocked = sensitiveBlocked
            )
        }
    }

    fun requestShowPreview() {
        _commands.tryEmit(OverlayCommand.ShowPreview)
    }

    fun requestHideOverlay() {
        _commands.tryEmit(OverlayCommand.HideOverlay)
    }

    fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, FloatInputAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentStr = splitter.next()
            val component = ComponentName.unflattenFromString(componentStr)
            if (component != null && component == expectedComponent) {
                return true
            }
        }
        return false
    }
}
