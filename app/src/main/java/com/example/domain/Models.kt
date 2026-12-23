package com.example.domain

enum class DeliveryMethod {
    INSERTED,
    CLIPBOARD
}

enum class InsertMode {
    CURSOR,
    APPEND,
    REPLACE
}

enum class FloatingPadSize {
    COMPACT,
    STANDARD,
    TALL
}

enum class HistoryFilter {
    ALL,
    PINNED,
    INSERTED,
    CLIPBOARD
}

enum class AppTab {
    WORKSPACE,
    HISTORY,
    SETTINGS
}

data class UserPreferences(
    val autoShowOnKeyboard: Boolean = true,
    val autoClearAfterSend: Boolean = true,
    val insertMode: InsertMode = InsertMode.CURSOR,
    val padSize: FloatingPadSize = FloatingPadSize.STANDARD,
    val systemOverlayEnabled: Boolean = true
)
