package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveFieldDetectorTest {

    @Test
    fun `detects English and Japanese sensitive field hints`() {
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("Password"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("current_password_input"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("Enter 6-digit OTP"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("PIN"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("CVV"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("パスワードを入力"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("暗証番号"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("ワンタイム認証コード"))
        assertTrue(SensitiveFieldDetector.containsSensitiveKeyword("クレジットカード番号"))
    }

    @Test
    fun `does not false positive normal text input hints`() {
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("メッセージを入力"))
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("Search messages"))
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("Subject"))
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("Shopping list"))
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("pinned_notes"))
        assertFalse(SensitiveFieldDetector.containsSensitiveKeyword("shipping_address"))
    }
}
