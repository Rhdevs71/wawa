package com.wmods.wppenhacer.activities

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.annotation.Nullable
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.base.BaseActivity
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.ScheduledMessage
import com.wmods.wppenhacer.database.SchedulerHelper
import com.wmods.wppenhacer.databinding.ActivityEditScheduledMessageBinding
import com.wmods.wppenhacer.preference.ContactPickerPreference
import com.wmods.wppenhacer.utils.ContactHelper
import com.wmods.wppenhacer.utils.RealPathUtil
import com.wmods.wppenhacer.utils.WhatsAppContactPickerLauncher
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

class EditScheduledMessageActivity : BaseActivity() {

    private lateinit var binding: ActivityEditScheduledMessageBinding
    private var messageToEdit: ScheduledMessage? = null
    private var messageId = -1

    private var selectedJid: String? = null
    private var selectedContactName: String? = null
    private var selectedMediaPath: String? = null
    private var selectedMediaType: String? = null
    private var targetAppPackage = "com.whatsapp"
    private var recurrenceType = "ONCE"

    private val scheduledCalendar = Calendar.getInstance()
    private val dbExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditScheduledMessageBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnSearch.setOnClickListener { Toast.makeText(this, "Cari", Toast.LENGTH_SHORT).show() }
        binding.btnInfo.setOnClickListener { Toast.makeText(this, "Penjadwal Pesan Otomatis", Toast.LENGTH_SHORT).show() }

        binding.btnSelectContact.setOnClickListener { startContactPicker() }

        binding.tabWhatsapp.setOnClickListener { selectTargetApp("com.whatsapp") }
        binding.tabBusiness.setOnClickListener { selectTargetApp("com.whatsapp.w4b") }

        binding.btnAttachMedia.setOnClickListener { selectMediaFile() }
        binding.btnClearMedia.setOnClickListener { clearMedia() }

        binding.btnPickDate.setOnClickListener { showDatePicker() }
        binding.btnPickTime.setOnClickListener { showTimePicker() }

        binding.editMessageText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                binding.textCharCounter.text = "${s?.length ?: 0}/65535"
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.chipOnce.setOnClickListener { selectRecurrence("ONCE") }
        binding.chipDaily.setOnClickListener { selectRecurrence("DAILY") }
        binding.chipWeekly.setOnClickListener { selectRecurrence("WEEKLY") }
        binding.chipMonthly.setOnClickListener { selectRecurrence("MONTHLY") }

        scheduledCalendar.add(Calendar.MINUTE, 5)
        updateDateTimeButtons()

        messageId = intent.getIntExtra("message_id", -1)
        if (messageId != -1) {
            loadExistingMessage()
        }

