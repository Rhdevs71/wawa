package com.wmods.wppenhacer.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.base.BaseActivity
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.AutoReplyRule
import com.wmods.wppenhacer.databinding.ActivityAutoReplyBinding
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class AutoReplyActivity : BaseActivity() {

    private lateinit var binding: ActivityAutoReplyBinding
    private lateinit var adapter: AutoReplyRuleAdapter
    private var rulesList: List<AutoReplyRule> = emptyList()
    private val dbExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAutoReplyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        binding.switchGlobalAutoReply.isChecked = prefs.getBoolean("auto_reply_enabled", false)
        binding.switchGlobalAutoReply.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("auto_reply_enabled", isChecked).apply()
            try {
                val file = File(filesDir.parentFile, "shared_prefs/${packageName}_preferences.xml")
                if (file.exists()) {
                    file.setReadable(true, false)
                }
            } catch (_: Exception) {}
            Toast.makeText(this, if (isChecked) "Auto Reply diaktifkan" else "Auto Reply dinonaktifkan", Toast.LENGTH_SHORT).show()
        }

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = AutoReplyRuleAdapter()
        binding.recyclerView.adapter = adapter

        binding.fabAdd.setOnClickListener {
            startActivity(Intent(this, EditAutoReplyRuleActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        loadAutoReplyRules()
    }

    private fun loadAutoReplyRules() {
        dbExecutor.execute {
            val db = AppDatabase.getInstance(this)
            val list = db.autoReplyRuleDao().getAll()
            runOnUiThread {
                rulesList = list
                if (rulesList.isEmpty()) {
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

    private inner class AutoReplyRuleAdapter : RecyclerView.Adapter<AutoReplyRuleHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AutoReplyRuleHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_auto_reply_rule, parent, false)
            return AutoReplyRuleHolder(view)
        }

        override fun onBindViewHolder(holder: AutoReplyRuleHolder, position: Int) {
            holder.bind(rulesList[position])
        }

        override fun getItemCount(): Int = rulesList.size
    }

    private inner class AutoReplyRuleHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val textTrigger: TextView = itemView.findViewById(R.id.text_trigger)
        val textReply: TextView = itemView.findViewById(R.id.text_reply)
        val textTargetType: TextView = itemView.findViewById(R.id.text_target_type)
        val textActiveHours: TextView = itemView.findViewById(R.id.text_active_hours)
        val textMatchingType: TextView = itemView.findViewById(R.id.text_matching_type)
        val switchRuleEnabled: MaterialSwitch = itemView.findViewById(R.id.switch_rule_enabled)
        val btnDelete: ImageButton = itemView.findViewById(R.id.btn_delete)

        fun bind(rule: AutoReplyRule) {
            textTrigger.text = "Keyword: ${rule.keywords}"
            textReply.text = "Reply: ${rule.replyText}"
            textTargetType.text = "Target: ${rule.targetType}"
            textMatchingType.text = "Matching: ${rule.matchingType}"

            if (!rule.activeHoursStart.isNullOrEmpty() && !rule.activeHoursEnd.isNullOrEmpty()) {
                textActiveHours.text = "Hours: ${rule.activeHoursStart} - ${rule.activeHoursEnd}"
            } else {
                textActiveHours.text = "Hours: 24/7"
            }

            switchRuleEnabled.setOnCheckedChangeListener(null)
            switchRuleEnabled.isChecked = rule.isEnabled
            switchRuleEnabled.setOnCheckedChangeListener { _, isChecked ->
                dbExecutor.execute {
                    val db = AppDatabase.getInstance(itemView.context)
                    val updated = rule.copy(isEnabled = isChecked)
                    db.autoReplyRuleDao().update(updated)
                    syncRulesToSharedPreferences(itemView.context)
                }
            }

            btnDelete.setOnClickListener {
                dbExecutor.execute {
                    val db = AppDatabase.getInstance(itemView.context)
                    db.autoReplyRuleDao().delete(rule)
                    syncRulesToSharedPreferences(itemView.context)
                    runOnUiThread { loadAutoReplyRules() }
                }
            }

            itemView.setOnClickListener {
                val intent = Intent(itemView.context, EditAutoReplyRuleActivity::class.java).apply {
                    putExtra("rule_id", rule.id)
                }
                itemView.context.startActivity(intent)
            }
        }
    }

    companion object {
        @JvmStatic
        fun syncRulesToSharedPreferences(context: Context) {
            val appContext = context.applicationContext
            Executors.newSingleThreadExecutor().execute {
                try {
                    val db = AppDatabase.getInstance(appContext)
                    val rules = db.autoReplyRuleDao().getAll()
                    val array = JSONArray()

                    for (rule in rules) {
                        val obj = JSONObject().apply {
                            put("id", rule.id)
                            put("keywords", rule.keywords)
                            put("matchingType", rule.matchingType)
                            put("replyText", rule.replyText)
                            put("quoteOriginal", rule.quoteOriginal)
                            put("delaySeconds", rule.delaySeconds)
                            put("targetType", rule.targetType)
                            put("activeHoursStart", rule.activeHoursStart)
                            put("activeHoursEnd", rule.activeHoursEnd)
                            put("isEnabled", rule.isEnabled)
                            put("isForward", rule.isForward)
                            put("forwardJid", rule.forwardJid)
                            put("isAi", rule.isAi)
                            put("ignoreCase", rule.ignoreCase)
                            put("targetContacts", rule.targetContacts)
                            put("replyType", rule.replyType)
                            put("aiProvider", rule.aiProvider)
                            put("aiPrompt", rule.aiPrompt)
                            put("targetApp", rule.targetApp)
                        }
                        array.put(obj)
                    }

                    val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
                    prefs.edit().putString("auto_reply_rules", array.toString()).commit()
                    val file = File(appContext.filesDir.parentFile, "shared_prefs/${appContext.packageName}_preferences.xml")
                    if (file.exists()) {
                        file.setReadable(true, false)
                    }
                    val prefsChangedIntent = Intent("${com.wmods.wppenhacer.BuildConfig.APPLICATION_ID}.PREFS_CHANGED")
                    appContext.sendBroadcast(prefsChangedIntent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }
}
