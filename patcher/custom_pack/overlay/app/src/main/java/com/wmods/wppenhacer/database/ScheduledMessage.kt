package com.wmods.wppenhacer.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "scheduled_messages")
data class ScheduledMessage(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jid: String,
    val contactName: String,
    val messageText: String,
    val mediaPath: String? = null,
    val mediaType: String? = null,
    var scheduledTime: Long,
    val isRecurring: Boolean = false,
    val recurrenceType: String = "ONCE",
    val recurrenceDays: String? = null,
    var status: String = "PENDING",
    val autoDelete: Boolean = false,
    val targetPackage: String? = "BOTH"
) : Serializable
