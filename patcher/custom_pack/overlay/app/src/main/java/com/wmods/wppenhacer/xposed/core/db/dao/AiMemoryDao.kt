package com.wmods.wppenhacer.xposed.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.wmods.wppenhacer.xposed.core.db.entity.AiMemoryEntity

@Dao
interface AiMemoryDao {
    @Insert
    fun insertMemory(memory: AiMemoryEntity)

    @Query("SELECT * FROM ai_memory WHERE jid = :jid ORDER BY timestamp ASC")
    fun getMemoriesByJid(jid: String): List<AiMemoryEntity>

    @Query("DELETE FROM ai_memory WHERE id IN (SELECT id FROM ai_memory WHERE jid = :jid ORDER BY timestamp ASC LIMIT 1)")
    fun deleteOldestMemory(jid: String)

    @Query("SELECT COUNT(*) FROM ai_memory WHERE jid = :jid")
    fun getMemoryCount(jid: String): Int

    @Query("DELETE FROM ai_memory WHERE jid = :jid")
    fun clearMemoriesForJid(jid: String)
}
