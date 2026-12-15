package com.cse489.studymononai.model

data class StudyNote(
    val id: String = "",
    val userId: String = "",
    val subjectId: String = "",
    val subjectTitle: String = "",
    val topicTitle: String = "",
    val title: String = "",
    val content: String = "",
    val handwritingUrl: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)