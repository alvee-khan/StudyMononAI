package com.cse489.studymononai.model

import com.google.firebase.firestore.PropertyName

data class StudyTask(
    val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subjectTitle: String = "",
    val scheduleType: String = "DAILY", // "DAILY" or "WEEKLY"
    val scheduledTimeMillis: Long = System.currentTimeMillis(),
    val durationMinutes: Int = 60,

    @get:PropertyName("isCompleted")
    @set:PropertyName("isCompleted")
    var isCompleted: Boolean = false,

    val createdAt: Long = System.currentTimeMillis()
)