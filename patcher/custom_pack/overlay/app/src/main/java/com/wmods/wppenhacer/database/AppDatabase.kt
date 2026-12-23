package com.wmods.wppenhacer.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.wmods.wppenhacer.scheduler.db.UniversalRecipientEntity
import com.wmods.wppenhacer.scheduler.db.UniversalSchedulerDao
import com.wmods.wppenhacer.scheduler.db.UniversalTaskEntity
import com.wmods.wppenhacer.scheduler.db.UniversalTemplateEntity

@Database(
    entities = [
        ScheduledMessage::class,
        AutoReplyRule::class,
        FakeChatBackup::class,
        UniversalTaskEntity::class,
        UniversalTemplateEntity::class,
        UniversalRecipientEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun scheduledMessageDao(): ScheduledMessageDao
    abstract fun autoReplyRuleDao(): AutoReplyRuleDao
    abstract fun fakeChatBackupDao(): FakeChatBackupDao
    abstract fun universalSchedulerDao(): UniversalSchedulerDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        @JvmStatic
        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "wa_enhancer_app.db"
                )
                    .allowMainThreadQueries()
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
