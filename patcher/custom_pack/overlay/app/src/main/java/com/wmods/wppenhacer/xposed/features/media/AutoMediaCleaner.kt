package com.wmods.wppenhacer.xposed.features.media

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.utils.Utils
import java.io.File
import java.util.concurrent.Executors

class AutoMediaCleaner(classLoader: ClassLoader, xprefs: SharedPreferences) : Feature(classLoader, xprefs) {

    private val executor = Executors.newSingleThreadExecutor()

    override fun getPluginName(): String {
        return "AutoMediaCleaner"
    }

    override fun doHook() {
        if (!xprefs.getBoolean("media_cleaner_enabled", false)) return

        WppCore.addListenerActivity { activity, type ->
            if (type == WppCore.ActivityChangeState.ChangeType.RESUMED) {
                checkAndRunCleanup(activity)
            }
        }
    }

    private fun checkAndRunCleanup(context: Context) {
        val now = System.currentTimeMillis()
        val lastClean = xprefs.getLong("media_cleaner_last_run", 0L)
        // Run at most once every 24 hours
        if (now - lastClean < 24 * 60 * 60 * 1000L) {
            return
        }

        executor.execute {
            cleanMediaInternal(now)
        }
    }

    fun cleanNow(callback: ((deletedFiles: Int, reclaimedBytes: Long) -> Unit)? = null) {
        executor.execute {
            val stats = cleanMediaInternal(System.currentTimeMillis())
            callback?.invoke(stats.first, stats.second)
        }
    }

    private fun cleanMediaInternal(now: Long): Pair<Int, Long> {
        val cleanDaysStr = xprefs.getString("media_cleaner_days", "30") ?: "30"
        val cleanDays = cleanDaysStr.toIntOrNull() ?: 30
        logDebug("Running AutoMediaCleaner for files older than $cleanDays days")

        var totalDeleted = 0
        var totalReclaimedBytes = 0L

        try {
            val mediaRoots = listOf(
                File(Environment.getExternalStorageDirectory(), "Android/media/com.whatsapp/WhatsApp/Media"),
                File(Environment.getExternalStorageDirectory(), "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
                File(Environment.getExternalStorageDirectory(), "WhatsApp/Media")
            )

            val includeVoice = xprefs.getBoolean("cleaner_include_voice_notes", true)
            val includeVideo = xprefs.getBoolean("cleaner_include_videos", false)
            val includeImage = xprefs.getBoolean("cleaner_include_images", false)
            val includeDocs = xprefs.getBoolean("cleaner_include_documents", false)
            val includeAudio = xprefs.getBoolean("cleaner_include_audio", false)

            for (root in mediaRoots) {
                if (!root.exists() || !root.isDirectory) continue

                root.listFiles()?.forEach { subDir ->
                    if (!subDir.isDirectory) return@forEach
                    val dirName = subDir.name.lowercase()

                    val shouldClean = when {
                        dirName.contains("voice notes") -> includeVoice
                        dirName.contains("video") -> includeVideo
                        dirName.contains("image") -> includeImage
                        dirName.contains("document") -> includeDocs
                        dirName.contains("audio") -> includeAudio
                        else -> false
                    }

                    if (shouldClean) {
                        val (del, bytes) = cleanDirectory(subDir, cleanDays)
                        totalDeleted += del
                        totalReclaimedBytes += bytes
                    }
                }
            }

            xprefs.edit().putLong("media_cleaner_last_run", now).apply()
            val mb = totalReclaimedBytes / (1024 * 1024)
            logDebug("AutoMediaCleaner finished: deleted $totalDeleted files (~$mb MB reclaimed)")
        } catch (e: Exception) {
            logDebug("Error during media cleanup: ${e.message}")
        }

        return Pair(totalDeleted, totalReclaimedBytes)
    }

    private fun cleanDirectory(dir: File, days: Int): Pair<Int, Long> {
        if (!dir.exists() || !dir.isDirectory) return Pair(0, 0L)
        val files = dir.listFiles() ?: return Pair(0, 0L)
        val threshold = System.currentTimeMillis() - (days * 24 * 60 * 60 * 1000L)

        var deletedCount = 0
        var reclaimedBytes = 0L

        for (file in files) {
            // Protect Starred/Private folders and nomedia
            if (file.isDirectory) {
                if (!file.name.equals("private", ignoreCase = true) && !file.name.equals("starred", ignoreCase = true)) {
                    val (subDel, subBytes) = cleanDirectory(file, days)
                    deletedCount += subDel
                    reclaimedBytes += subBytes
                }
            } else {
                if (file.name == ".nomedia") continue
                if (file.lastModified() < threshold) {
                    val size = file.length()
                    if (file.delete()) {
                        deletedCount++
                        reclaimedBytes += size
                    }
                }
            }
        }
        return Pair(deletedCount, reclaimedBytes)
    }
}
