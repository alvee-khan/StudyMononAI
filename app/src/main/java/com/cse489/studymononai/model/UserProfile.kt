package com.cse489.studymononai.model

import com.google.firebase.firestore.PropertyName

data class UserProfile(
    val uid: String = "",
    val fullName: String = "",
    val email: String = "",
    val role: String = "STUDENT",
    @get:PropertyName("isBlocked")
    @set:PropertyName("isBlocked")
    var isBlocked: Boolean = false,
    val restrictedUntil: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)