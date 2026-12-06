package com.cse489.studymononai.utils

import com.cse489.studymononai.BuildConfig
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SecurityUtils {

    fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(input.trim().lowercase(Locale.US).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Compares the SHA-256 digest of the entered email against the hash stored
     * in local.properties using constant-time comparison.
     */
    fun isAdminEmail(email: String): Boolean {
        val expectedHash = BuildConfig.ADMIN_EMAIL_HASH.trim().lowercase(Locale.US)
        if (expectedHash.length != 64) return false
        val candidateHash = sha256(email)
        return MessageDigest.isEqual(
            expectedHash.toByteArray(Charsets.UTF_8),
            candidateHash.toByteArray(Charsets.UTF_8)
        )
    }

    fun formatTimestamp(millis: Long): String {
        val formatter = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
        return formatter.format(Date(millis))
    }
}