package com.wmods.wppenhacer.xposed.features.privacy

import android.content.SharedPreferences
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore.getPrivBoolean
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.getMethodDescriptor
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadDndModeMethod
import java.util.Calendar

class DndMode(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    private fun isDndActive(): Boolean {
        if (getPrivBoolean("dndmode", false)) return true
        if (xprefs.getBoolean("privacy_modes_dnd_schedule", false)) {
            val startHour = xprefs.getInt("dnd_schedule_start_hour", 22)
            val startMinute = xprefs.getInt("dnd_schedule_start_minute", 0)
            val endHour = xprefs.getInt("dnd_schedule_end_hour", 7)
            val endMinute = xprefs.getInt("dnd_schedule_end_minute", 0)
            val nowCal = Calendar.getInstance()
            val now = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
            val start = startHour * 60 + startMinute
            val end = endHour * 60 + endMinute
            return if (start <= end) {
                now in start..end
            } else {
                now >= start || now <= end
            }
        }
        return false
    }

    override fun doHook() {
        val dndMethod = loadDndModeMethod(classLoader)
        logDebug(getMethodDescriptor(dndMethod))
        dndMethod.hook {
            before {
                if (isDndActive()) {
                    result = null
                }
            }
        }
    }

    override fun getPluginName(): String {
        return "Dnd Mode"
    }
}
