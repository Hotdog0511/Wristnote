package com.example.wristnote

import java.util.UUID

data class Block(
    val id: String = UUID.randomUUID().toString(),
    var noteId: Long,
    var content: String,
    var isStruck: Boolean = false,
    var sortOrder: Int = 0,
    var type: String = "text",
    var isDeleted: Boolean = false,
    var deletedAt: Long? = null
)
