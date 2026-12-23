package com.wmods.wppenhacer.xposed.features.others

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Method

class UnlockPremium(classLoader: ClassLoader, xprefs: SharedPreferences) :
    Feature(classLoader, xprefs) {

    companion object {
        private val BLOCKED_METHOD_NAMES = setOf(
            "equals", "isEmpty", "isFinishing", "isDestroyed", "isChangingConfigurations"
        )
        private val BLOCKED_KEYWORDS = arrayOf(
            "disable", "hide", "error", "fail", "crash", "block", "ban",
            "logout", "delete", "cancel", "dismiss", "expired", "invalid", "upsell"
        )
    }

    private fun isSafeBooleanMethod(method: Method, maxParams: Int = 3): Boolean {
        if (method.isSynthetic || method.isBridge) return false
        val ret = method.returnType
        if (ret != Boolean::class.javaPrimitiveType && ret != Boolean::class.javaObjectType) return false
        if (method.name in BLOCKED_METHOD_NAMES) return false
        if (method.parameterCount > maxParams) return false
        val lower = method.name.lowercase()
        return BLOCKED_KEYWORDS.none { lower.contains(it) }
    }

    private fun hookSafeBooleans(cls: Class<*>, label: String, maxParams: Int = 3): Int {
        var count = 0
        for (m in cls.declaredMethods) {
            if (!isSafeBooleanMethod(m, maxParams)) continue
            runCatching {
                m.hook { before { result = true } }
                count++
                logDebug("Hooked $label.${m.name} -> true")
            }
        }
        return count
    }

    override fun doHook() {
        if (!xprefs.getBoolean("pref_wa_premium", true)) return

        logDebug("Initializing WhatsApp Plus (Meta Nova and Consumer Subscriptions)...")

        // 1. Hook Meta One Global Subscription Checkers: LX/1oA (with safe fallback)
        runCatching {
            val oaClass = runCatching { classLoader.loadClass("LX.1oA") }.getOrNull()
            if (oaClass != null) {
                for (m in oaClass.declaredMethods) {
                    if ((m.name == "A00" || m.name == "A01") &&
                        m.returnType == Boolean::class.javaPrimitiveType &&
                        !m.isSynthetic && !m.isBridge
                    ) {
                        m.hook { before { result = true } }
                        logDebug("Hooked LX.1oA.${m.name} -> true")
                    }
                }
            }
        }

        // 2. Hook Subscription Status Holder: LX/1oG (with safe fallback)
        runCatching {
            val ogClass = runCatching { classLoader.loadClass("LX.1oG") }.getOrNull()
            if (ogClass != null) {
                for (m in ogClass.declaredMethods) {
                    if ((m.name == "BLf" || m.name == "BM1" || m.name == "A01") &&
                        m.returnType == Boolean::class.javaPrimitiveType &&
                        !m.isSynthetic && !m.isBridge
                    ) {
                        m.hook { before { result = true } }
                        logDebug("Hooked LX.1oG.${m.name} -> Subscriber Active: true")
                    }
                }
            }
        }

        // 3. Hook Official Meta Nova Controller: com.whatsapp.nova.manager.PromoEligibilityManager
        runCatching {
            val promoManagerClass = runCatching {
                classLoader.loadClass("com.whatsapp.nova.manager.PromoEligibilityManager")
            }.getOrNull()
            if (promoManagerClass != null) {
                hookSafeBooleans(promoManagerClass, "PromoEligibilityManager")
            }
        }

        // 4. Hook Consumer Subscription Manager
        runCatching {
            val subManagerClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionManager")
            }.getOrNull()
            if (subManagerClass != null) {
                val count = hookSafeBooleans(subManagerClass, "ConsumerSubscriptionManager")
                logDebug("Hooked ConsumerSubscriptionManager ($count boolean methods) -> true")
            }
        }

        // 5. Hook Consumer Subscription Eligibility Manager
        runCatching {
            val subEligClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionEligibilityManager")
            }.getOrNull()
            if (subEligClass != null) {
                val count = hookSafeBooleans(subEligClass, "ConsumerSubscriptionEligibilityManager")
                logDebug("Hooked ConsumerSubscriptionEligibilityManager ($count boolean methods) -> true")
            }
        }

        // 6. Hook Nova Benefit Models
        runCatching {
            val enumClassNames = arrayOf("LX.30G", "LX.30g", "LX.0mU")
            for (name in enumClassNames) {
                val gClass = runCatching { classLoader.loadClass(name) }.getOrNull()
                if (gClass != null) {
                    val count = hookSafeBooleans(gClass, name, maxParams = 0)
                    logDebug("Hooked $name Nova Benefit model ($count methods)")
                }
            }
        }

        // 7. Suppress Subscription Hub Upsell Activity
        runCatching {
            val hubClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionui.consumer.bloks.ConsumerSubscriptionHubActivity")
            }.getOrNull()
            if (hubClass != null) {
                hubClass.resolve().firstMethod {
                    name = "onCreate"
                    parameters(Bundle::class.java)
                }.hook {
                    after {
                        val act = instance as? Activity
                        act?.finish()
                        logDebug("Suppressed ConsumerSubscriptionHubActivity")
                    }
                }
            }
        }

        // 8. Hook Nova Benefits via Dynamic DexKit Strings (Resilient across 2.26.45.96+)
        // Includes obfuscated method names (A00, A01, etc.) while excluding equals() and unrelated UI classes.
        runCatching {
            val targetStrings = arrayOf(
                "CUSTOM_APP_THEME", "CUSTOM_APP_ICON", "PIN_MORE_CHATS",
                "ENHANCED_LISTS", "PREMIUM_STICKERS", "CUSTOM_RINGTONES",
                "wa_plus_custom_app_theme", "wa_plus_custom_app_icon",
                "meta_subs_benefit_wa_custom_app_theme_upsell",
                "meta_subs_benefit_wa_custom_app_icon_upsell",
                "meta_subs_wa_meta_plus_onboarding",
                "is_benefit_active", "is_nova_subscriber", "refreshEligibility"
            )
            val hookedClasses = mutableSetOf<String>()
            for (str in targetStrings) {
                try {
                    val methods = Unobfuscator.findAllMethodUsingStrings(
                        classLoader,
                        StringMatchType.Contains,
                        str
                    )
                    for (method in methods) {
                        val cls = method.declaringClass
                        if (cls.name.startsWith("com.whatsapp.status") ||
                            cls.name.startsWith("com.whatsapp.mediacomposer") ||
                            cls.name.startsWith("com.whatsapp.conversation")
                        ) {
                            logDebug("Skipped unrelated UI class ${cls.name} matched by '$str'")
                            continue
                        }
                        if (!hookedClasses.add(cls.name)) continue
                        val count = hookSafeBooleans(cls, cls.name)
                        if (count > 0) {
                            logDebug("Unlocked ${cls.name} ($count methods) via '$str'")
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        logDebug("WhatsApp Plus and Nova hooks successfully initialized.")
    }

    override fun getPluginName(): String {
        return "Unlock Plus & Premium"
    }
}
