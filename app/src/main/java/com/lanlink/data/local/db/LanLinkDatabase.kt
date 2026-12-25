package com.lanlink.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.lanlink.domain.model.AvatarColorPreset
import com.lanlink.domain.model.CallDirection
import com.lanlink.domain.model.CallEndReason
import com.lanlink.domain.model.CallType
import com.lanlink.domain.model.MessageStatus
import com.lanlink.domain.model.MessageType
import com.lanlink.domain.model.PeerTrustState
import com.lanlink.domain.model.TransferDirection
import com.lanlink.domain.model.TransferState

class LanLinkTypeConverters {
    @TypeConverter fun fromAvatarColor(v: AvatarColorPreset): String = v.name
    @TypeConverter fun toAvatarColor(v: String): AvatarColorPreset = AvatarColorPreset.valueOf(v)

    @TypeConverter fun fromTrustState(v: PeerTrustState): String = v.name
    @TypeConverter fun toTrustState(v: String): PeerTrustState = PeerTrustState.valueOf(v)

    @TypeConverter fun fromMessageType(v: MessageType): String = v.name
    @TypeConverter fun toMessageType(v: String): MessageType = MessageType.valueOf(v)

    @TypeConverter fun fromMessageStatus(v: MessageStatus): String = v.name
    @TypeConverter fun toMessageStatus(v: String): MessageStatus = MessageStatus.valueOf(v)

    @TypeConverter fun fromTransferDirection(v: TransferDirection): String = v.name
    @TypeConverter fun toTransferDirection(v: String): TransferDirection = TransferDirection.valueOf(v)

    @TypeConverter fun fromTransferState(v: TransferState): String = v.name
    @TypeConverter fun toTransferState(v: String): TransferState = TransferState.valueOf(v)

    @TypeConverter fun fromCallDirection(v: CallDirection): String = v.name
    @TypeConverter fun toCallDirection(v: String): CallDirection = CallDirection.valueOf(v)

    @TypeConverter fun fromCallType(v: CallType): String = v.name
    @TypeConverter fun toCallType(v: String): CallType = CallType.valueOf(v)

    @TypeConverter fun fromCallEndReason(v: CallEndReason): String = v.name
    @TypeConverter fun toCallEndReason(v: String): CallEndReason = CallEndReason.valueOf(v)
}

@Database(
    entities = [
        PeerEntity::class,
        MessageEntity::class,
        FileTransferEntity::class,
        CallLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(LanLinkTypeConverters::class)
abstract class LanLinkDatabase : RoomDatabase() {
    abstract fun peerDao(): PeerDao
    abstract fun messageDao(): MessageDao
    abstract fun fileTransferDao(): FileTransferDao
    abstract fun callLogDao(): CallLogDao

    companion object {
        private const val DB_NAME = "lanlink_offline.db"

        fun create(context: Context): LanLinkDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                LanLinkDatabase::class.java,
                DB_NAME
            )
                .fallbackToDestructiveMigration()
                .build()
        }
    }
}
