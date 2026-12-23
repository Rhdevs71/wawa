package com.wmods.wppenhacer.xposed.features.others

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import org.luckypray.dexkit.query.enums.StringMatchType

class UnlockPremium(classLoader: ClassLoader, xprefs: SharedPreferences) :
    Feature(classLoader, xprefs) {

    override fun doHook() {
        if (!xprefs.getBoolean("pref_wa_premium", true)) return

        logDebug("Initializing WhatsApp Plus (Meta Nova and Consumer Subscriptions)...")

        // 1. Hook Meta One Global Subscription Checkers: LX/1oA (with safe fallback)
        runCatching {
            val oaClass = runCatching { classLoader.loadClass("LX.1oA") }.getOrNull()
            if (oaClass != null) {
                for (m in oaClass.declaredMethods) {
                    if ((m.name == "A00" || m.name == "A01") && m.returnType == java.lang.Boolean.TYPE) {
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
                    if ((m.name == "BLf" || m.name == "BM1" || m.name == "A01") && m.returnType == java.lang.Boolean.TYPE) {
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
                for (m in promoManagerClass.declaredMethods) {
                    if (m.returnType == java.lang.Boolean.TYPE || m.returnType == java.lang.Boolean::class.java) {
                        m.hook { before { result = true } }
                        logDebug("Hooked PromoEligibilityManager.${m.name} -> true")
                    }
                }
            }
        }

        // 4. Hook Consumer Subscription Manager
        runCatching {
            val subManagerClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionManager")
            }.getOrNull()
            if (subManagerClass != null) {
                for (m in subManagerClass.declaredMethods) {
                    if (m.returnType == java.lang.Boolean.TYPE || m.returnType == java.lang.Boolean::class.java) {
                        m.hook { before { result = true } }
                    }
                }
                logDebug("Hooked ConsumerSubscriptionManager boolean methods -> true")
            }
        }

        // 5. Hook Consumer Subscription Eligibility Manager
        runCatching {
            val subEligClass = runCatching {
                classLoader.loadClass("com.whatsapp.subscriptionmanagement.consumer.manager.ConsumerSubscriptionEligibilityManager")
            }.getOrNull()
            if (subEligClass != null) {
                for (m in subEligClass.declaredMethods) {
                    if (m.returnType == java.lang.Boolean.TYPE || m.returnType == java.lang.Boolean::class.java) {
                        m.hook { before { result = true } }
                    }
                }
                logDebug("Hooked ConsumerSubscriptionEligibilityManager boolean methods -> true")
            }
        }

        // 6. Hook Nova Benefit Models
        runCatching {
            val enumClassNames = arrayOf("LX.30G", "LX.30g", "LX.0mU")
            for (name in enumClassNames) {
                val gClass = runCatching { classLoader.loadClass(name) }.getOrNull()
                if (gClass != null) {
                    for (m in gClass.declaredMethods) {
                        if (m.returnType == java.lang.Boolean.TYPE && m.parameterTypes.isEmpty()) {
                            m.hook { before { result = true } }
                        }
                    }
                    logDebug("Hooked $name Nova Benefit model methods")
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
                        if (hookedClasses.contains(cls.name)) continue
                        hookedClasses.add(cls.name)

                        for (cm in cls.declaredMethods) {
                            if (cm.returnType == java.lang.Boolean.TYPE || cm.returnType == java.lang.Boolean::class.java) {
                                runCatching {
                                    cm.hook { before { result = true } }
                                    logDebug("Unlocked ${cls.name}.${cm.name} via '$str'")
                                }
                            }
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
