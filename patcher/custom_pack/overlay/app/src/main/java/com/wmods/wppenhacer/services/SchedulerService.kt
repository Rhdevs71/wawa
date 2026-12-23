package com.wmods.wppenhacer.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.database.AppDatabase
import com.wmods.wppenhacer.database.ScheduledMessage
import com.wmods.wppenhacer.database.SchedulerHelper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SchedulerService : Service() {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val channelId = "scheduler_service_channel"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = createNotification("Scheduler background monitoring active")
        startForeground(1122, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        executor.execute {
            try {
                processPendingMessages(this@SchedulerService)
            } catch (e: Exception) {
                Log.e(TAG, "Error in scheduler: ${e.message}")
            } finally {
                SchedulerHelper.scheduleNextAlarm(this@SchedulerService)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "SchedulerService"

        fun processNow(context: Context) {
            try {
                processPendingMessages(context)
            } catch (e: Exception) {
                Log.e(TAG, "Error in scheduler: ${e.message}")
            } finally {
                SchedulerHelper.scheduleNextAlarm(context)
            }
        }

        private fun processPendingMessages(context: Context) {
            val db = AppDatabase.getInstance(context)
            val now = System.currentTimeMillis()
            val pendingMessages = db.scheduledMessageDao().getPendingBefore(now)

            if (pendingMessages.isEmpty()) {
                return
            }

            Log.d(TAG, "processPendingMessages: found ${pendingMessages.size} pending messages at $now")
            for (message in pendingMessages) {
                Log.d(TAG, "processPendingMessages: sending message id ${message.id} to JID: ${message.jid}")
                db.scheduledMessageDao().update(message.copy(status = "PROCESSING"))
                sendMessageToWhatsApp(context, message)
            }
        }

        private fun sendMessageToWhatsApp(context: Context, message: ScheduledMessage) {
            val targetPkg = message.targetPackage ?: "BOTH"
            val intent = Intent("com.wmods.wppenhacer.SCHEDULED_SEND").apply {
                putExtra("id", message.id)
                putExtra("jid", message.jid)
                putExtra("messageText", message.messageText)
                putExtra("mediaPath", message.mediaPath)
                putExtra("mediaType", message.mediaType)
            }

            if (targetPkg == "BOTH" || targetPkg == "com.whatsapp") {
                val broadcastWpp = Intent(intent).apply { `package` = "com.whatsapp" }
                context.sendBroadcast(broadcastWpp)
                Log.d(TAG, "Broadcast sent to com.whatsapp")
            }

            if (targetPkg == "BOTH" || targetPkg == "com.whatsapp.w4b") {
                val broadcastBusiness = Intent(intent).apply { `package` = "com.whatsapp.w4b" }
                context.sendBroadcast(broadcastBusiness)
                Log.d(TAG, "Broadcast sent to com.whatsapp.w4b")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                channelId,
                "Scheduler Background Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(serviceChannel)
        }
    }

    private fun createNotification(content: String): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Message Scheduler Active")
            .setContentText(content)
            .setSmallIcon(R.mipmap.launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
