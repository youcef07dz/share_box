package com.example.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "transfer_records")
data class TransferRecordEntity(
    @PrimaryKey val id: String,
    val peerId: String,
    val peerName: String,
    val name: String,
    val relativePath: String,
    val kind: String,
    val direction: String,
    val transportId: String,
    val bandLabel: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val status: String,
    val localUriOrPath: String?,
    val sha256Verified: Boolean?,
    val errorMessage: String?,
    val obbPackageName: String?,
    val createdAtMs: Long,
    val completedAtMs: Long?,
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val messageId: String,
    val peerId: String,
    val senderId: String,
    val senderName: String,
    val body: String,
    val timestampMs: Long,
    val isOutgoing: Boolean,
    val delivered: Boolean,
    val attachedFileName: String?,
)

@Entity(tableName = "paired_peers")
data class PairedPeerEntity(
    @PrimaryKey val deviceId: String,
    val deviceName: String,
    val hostIp: String,
    val controlPort: Int,
    val dataPort: Int,
    val sessionToken: String,
    val transportsCsv: String,
    val activeBand: String,
    val bluetoothAddress: String?,
    val lastSeenMs: Long,
)

@Dao
interface TransferRecordDao {
    @Query("SELECT * FROM transfer_records ORDER BY createdAtMs DESC LIMIT 100")
    fun observeRecent(): Flow<List<TransferRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: TransferRecordEntity)

    @Query("DELETE FROM transfer_records WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM transfer_records")
    suspend fun clearAll()
}

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestampMs ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE peerId = :peerId ORDER BY timestampMs ASC")
    fun observeForPeer(peerId: String): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: ChatMessageEntity)

    @Query("UPDATE chat_messages SET delivered = 1 WHERE messageId = :messageId")
    suspend fun markDelivered(messageId: String)

    @Query("DELETE FROM chat_messages WHERE peerId = :peerId")
    suspend fun clearForPeer(peerId: String)
}

@Dao
interface PairedPeerDao {
    @Query("SELECT * FROM paired_peers ORDER BY lastSeenMs DESC")
    fun observeAll(): Flow<List<PairedPeerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(peer: PairedPeerEntity)

    @Query("DELETE FROM paired_peers WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)
}

@Database(
    entities = [TransferRecordEntity::class, ChatMessageEntity::class, PairedPeerEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class ShareBoxDatabase : RoomDatabase() {
    abstract fun transferRecords(): TransferRecordDao
    abstract fun chatMessages(): ChatMessageDao
    abstract fun pairedPeers(): PairedPeerDao

    companion object {
        @Volatile
        private var instance: ShareBoxDatabase? = null

        fun getInstance(context: Context): ShareBoxDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ShareBoxDatabase::class.java,
                    "sharebox_local.db",
                ).fallbackToDestructiveMigration(dropAllTables = true).build().also { instance = it }
            }
    }
}
