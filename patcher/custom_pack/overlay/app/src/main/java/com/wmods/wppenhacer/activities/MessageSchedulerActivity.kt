package com.wmods.wppenhacer.activities

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.ChipGroup
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.base.BaseActivity
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.ScheduledMessage
import com.wmods.wppenhacer.database.SchedulerHelper
import com.wmods.wppenhacer.databinding.ActivityMessageSchedulerBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MessageSchedulerActivity : BaseActivity() {

    private lateinit var binding: ActivityMessageSchedulerBinding
    private lateinit var adapter: ScheduledMessageAdapter
    private var messagesList: List<ScheduledMessage> = emptyList()
    private val filteredList = ArrayList<ScheduledMessage>()
    private val dbExecutor = Executors.newSingleThreadExecutor()
    private var currentFilter = "ALL"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMessageSchedulerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(android.app.AlarmManager::class.java)
            if (alarmManager != null && !alarmManager.canScheduleExactAlarms()) {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
                startActivity(intent)
            }
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = ScheduledMessageAdapter()
        binding.recyclerView.adapter = adapter

        val chipGroup = findViewById<ChipGroup>(R.id.chip_group_filter)
        chipGroup?.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            when (checkedIds[0]) {
                R.id.chip_all -> currentFilter = "ALL"
                R.id.chip_pending -> currentFilter = "PENDING"
                R.id.chip_success -> currentFilter = "SENT"
                R.id.chip_failed -> currentFilter = "FAILED"
            }
            loadScheduledMessages()
        }

        binding.fabAdd.setOnClickListener {
            startActivity(Intent(this, EditScheduledMessageActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        loadScheduledMessages()
    }

    private fun loadScheduledMessages() {
        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            val list = db.scheduledMessageDao().getAll()
            runOnUiThread {
                messagesList = list
                filteredList.clear()
                for (msg in messagesList) {
                    if (currentFilter == "ALL" ||
                        (currentFilter == "PENDING" && (msg.status == "PENDING" || msg.status == "PROCESSING")) ||
                        currentFilter == msg.status
                    ) {
                        filteredList.add(msg)
                    }
                }

                if (filteredList.isEmpty()) {
                    binding.emptyView.visibility = View.VISIBLE
                    binding.recyclerView.visibility = View.GONE
                } else {
                    binding.emptyView.visibility = View.GONE
                    binding.recyclerView.visibility = View.VISIBLE
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        dbExecutor.shutdown()
    }

    private inner class ScheduledMessageHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val textContactName: TextView = itemView.findViewById(R.id.text_contact_name)
        val textStatus: TextView = itemView.findViewById(R.id.text_status)
        val textMessage: TextView = itemView.findViewById(R.id.text_message)
        val textTime: TextView = itemView.findViewById(R.id.text_time)
        val textMediaPath: TextView = itemView.findViewById(R.id.text_media_path)
        val imageMediaType: ImageView = itemView.findViewById(R.id.image_media_type)
        val imageRecurring: ImageView = itemView.findViewById(R.id.image_recurring)
        val btnDelete: ImageButton = itemView.findViewById(R.id.btn_delete)
        val layoutMedia: LinearLayout = itemView.findViewById(R.id.layout_media)

        fun bind(message: ScheduledMessage) {
            textContactName.text = message.contactName
            textStatus.text = message.status

            when (message.status) {
                "PENDING" -> textStatus.setTextColor(ContextCompat.getColor(itemView.context, android.R.color.holo_green_dark))
                "SENT" -> textStatus.setTextColor(ContextCompat.getColor(itemView.context, android.R.color.holo_blue_dark))
                else -> textStatus.setTextColor(ContextCompat.getColor(itemView.context, android.R.color.holo_red_dark))
            }

            textMessage.text = message.messageText
            val sdf = SimpleDateFormat("MMM dd, yyyy, HH:mm", Locale.getDefault())
            textTime.text = sdf.format(Date(message.scheduledTime))

            imageRecurring.visibility = if (message.isRecurring) View.VISIBLE else View.GONE

            if (!message.mediaPath.isNullOrEmpty()) {
                layoutMedia.visibility = View.VISIBLE
                textMediaPath.text = message.mediaPath
                when (message.mediaType) {
                    "VIDEO" -> imageMediaType.setImageResource(android.R.drawable.presence_video_busy)
                    "DOCUMENT" -> imageMediaType.setImageResource(android.R.drawable.ic_menu_save)
                    "AUDIO" -> imageMediaType.setImageResource(android.R.drawable.ic_media_play)
                    else -> imageMediaType.setImageResource(android.R.drawable.ic_menu_gallery)
                }
            } else {
                layoutMedia.visibility = View.GONE
            }

            btnDelete.setOnClickListener {
                dbExecutor.execute {
                    val db = AppDatabase.getInstance(itemView.context)
                    db.scheduledMessageDao().delete(message)
                    SchedulerHelper.scheduleNextAlarm(itemView.context)
                    runOnUiThread {
                        Toast.makeText(itemView.context, "Jadwal dihapus", Toast.LENGTH_SHORT).show()
                        loadScheduledMessages()
                    }
                }
            }

            itemView.setOnClickListener {
                val intent = Intent(itemView.context, EditScheduledMessageActivity::class.java).apply {
                    putExtra("message_id", message.id)
                }
                itemView.context.startActivity(intent)
            }
        }
    }

    private inner class ScheduledMessageAdapter : RecyclerView.Adapter<ScheduledMessageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ScheduledMessageHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_scheduled_message, parent, false)
            return ScheduledMessageHolder(view)
        }

        override fun onBindViewHolder(holder: ScheduledMessageHolder, position: Int) {
            holder.bind(filteredList[position])
        }

        override fun getItemCount(): Int = filteredList.size
    }
}
