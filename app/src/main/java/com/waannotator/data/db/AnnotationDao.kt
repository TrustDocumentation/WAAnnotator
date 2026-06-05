package com.waannotator.data.db

import androidx.lifecycle.LiveData
import androidx.room.*
import com.waannotator.data.model.ChatAnnotation
import kotlinx.coroutines.flow.Flow

@Dao
interface AnnotationDao {

    // TRACE: getAll() → returns all non-archived annotations ordered by updated_at DESC.
    @Query("SELECT * FROM chat_annotations WHERE archived = 0 ORDER BY updated_at DESC")
    fun getAllLive(): LiveData<List<ChatAnnotation>>

    @Query("SELECT * FROM chat_annotations WHERE archived = 0 ORDER BY updated_at DESC")
    fun getAllFlow(): Flow<List<ChatAnnotation>>

    @Query("SELECT * FROM chat_annotations ORDER BY updated_at DESC")
    suspend fun getAllSuspend(): List<ChatAnnotation>

    // TRACE: getByChatId() → looks up single annotation by chatId (slug).
    @Query("SELECT * FROM chat_annotations WHERE chat_id = :chatId LIMIT 1")
    suspend fun getByChatId(chatId: String): ChatAnnotation?

    @Query("SELECT * FROM chat_annotations WHERE chat_id = :chatId LIMIT 1")
    fun getByChatIdLive(chatId: String): LiveData<ChatAnnotation?>

    // TRACE: upsert() → INSERT OR REPLACE. Room handles conflict on primary key.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(annotation: ChatAnnotation)

    @Delete
    suspend fun delete(annotation: ChatAnnotation)

    @Query("DELETE FROM chat_annotations WHERE chat_id = :chatId")
    suspend fun deleteByChatId(chatId: String)

    // TRACE: search() → full-text filter across title, notes, chatName, project, tags, quickBadge.
    @Query("""
        SELECT * FROM chat_annotations 
        WHERE archived = 0 AND (
            title LIKE '%' || :query || '%' OR
            notes LIKE '%' || :query || '%' OR
            chat_name LIKE '%' || :query || '%' OR
            project LIKE '%' || :query || '%' OR
            tags LIKE '%' || :query || '%' OR
            quick_badge LIKE '%' || :query || '%' OR
            status LIKE '%' || :query || '%'
        )
        ORDER BY updated_at DESC
    """)
    fun searchFlow(query: String): Flow<List<ChatAnnotation>>

    // TRACE: getByStatus() → filter by exact status label.
    @Query("SELECT * FROM chat_annotations WHERE archived = 0 AND status = :status ORDER BY updated_at DESC")
    fun getByStatusFlow(status: String): Flow<List<ChatAnnotation>>

    // TRACE: getByPriority() → filter by priority label.
    @Query("SELECT * FROM chat_annotations WHERE archived = 0 AND priority = :priority ORDER BY updated_at DESC")
    fun getByPriorityFlow(priority: String): Flow<List<ChatAnnotation>>

    // TRACE: getFollowUps() → all annotations with a follow_up_date set, not archived.
    @Query("SELECT * FROM chat_annotations WHERE archived = 0 AND follow_up_date != '' ORDER BY follow_up_date ASC")
    fun getFollowUpsFlow(): Flow<List<ChatAnnotation>>

    // TRACE: getOverdue() → annotations where follow_up_date <= today and not archived.
    //        Date comparison works because ISO format yyyy-MM-dd sorts lexicographically.
    @Query("""
        SELECT * FROM chat_annotations 
        WHERE archived = 0 AND follow_up_date != '' AND follow_up_date <= :todayIso
        ORDER BY follow_up_date ASC
    """)
    suspend fun getOverdue(todayIso: String): List<ChatAnnotation>

    // TRACE: getUrgent() → High priority OR Urgent status.
    @Query("""
        SELECT * FROM chat_annotations 
        WHERE archived = 0 AND (priority = 'High' OR status = 'Urgent')
        ORDER BY updated_at DESC
    """)
    fun getUrgentFlow(): Flow<List<ChatAnnotation>>

    // TRACE: updateLastNotified() → marks annotation as notified today to prevent duplicate alarms.
    @Query("UPDATE chat_annotations SET last_notified_date = :dateIso WHERE chat_id = :chatId")
    suspend fun updateLastNotified(chatId: String, dateIso: String)

    // TRACE: getCount() → total non-archived annotation count, for dashboard badge.
    @Query("SELECT COUNT(*) FROM chat_annotations WHERE archived = 0")
    fun getCountLive(): LiveData<Int>

    // TRACE: getOverdueCount() → count of overdue follow-ups for floating button badge.
    @Query("""
        SELECT COUNT(*) FROM chat_annotations 
        WHERE archived = 0 AND follow_up_date != '' AND follow_up_date <= :todayIso
    """)
    fun getOverdueCountLive(todayIso: String): LiveData<Int>
}
