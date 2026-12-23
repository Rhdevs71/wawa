package com.wmods.wppenhacer.xposed.features.general

import android.app.Activity
import android.content.SharedPreferences
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.Utils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ChatTextRepeater(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    companion object {
        private const val MENU_TEXT_REPEATER_ID = 90214
    }

    private var activeJob: Job? = null

    override fun getPluginName(): String {
        return "ChatTextRepeater"
    }

    override fun doHook() {
        if (!xprefs.getBoolean("text_repeater_enabled", true)) return

        try {
            val onCreateMenuMethod = Unobfuscator.loadOnCreatedMenuConversation(classLoader)
            onCreateMenuMethod.hook {
                after {
                    try {
                        if (!xprefs.getBoolean("text_repeater_enabled", true)) return@after
                        val menu = args.firstOrNull { it is Menu } as? Menu ?: return@after
                        if (menu.findItem(MENU_TEXT_REPEATER_ID) != null) return@after

                        val title = "Text Repeater"
                        val menuItem = menu.add(0, MENU_TEXT_REPEATER_ID, 0, title)
                        menuItem.setOnMenuItemClickListener {
                            val activity = WppCore.getCurrentActivity() ?: return@setOnMenuItemClickListener false
                            showRepeaterDialog(activity)
                            true
                        }
                    } catch (e: Throwable) {
                        logDebug(e)
                    }
                }
            }
        } catch (e: Throwable) {
            logDebug("Error hooking Conversation menu for TextRepeater: ${e.message}")
        }
    }

    private fun showRepeaterDialog(activity: Activity) {
        val userJid = WppCore.getCurrentUserJid()
        if (userJid == null || userJid.isNull) {
            Toast.makeText(activity, "Gagal mendapatkan target obrolan", Toast.LENGTH_SHORT).show()
            return
        }

        val padding = Utils.dipToPixels(16)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, padding / 2)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val etMessage = EditText(activity).apply {
            hint = "Pesan yang ingin dikirim..."
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
        }
        container.addView(etMessage)

        val etCount = EditText(activity).apply {
            hint = "Jumlah pesan (cth: 10)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("10")
        }
        container.addView(etCount)

        val etDelay = EditText(activity).apply {
            hint = "Jeda delay (ms, default 150)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("150")
        }
        container.addView(etDelay)

        val tvStatus = TextView(activity).apply {
            text = "Siap mengirim"
            setPadding(0, Utils.dipToPixels(8), 0, Utils.dipToPixels(8))
        }
        container.addView(tvStatus)

        val btnContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val btnStop = Button(activity).apply {
            text = "Berhenti"
            visibility = View.GONE
        }

        val btnStart = Button(activity).apply {
            text = "Kirim"
        }

        btnContainer.addView(btnStop)
        btnContainer.addView(btnStart)
        container.addView(btnContainer)

        val dialog = android.app.AlertDialog.Builder(activity)
            .setTitle("Chat Text Repeater")
            .setView(container)
            .setCancelable(true)
            .setOnDismissListener {
                activeJob?.cancel()
                activeJob = null
            }
            .create()

        btnStart.setOnClickListener {
            val text = etMessage.text.toString().trim()
            val count = etCount.text.toString().toIntOrNull() ?: 0
            val delayMs = etDelay.text.toString().toLongOrNull() ?: 150L

            if (text.isEmpty()) {
                Toast.makeText(activity, "Pesan tidak boleh kosong!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (count <= 0) {
                Toast.makeText(activity, "Jumlah pesan minimal 1!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            btnStart.visibility = View.GONE
            btnStop.visibility = View.VISIBLE
            etMessage.isEnabled = false
            etCount.isEnabled = false
            etDelay.isEnabled = false

            activeJob = CoroutineScope(Dispatchers.Main).launch {
                var sentCount = 0
                var failed = false

                for (i in 1..count) {
                    if (!isActive) break
                    tvStatus.text = "Mengirim: $i / $count..."

                    val success = dispatchMessageToChat(activity, userJid, text)
                    if (success) {
                        sentCount++
                    } else {
                        failed = true
                        break
                    }

                    if (delayMs > 0 && i < count) {
                        delay(delayMs)
                    }
                }

                btnStart.visibility = View.VISIBLE
                btnStop.visibility = View.GONE
                etMessage.isEnabled = true
                etCount.isEnabled = true
                etDelay.isEnabled = true

                if (sentCount == count) {
                    tvStatus.text = "Selesai! $sentCount pesan berhasil dikirim."
                    Toast.makeText(activity, "Berhasil mengirim $sentCount pesan!", Toast.LENGTH_SHORT).show()
                } else {
                    if (failed) {
                        tvStatus.text = "Gagal mengirim pesan. Pastikan kolom obrolan aktif."
                    } else {
                        tvStatus.text = "Dihentikan. $sentCount / $count terkirim."
                    }
                }
            }
        }

        btnStop.setOnClickListener {
            activeJob?.cancel()
            activeJob = null
            btnStart.visibility = View.VISIBLE
            btnStop.visibility = View.GONE
            etMessage.isEnabled = true
            etCount.isEnabled = true
            etDelay.isEnabled = true
            tvStatus.text = "Pengiriman dihentikan."
        }

        dialog.show()
    }

    private suspend fun dispatchMessageToChat(
        activity: Activity,
        userJid: FMessageWpp.UserJid,
        text: String
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        activity.runOnUiThread {
            try {
                val packageName = activity.packageName
                val entryId = activity.resources.getIdentifier("entry", "id", packageName)
                val entry = activity.findViewById<EditText>(entryId)

                if (entry != null) {
                    entry.setText(text)
                    entry.setSelection(text.length)

                    entry.post {
                        try {
                            val sendId = activity.resources.getIdentifier("send", "id", packageName)
                            val sendBtn = activity.findViewById<View>(sendId)

                            if (sendBtn != null && sendBtn.isShown) {
                                sendBtn.performClick()
                                deferred.complete(true)
                            } else {
                                val fallbackBtn = sendBtn ?: activity.findViewById<View>(
                                    activity.resources.getIdentifier("send_container", "id", packageName)
                                )
                                if (fallbackBtn != null) {
                                    fallbackBtn.performClick()
                                    deferred.complete(true)
                                } else {
                                    deferred.complete(false)
                                }
                            }
                        } catch (t: Throwable) {
                            deferred.complete(false)
                        }
                    }
                } else {
                    deferred.complete(false)
                }
            } catch (t: Throwable) {
                deferred.complete(false)
            }
        }

        val result = withTimeoutOrNull(400L) { deferred.await() } ?: false
        if (result) return true

        return try {
            WppCore.sendMessageToJid(userJid, text)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
