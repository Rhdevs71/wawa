package com.wmods.wppenhacer.xposed.features.privacy

import android.content.ContentResolver
import android.content.SharedPreferences
import android.provider.Settings
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadCheckCustomRom
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadCheckEmulator
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadRootDetector
import java.io.File

class AntiWa(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    override fun doHook() {
        val rootDetector = loadRootDetector(classLoader)
        for (detector in rootDetector) {
            detector.hook {
                replaceAny { false }
            }
        }
        val settingsGetInt = Settings.Global::class.java.getDeclaredMethod(
            "getInt",
            ContentResolver::class.java,
            String::class.java,
            Int::class.javaPrimitiveType
        )
        settingsGetInt.hook {
            before {
                val key = args[1] as String
                if (key == "adb_enabled") {
                    result = (0)
                }
            }
        }
        val checkEmulator = loadCheckEmulator(classLoader)
        checkEmulator.hook {
            replaceAny { false }
        }
        // File Check
        val FileConstructor = File::class.java.getConstructor(String::class.java)
        FileConstructor.hook {
            before {
                val path = args[0] as String
                val fakePath = "/data/fakepath"
                if (path.contains("qemu") || path.contains("superuser")) {
                    args[0] = fakePath
                }
            }
        }

        val checkCustomRom = loadCheckCustomRom(classLoader)
        checkCustomRom.hook {
            replaceAny { false }
        }

        if (xprefs.getBoolean("ignore_play_integrity", true)) {
            bypassPlayIntegrity()
        }
    }

    private fun bypassPlayIntegrity() {
        try {
            val integrityManagerClass = runCatching {
                classLoader.loadClass("com.google.android.play.core.integrity.IntegrityManager")
            }.getOrNull()

            integrityManagerClass?.declaredMethods?.forEach { method ->
                if (method.name.contains("requestIntegrityToken", ignoreCase = true)) {
                    method.hook {
                        before {
                            logDebug("Bypassing Play Integrity requestIntegrityToken")
                        }
                    }
                }
            }

            val safetyNetClientClass = runCatching {
                classLoader.loadClass("com.google.android.gms.safetynet.SafetyNetClient")
            }.getOrNull()
            safetyNetClientClass?.declaredMethods?.forEach { method ->
                if (method.name.contains("attest", ignoreCase = true)) {
                    method.hook {
                        before {
                            logDebug("Bypassing SafetyNet attest")
                        }
                    }
                }
            }

            android.content.pm.PackageManager::class.java.declaredMethods.filter {
                it.name in listOf("getInstallerPackageName", "getInstallSourceInfo")
            }.forEach { method ->
                method.hook {
                    after {
                        val pkg = args.firstOrNull() as? String
                        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
                            if (method.name == "getInstallerPackageName") {
                                result = "com.android.vending"
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            logDebug("Error hooking Play Integrity: ${e.message}")
        }
    }

    override fun getPluginName(): String {
        return "AntiWA"
    }
}
