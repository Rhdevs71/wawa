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
import java.lang.reflect.Modifier

class UnlockPremium(classLoader: ClassLoader, xprefs: SharedPreferences) :
    Feature(classLoader, xprefs) {

    companion object {
        private val BLOCKED_METHOD_NAMES = setOf(
            "equals", "isEmpty", "isFinishing", "isDestroyed", "isChangingConfigurations"
        )
        private val BLOCKED_KEYWORDS = arrayOf(
            "disable", "hide", "error", "fail", "upsell", "show",
            "dark", "light", "night", "edge", "inset", "full",
            "wallpaper", "composer", "status", "layout", "view", "bar",
            "color", "doodle", "crash", "block", "ban", "logout",
            "delete", "clear", "reset", "cancel", "close", "dismiss",
            "expired", "loading", "empty", "null", "theme", "window",
            "shouldskip", "need", "missing", "invalid"
        )
        private val ENTITLEMENT_KEYWORDS = arrayOf(
            "subscriber", "subscribed", "subscription", "premium",
            "nova", "benefit", "entitle", "eligible", "eligibility",
            "unlock", "waplus", "metaone", "hasaccess", "isactive"
        )
    }

    private fun isSafeBooleanMethod(method: Method, requireEntitlementName: Boolean): Boolean {
        if (method.isSynthetic || method.isBridge) return false
        if (Modifier.isPrivate(method.modifiers)) return false
        val ret = method.returnType
        if (ret != java.lang.Boolean.TYPE && ret != java.lang.Boolean::class.java) return false
        if (method.name in BLOCKED_METHOD_NAMES) return false
        if (method.parameterCount > 1) return false

        val lower = method.name.lowercase()
        if (BLOCKED_KEYWORDS.any { lower.contains(it) }) return false
        if (requireEntitlementName) {
            return ENTITLEMENT_KEYWORDS.any { lower.contains(it) }
        }
        return method.parameterCount == 0
    }

    private fun hookSafeBooleans(
        cls: Class<*>,
        label: String,
        requireEntitlementName: Boolean
    ): Int {
        var count = 0
        for (m in cls.declaredMethods) {
            if (!isSafeBooleanMethod(m, requireEntitlementName)) continue
            runCatching {
                m.hook { before { result = true } }
                count++
                logDebug("Hooked $label.${m.name} -> true")
            }
        }
        if (count == 0) {
            logDebug("Skipped $label (no safe boolean entitlement methods matched)")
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
                        m.returnType == java.lang.Boolean.TYPE &&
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
                        m.returnType == java.lang.Boolean.TYPE &&
                        !m.isSynthetic && !m.isBridge
                    ) {
                        m.hook { before { result = true } }
                        logDebug("Hooked LX.1oG.${m.name} -> Subscriber Active: true")
                    }
                }
            }
        }

        // 3. Hook Official Meta Nova Controller: PromoEligibilityManager
        runCatching {
            val promoManagerClass = runCatching {
                classLoader.loadClass("com.whatsapp.nova.manager.PromoEligibilityManager")
            }.getOrNull()
            if (promoManagerClass != null) {
                hookSafeBooleans(promoManagerClass, "PromoEligibilityManager", requireEntitlementName = false)
            }
        }

        // 4. Hook Consumer Subscription Manager
        runCatching {
            val subManagerClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionManager")
            }.getOrNull()
            if (subManagerClass != null) {
                hookSafeBooleans(subManagerClass, "ConsumerSubscriptionManager", requireEntitlementName = false)
            }
        }

        // 5. Hook Consumer Subscription Eligibility Manager
        runCatching {
            val subEligClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionEligibilityManager")
            }.getOrNull()
            if (subEligClass != null) {
                hookSafeBooleans(subEligClass, "ConsumerSubscriptionEligibilityManager", requireEntitlementName = false)
            }
        }

        // 6. Hook Nova Benefit Models (only zero-arg safe boolean getters)
        runCatching {
            val enumClassNames = arrayOf("LX.30G", "LX.30g", "LX.0mU")
            for (name in enumClassNames) {
                val gClass = runCatching { classLoader.loadClass(name) }.getOrNull()
                if (gClass != null) {
                    hookSafeBooleans(gClass, name, requireEntitlementName = false)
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

        // 8. Hook Nova Benefits via Dynamic DexKit Strings
        // Strict filter: only hook methods whose names explicitly match entitlement/subscription checks
        // to avoid breaking unrelated UI/theme/wallpaper/composer flags (e.g. equals(), dark/light, insets).
        runCatching {
            val targetStrings = arrayOf(
                "is_benefit_active", "is_nova_subscriber", "refreshEligibility",
                "meta_subs_benefit_wa_custom_app_theme_upsell",
                "meta_subs_benefit_wa_custom_app_icon_upsell",
                "meta_subs_wa_meta_plus_onboarding"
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
                            cls.name.startsWith("com.whatsapp.conversation") ||
                            cls.name.contains("wallpaper", ignoreCase = true) ||
                            cls.name.contains("chattheme", ignoreCase = true)
                        ) {
                            logDebug("Skipped unrelated UI class ${cls.name} matched by '$str'")
                            continue
                        }
                        if (!hookedClasses.add(cls.name)) continue
                        hookSafeBooleans(cls, cls.name, requireEntitlementName = true)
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
