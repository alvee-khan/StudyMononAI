package com.cse489.studymononai.model

data class StudyTask(
    val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subjectTitle: String = "",
    val scheduleType: String = "DAILY", // "DAILY" or "WEEKLY"
    val scheduledTimeMillis: Long = System.currentTimeMillis(),
    val durationMinutes: Int = 60,
    val isCompleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)