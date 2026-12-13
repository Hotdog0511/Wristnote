package com.example.wristnote

data class Note(
    val id: Long = 0L,
    var title: String = "新笔记",
    var preview: String = "",
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var isDeleted: Boolean = false,
    var deletedAt: Long? = null
)
