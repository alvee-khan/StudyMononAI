package com.cse489.studymononai.model

import com.google.firebase.firestore.PropertyName

data class TopicItem(
    val id: String = "",
    val subjectId: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",

    @get:PropertyName("completed")
    @set:PropertyName("completed")
    var isCompleted: Boolean = false,

    val createdAt: Long = System.currentTimeMillis()
)