package com.waannotator.data.repository

import android.content.Context
import androidx.lifecycle.LiveData
import com.waannotator.data.db.AnnotationDatabase
import com.waannotator.data.model.ChatAnnotation
import com.waannotator.util.DateUtil
import com.waannotator.util.SlugUtil
import kotlinx.coroutines.flow.Flow

class AnnotationRepository(context: Context) {

    private val dao = AnnotationDatabase.getInstance(context).annotationDao()

    // ── Read ──────────────────────────────────────────────────────────────────

    fun getAllLive(): LiveData<List<ChatAnnotation>> = dao.getAllLive()

    fun getAllFlow(): Flow<List<ChatAnnotation>> = dao.getAllFlow()

    suspend fun getByChatId(chatId: String): ChatAnnotation? = dao.getByChatId(chatId)

    fun getByChatIdLive(chatId: String): LiveData<ChatAnnotation?> = dao.getByChatIdLive(chatId)

    fun searchFlow(query: String): Flow<List<ChatAnnotation>> = dao.searchFlow(query)

    fun getByStatusFlow(status: String): Flow<List<ChatAnnotation>> = dao.getByStatusFlow(status)

    fun getByPriorityFlow(priority: String): Flow<List<ChatAnnotation>> = dao.getByPriorityFlow(priority)

    fun getFollowUpsFlow(): Flow<List<ChatAnnotation>> = dao.getFollowUpsFlow()

    fun getUrgentFlow(): Flow<List<ChatAnnotation>> = dao.getUrgentFlow()

    suspend fun getOverdue(): List<ChatAnnotation> = dao.getOverdue(DateUtil.todayIso())

    fun getCountLive(): LiveData<Int> = dao.getCountLive()

    fun getOverdueCountLive(): LiveData<Int> = dao.getOverdueCountLive(DateUtil.todayIso())

    // ── Write ─────────────────────────────────────────────────────────────────

    // TRACE: save() → builds chatId from chatName slug → upserts to Room.
    //        Postcondition: annotation row exists in DB; LiveData observers notified.
    suspend fun save(annotation: ChatAnnotation): ChatAnnotation {
        val toSave = annotation.copy(updatedAt = System.currentTimeMillis())
        dao.upsert(toSave)
        return toSave
    }

    // TRACE: saveForChat() → convenience method used by overlay. Reads existing,
    //        merges fields, saves. Used when only some fields change (e.g. Mark Complete).
    suspend fun saveForChat(chatName: String, block: (ChatAnnotation) -> ChatAnnotation): ChatAnnotation {
        val chatId = SlugUtil.slugify(chatName)
        val existing = dao.getByChatId(chatId) ?: ChatAnnotation(chatId = chatId, chatName = chatName)
        val updated = block(existing).copy(updatedAt = System.currentTimeMillis())
        dao.upsert(updated)
        return updated
    }

    suspend fun delete(annotation: ChatAnnotation) = dao.delete(annotation)

    suspend fun deleteByChatId(chatId: String) = dao.deleteByChatId(chatId)

    suspend fun markComplete(chatId: String) {
        val existing = dao.getByChatId(chatId) ?: return
        dao.upsert(existing.copy(status = "Completed", updatedAt = System.currentTimeMillis()))
    }

    suspend fun updateLastNotified(chatId: String) =
        dao.updateLastNotified(chatId, DateUtil.todayIso())

    // ── CSV Export ────────────────────────────────────────────────────────────

    // TRACE: exportCsv() → getAll → build CSV string with headers.
    //        Postcondition: returns CSV string; caller writes to file.
    suspend fun exportCsv(): String {
        val all = dao.getAllSuspend()
        val sb = StringBuilder()
        sb.appendLine("Chat Name,Title,Status,Priority,Quick Badge,Project,Notes,Tags,Follow-up Date,Created At,Updated At")
        all.forEach { a ->
            sb.appendLine(listOf(
                a.chatName, a.title, a.status, a.priority, a.quickBadge,
                a.project, a.notes.replace("\n", " "), a.tags, a.followUpDate,
                DateUtil.formatTimestamp(a.createdAt), DateUtil.formatTimestamp(a.updatedAt)
            ).joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
        }
        return sb.toString()
    }
}
