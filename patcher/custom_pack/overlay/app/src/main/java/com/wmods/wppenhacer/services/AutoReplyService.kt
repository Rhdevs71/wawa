package com.wmods.wppenhacer.services

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.preference.PreferenceManager
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.AutoReplyRule
import com.wmods.wppenhacer.xposed.core.db.AiMemoryDatabase
import com.wmods.wppenhacer.xposed.core.db.entity.AiMemoryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AutoReplyService : NotificationListenerService() {

    companion object {
        private const val TAG = "WaeAutoReplyService"
        private val SUPPORTED_APPS = listOf(
            "com.whatsapp",
            "com.whatsapp.w4b"
        )
        private val lastProcessedMessages = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val lastSenderProcessTime = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val recentSentReplies = java.util.concurrent.ConcurrentHashMap<String, Long>()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val packageName = sbn.packageName
        if (!SUPPORTED_APPS.contains(packageName)) return

        val notification = sbn.notification
        val extras = notification.extras
        val title = extras.getString(Notification.EXTRA_TITLE) ?: ""
        val text = extras.getString(Notification.EXTRA_TEXT) ?: ""

        if (text.isEmpty() || title.isEmpty()) return

        val now = System.currentTimeMillis()
        recentSentReplies.entries.removeIf { now - it.value > 60000 }

        if (recentSentReplies.keys.any { it.isNotBlank() && text.trim().endsWith(it.trim()) }) {
            return
        }

        val senderId = "$packageName:$title"
        val messageHash = "$senderId:$text"

        val lastSenderTime = lastSenderProcessTime[senderId] ?: 0L
        if (now - lastSenderTime < 3000) {
            return
        }

        val lastTime = lastProcessedMessages[messageHash] ?: 0L
        if (now - lastTime < 10000) {
            return
        }

        val replyAction = findReplyAction(notification) ?: return

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(applicationContext).autoReplyRuleDao()
                val activeRules = db.getActiveRules()

                for (rule in activeRules) {
                    if (rule.targetApp != packageName && rule.targetApp != "ALL") continue
                    if (isMatch(text, rule)) {
                        lastProcessedMessages[messageHash] = System.currentTimeMillis()
                        lastSenderProcessTime[senderId] = System.currentTimeMillis()

                        Log.d(TAG, "Matched rule: ${rule.keywords}")
                        val replyMsg = processAiIfNeeded(rule.replyText, rule, text, senderId)
                        if (replyMsg != null) {
                            if (replyMsg.isNotBlank()) {
                                recentSentReplies[replyMsg] = System.currentTimeMillis()
                            }
                            sendReply(replyAction, replyMsg)
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing notification auto reply", e)
            }
        }
    }

    private fun isMatch(incomingText: String, rule: AutoReplyRule): Boolean {
        if (rule.keywords.isEmpty() || rule.keywords == "*") return true
        val keywords = rule.keywords.split(",").map { it.trim() }
        val textToMatch = if (rule.ignoreCase) incomingText.lowercase() else incomingText

        for (keyword in keywords) {
            val kw = if (rule.ignoreCase) keyword.lowercase() else keyword
            if (kw.isEmpty()) continue

            when (rule.matchingType) {
                "EXACT" -> if (textToMatch == kw) return true
                "CONTAINS" -> if (textToMatch.contains(kw)) return true
                "STARTS_WITH" -> if (textToMatch.startsWith(kw)) return true
                "ENDS_WITH" -> if (textToMatch.endsWith(kw)) return true
                "REGEX" -> {
                    try {
                        val regex = if (rule.ignoreCase) Regex(kw, RegexOption.IGNORE_CASE) else Regex(kw)
                        if (regex.containsMatchIn(textToMatch)) return true
                    } catch (e: Exception) {
                        Log.e(TAG, "Invalid Regex: $kw")
                    }
                }
                else -> if (textToMatch.contains(kw)) return true
            }
        }
        return false
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val remoteInputs = action.remoteInputs ?: continue
            for (remoteInput in remoteInputs) {
                if (remoteInput.allowFreeFormInput) {
                    return action
                }
            }
        }
        return null
    }

    private fun sendReply(action: Notification.Action, replyText: String) {
        val remoteInputs = action.remoteInputs ?: return
        var remoteInput: RemoteInput? = null
        for (ri in remoteInputs) {
            if (ri.allowFreeFormInput) {
                remoteInput = ri
                break
            }
        }
        if (remoteInput == null) return

        val bundle = Bundle()
        bundle.putCharSequence(remoteInput.resultKey, replyText)

        val intent = Intent()
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, bundle)
        try {
            action.actionIntent.send(this, 0, intent)
            Log.d(TAG, "Auto-reply sent successfully: $replyText")
        } catch (e: Exception) {
            Log.e(TAG, "Error sending auto-reply", e)
        }
    }

    private fun processAiIfNeeded(originalReply: String, rule: AutoReplyRule, incomingText: String, senderId: String): String? {
        if (rule.replyType == "AI" || rule.isAi) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            val apiKeysRaw = prefs.getString("auto_reply_ai_key", "") ?: ""
            val apiKeys = apiKeysRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val apiModel = prefs.getString("auto_reply_ai_model", "llama-3.3-70b-versatile") ?: "llama-3.3-70b-versatile"
            val fallbackProvider = prefs.getString("auto_reply_ai_provider", "groq") ?: "groq"
            val aiProvider = if (!rule.aiProvider.isNullOrEmpty()) rule.aiProvider else fallbackProvider

            var aiResponse: String? = null
            for (key in apiKeys) {
                aiResponse = queryAiChatbot(key, incomingText, apiModel, aiProvider, senderId, originalReply)
                if (aiResponse != null) break
            }
            return aiResponse
        } else if (rule.replyType == "RANDOM") {
            val options = originalReply.split("|||").filter { it.isNotBlank() }
            return if (options.isNotEmpty()) options.random().trim() else originalReply
        } else if (rule.replyType == "MULTIPLE") {
            val options = originalReply.split("|||").map { it.trim() }.filter { it.isNotEmpty() }
            return options.joinToString("\n")
        }
        return originalReply
    }

    private fun queryAiChatbot(apiKey: String, messageText: String, model: String, provider: String, jid: String, userInstruction: String?): String? {
        if (apiKey.isEmpty()) return null
        var connection: java.net.HttpURLConnection? = null
        return try {
            val aiDb = AiMemoryDatabase.getInstance(applicationContext)
            val dao = aiDb.aiMemoryDao()

            val sysInstruction = if (!userInstruction.isNullOrEmpty()) userInstruction else "Balas pesan ini secara ringkas, sopan, dan to the point."

            dao.insertMemory(AiMemoryEntity(jid = jid, role = "user", messageText = messageText, timestamp = System.currentTimeMillis()))
            if (dao.getMemoryCount(jid) > 15) {
                dao.deleteOldestMemory(jid)
            }

            val memories = dao.getMemoriesByJid(jid)

            val urlStr = when (provider) {
                "gemini" -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                "openrouter" -> "https://openrouter.ai/api/v1/chat/completions"
                else -> "https://api.groq.com/openai/v1/chat/completions"
            }
            val url = java.net.URL(urlStr)
            connection = url.openConnection() as java.net.HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")

            if (provider != "gemini") {
                connection.setRequestProperty("Authorization", "Bearer $apiKey")
            }

            val payload = if (provider == "gemini") {
                val payloadObj = org.json.JSONObject()
                payloadObj.put("system_instruction", org.json.JSONObject().apply {
                    put("parts", org.json.JSONArray().apply { put(org.json.JSONObject().apply { put("text", sysInstruction) }) })
                })

                val contentsArray = org.json.JSONArray()
                for (mem in memories) {
                    contentsArray.put(org.json.JSONObject().apply {
                        put("role", if (mem.role == "user") "user" else "model")
                        put("parts", org.json.JSONArray().apply { put(org.json.JSONObject().apply { put("text", mem.messageText) }) })
                    })
                }
                payloadObj.put("contents", contentsArray)
                payloadObj
            } else {
                org.json.JSONObject().apply {
                    put("model", model)
                    val messages = org.json.JSONArray()
                    messages.put(org.json.JSONObject().apply {
                        put("role", "system")
                        put("content", sysInstruction)
                    })
                    for (mem in memories) {
                        messages.put(org.json.JSONObject().apply {
                            put("role", if (mem.role == "user") "user" else "assistant")
                            put("content", mem.messageText)
                        })
                    }
                    put("messages", messages)
                }
            }

            connection.outputStream.bufferedWriter().use { it.write(payload.toString()) }

            val responseCode = connection.responseCode
            if (responseCode == java.net.HttpURLConnection.HTTP_OK) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val responseJson = org.json.JSONObject(response)
                val reply = if (provider == "gemini") {
                    val candidates = responseJson.getJSONArray("candidates")
                    val candidate = candidates.getJSONObject(0)
                    val content = candidate.getJSONObject("content")
                    val parts = content.getJSONArray("parts")
                    parts.getJSONObject(0).getString("text").trim()
                } else {
                    val choices = responseJson.getJSONArray("choices")
                    val choice = choices.getJSONObject(0)
                    val messageObj = choice.getJSONObject("message")
                    messageObj.getString("content").trim()
                }

                if (reply.isNotEmpty()) {
                    dao.insertMemory(AiMemoryEntity(jid = jid, role = "model", messageText = reply, timestamp = System.currentTimeMillis()))
                    if (dao.getMemoryCount(jid) > 15) {
                        dao.deleteOldestMemory(jid)
                    }
                }
                reply
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "queryAiChatbot error", e)
            null
        } finally {
            connection?.disconnect()
        }
    }
}
