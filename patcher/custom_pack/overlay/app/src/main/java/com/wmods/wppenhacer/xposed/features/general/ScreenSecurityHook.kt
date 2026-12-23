package com.wmods.wppenhacer.xposed.features.general

import android.app.Activity
import android.content.SharedPreferences
import android.view.Window
import android.view.WindowManager
import com.wmods.wppenhacer.xposed.core.Feature

class ScreenSecurityHook(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    override fun getPluginName(): String {
        return "ScreenSecurityHook"
    }

    override fun doHook() {
        val antiScreenshot = xprefs.getBoolean("anti_screenshot_enabled", false)
        val appSwitcherBlur = xprefs.getBoolean("app_switcher_blur_enabled", false)

        if (antiScreenshot) {
            try {
                Window::class.java.declaredMethods.filter { it.name == "setFlags" }.forEach { method ->
                    method.hook {
                        before {
                            val flags = args[0] as Int
                            val mask = args[1] as Int
                            if ((mask and WindowManager.LayoutParams.FLAG_SECURE) != 0) {
                                args[0] = flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                                args[1] = mask and WindowManager.LayoutParams.FLAG_SECURE.inv()
                            }
                        }
                    }
                }

                Window::class.java.declaredMethods.filter { it.name == "addFlags" }.forEach { method ->
                    method.hook {
                        before {
                            val flags = args[0] as Int
                            if ((flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) {
                                args[0] = flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                logDebug("ScreenSecurityHook Anti-Screenshot Error: ${e.message}")
            }
        }

        if (appSwitcherBlur) {
            try {
                Activity::class.java.declaredMethods.filter { it.name == "onPause" }.forEach { method ->
                    method.hook {
                        before {
                            val activity = instance as? Activity ?: return@before
                            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                    }
                }

                Activity::class.java.declaredMethods.filter { it.name == "onResume" }.forEach { method ->
                    method.hook {
                        before {
                            val activity = instance as? Activity ?: return@before
                            activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                    }
                }
            } catch (e: Throwable) {
                logDebug("ScreenSecurityHook AppSwitcherBlur Error: ${e.message}")
            }
        }
    }
}
