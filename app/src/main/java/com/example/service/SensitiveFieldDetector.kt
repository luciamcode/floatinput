package com.example.service

import android.os.Build
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Detects password, PIN, OTP, payment, and other sensitive input fields so they are strictly
 * excluded from floating overlay display, text injection, and local history persistence.
 */
object SensitiveFieldDetector {

    private val sensitiveKeywords = listOf(
        "password",
        "passwd",
        "passcode",
        "passphrase",
        "pin_code",
        "pincode",
        "otp",
        "one-time",
        "onetime",
        "2fa",
        "mfa",
        "totp",
        "verification code",
        "auth code",
        "security code",
        "cvv",
        "cvc",
        "credit card",
        "card number",
        "secret",
        "private key",
        "seed phrase",
        "recovery phrase",
        "パスワード",
        "暗証番号",
        "認証コード",
        "確認コード",
        "ワンタイム",
        "セキュリティコード",
        "カード番号",
        "クレジットカード",
        "秘密鍵",
        "パスコード",
        "合言葉"
    )

    private val sensitiveWordBoundaries = listOf(
        Regex("(?i)(^|[^a-z])(pin|pwd|cvv|cvc|otp|ssn)([^a-z]|$)")
    )

    fun isSensitiveNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false

        // 1. Standard Android password flag
        if (node.isPassword) return true

        // 2. Android InputType password variations
        if (isPasswordInputType(node.inputType)) return true

        // 3. Node metadata: viewIdResourceName, hintText, contentDescription, paneTitle
        if (hasSensitiveMetadata(node)) return true

        // 4. Inspect direct parent wrapper (e.g. TextInputLayout holding hint/description)
        val parent = runCatching { node.parent }.getOrNull()
        if (parent != null) {
            try {
                if (parent.isPassword || hasSensitiveMetadata(parent)) {
                    return true
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { parent.recycle() }
            }
        }

        // 5. Inspect labeledBy node (e.g. TextView label associated with this input field)
        val labelNode = runCatching { node.labeledBy }.getOrNull()
        if (labelNode != null) {
            try {
                val labelText = labelNode.text?.toString().orEmpty()
                if (containsSensitiveKeyword(labelText) || hasSensitiveMetadata(labelNode)) {
                    return true
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { labelNode.recycle() }
            }
        }

        return false
    }

    private fun isPasswordInputType(inputType: Int): Boolean {
        if (inputType == InputType.TYPE_NULL) return false
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        return when (inputClass) {
            InputType.TYPE_CLASS_TEXT -> {
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            }
            InputType.TYPE_CLASS_NUMBER -> {
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            else -> false
        }
    }

    private fun hasSensitiveMetadata(node: AccessibilityNodeInfo): Boolean {
        val candidates = buildList {
            node.viewIdResourceName?.let { add(it) }
            node.contentDescription?.toString()?.let { add(it) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.hintText?.toString()?.let { add(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                node.paneTitle?.toString()?.let { add(it) }
                node.tooltipText?.toString()?.let { add(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.stateDescription?.toString()?.let { add(it) }
            }
        }
        return candidates.any { containsSensitiveKeyword(it) }
    }

    fun containsSensitiveKeyword(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val lower = raw.lowercase()
        if (sensitiveKeywords.any { lower.contains(it) }) return true
        return sensitiveWordBoundaries.any { it.containsMatchIn(lower) }
    }
}
