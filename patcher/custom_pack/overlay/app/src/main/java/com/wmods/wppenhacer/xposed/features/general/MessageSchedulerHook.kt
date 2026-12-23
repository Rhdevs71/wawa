package com.wmods.wppenhacer.xposed.features.general

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import com.wmods.wppenhacer.BuildConfig
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.ReflectionUtils
import com.wmods.wppenhacer.xposed.utils.Utils
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class MessageSchedulerHook(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    override fun getPluginName(): String = "MessageSchedulerHook"

    override fun doHook() {
        logDebug("WaEnhancer MessageSchedulerHook: Registering scheduler receiver in WhatsApp")
        registerSchedulerReceiver()
    }

    @SuppressLint("WrongConstant")
    private fun registerSchedulerReceiver() {
        try {
            val filter = IntentFilter("com.wmods.wppenhacer.SCHEDULED_SEND")
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val id = intent.getIntExtra("id", -1)
                    val jid = intent.getStringExtra("jid") ?: return
                    val messageText = intent.getStringExtra("messageText") ?: ""
                    val mediaPath = intent.getStringExtra("mediaPath")
                    val mediaType = intent.getStringExtra("mediaType")

                    if (id != -1) {
                        val lastProcessed = processedTimes[id] ?: 0L
                        if (System.currentTimeMillis() - lastProcessed < 60_000L) {
                            logDebug("WaEnhancer MessageSchedulerHook: Message $id processed recently. Skipping.")
                            return
                        }
                        processedTimes[id] = System.currentTimeMillis()
                    }

                    logDebug("WaEnhancer MessageSchedulerHook onReceive: id=$id, jid=$jid")

                    Handler(Looper.getMainLooper()).post {
                        try {
                            if (!mediaPath.isNullOrEmpty()) {
                                sendMediaMessage(jid, messageText, mediaPath, mediaType, id)
                            } else {
                                sendTextMessage(jid, messageText, id)
                            }
                        } catch (e: Exception) {
                            logDebug("WaEnhancer MessageSchedulerHook Error: ${e.message}")
                            sendStatusBroadcast(id, false)
                        }
                    }
                }
            }

            val app = Utils.application
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, 2) // Context.RECEIVER_EXPORTED
            } else {
                app.registerReceiver(receiver, filter)
            }
            logDebug("WaEnhancer MessageSchedulerHook: Receiver registered successfully")
        } catch (e: Throwable) {
            logDebug("WaEnhancer MessageSchedulerHook: Failed to register receiver -> ${e.message}")
        }
    }

    private fun sendTextMessage(jid: String, text: String, id: Int) {
        try {
            val userJid = FMessageWpp.UserJid(jid)
            if (userJid.userJid == null) {
                logDebug("WaEnhancer MessageSchedulerHook: UserJid is null for $jid")
                sendStatusBroadcast(id, false)
                return
            }

            WppCore.sendMessageToJid(userJid.userJid, text)
            sendStatusBroadcast(id, true)
            logDebug("WaEnhancer MessageSchedulerHook: Text message id=$id sent successfully to $jid")
        } catch (e: Exception) {
            logDebug("WaEnhancer MessageSchedulerHook sendText failed: ${e.message}")
            sendStatusBroadcast(id, false)
        }
    }

    private fun sendMediaMessage(jid: String, caption: String, mediaPath: String, mediaType: String?, id: Int) {
        try {
            val file = File(mediaPath)
            if (!file.exists()) {
                logDebug("WaEnhancer MessageSchedulerHook: File not found: $mediaPath")
                sendStatusBroadcast(id, false)
                return
            }

            val userJid = FMessageWpp.UserJid(jid)
            if (userJid.userJid == null) {
                sendStatusBroadcast(id, false)
                return
            }

            val actionUser = WppCore.getActionUser()
            val actionUserClass = WppCore.getActionUserClass()
            if (actionUser == null || actionUserClass == null) {
                logDebug("WaEnhancer MessageSchedulerHook: ActionUser is null")
                sendStatusBroadcast(id, false)
                return
            }

            val oldPolicy = StrictMode.getVmPolicy()
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
            val fileUri = Uri.fromFile(file)
            StrictMode.setVmPolicy(oldPolicy)

            val mediaMethod = ReflectionUtils.findMethodUsingFilter(actionUserClass) { method ->
                val params = method.parameterTypes
                params.size >= 3 &&
                        List::class.java.isAssignableFrom(params[0]) &&
                        (List::class.java.isAssignableFrom(params[1]) || Uri::class.java.isAssignableFrom(params[1]))
            }

            if (mediaMethod == null) {
                logDebug("WaEnhancer MessageSchedulerHook: media method not found in ActionUser")
                sendStatusBroadcast(id, false)
                return
            }

            mediaMethod.isAccessible = true
            val args = arrayOfNulls<Any>(mediaMethod.parameterCount)
            for (i in args.indices) {
                args[i] = ReflectionUtils.getDefaultValue(mediaMethod.parameterTypes[i])
            }

            args[0] = Collections.singletonList(userJid.userJid)

            val uriParamType = mediaMethod.parameterTypes[1]
            if (List::class.java.isAssignableFrom(uriParamType)) {
                args[1] = Collections.singletonList(fileUri)
            } else {
                args[1] = fileUri
            }

            val captionIndex = mediaMethod.parameterTypes.indices.find { i ->
                i >= 2 && mediaMethod.parameterTypes[i] == String::class.java
            }
            if (captionIndex != null) {
                args[captionIndex] = caption
            }

            val intParamIndex = mediaMethod.parameterTypes.indices.find { i ->
                i >= 2 && (mediaMethod.parameterTypes[i] == Int::class.javaPrimitiveType || mediaMethod.parameterTypes[i] == Byte::class.javaPrimitiveType)
            }
            if (intParamIndex != null) {
                val typeVal = when (mediaType) {
                    "VIDEO" -> 2
                    "AUDIO" -> 3
                    "DOCUMENT" -> 9
                    else -> 1
                }
                if (mediaMethod.parameterTypes[intParamIndex] == Byte::class.javaPrimitiveType) {
                    args[intParamIndex] = typeVal.toByte()
                } else {
                    args[intParamIndex] = typeVal
                }
            }

            mediaMethod.invoke(actionUser, *args)
            sendStatusBroadcast(id, true)
            logDebug("WaEnhancer MessageSchedulerHook: Media message id=$id sent successfully to $jid")
        } catch (e: Exception) {
            logDebug("WaEnhancer MessageSchedulerHook sendMedia failed: ${e.message}")
            sendStatusBroadcast(id, false)
        }
    }

    private fun sendStatusBroadcast(id: Int, success: Boolean) {
        try {
            val intent = Intent("com.wmods.wppenhacer.SCHEDULED_STATUS").apply {
                putExtra("id", id)
                putExtra("success", success)
                `package` = BuildConfig.APPLICATION_ID
            }
            Utils.application.sendBroadcast(intent)
        } catch (e: Exception) {
            logDebug("WaEnhancer sendStatusBroadcast error: ${e.message}")
        }
    }

    companion object {
        private val processedTimes = ConcurrentHashMap<Int, Long>()
    }
}
