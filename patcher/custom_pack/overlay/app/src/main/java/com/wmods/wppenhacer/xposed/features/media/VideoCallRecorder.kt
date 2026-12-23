package com.wmods.wppenhacer.xposed.features.media

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.BuildConfig
import com.wmods.wppenhacer.services.ScreenRecordService
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.FeatureLoader
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.ReflectionUtils
import com.wmods.wppenhacer.xposed.utils.Utils
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class VideoCallRecorder(
    loader: ClassLoader,
    preferences: SharedPreferences
) : Feature(loader, preferences) {

    private val isRecording = AtomicBoolean(false)
    private var currentProcess: Process? = null
    private var outputFilePath: String = ""

    override fun getPluginName(): String = "VideoCallRecorder"

    override fun doHook() {
        if (!xprefs.getBoolean("video_call_screen_rec", false) && !xprefs.getBoolean("call_recording_enable", false)) return

        try {
            val clsCallEventCallback = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                "VoiceServiceEventCallback"
            )

            clsCallEventCallback.resolve().method {
                name = "soundPortCreated"
            }.hookAll {
                after {
                    Thread {
                        Thread.sleep(3000)
                        startRecording()
                    }.start()
                }
            }

            clsCallEventCallback.resolve().method {
                name = "fieldstatsReady"
            }.hookAll {
                after {
                    stopRecording()
                }
            }

            try {
                val voipActivityClass = Unobfuscator.findFirstClassUsingName(
                    classLoader,
                    StringMatchType.Contains,
                    "VoipActivity"
                )
                if (Activity::class.java.isAssignableFrom(voipActivityClass)) {
                    voipActivityClass.resolve().method {
                        name = "onDestroy"
                    }.hookAll {
                        before {
                            stopRecording()
                        }
                    }
                }
            } catch (_: Throwable) {}

            logDebug("WaEnhancer VideoCallRecorder: Hooked VoiceServiceEventCallback successfully")
        } catch (e: Throwable) {
            logDebug("WaEnhancer VideoCallRecorder failed to hook: ${e.message}")
        }
    }

    private fun isRootPresent(): Boolean {
        val paths = arrayOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/sd/xbin/su")
        return paths.any { File(it).exists() } || runCatching {
            Runtime.getRuntime().exec("which su").waitFor() == 0
        }.getOrDefault(false)
    }

    @Synchronized
    private fun startRecording() {
        if (isRecording.get()) return

        val useRoot = xprefs.getBoolean("call_recording_use_root", true) || isRootPresent()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "WhatsApp Calls")
        if (!folder.exists()) folder.mkdirs()

        outputFilePath = File(folder, "VideoCall_$timestamp.mp4").absolutePath

        try {
            if (useRoot) {
                val metrics = FeatureLoader.mApp?.resources?.displayMetrics
                val width = metrics?.widthPixels ?: 1080
                val height = metrics?.heightPixels ?: 1920
                val cmd = "su -c screenrecord --size ${width}x${height} --bit-rate 4000000 --time-limit 1800 $outputFilePath"
                currentProcess = Runtime.getRuntime().exec(cmd)
                showToast("Merekam Video Call (Root Mode)")
                isRecording.set(true)
            } else {
                val intent = Intent(ScreenRecordService.ACTION_START).apply {
                    setPackage(BuildConfig.APPLICATION_ID)
                }
                Utils.application.sendBroadcast(intent)
                showToast("Memulai Perekaman Video Call")
                isRecording.set(true)
            }
        } catch (e: Exception) {
            logDebug("WaEnhancer VideoCallRecorder start error: ${e.message}")
        }
    }

    @Synchronized
    private fun stopRecording() {
        if (!isRecording.get()) return

        try {
            val useRoot = xprefs.getBoolean("call_recording_use_root", true) || isRootPresent()
            if (useRoot) {
                currentProcess?.destroy()
                Runtime.getRuntime().exec("su -c pkill -2 screenrecord")
                Runtime.getRuntime().exec("su -c killall -2 screenrecord")
            } else {
                val intent = Intent(ScreenRecordService.ACTION_STOP).apply {
                    setPackage(BuildConfig.APPLICATION_ID)
                }
                Utils.application.sendBroadcast(intent)
            }
            Thread.sleep(600)
            showToast("Perekaman Video Selesai: $outputFilePath")
            val file = File(outputFilePath)
            if (file.exists()) {
                MediaScannerConnection.scanFile(
                    Utils.application,
                    arrayOf(file.absolutePath),
                    arrayOf("video/mp4"),
                    null
                )
            }
        } catch (e: Exception) {
            logDebug("WaEnhancer VideoCallRecorder stop error: ${e.message}")
        } finally {
            isRecording.set(false)
            currentProcess = null
        }
    }

    private fun showToast(msg: String) {
        Handler(Looper.getMainLooper()).post {
            try {
                Toast.makeText(Utils.application, msg, Toast.LENGTH_LONG).show()
            } catch (_: Exception) {}
        }
    }
}
