package com.wmods.wppenhacer.xposed.features.general

import android.content.SharedPreferences
import android.media.MediaRecorder
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.utils.AudioOpusConverter
import com.wmods.wppenhacer.xposed.utils.ReflectionUtils
import java.io.File

class VoiceChangerHook(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    override fun getPluginName(): String {
        return "VoiceChangerHook"
    }

    override fun doHook() {
        val enabled = xprefs.getBoolean("voice_changer_enabled", false)
        if (!enabled) return

        try {
            MediaRecorder::class.java.declaredMethods.filter { it.name == "setOutputFile" }.forEach { method ->
                method.hook {
                    before {
                        val arg = args.firstOrNull()
                        val path = if (arg is File) arg.absolutePath else arg?.toString()
                        if (path != null) {
                            ReflectionUtils.setAdditionalInstanceField(instance, "voice_file_path", path)
                        }
                    }
                }
            }

            MediaRecorder::class.java.declaredMethods.filter { it.name == "stop" }.forEach { method ->
                method.hook {
                    after {
                        val path = ReflectionUtils.getAdditionalInstanceField(instance, "voice_file_path") as? String
                        if (path != null) {
                            applyVoiceChanger(path)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            logDebug("VoiceChangerHook MediaRecorder error: ${e.message}")
        }

        try {
            val opusRecorderClass = runCatching {
                classLoader.loadClass("com.whatsapp.util.OpusRecorder")
            }.getOrNull()

            opusRecorderClass?.constructors?.forEach { constructor ->
                constructor.hook {
                    after {
                        val arg = args.firstOrNull()
                        val path = if (arg is File) arg.absolutePath else arg?.toString()
                        if (path != null) {
                            ReflectionUtils.setAdditionalInstanceField(instance, "voice_file_path", path)
                        }
                    }
                }
            }

            opusRecorderClass?.declaredMethods?.filter { it.name == "stop" }?.forEach { method ->
                method.hook {
                    after {
                        val path = ReflectionUtils.getAdditionalInstanceField(instance, "voice_file_path") as? String
                        if (path != null) {
                            applyVoiceChanger(path)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            logDebug("VoiceChangerHook OpusRecorder error: ${e.message}")
        }
    }

    private fun applyVoiceChanger(path: String) {
        try {
            val voiceChangerType = xprefs.getString("voice_changer_type", "NONE") ?: "NONE"
            if (voiceChangerType == "NONE") return

            val pitchFactor = when (voiceChangerType) {
                "CHIPMUNK" -> 1.4f
                "DEEP" -> 0.7f
                "SLOW" -> 0.5f
                "FAST" -> 1.5f
                else -> 1.0f
            }

            val originalFile = File(path)
            if (originalFile.exists()) {
                val tempOut = AudioOpusConverter.convert(path, pitchFactor)
                if (tempOut != null && tempOut.exists()) {
                    originalFile.delete()
                    tempOut.renameTo(originalFile)
                }
            }
        } catch (e: Throwable) {
            logDebug("VoiceChangerHook applyVoiceChanger error: ${e.message}")
        }
    }
}
