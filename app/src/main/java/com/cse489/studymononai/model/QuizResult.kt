package com.cse489.studymononai.model

data class QuizResult(
    val id: String = "",
    val userId: String = "",
    val studentName: String = "",
    val studentEmail: String = "",
    val quizTitle: String = "",
    val score: Int = 0,
    val totalQuestions: Int = 0,
    val takenAt: Long = System.currentTimeMillis()
)