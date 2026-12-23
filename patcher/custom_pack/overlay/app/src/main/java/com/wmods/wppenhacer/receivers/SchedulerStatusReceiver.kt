package com.wmods.wppenhacer.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.SchedulerHelper
import java.util.concurrent.Executors

class SchedulerStatusReceiver : BroadcastReceiver() {

    private val executor = Executors.newSingleThreadExecutor()

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val success = intent.getBooleanExtra("success", false)
        Log.d("SchedulerStatusReceiver", "Message status callback received: id=$id, success=$success")

        if (id == -1) return

        val appContext = context.applicationContext
        executor.execute {
            try {
                val db = AppDatabase.getInstance(appContext)
                val message = db.scheduledMessageDao().getById(id) ?: return@execute

                if (success) {
                    if (message.isRecurring) {
                        val nextTime = SchedulerHelper.calculateNextOccurrence(message)
                        if (nextTime > 0) {
                            val updated = message.copy(scheduledTime = nextTime, status = "PENDING")
                            db.scheduledMessageDao().update(updated)
                            SchedulerHelper.scheduleNextAlarm(appContext)
                            return@execute
                        }
                    }

                    if (message.autoDelete) {
                        db.scheduledMessageDao().deleteById(id)
                    } else {
                        db.scheduledMessageDao().update(message.copy(status = "SENT"))
                    }
                } else {
                    db.scheduledMessageDao().update(message.copy(status = "FAILED"))
                }
            } catch (e: Exception) {
                Log.e("SchedulerStatusReceiver", "Error updating message status: ${e.message}")
            }
        }
    }
}
