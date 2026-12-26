package com.example.service

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.example.R
import com.example.data.local.FloatInputDatabase
import com.example.data.local.SentHistoryEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.HistoryRepository
import com.example.domain.DeliveryMethod
import com.example.domain.FloatingPadSize
import com.example.domain.InsertMode
import com.example.domain.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class FloatInputAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var historyRepository: HistoryRepository
    private lateinit var preferencesRepository: UserPreferencesRepository
    private lateinit var clipboardManager: ClipboardManager
    private lateinit var overlayController: FloatingOverlayController

    private var currentPrefs: UserPreferences = UserPreferences()
    private var currentHistory: List<SentHistoryEntity> = emptyList()

    private var cachedTargetNode: AccessibilityNodeInfo? = null
    private var cachedTargetLabel: String? = null
    private var isSensitiveBlocked: Boolean = false
    private var dismissedForCurrentImeSession: Boolean = false
    private var previewModeActive: Boolean = false
    private var lastImeVisible: Boolean = false

    private val reshowReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reshowOverlay()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        val db = FloatInputDatabase.getInstance(applicationContext)
        historyRepository = HistoryRepository(db.sentHistoryDao())
        preferencesRepository = UserPreferencesRepository(applicationContext)
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        overlayController = FloatingOverlayController(
            context = this,
            onSendClicked = { text -> handleOverlaySend(text) },
            onPasteClicked = { readClipboardText() },
            onCycleSizeClicked = { cyclePadSize() },
            onUserDismissed = {
                previewModeActive = false
                dismissedForCurrentImeSession = true
                overlayController.hide()
            }
        )

        registerReceiver(
            reshowReceiver,
            IntentFilter(ACTION_RESHOW),
            Context.RECEIVER_NOT_EXPORTED
        )
        postReshowNotification()

        OverlayServiceState.setServiceRunning(true)
        OverlayServiceState.refreshPermissions(applicationContext)

        serviceScope.launch {
            preferencesRepository.preferencesFlow.collectLatest { prefs ->
                currentPrefs = prefs
                overlayController.updatePadSize(prefs.padSize)
                if (!prefs.systemOverlayEnabled && !previewModeActive) {
                    overlayController.hide()
                }
            }
        }

        serviceScope.launch {
            historyRepository.historyFlow.collectLatest { items ->
                currentHistory = items
                overlayController.updateHistory(items)
            }
        }

        serviceScope.launch {
            OverlayServiceState.commands.collectLatest { command ->
                when (command) {
                    OverlayCommand.ShowPreview -> showPreviewOverlay()
                    OverlayCommand.HideOverlay -> {
                        previewModeActive = false
                        overlayController.hide()
                    }
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // Protected apps (e.g. PayPay) refuse to run while any non-allowlisted
        // accessibility service is enabled. Step aside automatically when one
        // comes to the foreground; re-enabling is a manual settings action.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.packageName?.toString() in AUTO_PAUSE_PACKAGES
        ) {
            autoPauseForProtectedApp()
            return
        }

        // Always update sensitive/target state when external focus or windows change
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                evaluateSystemState(event)
            }
        }
    }

    override fun onInterrupt() {
        overlayController.hide()
    }

    override fun onDestroy() {
        super.onDestroy()
        recycleCachedTarget()
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
        runCatching { unregisterReceiver(reshowReceiver) }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(NOTIFICATION_ID)
        OverlayServiceState.setServiceRunning(false)
        serviceScope.cancel()
    }

    private fun evaluateSystemState(event: AccessibilityEvent) {
        val imeHeight = detectImeHeightPx()
        val isImeVisible = imeHeight > 0
        val ownAppForeground = isOwnAppForeground()

        // Reset dismissal once keyboard hides
        if (!isImeVisible && lastImeVisible) {
            dismissedForCurrentImeSession = false
        }
        lastImeVisible = isImeVisible

        // Inspect external focused node only when we are not actively typing inside our own overlay
        if (!overlayController.isEditingInOverlay && !ownAppForeground) {
            inspectExternalTarget(event)
        }

        // If sensitive field detected, immediately suppress overlay and block processing
        if (isSensitiveBlocked) {
            previewModeActive = false
            overlayController.hide()
            return
        }

        // If our own app is in the foreground, let the in-app Compose FloatingInputPad handle input
        // unless the user explicitly tapped "システムオーバーレイを試す"
        if (ownAppForeground && !previewModeActive) {
            overlayController.hide()
            return
        }

        if (previewModeActive) {
            if (Settings.canDrawOverlays(this)) {
                overlayController.updateImeHeight(imeHeight)
                overlayController.updateTarget(cachedTargetLabel)
            }
            return
        }

        val shouldShow = currentPrefs.systemOverlayEnabled &&
            currentPrefs.autoShowOnKeyboard &&
            isImeVisible &&
            !dismissedForCurrentImeSession &&
            Settings.canDrawOverlays(this)

        if (shouldShow) {
            overlayController.show(
                targetLabel = cachedTargetLabel,
                padSize = currentPrefs.padSize,
                history = currentHistory,
                imeHeightPx = imeHeight,
                focusImmediately = false,
                startExpanded = false
            )
        } else if (!isImeVisible && !overlayController.isEditingInOverlay) {
            overlayController.hide()
        } else if (overlayController.isShowing) {
            overlayController.updateImeHeight(imeHeight)
            overlayController.updateTarget(cachedTargetLabel)
        }
    }

    private fun inspectExternalTarget(event: AccessibilityEvent) {
        val source = runCatching { event.source }.getOrNull()
        val focusedNode = findExternalFocusedNode() ?: source?.takeIf {
            it.packageName?.toString() != packageName && it.isFocused
        }

        if (source != null && source !== focusedNode) {
            @Suppress("DEPRECATION")
            runCatching { source.recycle() }
        }

        if (focusedNode == null) {
            // Keep existing valid cached node if IME just popped up without firing new view focus
            val existing = cachedTargetNode
            if (existing != null && runCatching { existing.refresh() }.getOrDefault(false)) {
                if (SensitiveFieldDetector.isSensitiveNode(existing)) {
                    markSensitiveBlocked()
                    return
                }
                if (existing.isEditable) {
                    isSensitiveBlocked = false
                    OverlayServiceState.updateTargetState(cachedTargetLabel, sensitiveBlocked = false)
                    return
                }
            }
            clearNonSensitiveTarget()
            return
        }

        // Sensitive check FIRST before reading or caching anything
        if (SensitiveFieldDetector.isSensitiveNode(focusedNode)) {
            @Suppress("DEPRECATION")
            runCatching { focusedNode.recycle() }
            markSensitiveBlocked()
            return
        }

        if (focusedNode.isEditable) {
            val label = buildTargetLabel(focusedNode)
            recycleCachedTarget()
            cachedTargetNode = focusedNode
            cachedTargetLabel = label
            isSensitiveBlocked = false
            OverlayServiceState.updateTargetState(label, sensitiveBlocked = false)
        } else {
            @Suppress("DEPRECATION")
            runCatching { focusedNode.recycle() }
            clearNonSensitiveTarget()
        }
    }

    private fun markSensitiveBlocked() {
        recycleCachedTarget()
        cachedTargetLabel = null
        isSensitiveBlocked = true
        OverlayServiceState.updateTargetState(null, sensitiveBlocked = true)
    }

    private fun clearNonSensitiveTarget() {
        recycleCachedTarget()
        cachedTargetLabel = null
        isSensitiveBlocked = false
        OverlayServiceState.updateTargetState(null, sensitiveBlocked = false)
    }

    private fun handleOverlaySend(rawText: String) {
        val text = rawText.trimEnd()
        if (text.isBlank()) return

        // Strict guard: never process or save sensitive/password context
        if (isSensitiveBlocked) {
            Toast.makeText(this, R.string.sensitive_blocked_notice, Toast.LENGTH_SHORT).show()
            overlayController.clearDraft()
            overlayController.hide()
            return
        }

        // Release overlay focus first so target window can accept input actions cleanly
        overlayController.releaseFocusForTargetInjection()

        mainHandler.postDelayed({
            performInsertionOrClipboardFallback(text)
        }, 70L)
    }

    private fun performInsertionOrClipboardFallback(text: String) {
        val targetNode = resolveFreshEditableTarget()

        // Final sensitive check immediately before touching node or saving to Room history
        if (targetNode != null && SensitiveFieldDetector.isSensitiveNode(targetNode)) {
            if (targetNode !== cachedTargetNode) {
                @Suppress("DEPRECATION")
                runCatching { targetNode.recycle() }
            }
            markSensitiveBlocked()
            Toast.makeText(this, R.string.sensitive_blocked_notice, Toast.LENGTH_SHORT).show()
            overlayController.clearDraft()
            overlayController.hide()
            return
        }

        var insertedSuccessfully = false
        val targetLabel = cachedTargetLabel ?: targetNode?.let { buildTargetLabel(it) }

        if (targetNode != null && targetNode.isEditable) {
            val existingText = extractExistingText(targetNode)
            val (newText, newCursor) = computeMergedText(
                existing = existingText,
                incoming = text,
                selStart = targetNode.textSelectionStart,
                selEnd = targetNode.textSelectionEnd,
                mode = currentPrefs.insertMode
            )

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            insertedSuccessfully = runCatching {
                targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }.getOrDefault(false)

            if (insertedSuccessfully && newCursor >= 0) {
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor)
                }
                runCatching {
                    targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                }
            }

            if (targetNode !== cachedTargetNode) {
                @Suppress("DEPRECATION")
                runCatching { targetNode.recycle() }
            }
        }

        if (insertedSuccessfully) {
            val resolvedLabel = targetLabel ?: getString(R.string.nav_workspace)
            serviceScope.launch {
                historyRepository.recordSentText(
                    content = text,
                    deliveryMethod = DeliveryMethod.INSERTED,
                    targetLabel = resolvedLabel
                )
            }
            if (currentPrefs.autoClearAfterSend) {
                overlayController.clearDraft()
            }
            Toast.makeText(
                this,
                getString(R.string.feedback_inserted, resolvedLabel),
                Toast.LENGTH_SHORT
            ).show()
        } else {
            // Fallback to system clipboard when input area cannot be detected or refuses ACTION_SET_TEXT
            val clip = ClipData.newPlainText(getString(R.string.app_name), text)
            clipboardManager.setPrimaryClip(clip)

            val clipLabel = getString(R.string.history_badge_clipboard)
            serviceScope.launch {
                historyRepository.recordSentText(
                    content = text,
                    deliveryMethod = DeliveryMethod.CLIPBOARD,
                    targetLabel = clipLabel
                )
            }
            if (currentPrefs.autoClearAfterSend) {
                overlayController.clearDraft()
            }
            Toast.makeText(this, R.string.feedback_clipboard, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveFreshEditableTarget(): AccessibilityNodeInfo? {
        val cached = cachedTargetNode
        if (cached != null) {
            val refreshed = runCatching { cached.refresh() }.getOrDefault(false)
            if (refreshed && cached.isEditable && cached.packageName?.toString() != packageName) {
                return cached
            }
        }
        return findExternalFocusedNode()?.takeIf { it.isEditable }
    }

    private fun findExternalFocusedNode(): AccessibilityNodeInfo? {
        // 1. Query global input focus
        val globalFocused = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (globalFocused != null) {
            if (globalFocused.packageName?.toString() != packageName) {
                return globalFocused
            }
            @Suppress("DEPRECATION")
            runCatching { globalFocused.recycle() }
        }

        // 2. Scan active application windows excluding our own package
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        for (window in currentWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString()
            if (pkg == packageName) {
                @Suppress("DEPRECATION")
                runCatching { root.recycle() }
                continue
            }
            val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
            if (focused != null) {
                return focused
            }
        }
        return null
    }

    private fun detectImeHeightPx(): Int {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        val rect = Rect()
        for (window in currentWindows) {
            if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                window.getBoundsInScreen(rect)
                if (rect.height() > 0) {
                    return rect.height()
                }
            }
        }
        return 0
    }

    private fun isOwnAppForeground(): Boolean {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        val topAppWindow = currentWindows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
            ?: return false

        val root = runCatching { topAppWindow.root }.getOrNull() ?: return false
        val pkg = root.packageName?.toString()
        @Suppress("DEPRECATION")
        runCatching { root.recycle() }
        return pkg == packageName
    }

    private fun extractExistingText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        val text = node.text?.toString().orEmpty()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val hint = node.hintText?.toString()
            if (!hint.isNullOrEmpty() && text == hint) {
                return ""
            }
        }
        return text
    }

    private fun computeMergedText(
        existing: String,
        incoming: String,
        selStart: Int,
        selEnd: Int,
        mode: InsertMode
    ): Pair<String, Int> {
        return when (mode) {
            InsertMode.REPLACE -> incoming to incoming.length
            InsertMode.APPEND -> {
                val merged = if (existing.isEmpty()) incoming else "$existing\n$incoming"
                merged to merged.length
            }
            InsertMode.CURSOR -> {
                if (selStart in 0..existing.length && selEnd in 0..existing.length) {
                    val start = minOf(selStart, selEnd)
                    val end = maxOf(selStart, selEnd)
                    val merged = buildString {
                        append(existing.substring(0, start))
                        append(incoming)
                        append(existing.substring(end))
                    }
                    merged to (start + incoming.length)
                } else {
                    val merged = existing + incoming
                    merged to merged.length
                }
            }
        }
    }

    private fun buildTargetLabel(node: AccessibilityNodeInfo): String {
        val pkg = node.packageName?.toString().orEmpty()
        val appName = if (pkg.isNotEmpty()) {
            runCatching {
                val appInfo = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(appInfo).toString()
            }.getOrDefault(pkg)
        } else {
            ""
        }

        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else {
            ""
        }.ifEmpty {
            node.contentDescription?.toString()?.trim().orEmpty()
        }

        val cleanHint = hint.take(18)
        return when {
            appName.isNotEmpty() && cleanHint.isNotEmpty() && cleanHint != appName -> "$appName · $cleanHint"
            appName.isNotEmpty() -> appName
            cleanHint.isNotEmpty() -> cleanHint
            else -> getString(R.string.nav_workspace)
        }
    }

    private fun postReshowNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "フロート入力",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "ボタン再表示用の常駐通知" }
            )
        }
        val reshowIntent = PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_RESHOW).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("フロート入力")
            .setContentText("✎ボタンを消したときは「再表示」で呼び戻せます")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(
                Notification.Action.Builder(null, "再表示", reshowIntent).build()
            )
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun autoPauseForProtectedApp() {
        overlayController.hide()
        val settingsIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("フロート入力を一時停止しました")
            .setContentText("PayPayの制限を避けるため自動でOFFにしました。再開はタップして設定から")
            .setContentIntent(settingsIntent)
            .setAutoCancel(true)
            .build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { manager.notify(PAUSE_NOTIFICATION_ID, notification) }
        Toast.makeText(
            this,
            "PayPayのためフロート入力を一時停止しました",
            Toast.LENGTH_SHORT
        ).show()
        disableSelf()
    }

    private fun reshowOverlay() {
        dismissedForCurrentImeSession = false
        if (isSensitiveBlocked || !Settings.canDrawOverlays(this)) return
        overlayController.show(
            targetLabel = cachedTargetLabel,
            padSize = currentPrefs.padSize,
            history = currentHistory,
            imeHeightPx = detectImeHeightPx(),
            focusImmediately = false,
            startExpanded = false
        )
    }

    private fun showPreviewOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.system_overlay_need_permission_toast, Toast.LENGTH_SHORT).show()
            return
        }
        previewModeActive = true
        dismissedForCurrentImeSession = false
        overlayController.show(
            targetLabel = cachedTargetLabel,
            padSize = currentPrefs.padSize,
            history = currentHistory,
            imeHeightPx = detectImeHeightPx(),
            focusImmediately = true,
            startExpanded = true
        )
    }

    private fun readClipboardText(): String? {
        val clip = clipboardManager.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(this)?.toString()
    }

    private fun cyclePadSize() {
        val next = when (currentPrefs.padSize) {
            FloatingPadSize.COMPACT -> FloatingPadSize.STANDARD
            FloatingPadSize.STANDARD -> FloatingPadSize.TALL
            FloatingPadSize.TALL -> FloatingPadSize.COMPACT
        }
        serviceScope.launch {
            preferencesRepository.setPadSize(next)
        }
    }

    private fun recycleCachedTarget() {
        cachedTargetNode?.let { node ->
            @Suppress("DEPRECATION")
            runCatching { node.recycle() }
        }
        cachedTargetNode = null
    }

    companion object {
        private const val ACTION_RESHOW = "com.example.floatinput.ACTION_RESHOW"
        private const val CHANNEL_ID = "float_input_reshow"
        private const val NOTIFICATION_ID = 4201
        private const val PAUSE_NOTIFICATION_ID = 4202
        private val AUTO_PAUSE_PACKAGES = setOf(
            "jp.ne.paypay.android.app"
        )
    }
}
