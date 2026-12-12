package com.aiwazian.messenger.mappers

import com.aiwazian.messenger.database.entity.MessageEntity
import com.aiwazian.messenger.domain.ForwardedFrom
import com.aiwazian.messenger.domain.Message
import com.aiwazian.messenger.domain.MessageAttachment
import com.aiwazian.messenger.domain.MessageContact
import com.aiwazian.messenger.domain.MessageReadInfo
import com.aiwazian.messenger.domain.MessageReplyPreview
import com.aiwazian.messenger.domain.MessageSticker
import com.aiwazian.messenger.enums.AttachmentType
import com.aiwazian.messenger.enums.ChatType
import com.aiwazian.messenger.enums.ForwardSourceAccess
import com.aiwazian.messenger.enums.MessageType
import com.aiwazian.messenger.network.dto.MessageAttachmentDto
import com.aiwazian.messenger.network.dto.MessageContactDto
import com.aiwazian.messenger.network.dto.MessageDto
import com.aiwazian.messenger.network.dto.MessageReplyPreviewDto
import com.aiwazian.messenger.network.dto.MessageStickerDto

fun MessageDto.toDomain(): Message = Message(
    id = id,
    senderId = senderId,
    chatId = chatId,
    text = text,
    sendTime = sendTime,
    scheduledAt = scheduledAt,
    editedAt = editedAt,
    isEdited = isEdited ?: (editedAt != null),
    isRead = isRead ?: false,
    status = com.aiwazian.messenger.enums.MessageStatus.SENT,
    messageType = messageType,
    systemMessageEventType = systemEventType,
    commentsCount = commentsCount,
    attachments = attachments.map { it.toDomain(messageId = id) },
    readInfo = readInfo?.map { it.toDomain() },
    replyTo = replyTo?.toDomain() ?: replyToId?.let {
        MessageReplyPreview(messageId = it, chatId = replyToChatId)
    },
    forwardedFrom = forwardedFromChatId?.let { sourceChatId ->
        ForwardedFrom(
            chatId = sourceChatId,
            name = forwardedFromName.orEmpty(),
            access = forwardedFromAccess ?: ForwardSourceAccess.UNAVAILABLE
        )
    },
    sticker = sticker?.toDomain(),
    contact = contact?.toDomain(),
    views = views ?: 0L,
    viewedByMe = isRead == true && ChatType.fromId(chatId) == ChatType.CHANNEL
)

fun MessageStickerDto.toDomain() = MessageSticker(
    id = id.toLongOrNull() ?: 0L,
    packId = packId.toLongOrNull() ?: 0L,
    fileId = fileId,
    emojis = emojis
)

fun MessageContactDto.toDomain() = MessageContact(
    name = name,
    phones = phones,
    emails = emails,
    urls = urls,
    addresses = addresses,
    organization = organization,
    jobTitle = jobTitle,
    birthday = birthday
)

fun MessageReplyPreviewDto.toDomain() = MessageReplyPreview(
    messageId = id,
    chatId = chatId,
    senderId = senderId,
    senderName = senderName,
    chatName = chatName,
    text = text,
    attachmentTypes = attachmentTypes,
    messageType = messageType,
    stickerEmoji = stickerEmoji
)

fun com.aiwazian.messenger.network.dto.MessageReadInfoDto.toDomain() = MessageReadInfo(
    userId = userId,
    firstName = firstName,
    lastName = lastName,
    readAt = readAt
)

fun MessageAttachmentDto.toDomain(messageId: Long) = MessageAttachment(
    fileId = fileId,
    messageId = messageId,
    name = name,
    size = size,
    extension = name.substringAfterLast('.', ""),
    status = status,
    progress = 0,
    localUri = null,
    type = type,
    sortOrder = sortOrder,
    width = width,
    height = height,
    viewOnce = viewOnce,
    viewOnceSeconds = viewOnceSeconds,
    spoiler = spoiler
)

fun MessageEntity.toDomain(attachments: List<MessageAttachment> = emptyList()) = Message(
    id = id,
    senderId = senderId,
    chatId = chatId,
    text = text,
    sendTime = sendTime,
    scheduledAt = scheduledAt,
    editedAt = editedAt,
    isEdited = isEdited,
    isRead = isRead,
    status = status,
    messageType = messageType,
    systemMessageEventType = systemMessageEventType,
    commentsCount = commentsCount,
    attachments = attachments,
    replyTo = replyToId?.let { originalId ->
        MessageReplyPreview(
            messageId = originalId,
            chatId = replyToChatId,
            senderId = replyToSenderId,
            senderName = replyToSenderName,
            chatName = replyToChatName,
            text = replyToText,
            attachmentTypes = replyToAttachmentTypes.toAttachmentTypes(),
            messageType = replyToMessageType ?: MessageType.TEXT,
            stickerEmoji = replyToStickerEmoji
        )
    },
    forwardedFrom = forwardedFromChatId?.let { sourceChatId ->
        ForwardedFrom(
            chatId = sourceChatId,
            name = forwardedFromName.orEmpty(),
            access = forwardedFromAccess.toForwardSourceAccess()
        )
    },
    sticker = stickerId?.let { id ->
        MessageSticker(
            id = id,
            packId = stickerPackId ?: 0L,
            fileId = stickerFileId.orEmpty(),
            emojis = stickerEmojis?.split(",")?.filter { it.isNotBlank() }.orEmpty()
        )
    },
    contact = contact,
    silent = silent,
    views = views,
    viewedByMe = viewedByMe
)

fun Message.toEntity() = MessageEntity(
    id = id,
    senderId = senderId,
    chatId = chatId,
    text = text,
    sendTime = sendTime,
    scheduledAt = scheduledAt,
    editedAt = editedAt,
    isEdited = isEdited,
    isRead = isRead,
    messageType = messageType,
    systemMessageEventType = systemMessageEventType,
    status = status,
    commentsCount = commentsCount,
    replyToId = replyTo?.messageId,
    replyToChatId = replyTo?.chatId,
    replyToSenderId = replyTo?.senderId,
    replyToSenderName = replyTo?.senderName,
    replyToChatName = replyTo?.chatName,
    replyToText = replyTo?.text,
    replyToAttachmentTypes = replyTo?.attachmentTypes
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString(",") { it.name },
    replyToMessageType = replyTo?.messageType,
    replyToStickerEmoji = replyTo?.stickerEmoji,
    forwardedFromChatId = forwardedFrom?.chatId,
    forwardedFromName = forwardedFrom?.name,
    forwardedFromAccess = forwardedFrom?.access?.name,
    stickerId = sticker?.id,
    stickerPackId = sticker?.packId,
    stickerFileId = sticker?.fileId,
    stickerEmojis = sticker?.emojis
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString(","),
    contact = contact,
    silent = silent,
    views = views,
    viewedByMe = viewedByMe
)

private fun String?.toAttachmentTypes(): List<AttachmentType> = this
    ?.split(",")
    ?.mapNotNull { raw -> runCatching { AttachmentType.valueOf(raw.trim()) }.getOrNull() }
    .orEmpty()

private fun String?.toForwardSourceAccess(): ForwardSourceAccess =
    this?.let { raw -> runCatching { ForwardSourceAccess.valueOf(raw) }.getOrNull() }
        ?: ForwardSourceAccess.UNAVAILABLE
