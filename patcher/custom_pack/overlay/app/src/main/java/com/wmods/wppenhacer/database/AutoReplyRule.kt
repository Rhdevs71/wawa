package com.wmods.wppenhacer.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "auto_reply_rules")
data class AutoReplyRule @JvmOverloads constructor(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val keywords: String,
    val matchingType: String = "EXACT",
    val replyText: String,
    val quoteOriginal: Boolean = false,
    val delaySeconds: Int = 0,
    val targetType: String = "ALL",
    val activeHoursStart: String? = null,
    val activeHoursEnd: String? = null,
    val isEnabled: Boolean = true,
    val isForward: Boolean = false,
    val forwardJid: String? = null,
    val isAi: Boolean = false,
    val ignoreCase: Boolean = true,
    val targetContacts: String? = null,
    val replyType: String = "TEXT",
    val aiProvider: String? = null,
    val aiPrompt: String? = null,
    val attachmentUri: String? = null,
    val targetApp: String = "com.whatsapp"
) : Serializable
