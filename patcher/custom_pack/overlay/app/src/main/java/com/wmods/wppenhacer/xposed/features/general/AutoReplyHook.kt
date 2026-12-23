package com.wmods.wppenhacer.xposed.features.general

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.RemotePrefs
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.db.AiMemoryDatabase
import com.wmods.wppenhacer.xposed.core.db.entity.AiMemoryEntity
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.Utils
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.Executors

class AutoReplyHook(classLoader: ClassLoader, xprefs: SharedPreferences) : Feature(classLoader, xprefs) {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val processedMessagesCache = Collections.synchronizedSet(LinkedHashSet<String>())

    override fun getPluginName(): String {
        return "AutoReplyHook"
    }

    private fun isAlreadyProcessed(rawJid: String, text: String): Boolean {
        val signature = "$rawJid:$text"
        synchronized(processedMessagesCache) {
            if (processedMessagesCache.contains(signature)) {
                return true
            }
            processedMessagesCache.add(signature)
            if (processedMessagesCache.size > 120) {
                val iterator = processedMessagesCache.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            return false
        }
    }

    override fun doHook() {
        hookReceiveMessage()
        hookNotificationManager()
    }

    private fun hookNotificationManager() {
        try {
            NotificationManager::class.java.declaredMethods.filter { it.name == "notify" }.forEach { method ->
                method.hook {
                    before {
                        val tag = args.getOrNull(0) as? String ?: return@before
                        val notification = args.getOrNull(2) as? Notification ?: return@before

                        if (!tag.contains("@s.whatsapp.net") && !tag.contains("@g.us")) return@before

                        val extras = notification.extras ?: return@before
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
                        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

                        if (title.isEmpty() || text.isEmpty()) return@before
                        if (isAlreadyProcessed(tag, text)) return@before

                        logDebug("AutoReply notification received: tag=$tag, title=$title, text=$text")
                        processAutoReply(tag, text)
                    }
                }
            }
            logDebug("Notification hook registered successfully")
        } catch (e: Exception) {
            logDebug("Notification hook failed: ${e.message}")
        }
    }

    private fun hookReceiveMessage() {
        try {
            val method = Unobfuscator.loadReceiptMethod(classLoader)
            method.hook {
                before {
                    if (args.getOrNull(4) == "sender" || args.getOrNull(1) == null || args.getOrNull(3) == null) return@before

                    val fMsg = FMessageWpp.Key(args[3]).fMessage ?: return@before
                    val userJid = fMsg.key.remoteJid

                    if (userJid.isStatus || fMsg.key.isFromMe) return@before

                    val messageText = fMsg.messageStr ?: return@before
                    if (TextUtils.isEmpty(messageText)) return@before

                    val rawJid = userJid.phoneRawString ?: return@before
                    if (isAlreadyProcessed(rawJid, messageText)) return@before

                    processAutoReply(rawJid, messageText)
                }
            }
            logDebug("Receipt method hook registered successfully")
        } catch (e: Exception) {
            logDebug("hookReceiveMessage failed: ${e.message}")
        }
    }

    private fun processAutoReply(rawJid: String, messageText: String) {
        try {
            (xprefs as? RemotePrefs)?.invalidate()
            RemotePrefs.instance?.invalidate()
        } catch (_: Throwable) {}
        val enabled = xprefs.getBoolean("auto_reply_enabled", false)
        if (!enabled) return

        val userJid = FMessageWpp.UserJid(rawJid)
        val isGroup = rawJid.contains("@g.us")
        val isSavedContact = !WppCore.getSContactName(userJid, true).isNullOrEmpty()

        val rulesJsonStr = xprefs.getString("auto_reply_rules", "[]") ?: "[]"
        try {
            val rulesArray = JSONArray(rulesJsonStr)
            var matchedAnyRule = false

            for (i in 0 until rulesArray.length()) {
                val ruleObj = rulesArray.getJSONObject(i)
                if (!ruleObj.optBoolean("isEnabled", true)) continue

                val targetType = ruleObj.optString("targetType", "ALL")
                when (targetType) {
                    "GROUPS" -> if (!isGroup) continue
                    "CONTACTS" -> if (isGroup || !isSavedContact) continue
                    "NON_CONTACTS" -> if (isGroup || isSavedContact) continue
                    "SPECIFIC_CONTACTS" -> {
                        val targetContacts = ruleObj.optString("targetContacts", "")
                        if (targetContacts.isEmpty()) continue
                        val allowedList = targetContacts.split(",").map { it.trim() }
                        if (!allowedList.contains(rawJid)) continue
                    }
                }

                val startHourStr = ruleObj.optString("activeHoursStart")
                val endHourStr = ruleObj.optString("activeHoursEnd")
                if (!startHourStr.isNullOrEmpty() && !endHourStr.isNullOrEmpty()) {
                    if (!isCurrentTimeInWindow(startHourStr, endHourStr)) continue
                }

                val keywordsStr = ruleObj.optString("keywords", "")
                val matchingType = ruleObj.optString("matchingType", "EXACT")
                val ignoreCase = ruleObj.optBoolean("ignoreCase", true)
                val isMatched = checkKeywordMatch(messageText, keywordsStr, matchingType, ignoreCase)

                if (isMatched) {
                    matchedAnyRule = true
                    val replyText = ruleObj.optString("replyText", "")
                    val delaySec = ruleObj.optInt("delaySeconds", 0)
                    val isAi = ruleObj.optBoolean("isAi", false) || ruleObj.optString("replyType", "TEXT") == "AI"

                    dispatchReply(rawJid, messageText, replyText, delaySec, isAi, ruleObj)
                    break
                }
            }

            // Fallback to default quick auto reply if no specific rule matched
            if (!matchedAnyRule) {
                val defaultReply = xprefs.getString("auto_reply_default_text", "") ?: ""
                val defaultAi = xprefs.getBoolean("auto_reply_ai_enabled", false)
                if (defaultReply.isNotEmpty() || defaultAi) {
                    dispatchReply(rawJid, messageText, defaultReply, 1, defaultAi, null)
                }
            }
        } catch (e: Exception) {
            logDebug("Error in processAutoReply: ${e.message}")
        }
    }

    private fun dispatchReply(
        rawJid: String,
        messageText: String,
        baseReplyText: String,
        delaySec: Int,
        isAi: Boolean,
        ruleObj: JSONObject?
    ) {
        executor.execute {
            val replyContents = if (isAi) {
                val apiKey = xprefs.getString("auto_reply_ai_key", "") ?: ""
                val apiModel = xprefs.getString("auto_reply_ai_model", "llama-3.3-70b-versatile") ?: "llama-3.3-70b-versatile"
                val provider = ruleObj?.optString("aiProvider")?.takeIf { it.isNotEmpty() }
                    ?: xprefs.getString("auto_reply_ai_provider", "groq") ?: "groq"

                val prompt = if (baseReplyText.isNotEmpty()) baseReplyText else null
                val aiResponse = queryAiChatbot(apiKey, messageText, apiModel, provider, rawJid, prompt)
                if (aiResponse != null) listOf(aiResponse) else emptyList()
            } else {
                val replyType = ruleObj?.optString("replyType", "TEXT") ?: "TEXT"
                when (replyType) {
                    "RANDOM" -> {
                        val options = baseReplyText.split("|||").filter { it.isNotBlank() }
                        if (options.isNotEmpty()) listOf(options.random().trim()) else listOf(baseReplyText)
                    }
                    "MULTIPLE" -> {
                        baseReplyText.split("|||").map { it.trim() }.filter { it.isNotEmpty() }
                    }
                    else -> listOf(baseReplyText)
                }
            }

            var currentDelay = delaySec * 1000L
            for (content in replyContents) {
                if (content.isBlank()) continue
                mainHandler.postDelayed({
                    WppCore.sendMessageToJid(rawJid, content)
                }, currentDelay)
                currentDelay += 1200L
            }
        }
    }

    private fun checkKeywordMatch(
        message: String,
        keywordsCsv: String,
        matchingType: String,
        ignoreCase: Boolean
    ): Boolean {
        if (keywordsCsv.isEmpty() || keywordsCsv == "*") return true
        val msgClean = if (ignoreCase) message.trim().lowercase() else message.trim()
        val keywords = keywordsCsv.split(",").map { if (ignoreCase) it.trim().lowercase() else it.trim() }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) return true

        for (keyword in keywords) {
            when (matchingType) {
                "EXACT" -> if (msgClean == keyword) return true
                "CONTAINS" -> if (msgClean.contains(keyword)) return true
                "STARTS_WITH" -> if (msgClean.startsWith(keyword)) return true
                "ENDS_WITH" -> if (msgClean.endsWith(keyword)) return true
                "WILDCARD" -> {
                    try {
                        val regexStr = "^" + Regex.escape(keyword).replace("\\*", ".*") + "$"
                        val flags = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                        val regex = Regex(regexStr, flags)
                        if (regex.matches(message.trim())) return true
                    } catch (_: Exception) {}
                }
                "REGEX" -> {
                    try {
                        val flags = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                        val regex = Regex(keyword, flags)
                        if (regex.containsMatchIn(message.trim())) return true
                    } catch (_: Exception) {}
                }
                else -> if (msgClean.contains(keyword)) return true
            }
        }
        return false
    }

