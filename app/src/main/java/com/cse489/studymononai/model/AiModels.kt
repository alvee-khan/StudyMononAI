package com.cse489.studymononai.model

data class PdfPageText(
    val pageNumber: Int = 1,
    val text: String = ""
)

data class AiSummaryItem(
    val id: String = "",
    val userId: String = "",
    val sourceId: String = "",
    val sourceTitle: String = "",
    val sourceType: String = "PDF", // "PDF" or "NOTE"
    val summaryText: String = "",
    val keyPoints: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class AiChatMessage(
    val sender: String = "AI", // "USER" or "AI"
    val message: String = "",
    val citedPages: List<Int> = emptyList(),
    val timestamp: Long = System.currentTimeMillis()
)

data class QuizQuestion(
    val question: String = "",
    val options: List<String> = emptyList(),
    val correctIndex: Int = 0,
    val explanation: String = "",
    val pageReference: String = ""
)

data class GeneratedQuiz(
    val id: String = "",
    val userId: String = "",
    val sourceId: String = "",
    val sourceTitle: String = "",
    val quizTitle: String = "",
    val questions: List<QuizQuestion> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class FlashcardItem(
    val front: String = "",
    val back: String = "",
    val pageReference: String = ""
)

data class FlashcardDeck(
    val id: String = "",
    val userId: String = "",
    val sourceId: String = "",
    val sourceTitle: String = "",
    val deckTitle: String = "",
    val cards: List<FlashcardItem> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)