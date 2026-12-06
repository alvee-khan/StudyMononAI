package com.cse489.studymononai.model

data class SubjectItem(
    val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val topicCount: Int = 0,
    val noteCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)