package com.wmods.wppenhacer.activities

import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.annotation.Nullable
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.base.BaseActivity
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.AutoReplyRule
import com.wmods.wppenhacer.databinding.ActivityEditAutoReplyRuleBinding
import com.wmods.wppenhacer.preference.ContactPickerPreference
import com.wmods.wppenhacer.utils.ContactHelper
import com.wmods.wppenhacer.utils.WhatsAppContactPickerLauncher
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

class EditAutoReplyRuleActivity : BaseActivity() {

    private lateinit var binding: ActivityEditAutoReplyRuleBinding
    private var ruleToEdit: AutoReplyRule? = null
    private var ruleId = -1

    private var activeHoursStart = "09:00"
    private var activeHoursEnd = "17:00"
    private var selectedJidsCsv = ""

    private val dbExecutor = Executors.newSingleThreadExecutor()
    private val targetAppPackages = arrayOf("ALL", "com.whatsapp", "com.whatsapp.w4b")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditAutoReplyRuleBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnSearch.setOnClickListener { Toast.makeText(this, getString(R.string.ar_search), Toast.LENGTH_SHORT).show() }

        val targetAppNames = arrayOf("Semua WhatsApp", "WhatsApp", "WhatsApp Business")
        val appAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, targetAppNames)
        appAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.targetAppSpinner.adapter = appAdapter

        val targetTypes = arrayOf("ALL", "CONTACTS", "GROUPS", "NON_CONTACTS", "SPECIFIC_CONTACTS")
        val targetAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, targetTypes)
        targetAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerTargetType.adapter = targetAdapter

        binding.spinnerTargetType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val type = targetTypes[position]
                val isSpecific = "SPECIFIC_CONTACTS" == type
                binding.labelSelectedContacts.visibility = if (isSpecific) View.VISIBLE else View.GONE
                binding.layoutSelectedContacts.visibility = if (isSpecific) View.VISIBLE else View.GONE
                binding.btnSelectContacts.visibility = if (isSpecific) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.btnInfoMatchingType.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Matching Type")
                .setMessage("EXACT: Teks persis sama.\n\nCONTAINS: Teks mengandung kata kunci.\n\nSTARTS_WITH: Diawali kata kunci.\n\nENDS_WITH: Diakhiri kata kunci.\n\nWILDCARD: Menggunakan tanda * sebagai wildcard.\n\nREGEX: Menggunakan Regular Expression.")
                .setPositiveButton("OK", null)
                .show()
        }

        val matchingTypes = arrayOf("EXACT", "CONTAINS", "STARTS_WITH", "ENDS_WITH", "WILDCARD", "REGEX")
        val matchingAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, matchingTypes)
        matchingAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerMatchingType.adapter = matchingAdapter

        val replyTypes = arrayOf("TEXT", "RANDOM", "MULTIPLE", "AI")
        val replyAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, replyTypes)
        replyAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerReplyType.adapter = replyAdapter

        val aiProviders = arrayOf("groq", "openai", "gemini")
        val providerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, aiProviders)
        providerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAiProvider.adapter = providerAdapter

        val aiModels = arrayOf(
            "llama3-8b-8192",
            "gpt-4o",
            "gemini-1.5-pro",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "Custom..."
        )
        val modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, aiModels)
        modelAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAiModel.adapter = modelAdapter

        binding.spinnerAiModel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if ("Custom..." == aiModels[position]) {
                    binding.editCustomModel.visibility = View.VISIBLE
                } else {
                    binding.editCustomModel.visibility = View.GONE
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerReplyType.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                when (replyTypes[position]) {
                    "AI" -> {
                        binding.layoutAiSettings.visibility = View.VISIBLE
                        binding.labelReplyText.text = "AI Prompt Instruction"
                        if (binding.editReplyText.text.toString().trim().isEmpty()) {
                            binding.editReplyText.setText(getString(R.string.ar_default_ai_prompt))
                        }
                    }
                    "MULTIPLE", "RANDOM" -> {
                        binding.layoutAiSettings.visibility = View.GONE
                        binding.labelReplyText.text = "Reply text (Gunakan ||| untuk memisahkan opsi)"
                        binding.editReplyText.hint = "Opsi A|||Opsi B"
                    }
                    else -> {
                        binding.layoutAiSettings.visibility = View.GONE
                        binding.labelReplyText.text = "Reply text"
                        binding.editReplyText.hint = "Isi teks balasan otomatis"
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val savedProvider = prefs.getString("auto_reply_ai_provider", "groq") ?: "groq"
        val pIndex = aiProviders.indexOf(savedProvider)
        if (pIndex >= 0) binding.spinnerAiProvider.setSelection(pIndex)

        binding.switchActiveHours.setOnCheckedChangeListener { _, isChecked ->
            binding.layoutActiveHours.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        binding.btnActiveStart.setOnClickListener { showTimePicker(true) }
        binding.btnActiveEnd.setOnClickListener { showTimePicker(false) }
        binding.btnSelectContacts.setOnClickListener { startWhatsAppContactPicker() }

        ruleId = intent.getIntExtra("rule_id", -1)
        if (ruleId != -1) {
            loadExistingRule()
        } else {
            updateTimeButtons()
        }

        binding.btnSave.setOnClickListener { saveAutoReplyRule() }
    }

    private fun loadExistingRule() {
        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            ruleToEdit = db.autoReplyRuleDao().getById(ruleId)
            runOnUiThread {
                val rule = ruleToEdit ?: run {
                    Toast.makeText(this, "Rule tidak ditemukan", Toast.LENGTH_SHORT).show()
                    finish()
                    return@runOnUiThread
                }

                binding.switchRuleEnabled.isChecked = rule.isEnabled
                binding.editKeywords.setText(rule.keywords)

                val matchIndex = when (rule.matchingType) {
                    "CONTAINS" -> 1
                    "STARTS_WITH" -> 2
                    "ENDS_WITH" -> 3
                    "WILDCARD" -> 4
                    "REGEX" -> 5
                    else -> 0
                }
                binding.spinnerMatchingType.setSelection(matchIndex)

                binding.checkboxIgnoreCase.isChecked = rule.ignoreCase
                binding.editReplyText.setText(rule.replyText)

                val targetSelection = when (rule.targetType) {
                    "CONTACTS" -> 1
                    "GROUPS" -> 2
                    "NON_CONTACTS" -> 3
                    "SPECIFIC_CONTACTS" -> 4
                    else -> 0
                }
                binding.spinnerTargetType.setSelection(targetSelection)

                val replySelection = when (rule.replyType) {
                    "RANDOM" -> 1
                    "MULTIPLE" -> 2
                    "AI" -> 3
                    else -> 0
                }
                binding.spinnerReplyType.setSelection(replySelection)

                selectedJidsCsv = rule.targetContacts ?: ""
                updateContactsFieldText()

                val hasActiveHours = !rule.activeHoursStart.isNullOrEmpty() && !rule.activeHoursEnd.isNullOrEmpty()
                binding.switchActiveHours.isChecked = hasActiveHours
                if (hasActiveHours) {
                    binding.layoutActiveHours.visibility = View.VISIBLE
                    activeHoursStart = rule.activeHoursStart!!
                    activeHoursEnd = rule.activeHoursEnd!!
                }
                updateTimeButtons()

                binding.switchQuoteOriginal.isChecked = rule.quoteOriginal
                binding.switchIsAi.isChecked = rule.isAi
                binding.switchIsForward.isChecked = rule.isForward
                binding.seekBarDelay.progress = rule.delaySeconds
            }
        }
    }

    private fun updateTimeButtons() {
        binding.btnActiveStart.text = "Start: $activeHoursStart"
        binding.btnActiveEnd.text = "End: $activeHoursEnd"
    }

    private fun showTimePicker(isStart: Boolean) {
        val currentStr = if (isStart) activeHoursStart else activeHoursEnd
        val parts = currentStr.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 9
        val min = parts.getOrNull(1)?.toIntOrNull() ?: 0

        TimePickerDialog(this, { _, hourOfDay, minute ->
            val formatted = String.format(Locale.getDefault(), "%02d:%02d", hourOfDay, minute)
            if (isStart) {
                activeHoursStart = formatted
            } else {
                activeHoursEnd = formatted
            }
            updateTimeButtons()
        }, hour, min, true).show()
    }

    private fun startWhatsAppContactPicker() {
        val installedPackages = WhatsAppContactPickerLauncher.getInstalledWhatsAppPackages(this)
        if (installedPackages.isEmpty()) {
            Toast.makeText(this, "WhatsApp belum terinstal", Toast.LENGTH_SHORT).show()
            return
        }

        val targetPackage = installedPackages[0]
        try {
            val preSelected = ArrayList<String>()
            if (selectedJidsCsv.isNotEmpty()) {
                selectedJidsCsv.split(",").forEach {
                    if (it.trim().isNotEmpty()) preSelected.add(it.trim())
                }
            }
            val intent = WhatsAppContactPickerLauncher.createPickerIntent(this, targetPackage, "auto_reply_contacts_picker", preSelected)
            startActivityForResult(intent, ContactPickerPreference.REQUEST_CONTACT_PICKER)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka contact picker: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, @Nullable data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ContactPickerPreference.REQUEST_CONTACT_PICKER && resultCode == RESULT_OK && data != null) {
            val jids = data.getStringArrayListExtra("contacts")
            if (jids != null && jids.isNotEmpty()) {
                selectedJidsCsv = jids.joinToString(",")
                updateContactsFieldText()
            }
        }
    }

    private fun updateContactsFieldText() {
        if (selectedJidsCsv.isEmpty()) {
            binding.editTargetContacts.setText("Belum ada kontak dipilih")
            return
        }

        val jids = selectedJidsCsv.split(",")
        val names = jids.map { jid ->
            ContactHelper.getContactName(this, jid.trim()) ?: jid.substringBefore("@")
        }
        binding.editTargetContacts.setText(names.joinToString(", "))
    }

    private fun saveAutoReplyRule() {
        val keywords = binding.editKeywords.text.toString().trim()
        if (keywords.isEmpty()) {
            Toast.makeText(this, getString(R.string.ar_err_keyword_required), Toast.LENGTH_SHORT).show()
            return
        }

        val replyText = binding.editReplyText.text.toString().trim()
        if (replyText.isEmpty()) {
            Toast.makeText(this, getString(R.string.ar_err_reply_required), Toast.LENGTH_SHORT).show()
            return
        }

        val matchingType = binding.spinnerMatchingType.selectedItem.toString()
        val targetType = binding.spinnerTargetType.selectedItem.toString()
        val appPos = binding.targetAppSpinner.selectedItemPosition
        val targetApp = if (appPos in targetAppPackages.indices) targetAppPackages[appPos] else "ALL"

        val replyType = binding.spinnerReplyType.selectedItem.toString()
        val aiProvider = binding.spinnerAiProvider.selectedItem.toString()

        val aiModelRaw = binding.spinnerAiModel.selectedItem.toString()
        val aiModel = if ("Custom..." == aiModelRaw) binding.editCustomModel.text.toString().trim() else aiModelRaw

        if ("AI" == replyType) {
            PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putString("auto_reply_ai_provider", aiProvider)
                .putString("auto_reply_ai_model", aiModel)
                .apply()
        }

        if ("SPECIFIC_CONTACTS" == targetType && selectedJidsCsv.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu kontak", Toast.LENGTH_SHORT).show()
            return
        }

        val start = if (binding.switchActiveHours.isChecked) activeHoursStart else null
        val end = if (binding.switchActiveHours.isChecked) activeHoursEnd else null
        val ruleEnabled = binding.switchRuleEnabled.isChecked
        val ignoreCase = binding.checkboxIgnoreCase.isChecked

        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            val rule = AutoReplyRule(
                id = ruleToEdit?.id ?: 0,
                keywords = keywords,
                matchingType = matchingType,
                replyText = replyText,
                quoteOriginal = binding.switchQuoteOriginal.isChecked,
                delaySeconds = binding.seekBarDelay.progress,
                targetType = targetType,
                activeHoursStart = start,
                activeHoursEnd = end,
                isEnabled = ruleEnabled,
                isForward = binding.switchIsForward.isChecked,
                forwardJid = ruleToEdit?.forwardJid,
                isAi = "AI" == replyType,
                ignoreCase = ignoreCase,
                targetContacts = selectedJidsCsv,
                replyType = replyType,
                aiProvider = if ("AI" == replyType) aiProvider else null,
                aiPrompt = if ("AI" == replyType) replyText else null,
                attachmentUri = ruleToEdit?.attachmentUri,
                targetApp = targetApp
            )

            if (ruleToEdit != null) {
                db.autoReplyRuleDao().update(rule)
            } else {
                db.autoReplyRuleDao().insert(rule)
            }

            AutoReplyActivity.syncRulesToSharedPreferences(this)
            runOnUiThread {
                Toast.makeText(this, getString(R.string.ar_rule_saved), Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dbExecutor.shutdown()
    }
}
