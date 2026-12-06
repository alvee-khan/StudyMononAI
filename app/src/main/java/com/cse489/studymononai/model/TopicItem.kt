package com.cse489.studymononai.model

data class TopicItem(
    val id: String = "",
    val subjectId: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val isCompleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)