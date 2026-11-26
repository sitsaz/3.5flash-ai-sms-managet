package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsDao {
    @Query(
        """
        SELECT s.id, s.threadId, s.address, s.normalizedAddress, s.contactName,
               s.body, s.timestamp, s.isOutgoing, s.deliveryStatus,
               (SELECT COUNT(*) FROM sms_messages u
                WHERE u.threadId = s.threadId AND u.isRead = 0 AND u.isOutgoing = 0) AS unreadCount,
               CASE WHEN pt.threadId IS NOT NULL THEN 1 ELSE 0 END AS isPinned,
               COALESCE(pt.pinnedAt, 0) AS pinnedAt
        FROM sms_messages s
        INNER JOIN (
            SELECT threadId, MAX(timestamp) AS maxTs
            FROM sms_messages
            GROUP BY threadId
        ) latest ON s.threadId = latest.threadId AND s.timestamp = latest.maxTs
        LEFT JOIN pinned_threads pt ON s.threadId = pt.threadId
        GROUP BY s.threadId
        ORDER BY isPinned DESC, pinnedAt DESC, s.timestamp DESC
        """
    )
    fun observeConversations(): Flow<List<ConversationRow>>

    @Query("SELECT * FROM sms_messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    fun observeThreadMessages(threadId: Long): Flow<List<SmsMessage>>

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE (:query = '' OR body LIKE '%' || :query || '%' OR sender LIKE '%' || :query || '%' OR address LIKE '%' || :query || '%' OR IFNULL(contactName, '') LIKE '%' || :query || '%')
          AND (:startMs <= 0 OR timestamp >= :startMs)
          AND (:endMs <= 0 OR timestamp <= :endMs)
        ORDER BY timestamp DESC
        """
    )
    fun searchSms(query: String, startMs: Long, endMs: Long): Flow<List<SmsMessage>>

    @Query(
        """
        SELECT sms_messages.* FROM sms_messages
        JOIN sms_messages_fts ON sms_messages.id = sms_messages_fts.rowid
        WHERE sms_messages_fts MATCH :ftsQuery
          AND (:startMs <= 0 OR sms_messages.timestamp >= :startMs)
          AND (:endMs <= 0 OR sms_messages.timestamp <= :endMs)
        ORDER BY sms_messages.timestamp DESC
        """
    )
    fun searchSmsFts(ftsQuery: String, startMs: Long, endMs: Long): Flow<List<SmsMessage>>

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE timestamp >= :startMs AND timestamp <= :endMs
        ORDER BY timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun getSmsInRange(startMs: Long, endMs: Long, limit: Int): List<SmsMessage>

    @Query("SELECT COUNT(*) FROM sms_messages WHERE timestamp >= :startMs AND timestamp <= :endMs")
    suspend fun countSmsInRange(startMs: Long, endMs: Long): Int

    @Query("SELECT * FROM sms_messages WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<SmsMessage>

    @Query("SELECT * FROM sms_messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SmsMessage?

    @Query("SELECT * FROM sms_messages WHERE normalizedAddress = :normalizedAddress ORDER BY timestamp DESC LIMIT 1")
    suspend fun findLatestByNormalizedAddress(normalizedAddress: String): SmsMessage?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: SmsMessage): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(messages: List<SmsMessage>)

    @Query("UPDATE sms_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: String)

    @Query("UPDATE sms_messages SET systemSmsId = :systemId WHERE id = :id")
    suspend fun updateSystemSmsId(id: Long, systemId: Long)

    @Query("UPDATE sms_messages SET isRead = 1 WHERE threadId = :threadId AND isRead = 0")
    suspend fun markThreadRead(threadId: Long)

    @Query("UPDATE sms_messages SET contactName = :contactName WHERE normalizedAddress = :normalizedAddress")
    suspend fun updateContactNameForAddress(normalizedAddress: String, contactName: String?)

    @Query("DELETE FROM sms_messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)

    @Query("DELETE FROM sms_messages WHERE threadId = :threadId")
    suspend fun deleteThread(threadId: Long)

    @Query("SELECT COALESCE(MAX(threadId), 1000) + 1 FROM sms_messages")
    suspend fun nextSyntheticThreadId(): Long

    @Query("SELECT * FROM sms_messages ORDER BY timestamp DESC")
    suspend fun getAllForBackup(): List<SmsMessage>

    @Query("SELECT COUNT(*) FROM sms_messages WHERE normalizedAddress = :normalizedAddress AND timestamp = :timestamp AND body = :body")
    suspend fun countExactMatch(normalizedAddress: String, timestamp: Long, body: String): Int

    @Query("SELECT threadId FROM sms_messages WHERE normalizedAddress = :normalizedAddress ORDER BY timestamp DESC LIMIT 1")
    suspend fun findThreadIdByNormalizedAddress(normalizedAddress: String): Long?

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE threadId = :threadId
        ORDER BY timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun getThreadMessagesForAi(threadId: Long, limit: Int): List<SmsMessage>

    @Query("UPDATE sms_messages SET isPinned = :pinned, pinnedAt = :pinnedAt WHERE id = :id")
    suspend fun setMessagePinned(id: Long, pinned: Boolean, pinnedAt: Long)

    @Query("SELECT * FROM sms_messages WHERE threadId = :threadId AND isPinned = 1 ORDER BY pinnedAt DESC, timestamp DESC")
    fun observePinnedMessagesInThread(threadId: Long): Flow<List<SmsMessage>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun pinThread(pinnedThread: PinnedThreadEntity)

    @Query("DELETE FROM pinned_threads WHERE threadId = :threadId")
    suspend fun unpinThread(threadId: Long)

    @Query("SELECT * FROM sms_messages WHERE threadId = :threadId AND isOutgoing = 0 ORDER BY timestamp ASC, id ASC")
    fun observeIncomingThreadMessages(threadId: Long): Flow<List<SmsMessage>>

    @Query("SELECT * FROM sms_messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    suspend fun getThreadMessagesOnce(threadId: Long): List<SmsMessage>

    @Query("SELECT DISTINCT threadId FROM sms_messages")
    suspend fun getAllThreadIds(): List<Long>

    @Query("SELECT COUNT(*) FROM pinned_threads WHERE threadId = :threadId")
    suspend fun isThreadPinned(threadId: Long): Int

    @Query("UPDATE sms_messages SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllMessagesRead()

    @Query("SELECT systemSmsId, isPinned, pinnedAt FROM sms_messages WHERE systemSmsId IS NOT NULL AND isPinned = 1")
    suspend fun getPinnedSystemSmsMeta(): List<PinnedSystemSmsMeta>
}

data class PinnedSystemSmsMeta(
    val systemSmsId: Long,
    val isPinned: Boolean,
    val pinnedAt: Long
)

@Dao
interface SmsThreadDao {
    @Query("SELECT * FROM sms_threads ORDER BY isPinned DESC, pinnedAt DESC, lastMessageTimestamp DESC")
    fun observeThreads(): Flow<List<SmsThreadEntity>>

    @Transaction
    @Query("SELECT * FROM sms_threads ORDER BY isPinned DESC, pinnedAt DESC, lastMessageTimestamp DESC")
    fun observeThreadsWithMessages(): Flow<List<SmsThreadWithMessages>>

    @Transaction
    @Query("SELECT * FROM sms_threads WHERE threadId = :threadId LIMIT 1")
    fun observeThreadWithMessages(threadId: Long): Flow<SmsThreadWithMessages?>

    @Query("SELECT * FROM sms_threads WHERE threadId = :threadId LIMIT 1")
    suspend fun getThreadById(threadId: Long): SmsThreadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThread(thread: SmsThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertThreads(threads: List<SmsThreadEntity>)

    @Query("UPDATE sms_threads SET unreadCount = 0, updatedAt = :updatedAt WHERE threadId = :threadId")
    suspend fun markThreadRead(threadId: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE sms_threads SET isPinned = :pinned, pinnedAt = :pinnedAt, updatedAt = :updatedAt WHERE threadId = :threadId")
    suspend fun updateThreadPin(threadId: Long, pinned: Boolean, pinnedAt: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE sms_threads SET unreadCount = 0, updatedAt = :updatedAt WHERE unreadCount > 0")
    suspend fun markAllThreadsRead(updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM sms_threads WHERE threadId = :threadId")
    suspend fun deleteThread(threadId: Long)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notification_items ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<NotificationItem>>

    @Query(
        """
        SELECT * FROM notification_items
        WHERE (:query = '' OR body LIKE '%' || :query || '%' OR sender LIKE '%' || :query || '%' OR senderOrTitle LIKE '%' || :query || '%' OR appName LIKE '%' || :query || '%' OR subText LIKE '%' || :query || '%')
          AND (:startMs <= 0 OR timestamp >= :startMs)
          AND (:endMs <= 0 OR timestamp <= :endMs)
        ORDER BY timestamp DESC
        """
    )
    fun searchNotifications(query: String, startMs: Long, endMs: Long): Flow<List<NotificationItem>>

    @Query(
        """
        SELECT notification_items.* FROM notification_items
        JOIN notification_items_fts ON notification_items.id = notification_items_fts.rowid
        WHERE notification_items_fts MATCH :ftsQuery
          AND (:startMs <= 0 OR notification_items.timestamp >= :startMs)
          AND (:endMs <= 0 OR notification_items.timestamp <= :endMs)
        ORDER BY notification_items.timestamp DESC
        """
    )
    fun searchNotificationsFts(ftsQuery: String, startMs: Long, endMs: Long): Flow<List<NotificationItem>>

    @Query(
        """
        SELECT * FROM notification_items
        WHERE timestamp >= :startMs AND timestamp <= :endMs
        ORDER BY timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun getNotificationsInRange(startMs: Long, endMs: Long, limit: Int): List<NotificationItem>

    @Query(
        """
        SELECT * FROM notification_items
        WHERE packageName = :packageName
          AND timestamp >= :startMs AND timestamp <= :endMs
        ORDER BY timestamp DESC
        LIMIT :limit
        """
    )
    suspend fun getNotificationsByPackageInRange(
        packageName: String,
        startMs: Long,
        endMs: Long,
        limit: Int
    ): List<NotificationItem>

    @Query("SELECT COUNT(*) FROM notification_items WHERE timestamp >= :startMs AND timestamp <= :endMs")
    suspend fun countNotificationsInRange(startMs: Long, endMs: Long): Int

    @Query("SELECT * FROM notification_items WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<NotificationItem>

    @Query("SELECT * FROM notification_items WHERE notificationKey = :key AND body = :body AND timestamp > :sinceMs LIMIT 1")
    suspend fun findRecentDuplicate(key: String, body: String, sinceMs: Long): NotificationItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(notification: NotificationItem): Long

    @Query("DELETE FROM notification_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM notification_items")
    suspend fun clearAll()

    @Query("SELECT * FROM notification_items ORDER BY timestamp DESC")
    suspend fun getAllForBackup(): List<NotificationItem>

    @Query("SELECT COUNT(*) FROM notification_items WHERE notificationKey = :key AND timestamp = :timestamp AND body = :body")
    suspend fun countExactMatch(key: String, timestamp: Long, body: String): Int

    @Query("UPDATE notification_items SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllNotificationsRead()

    @Query("DELETE FROM notification_items WHERE packageName IN (:packages)")
    suspend fun deleteByPackageNames(packages: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(notifications: List<NotificationItem>)
}

@Dao
interface AiTopicDao {
    @Query("SELECT * FROM ai_topics ORDER BY updatedAt DESC")
    fun observeTopics(): Flow<List<AiTopicEntity>>

    @Query("SELECT * FROM ai_topics WHERE id = :topicId LIMIT 1")
    suspend fun getTopicById(topicId: Long): AiTopicEntity?

    @Query("SELECT * FROM ai_topics WHERE id = :topicId LIMIT 1")
    fun observeTopic(topicId: Long): Flow<AiTopicEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTopic(topic: AiTopicEntity): Long

    @Update
    suspend fun updateTopic(topic: AiTopicEntity)

    @Query("DELETE FROM ai_topics WHERE id = :topicId")
    suspend fun deleteTopic(topicId: Long)

    @Query("SELECT * FROM ai_chat_messages WHERE topicId = :topicId ORDER BY timestamp ASC, id ASC")
    fun observeMessagesForTopic(topicId: Long): Flow<List<AiChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages ORDER BY timestamp ASC, id ASC")
    fun observeAllChatMessages(): Flow<List<AiChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE topicId = :topicId ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesForTopicOnce(topicId: Long): List<AiChatMessageEntity>

    @Transaction
    @Query("SELECT * FROM ai_topics ORDER BY updatedAt DESC")
    fun observeTopicsWithMessages(): Flow<List<AiTopicWithMessages>>

    @Transaction
    @Query("SELECT * FROM ai_topics WHERE selectedThreadId = :threadId ORDER BY updatedAt DESC")
    fun observeTopicsForSmsThread(threadId: Long): Flow<List<AiTopicWithMessages>>

    @Transaction
    @Query("SELECT * FROM ai_topics WHERE id = :topicId LIMIT 1")
    fun observeTopicWithMessages(topicId: Long): Flow<AiTopicWithMessages?>

    @Query("SELECT * FROM ai_chat_messages WHERE xmlContent != '' ORDER BY timestamp DESC")
    fun observeXmlChatLogs(): Flow<List<AiChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChatMessage(message: AiChatMessageEntity): Long

    @Query("DELETE FROM ai_chat_messages WHERE id = :messageId")
    suspend fun deleteChatMessage(messageId: Long)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<SearchHistoryEntity>>

    @Query("SELECT * FROM search_history ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<SearchHistoryEntity>>

    @Query("SELECT * FROM search_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SearchHistoryEntity?

    @Query(
        """
        SELECT * FROM search_history
        WHERE query = :query
          AND origin = :origin
          AND sourceFilter = :sourceFilter
          AND directionFilter = :directionFilter
          AND sortOrder = :sortOrder
          AND dateStartMs = :dateStartMs
          AND dateEndMs = :dateEndMs
        ORDER BY timestamp DESC
        LIMIT 1
        """
    )
    suspend fun findMatchingEntry(
        query: String,
        origin: String,
        sourceFilter: String,
        directionFilter: String,
        sortOrder: String,
        dateStartMs: Long,
        dateEndMs: Long
    ): SearchHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: SearchHistoryEntity): Long

    @Query("DELETE FROM search_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM search_history")
    suspend fun clearAll()
}
