package com.cse489.studymononai.model

data class SubjectItem(
    val id: String = "",
    val userId: String = "",
    val ownerName: String = "",
    val ownerEmail: String = "",
    val title: String = "",
    val description: String = "",
    val topicCount: Int = 0,
    val noteCount: Int = 0,
    val visibility: String = "PRIVATE", // "PRIVATE", "PUBLIC", or "SHARED"
    val allowedEmails: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)