package com.aiwazian.messenger.database

import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase
import com.aiwazian.messenger.database.dao.AccountDao
import com.aiwazian.messenger.database.dao.AttachmentDao
import com.aiwazian.messenger.database.dao.AvatarDao
import com.aiwazian.messenger.database.dao.ChannelDao
import com.aiwazian.messenger.database.dao.ChatDao
import com.aiwazian.messenger.database.dao.ChatFolderDao
import com.aiwazian.messenger.database.dao.ChatMediaDao
import com.aiwazian.messenger.database.dao.DraftDao
import com.aiwazian.messenger.database.dao.EmojiDao
import com.aiwazian.messenger.database.dao.FileDao
import com.aiwazian.messenger.database.dao.GroupDao
import com.aiwazian.messenger.database.dao.MessageDao
import com.aiwazian.messenger.database.dao.MessagePinDao
import com.aiwazian.messenger.database.dao.NotificationSettingsDao
import com.aiwazian.messenger.database.dao.ProxyDao
import com.aiwazian.messenger.database.dao.StickerDao
import com.aiwazian.messenger.database.dao.UserDao
import com.aiwazian.messenger.database.entity.AccountEntity
import com.aiwazian.messenger.database.entity.AttachmentEntity
import com.aiwazian.messenger.database.entity.AvatarEntity
import com.aiwazian.messenger.database.entity.ChannelEntity
import com.aiwazian.messenger.database.entity.ChatEntity
import com.aiwazian.messenger.database.entity.ChatFolderChatEntity
import com.aiwazian.messenger.database.entity.ChatFolderEntity
import com.aiwazian.messenger.database.entity.ChatMediaCountsEntity
import com.aiwazian.messenger.database.entity.ChatMediaEntity
import com.aiwazian.messenger.database.entity.CustomEmojiEntity
import com.aiwazian.messenger.database.entity.DraftEntity
import com.aiwazian.messenger.database.entity.EmojiPackEntity
import com.aiwazian.messenger.database.entity.FileEntity
import com.aiwazian.messenger.database.entity.GroupEntity
import com.aiwazian.messenger.database.entity.MessageEntity
import com.aiwazian.messenger.database.entity.MessagePinEntity
import com.aiwazian.messenger.database.entity.NotificationSettingsEntity
import com.aiwazian.messenger.database.entity.ProxyEntity
import com.aiwazian.messenger.database.entity.StickerEntity
import com.aiwazian.messenger.database.entity.StickerPackEntity
import com.aiwazian.messenger.database.entity.UserEntity
import com.aiwazian.messenger.database.entity.VoiceDurationEntity
import com.aiwazian.messenger.database.migration.DeleteMessageSilentColumn
import com.aiwazian.messenger.database.migration.RenameFcmTokenToInstallationId

@Database(
    entities = [
        UserEntity::class,
        MessageEntity::class,
        ChannelEntity::class,
        AccountEntity::class,
        GroupEntity::class,
        AttachmentEntity::class,
        FileEntity::class,
        ChatEntity::class,
        AvatarEntity::class,
        DraftEntity::class,
        ChatFolderEntity::class,
        ChatFolderChatEntity::class,
        NotificationSettingsEntity::class,
        ChatMediaEntity::class,
        ChatMediaCountsEntity::class,
        VoiceDurationEntity::class,
        StickerPackEntity::class,
        StickerEntity::class,
        EmojiPackEntity::class,
        CustomEmojiEntity::class,
        MessagePinEntity::class,
        ProxyEntity::class
    ],
    version = 74,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 38, to = 39),
        AutoMigration(from = 39, to = 40),
        AutoMigration(from = 40, to = 41),
        AutoMigration(from = 41, to = 42),
        AutoMigration(from = 42, to = 43),
        AutoMigration(from = 44, to = 45),
        AutoMigration(from = 45, to = 46),
        AutoMigration(from = 46, to = 47),
        AutoMigration(from = 47, to = 48),
        AutoMigration(from = 48, to = 49),
        AutoMigration(from = 49, to = 50, spec = RenameFcmTokenToInstallationId::class),
        AutoMigration(from = 50, to = 51),
        AutoMigration(from = 51, to = 52),
        AutoMigration(from = 52, to = 53),
        AutoMigration(from = 53, to = 54),
        AutoMigration(from = 54, to = 55),
        AutoMigration(from = 55, to = 56),
        AutoMigration(from = 56, to = 57),
        AutoMigration(from = 57, to = 58),
        AutoMigration(from = 58, to = 59),
        AutoMigration(from = 59, to = 60),
        AutoMigration(from = 60, to = 61),
        AutoMigration(from = 61, to = 62),
        AutoMigration(from = 62, to = 63),
        AutoMigration(from = 63, to = 64),
        AutoMigration(from = 64, to = 65),
        AutoMigration(from = 65, to = 66),
        AutoMigration(from = 66, to = 67),
        AutoMigration(from = 67, to = 68),
        AutoMigration(from = 68, to = 69),
        AutoMigration(from = 69, to = 70, spec = DeleteMessageSilentColumn::class),
        AutoMigration(from = 70, to = 71),
        AutoMigration(from = 71, to = 72),
        AutoMigration(from = 72, to = 73),
        AutoMigration(from = 73, to = 74),
    ]
)
@ColumnTypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    
    abstract fun channelDao(): ChannelDao
    
    abstract fun groupDao(): GroupDao
    
    abstract fun chatDao(): ChatDao
    
    abstract fun accountDao(): AccountDao
    
    abstract fun messageDao(): MessageDao
    
    abstract fun attachmentDao(): AttachmentDao
    
    abstract fun fileDao(): FileDao
    
    abstract fun avatarDao(): AvatarDao
    
    abstract fun draftDao(): DraftDao
    
    abstract fun chatFolderDao(): ChatFolderDao
    
    abstract fun notificationSettingsDao(): NotificationSettingsDao
    
    abstract fun chatMediaDao(): ChatMediaDao
    
    abstract fun stickerDao(): StickerDao
    
    abstract fun emojiDao(): EmojiDao
    
    abstract fun messagePinDao(): MessagePinDao

    abstract fun proxyDao(): ProxyDao
}
