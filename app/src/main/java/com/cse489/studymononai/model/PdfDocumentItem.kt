package com.cse489.studymononai.model

data class PdfDocumentItem(
    val id: String = "",
    val uploaderUid: String = "",
    val uploaderName: String = "",
    val uploaderEmail: String = "",
    val subjectId: String = "",
    val subjectTitle: String = "",
    val title: String = "",
    val fileName: String = "",
    val fileSizeBytes: Long = 0L,
    val fileUrl: String = "",
    val cloudinaryPublicId: String = "",
    val visibility: String = "PRIVATE", // "PRIVATE", "PUBLIC", or "SHARED"
    val allowedEmails: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)