    private fun isCurrentTimeInWindow(startHourStr: String, endHourStr: String): Boolean {
        return try {
            val cal = Calendar.getInstance()
            val currentMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

            val startParts = startHourStr.split(":")
            val startMin = startParts[0].toInt() * 60 + startParts[1].toInt()

            val endParts = endHourStr.split(":")
            val endMin = endParts[0].toInt() * 60 + endParts[1].toInt()

            if (startMin <= endMin) {
                currentMinutes in startMin..endMin
            } else {
                currentMinutes >= startMin || currentMinutes <= endMin
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun queryAiChatbot(
        apiKey: String,
        message: String,
        model: String,
        provider: String,
        jid: String,
        systemInstruction: String?
    ): String? {
        if (apiKey.isEmpty()) {
            logDebug("AI query skipped: API Key is empty")
            return null
        }

        var connection: HttpURLConnection? = null
        try {
            val endpoint = when (provider) {
                "gemini" -> "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                "openrouter" -> "https://openrouter.ai/api/v1/chat/completions"
                else -> "https://api.groq.com/openai/v1/chat/completions"
            }

            val context = Utils.application
            val dao = AiMemoryDatabase.getInstance(context).aiMemoryDao()
            dao.insertMemory(AiMemoryEntity(jid = jid, role = "user", messageText = message, timestamp = System.currentTimeMillis()))
            val memories = dao.getMemoriesByJid(jid)

            val sysInstruction = systemInstruction ?: "Anda adalah asisten WhatsApp otomatis yang ramah, sopan, dan ringkas."

            val url = URL(endpoint)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 12000
            connection.readTimeout = 12000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")

            if (provider != "gemini") {
                connection.setRequestProperty("Authorization", "Bearer $apiKey")
            }

            val payload = if (provider == "gemini") {
                val payloadObj = JSONObject()
                payloadObj.put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().apply { put(JSONObject().apply { put("text", sysInstruction) }) })
                })
                val contentsArray = JSONArray()
                for (mem in memories) {
                    contentsArray.put(JSONObject().apply {
                        put("role", if (mem.role == "user") "user" else "model")
                        put("parts", JSONArray().apply { put(JSONObject().apply { put("text", mem.messageText) }) })
                    })
                }
                payloadObj.put("contents", contentsArray)
                payloadObj
            } else {
                JSONObject().apply {
                    put("model", model)
                    val messages = JSONArray()
                    messages.put(JSONObject().apply {
                        put("role", "system")
                        put("content", sysInstruction)
                    })
                    for (mem in memories) {
                        messages.put(JSONObject().apply {
                            put("role", if (mem.role == "user") "user" else "assistant")
                            put("content", mem.messageText)
                        })
                    }
                    put("messages", messages)
                }
            }

            connection.outputStream.bufferedWriter().use { it.write(payload.toString()) }

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val responseJson = JSONObject(response)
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
                    if (dao.getMemoryCount(jid) > 16) {
                        dao.deleteOldestMemory(jid)
                    }
                }
                return reply
            } else {
                val err = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                logDebug("AI HTTP Error ($responseCode): $err")
                return null
            }
        } catch (e: Exception) {
            logDebug("AI Query Exception: ${e.message}")
            return null
        } finally {
            connection?.disconnect()
        }
    }
}
