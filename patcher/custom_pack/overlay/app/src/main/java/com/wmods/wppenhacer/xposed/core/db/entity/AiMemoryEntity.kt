package com.wmods.wppenhacer.xposed.core.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ai_memory")
data class AiMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jid: String,
    val role: String, // "user" or "model" / "assistant"
    val messageText: String,
    val timestamp: Long
)