        binding.btnSave.setOnClickListener { saveScheduledMessage() }
    }

    private fun selectTargetApp(pkg: String) {
        targetAppPackage = pkg
        if ("com.whatsapp.w4b" == pkg) {
            binding.tabBusiness.setBackgroundResource(R.drawable.bg_segmented_selected)
            binding.tabWhatsapp.setBackgroundResource(android.R.color.transparent)
        } else {
            binding.tabWhatsapp.setBackgroundResource(R.drawable.bg_segmented_selected)
            binding.tabBusiness.setBackgroundResource(android.R.color.transparent)
        }
    }

    private fun selectRecurrence(type: String) {
        recurrenceType = type
        binding.chipOnce.setBackgroundResource(if ("ONCE" == type) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
        binding.chipDaily.setBackgroundResource(if ("DAILY" == type) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
        binding.chipWeekly.setBackgroundResource(if ("WEEKLY" == type) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
        binding.chipMonthly.setBackgroundResource(if ("MONTHLY" == type) R.drawable.bg_chip_selected else R.drawable.bg_chip_unselected)
    }

    private fun loadExistingMessage() {
        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            messageToEdit = db.scheduledMessageDao().getById(messageId)
            runOnUiThread {
                val msg = messageToEdit ?: return@runOnUiThread
                selectedJid = msg.jid
                selectedContactName = msg.contactName
                binding.textSelectedContact.setText(selectedContactName)

                binding.editMessageText.setText(msg.messageText)

                selectedMediaPath = msg.mediaPath
                selectedMediaType = msg.mediaType
                if (!selectedMediaPath.isNullOrEmpty()) {
                    binding.textSelectedMedia.text = File(selectedMediaPath!!).name
                    binding.btnClearMedia.visibility = View.VISIBLE
                }

                scheduledCalendar.timeInMillis = msg.scheduledTime
                updateDateTimeButtons()

                selectTargetApp(msg.targetPackage ?: "com.whatsapp")
                selectRecurrence(if (msg.isRecurring) msg.recurrenceType else "ONCE")
                binding.switchAutoDelete.isChecked = msg.autoDelete
            }
        }
    }

    private fun updateDateTimeButtons() {
        val dateSdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeSdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        binding.textDateValue.text = dateSdf.format(scheduledCalendar.time)
        binding.textTimeValue.text = timeSdf.format(scheduledCalendar.time)
    }

    private fun showDatePicker() {
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                scheduledCalendar.set(Calendar.YEAR, year)
                scheduledCalendar.set(Calendar.MONTH, month)
                scheduledCalendar.set(Calendar.DAY_OF_MONTH, dayOfMonth)
                updateDateTimeButtons()
            },
            scheduledCalendar.get(Calendar.YEAR),
            scheduledCalendar.get(Calendar.MONTH),
            scheduledCalendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun showTimePicker() {
        TimePickerDialog(
            this,
            { _, hourOfDay, minute ->
                scheduledCalendar.set(Calendar.HOUR_OF_DAY, hourOfDay)
                scheduledCalendar.set(Calendar.MINUTE, minute)
                scheduledCalendar.set(Calendar.SECOND, 0)
                scheduledCalendar.set(Calendar.MILLISECOND, 0)
                updateDateTimeButtons()
            },
            scheduledCalendar.get(Calendar.HOUR_OF_DAY),
            scheduledCalendar.get(Calendar.MINUTE),
            true
        ).show()
    }

    private fun startContactPicker() {
        val installedPackages = WhatsAppContactPickerLauncher.getInstalledWhatsAppPackages(this)
        if (installedPackages.isEmpty()) {
            Toast.makeText(this, "WhatsApp belum terinstal", Toast.LENGTH_SHORT).show()
            return
        }

        val targetPackage = if (installedPackages.contains(targetAppPackage)) targetAppPackage else installedPackages[0]
        try {
            val intent = WhatsAppContactPickerLauncher.createPickerIntent(this, targetPackage, "message_scheduler_picker", null)
            startActivityForResult(intent, ContactPickerPreference.REQUEST_CONTACT_PICKER)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka contact picker: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun selectMediaFile() {
        try {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivityForResult(Intent.createChooser(intent, "Pilih File Media"), 1002)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memilih file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearMedia() {
        selectedMediaPath = null
        selectedMediaType = null
        binding.textSelectedMedia.text = "Lampirkan Media"
        binding.btnClearMedia.visibility = View.GONE
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, @Nullable data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ContactPickerPreference.REQUEST_CONTACT_PICKER && resultCode == RESULT_OK && data != null) {
            val jids = data.getStringArrayListExtra("contacts")
            val names = data.getStringArrayListExtra("contact_names")
            if (!jids.isNullOrEmpty()) {
                selectedJid = jids[0]
                selectedContactName = names?.getOrNull(0) ?: ContactHelper.getContactName(this, selectedJid) ?: selectedJid?.substringBefore("@")
                binding.textSelectedContact.setText(selectedContactName)
            }
        } else if (requestCode == 1002 && resultCode == RESULT_OK && data != null) {
            val fileUri = data.data
            if (fileUri != null) {
                val realPath = RealPathUtil.getRealFilePath(this, fileUri)
                if (realPath != null) {
                    selectedMediaPath = realPath
                    binding.textSelectedMedia.text = File(realPath).name
                    binding.btnClearMedia.visibility = View.VISIBLE

                    val mimeType = contentResolver.getType(fileUri)
                    selectedMediaType = when {
                        mimeType?.startsWith("image/") == true -> "IMAGE"
                        mimeType?.startsWith("video/") == true -> "VIDEO"
                        mimeType?.startsWith("audio/") == true -> "AUDIO"
                        else -> "DOCUMENT"
                    }
                }
            }
        }
    }

    private fun saveScheduledMessage() {
        val manualInput = binding.textSelectedContact.text.toString().trim()
        if (selectedJid == null || selectedJid != manualInput) {
            selectedJid = manualInput
            selectedContactName = manualInput
        }

        if (selectedJid.isNullOrEmpty()) {
            Toast.makeText(this, "Pilih kontak atau nomor tujuan terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }

        val text = binding.editMessageText.text.toString().trim()
        if (text.isEmpty() && selectedMediaPath.isNullOrEmpty()) {
            Toast.makeText(this, "Teks pesan atau file media wajib diisi", Toast.LENGTH_SHORT).show()
            return
        }

        val time = scheduledCalendar.timeInMillis
        if (time <= System.currentTimeMillis() && "ONCE" == recurrenceType) {
            Toast.makeText(this, "Waktu jadwal harus lebih dari waktu sekarang", Toast.LENGTH_SHORT).show()
            return
        }

        val isRecurring = "ONCE" != recurrenceType
        val finalRecType = if (isRecurring) recurrenceType else "ONCE"

        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            val message = ScheduledMessage(
                id = messageToEdit?.id ?: 0,
                jid = selectedJid!!,
                contactName = selectedContactName ?: selectedJid!!,
                messageText = text,
                mediaPath = selectedMediaPath,
                mediaType = selectedMediaType,
                scheduledTime = time,
                isRecurring = isRecurring,
                recurrenceType = finalRecType,
                recurrenceDays = null,
                status = "PENDING",
                autoDelete = binding.switchAutoDelete.isChecked,
                targetPackage = targetAppPackage
            )

            if (messageToEdit != null) {
                db.scheduledMessageDao().update(message)
            } else {
                db.scheduledMessageDao().insert(message)
            }

            SchedulerHelper.scheduleNextAlarm(this)
            runOnUiThread {
                Toast.makeText(this, "Jadwal pesan berhasil disimpan", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dbExecutor.shutdown()
    }
}
