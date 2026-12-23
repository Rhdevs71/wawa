package com.wmods.wppenhacer.xposed.features.privacy

import android.content.SharedPreferences
import android.os.Message
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.components.WaContactWpp
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.features.general.Tasker
import com.wmods.wppenhacer.xposed.utils.ReflectionUtils
import com.wmods.wppenhacer.xposed.utils.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.luckypray.dexkit.query.enums.StringMatchType

class CallPrivacy(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    private var mVoipManager: Any? = null
    private var lastCallPeerIp: String? = null

    override fun doHook() {
        if (xprefs.getBoolean("show_contact_ip_calls", false)) {
            hookShowContactIpInCalls()
        }
        if (xprefs.getBoolean("caller_details_saved_contacts", false)) {
            hookCallerDetailsSavedContacts()
        }
        val voipManagerClass = Unobfuscator.loadVoipManager(classLoader)
        voipManagerClass.resolve().constructor { }.hookAll {
            after {
                mVoipManager = instance
            }
        }

        val clazzVoip = WppCore.voipManagerClass
        val endCallMethod = clazzVoip.declaredMethods.first { it.name == "endCall" }
        val rejectCallMethod = clazzVoip.declaredMethods.first { it.name == "rejectCall" }

        val onCallReceivedMethod = Unobfuscator.loadAntiRevokeOnCallReceivedMethod(classLoader)
        val callPrivacyType = xprefs.getString("call_privacy", "0")!!.toInt()
        val callRejectType = xprefs.getString("call_type", null) ?: "no_internet"

        onCallReceivedMethod.hook {
            before {
                val callInfoClass = WppCore.voipCallInfoClass
                val callinfo: Any? = when {
                    args[0] is Message -> (args[0] as Message).obj
                    args.size > 1 && callInfoClass.isInstance(args[1]) -> args[1]
                    else -> {
                        Utils.showToast("Invalid call info", Toast.LENGTH_SHORT)
                        return@before
                    }
                }
                if (callinfo == null || !callInfoClass.isInstance(callinfo)) return@before
                if (ReflectionUtils.getObjectField(callinfo, "callState")
                        ?.toString() != "RECEIVED_CALL"
                ) return@before
                val userJid =
                    FMessageWpp.UserJid(ReflectionUtils.callMethod(callinfo, "getPeerJid"))
                val callId = ReflectionUtils.callMethod(callinfo, "getCallId")
                val waContact = WaContactWpp.getWaContactFromJid(userJid)
                val contactName = waContact?.displayName ?: userJid.phoneNumber
                Tasker.sendTaskerEvent(
                    contactName,
                    userJid.phoneNumber,
                    "call_received"
                )

                val privacyType = PrivacyType.getByValue(callPrivacyType)
                val blockCall = checkCallBlock(userJid, privacyType)
                if (!blockCall) return@before

                var rejectType = callRejectType
                val rejectMethod = RejectMethod.fromKey(rejectType)
                val fromCustomPrivacy = CustomPrivacy.getJSON(userJid).has("BlockCall")

                when (rejectType) {
                    "uncallable", "declined", "busy" -> {
                        if (rejectType == "declined") {
                            rejectType = ""
                        }
                        val params = ReflectionUtils.initArray(rejectCallMethod.parameterTypes)
                        params[0] = callId
                        params[1] = rejectType
                        ReflectionUtils.callMethod(rejectCallMethod, mVoipManager, *params)
                        result = true
                        notifyCallBlocked(contactName, privacyType, rejectMethod, fromCustomPrivacy)
                    }

                    "ended" -> {
                        val params = ReflectionUtils.initArray(endCallMethod.parameterTypes)
                        params[0] = true
                        ReflectionUtils.callMethod(endCallMethod, mVoipManager, *params)
                        result = true
                        notifyCallBlocked(contactName, privacyType, rejectMethod, fromCustomPrivacy)
                    }
                }
            }
        }

        WppCore.voipManagerClass.resolve().method {
            name = "nativeHandleIncomingXmppOffer"
        }.hookAll {
            before {
                val jidClass = Unobfuscator.findFirstClassUsingName(
                    classLoader, StringMatchType.EndsWith, "jid.Jid"
                )
                val jidObj = ReflectionUtils.getArg(args, jidClass, 0)
                val userJid = FMessageWpp.UserJid(jidObj)
                if (callRejectType == "no_internet") {
                    val privacyType = PrivacyType.getByValue(callPrivacyType)
                    val block = checkCallBlock(userJid, privacyType)
                    if (block) {
                        result = 1
                        val contactName = WaContactWpp.getWaContactFromJid(userJid)?.displayName
                            ?: userJid.phoneNumber
                        notifyCallBlocked(
                            contactName,
                            privacyType,
                            RejectMethod.NO_INTERNET,
                            CustomPrivacy.getJSON(userJid).has("BlockCall")
                        )
                    }
                }
            }
        }
    }


    private fun notifyCallBlocked(
        contactName: String?,
        privacyType: PrivacyType?,
        rejectMethod: RejectMethod?,
        fromCustomPrivacy: Boolean
    ) {
        if (!xprefs.getBoolean("call_block_notification_enabled", true)) return
        runCatching {
            val typeLabel = privacyType?.let { Utils.getString(it.labelRes) } ?: "?"
            val methodLabel = rejectMethod?.let { Utils.getString(it.labelRes) } ?: "?"
            val source = Utils.getString(
                if (fromCustomPrivacy) R.string.custom_privacy
                else R.string.call_blocked_source_global
            )
            Utils.showNotification(
                Utils.getString(R.string.call_blocked_notification_title),
                "${contactName ?: "?"} | $typeLabel | $methodLabel | $source",
                R.drawable.ic_notification_call_blocked
            )
        }.onFailure { logDebug(it) }
    }

    fun checkCallBlock(userJid: FMessageWpp.UserJid, type: PrivacyType?): Boolean {
        val customprivacy = CustomPrivacy.getJSON(userJid)
        if (customprivacy.has("BlockCall")) return customprivacy.optBoolean("BlockCall", false)

        return when (type) {
            PrivacyType.ALL_BLOCKED -> true
            PrivacyType.ALL_PERMITTED -> false
            PrivacyType.ONLY_UNKNOWN -> {
                val waContact = WaContactWpp.getWaContactFromJid(userJid) ?: return true
                !waContact.isSavedContact()
            }

            PrivacyType.BACKLIST -> {
                val callBlockList = xprefs.getString("call_block_contacts", "[]")!!
                val blockList = callBlockList.substring(1, callBlockList.length - 1).split(", ")
                    .map { it.trim() }
                val callerJids = setOfNotNull(userJid.phoneRawString, userJid.userRawString)
                blockList.any { it.isNotEmpty() && it in callerJids }
            }

            PrivacyType.WHITELIST -> {
                val callWhiteList = xprefs.getString("call_white_contacts", "[]")!!
                val whiteList = callWhiteList.substring(1, callWhiteList.length - 1).split(", ")
                    .map { it.trim() }
                val callerJids = setOfNotNull(userJid.phoneRawString, userJid.userRawString)
                whiteList.none { it.isNotEmpty() && it in callerJids }
            }

            null -> false
        }
    }

    private fun hookShowContactIpInCalls() {
        try {
            val clsCallEventCallback = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                "VoiceServiceEventCallback"
            )
            val clsWamCall = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                "WamCall"
            )

            clsCallEventCallback.resolve().method {
                name = "fieldstatsReady"
            }.hookAll {
                before {
                    if (clsWamCall.isInstance(args[0])) {
                        lastCallPeerIp = ReflectionUtils.getObjectField(args[0], "callPeerIpStr") as? String
                    }
                }
            }

            val voipActivityClass = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.Contains,
                "VoipActivity"
            )

            voipActivityClass.resolve().method {
                name = "onCreateOptionsMenu"
            }.hookAll {
                after {
                    val menu = args.firstOrNull { it is android.view.Menu } as? android.view.Menu ?: return@after
                    val menuItem = menu.add(android.view.Menu.NONE, 992381, android.view.Menu.NONE, "Info IP P2P")
                    menuItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER)
                    menuItem.setOnMenuItemClickListener {
                        val activity = instance as? android.app.Activity ?: return@setOnMenuItemClickListener true
                        showPeerIpDialog(activity)
                        true
                    }
                }
            }
        } catch (e: Throwable) {
            logDebug("Error hooking show contact IP: ${e.message}")
        }
    }

    private fun showPeerIpDialog(activity: android.app.Activity) {
        val ip = lastCallPeerIp
        if (ip.isNullOrEmpty()) {
            Toast.makeText(activity, "Panggilan Relay (Bukan P2P Langsung) atau IP belum terdeteksi.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(activity, "Memeriksa IP: $ip ...", Toast.LENGTH_SHORT).show()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val client = OkHttpClient.Builder().build()
                val request = Request.Builder().url("http://ip-api.com/json/$ip").build()
                val response = client.newCall(request).execute()
                val body = response.body?.string() ?: ""
                val json = JSONObject(body)
                val country = json.optString("country", "Unknown")
                val city = json.optString("city", "Unknown")
                val isp = json.optString("isp", "Unknown")

                withContext(Dispatchers.Main) {
                    android.app.AlertDialog.Builder(activity)
                        .setTitle("Detail IP Kontak (P2P)")
                        .setMessage("IP: $ip\nNegara: $country\nKota: $city\nISP: $isp")
                        .setPositiveButton("OK", null)
                        .show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(activity, "IP Kontak: $ip", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun hookCallerDetailsSavedContacts() {
        try {
            val voipActivityClass = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.Contains,
                "VoipActivity"
            )

            voipActivityClass.resolve().method {
                name = "onResume"
            }.hookAll {
                after {
                    val activity = instance as? android.app.Activity ?: return@after
                    val callInfo = ReflectionUtils.callMethod(mVoipManager, "getCurrentCallInfo")
                        ?: ReflectionUtils.callMethod(activity, "getCallInfo")
                        ?: return@after
                    val userJid = FMessageWpp.UserJid(ReflectionUtils.callMethod(callInfo, "getPeerJid"))
                    if (userJid.isNull || userJid.isGroup) return@after

                    val waContact = WaContactWpp.getWaContactFromJid(userJid)
                    val phone = userJid.phoneNumber ?: ""
                    val country = getCountryFromPhone(phone)
                    Toast.makeText(activity, "Kontak: ${waContact?.displayName ?: phone}\nNegara: $country", Toast.LENGTH_LONG).show()
                }
            }
        } catch (e: Throwable) {
            logDebug("Error hooking caller details: ${e.message}")
        }
    }

    private fun getCountryFromPhone(phone: String): String {
        if (phone.isEmpty()) return "Tidak diketahui"
        return when {
            phone.startsWith("62") -> "Indonesia (+62)"
            phone.startsWith("1") -> "Amerika Serikat / Kanada (+1)"
            phone.startsWith("60") -> "Malaysia (+60)"
            phone.startsWith("65") -> "Singapura (+65)"
            phone.startsWith("44") -> "Inggris (+44)"
            phone.startsWith("91") -> "India (+91)"
            phone.startsWith("61") -> "Australia (+61)"
            phone.startsWith("81") -> "Jepang (+81)"
            phone.startsWith("82") -> "Korea Selatan (+82)"
            phone.startsWith("966") -> "Arab Saudi (+966)"
            phone.startsWith("971") -> "Uni Emirat Arab (+971)"
            phone.startsWith("7") -> "Rusia / Kazakhstan (+7)"
            phone.startsWith("49") -> "Jerman (+49)"
            phone.startsWith("33") -> "Prancis (+33)"
            phone.startsWith("55") -> "Brasil (+55)"
            else -> "Internasional"
        }
    }

    override fun getPluginName() = "Call Privacy"

    enum class PrivacyType(val value: Int, val labelRes: Int) {
        ALL_PERMITTED(0, R.string.call_blocker_buttons_no_block), ALL_BLOCKED(
            1,
            R.string.call_blocker_buttons_all_block
        ),
        ONLY_UNKNOWN(2, R.string.call_blocker_buttons_only_unknown_block), BACKLIST(
            3,
            R.string.contact_block_list
        ),
        WHITELIST(4, R.string.contact_white_list);

        companion object {
            fun getByValue(value: Int) = entries.find { it.value == value }
        }
    }

    enum class RejectMethod(val key: String, val labelRes: Int) {
        NO_INTERNET("no_internet", R.string.call_type_buttons_no_internet),
        BUSY("busy", R.string.call_type_buttons_busy),
        UNCALLABLE("uncallable", R.string.call_type_buttons_uncallable),
        ENDED("ended", R.string.call_type_buttons_ended);

        companion object {
            fun fromKey(key: String) = entries.find { it.key == key }
        }
    }

}