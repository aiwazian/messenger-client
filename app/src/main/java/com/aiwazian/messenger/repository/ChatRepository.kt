/*
 * Copyright (c) 2026. Aiwazian.
 */

package com.aiwazian.messenger.repository

import android.net.Uri
import android.util.Log
import androidx.room3.Transactor
import androidx.room3.useWriterConnection
import com.aiwazian.messenger.R
import com.aiwazian.messenger.database.AppDatabase
import com.aiwazian.messenger.database.dao.AttachmentDao
import com.aiwazian.messenger.database.dao.ChatDao
import com.aiwazian.messenger.database.dao.ChatMediaDao
import com.aiwazian.messenger.database.dao.DraftDao
import com.aiwazian.messenger.database.dao.MessageDao
import com.aiwazian.messenger.database.dao.MessagePinDao
import com.aiwazian.messenger.database.entity.ChatEntity
import com.aiwazian.messenger.database.entity.DraftEntity
import com.aiwazian.messenger.database.entity.FileEntity
import com.aiwazian.messenger.database.entity.MessagePinEntity
import com.aiwazian.messenger.domain.Chat
import com.aiwazian.messenger.domain.Message
import com.aiwazian.messenger.domain.MessagePinPayload
import com.aiwazian.messenger.domain.MessageReplyPreview
import com.aiwazian.messenger.domain.MessageSearchPage
import com.aiwazian.messenger.domain.MessagesPage
import com.aiwazian.messenger.domain.PinnedMessage
import com.aiwazian.messenger.enums.ChatType
import com.aiwazian.messenger.enums.MessageStatus
import com.aiwazian.messenger.enums.MessageType
import com.aiwazian.messenger.mappers.toDomain
import com.aiwazian.messenger.mappers.toEntity
import com.aiwazian.messenger.network.api.ChatApi
import com.aiwazian.messenger.network.api.MessageApi
import com.aiwazian.messenger.network.dto.AttachmentInputDto
import com.aiwazian.messenger.network.dto.ClearHistoryRequestDto
import com.aiwazian.messenger.network.dto.DeleteChatRequestDto
import com.aiwazian.messenger.network.dto.DeleteMessageRequestDto
import com.aiwazian.messenger.network.dto.EditMessageRequestDto
import com.aiwazian.messenger.network.dto.FileConfirmRequestDto
import com.aiwazian.messenger.network.dto.FileInitRequestDto
import com.aiwazian.messenger.network.dto.FileInitResponseDto
import com.aiwazian.messenger.network.dto.ForwardMessageRequestDto
import com.aiwazian.messenger.network.dto.MarkChatsRequestDto
import com.aiwazian.messenger.network.dto.MarkReadRequestDto
import com.aiwazian.messenger.network.dto.PinChatsRequestDto
import com.aiwazian.messenger.network.dto.PinMessageRequestDto
import com.aiwazian.messenger.network.dto.TextMessageRequestDto
import com.aiwazian.messenger.network.dto.UpdateScheduledMessageRequestDto
import com.aiwazian.messenger.network.dto.ViewOnceViewedDto
import com.aiwazian.messenger.socket.OnlineUsersTracker
import com.aiwazian.messenger.socket.WebSocketClient
import com.aiwazian.messenger.ui.screens.chat.paging.MessageWindowBounds
import com.aiwazian.messenger.utils.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

class ChatRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val chatApi: ChatApi,
    private val messageApi: MessageApi,
    private val messageDao: MessageDao,
    private val messagePinDao: MessagePinDao,
    private val attachmentDao: AttachmentDao,
    private val chatMediaDao: ChatMediaDao,
    private val readInfoCache: MessageReadInfoCache,
    private val fileRepository: FileRepository,
    private val chatDao: ChatDao,
    private val draftDao: DraftDao,
    private val userRepository: UserRepository,
    private val channelRepository: ChannelRepository,
    private val groupRepository: GroupRepository,
    private val socket: WebSocketClient,
    private val onlineUsersTracker: OnlineUsersTracker
) {
    
    @OptIn(ExperimentalCoroutinesApi::class)
    fun getAllChats(): Flow<List<Chat>> = userRepository.getMe().flatMapLatest { me ->
        val myId = me.id
        chatDao.getAllChatsFlow(myId).flatMapLatest { chatEntities ->
            if (chatEntities.isEmpty()) return@flatMapLatest flowOf(emptyList())

            val flows = chatEntities.map { chatEntity ->
                val lastMessageFlow = if (ChatType.fromId(chatEntity.chatId) == ChatType.PRIVATE) {
                    messageDao.getChatLastMessageFlow(myId, chatEntity.chatId)
                } else {
                    messageDao.getChatLastMessageFlow(chatEntity.chatId)
                }
                
                val draftFlow = draftDao.getDraftFlow(myId, chatEntity.chatId)

                combine(
                    lastMessageFlow,
                    resolveChatInfoFlow(chatEntity, myId),
                    draftFlow
                ) { messageWithAttachments, info, draft ->
                    if (info == null) return@combine null
                    val name = info.first
                    val avatarUri = info.second

                    val lastMessage = messageWithAttachments?.let {
                        val attachments = it.attachments
                            .sortedBy { att -> att.attachment.sortOrder }
                            .map { att -> att.toDomain() }
                        it.message.toDomain(attachments)
                    }
                    
                    chatEntity.toDomain(name, avatarUri, lastMessage, draft?.text)
                }
            }
            
            combine(flows) { chatsArray ->
                chatsArray.filterNotNull().sortedWith(
                    compareByDescending<Chat> { it.isPinned }
                        .thenByDescending { it.lastMessage?.sendTime ?: 0L }
                )
            }
        }
    }
    
    private fun resolveChatInfoFlow(
        chatEntity: ChatEntity,
        myId: Long
    ): Flow<Pair<UiText, Uri?>?> {
        val chatId = chatEntity.chatId
        return when (ChatType.fromId(chatId)) {
            ChatType.PRIVATE -> userRepository.getByIdOrNull(chatId)
                .fetchIfMissing { userRepository.fetchById(chatId) }
                .map { user ->
                    when {
                        user == null -> null
                        chatId == myId -> Pair(
                            UiText.StringResource(R.string.saved_messages),
                            user.avatars.firstOrNull()?.uri
                        )
                        
                        else -> Pair(
                            UiText.DynamicString("${user.firstName} ${user.lastName.orEmpty()}".trim()),
                            user.avatars.firstOrNull()?.uri
                        )
                    }
                }
            
            ChatType.GROUP -> groupRepository.getByIdOrNull(chatId)
                .fetchIfMissing { groupRepository.fetchById(chatId) }
                .map { group ->
                    group?.let {
                        Pair(
                            UiText.DynamicString(it.name),
                            it.avatars.firstOrNull()?.uri
                        )
                    }
                }
            
            ChatType.CHANNEL -> channelRepository.getByIdOrNull(chatId)
                .fetchIfMissing { channelRepository.fetchById(chatId) }
                .map { channel ->
                    channel?.let {
                        Pair(UiText.DynamicString(it.name), it.avatars.firstOrNull()?.uri)
                    }
                }
            
            else -> flowOf(Pair(UiText.DynamicString(""), null))
        }
    }
    
    private fun <T> Flow<T?>.fetchIfMissing(fetch: suspend () -> Unit): Flow<T?> {
        var fetchTriggered = false
        return onEach { value ->
            if (value == null && !fetchTriggered) {
                fetchTriggered = true
                fetch()
            }
        }
    }
    
    suspend fun refreshChats() {
        try {
            val response = chatApi.getAllChats()
            if (response.isSuccessful) {
                val myId = userRepository.getMe().firstOrNull()?.id ?: return
                val dtos = response.body().orEmpty()
                val chatIds = dtos.map { it.id }
                
                chatDao.deleteChatsNotIn(myId, chatIds)
                messageDao.deleteMessagesNotInChatIds(chatIds)
                
                chatDao.upsertChats(dtos.map { it.toEntity(myId) })
                
                userRepository.fetchMe()
                
                dtos.forEach { chatDto ->
                    chatDto.lastMessage?.let { lastMessageDto ->
                        saveMessagesToDb(listOf(lastMessageDto.toDomain()))
                    }
                    
                    when (ChatType.fromId(chatDto.id)) {
                        ChatType.PRIVATE -> userRepository.fetchById(chatDto.id)
                        ChatType.GROUP -> groupRepository.fetchById(chatDto.id)
                        ChatType.CHANNEL -> channelRepository.fetchById(chatDto.id)
                        else -> {}
                    }
                }
            } else {
                Log.e("ChatRepository", "Failed to get all chats: ${response.message()}")
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error getting all chats", e)
        }
    }
    
    fun getMessagesWindowFlow(
        userId: Long,
        chatId: Long,
        bounds: MessageWindowBounds
    ): Flow<List<Message>> {
        val includePending = if (bounds.includePending) 1 else 0
        val source = when (ChatType.fromId(chatId)) {
            ChatType.CHANNEL -> messageDao.getPrivateMessagesWindow(
                chatId, chatId, bounds.fromId, bounds.toId, includePending
            )
            
            ChatType.GROUP -> messageDao.getChatMessagesWindow(
                chatId, bounds.fromId, bounds.toId, includePending
            )
            
            ChatType.PRIVATE -> messageDao.getPrivateMessagesWindow(
                userId, chatId, bounds.fromId, bounds.toId, includePending
            )
            
            else -> return emptyFlow()
        }
        
        return combine(source, readInfoCache.readInfo) { list, readInfo ->
            list.map { messageWithAttachments ->
                val attachments = messageWithAttachments.attachments
                    .sortedBy { it.attachment.sortOrder }
                    .map { it.toDomain() }
                val message = messageWithAttachments.message.toDomain(attachments)
                
                readInfo[message.id]?.let { message.copy(readInfo = it) } ?: message
            }
        }
    }
    

    suspend fun getLastMessageIds(userId: Long, chatId: Long, limit: Int): List<Long> {
        return when (ChatType.fromId(chatId)) {
            ChatType.CHANNEL -> messageDao.getLastPrivateMessageIds(chatId, chatId, limit)
            ChatType.GROUP -> messageDao.getLastChatMessageIds(chatId, limit)
            ChatType.PRIVATE -> messageDao.getLastPrivateMessageIds(userId, chatId, limit)
            else -> emptyList()
        }
    }
    

    suspend fun fetchMessagesWindow(
        chatId: Long,
        anchorId: Long? = null,
        beforeId: Long? = null,
        afterId: Long? = null,
        anchor: String? = null,
        limit: Int = 50
    ): Result<MessagesPage> {
        return try {
            val response = messageApi.getMessagesWindow(
                chatId = chatId,
                anchorId = anchorId,
                beforeId = beforeId,
                afterId = afterId,
                anchor = anchor,
                limit = limit
            )
            
            if (response.isSuccessful) {
                val body = response.body()
                if (body == null) {
                    Result.failure(Exception("Empty messages window"))
                } else {
                    val page = body.toDomain()
                    saveMessagesToDb(page.messages)
                    readInfoCache.update(page.messages)
                    applyUnreadState(chatId, page.unreadCount, page.firstUnreadMessageId)
                    pruneMessagesMissingOnServer(chatId, page.messages)
                    Result.success(page)
                }
            } else {
                Log.e(
                    "ChatRepository",
                    "Failed to get messages window for chat $chatId: ${response.message()}"
                )
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error getting messages window for chat $chatId", e)
            Result.failure(e)
        }
    }
    

    private suspend fun pruneMessagesMissingOnServer(chatId: Long, messages: List<Message>) {
        val serverIds = messages.map { it.id }.filter { it > 0 }
        if (serverIds.isEmpty()) {
            return
        }

        val fromId = serverIds.min()
        val toId = serverIds.max()
        val localIds = when (ChatType.fromId(chatId)) {
            ChatType.CHANNEL -> messageDao.getPrivateMessageIdsInRange(chatId, chatId, fromId, toId)
            ChatType.GROUP -> messageDao.getChatMessageIdsInRange(chatId, fromId, toId)
            ChatType.PRIVATE -> {
                val myId = userRepository.getMe().firstOrNull()?.id ?: return
                messageDao.getPrivateMessageIdsInRange(myId, chatId, fromId, toId)
            }

            else -> return
        }

        val serverIdSet = serverIds.toSet()
        localIds.filter { it !in serverIdSet }.forEach { deleteLocalMessage(it) }
    }


    suspend fun searchMessages(
        chatId: Long,
        query: String,
        cursorId: Long? = null,
        limit: Int = 30
    ): Result<MessageSearchPage> {
        return try {
            val response = messageApi.searchMessages(chatId, query, cursorId, limit)
            val body = response.body()
            if (response.isSuccessful && body != null) {
                Result.success(body.toDomain())
            } else {
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error searching messages in chat $chatId", e)
            Result.failure(e)
        }
    }
    
    fun getLastMessageFlow(chatId: Long): Flow<Message?> {
        return messageDao.getChatLastMessageFlow(chatId).map { messageWithAttachments ->
            messageWithAttachments?.let {
                val attachments = it.attachments
                    .sortedBy { att -> att.attachment.sortOrder }
                    .map { att -> att.toDomain() }
                it.message.toDomain(attachments)
            }
        }
    }
    
    @OptIn(ExperimentalCoroutinesApi::class)
    fun getById(chatId: Long): Flow<Chat?> {
        return userRepository.getMe().flatMapLatest { me ->
            chatDao.getChatByIdFlow(me.id, chatId).flatMapLatest { chatEntity ->
                if (chatEntity == null) return@flatMapLatest flowOf(null)
                resolveChatInfoFlow(chatEntity, me.id).map { info ->
                    if (info == null) return@map null
                    chatEntity.toDomain(info.first, info.second, null)
                }
            }
        }
    }
    
    suspend fun fetchChatByIdFromServer(chatId: Long) {
        try {
            val response = chatApi.getChatById(chatId)
            if (response.isSuccessful) {
                val dto = response.body()
                if (dto != null) {
                    val myId = userRepository.getMe().first().id
                    val chatEntity = dto.toEntity(myId)
                    chatDao.upsertChats(listOf(chatEntity))
                }
            } else {
                Log.e("ChatRepository", "Failed to fetch chat $chatId: ${response.message()}")
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error fetching chat $chatId", e)
        }
    }
    
    suspend fun sendMessage(
        chatId: Long,
        message: String,
        tempId: Long = -System.currentTimeMillis(),
        replyTo: MessageReplyPreview? = null,
        silent: Boolean = false,
        scheduledAt: Long? = null
    ): Result<Message> {
        val senderId = if (ChatType.fromId(chatId) == ChatType.CHANNEL) chatId
        else userRepository.getMe().first().id

        val localMessage = Message(
            id = tempId,
            senderId = senderId,
            chatId = chatId,
            text = message,
            sendTime = scheduledAt ?: System.currentTimeMillis(),
            scheduledAt = scheduledAt,
            isRead = false,
            status = MessageStatus.SENDING,
            messageType = MessageType.TEXT,
            systemMessageEventType = null,
            attachments = emptyList(),
            replyTo = replyTo,
            silent = silent
        )

        saveLocalMessage(localMessage)

        return try {
            val request = TextMessageRequestDto(
                text = message,
                replyToId = replyTo?.messageId?.toString(),
                silent = silent,
                scheduledAt = scheduledAt
            )
            val response = messageApi.sendTextMessage(chatId, request, socket.socketId.orEmpty())
            if (response.isSuccessful) {
                val sentMessage = response.body()?.toDomain()
                if (sentMessage == null) {
                    Result.failure(Exception("Empty body"))
                } else {
                    updateMessageId(tempId, sentMessage.id)
                    updateMessageStatus(sentMessage.id, MessageStatus.SENT)
                    Result.success(sentMessage)
                }
            } else {
                Log.e("ChatRepository", "Failed to send message: ${response.message()}")
                updateMessageStatus(tempId, MessageStatus.ERROR)
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error sending message", e)
            updateMessageStatus(tempId, MessageStatus.ERROR)
            Result.failure(e)
        }
    }

    fun observeScheduledMessages(chatId: Long): Flow<List<Message>> {
        return messageDao.observeScheduledMessages(chatId).map { rows ->
            rows.map { messageWithAttachments ->
                val attachments = messageWithAttachments.attachments
                    .sortedBy { it.attachment.sortOrder }
                    .map { it.toDomain() }
                messageWithAttachments.message.toDomain(attachments)
            }
        }
    }

    suspend fun syncScheduledMessages(chatId: Long) {
        val messages = try {
            val response = messageApi.getScheduledMessages(chatId)
            if (response.isSuccessful) {
                response.body()?.map { it.toDomain() }.orEmpty()
            } else {
                Log.e("ChatRepository", "Failed to get scheduled messages: ${response.message()}")
                return
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error getting scheduled messages", e)
            return
        }

        val fetchedIds = messages.map { it.id }.toSet()
        messageDao.getScheduledMessageIds(chatId)
            .filter { it !in fetchedIds }
            .forEach { messageDao.deleteMessageById(it) }

        saveMessagesToDb(messages)
    }

    suspend fun updateScheduledMessageTime(
        chatId: Long,
        messageId: Long,
        scheduledAt: Long
    ): Result<Message> {
        return try {
            val response = messageApi.updateScheduledMessage(
                chatId,
                messageId,
                UpdateScheduledMessageRequestDto(scheduledAt),
                socket.socketId.orEmpty()
            )
            if (response.isSuccessful) {
                val message = response.body()?.toDomain()
                if (message == null) {
                    Result.failure(Exception("Empty body"))
                } else {
                    messageDao.updateMessageScheduledTime(messageId, scheduledAt)
                    Result.success(message)
                }
            } else {
                Log.e("ChatRepository", "Failed to update scheduled message: ${response.message()}")
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error updating scheduled message", e)
            Result.failure(e)
        }
    }

    suspend fun deleteScheduledMessage(chatId: Long, messageId: Long): Result<Unit> {
        return try {
            val response = messageApi.deleteScheduledMessage(
                chatId,
                messageId,
                socket.socketId.orEmpty()
            )
            if (response.isSuccessful) {
                deleteLocalMessage(messageId)
                Result.success(Unit)
            } else {
                Log.e("ChatRepository", "Failed to delete scheduled message: ${response.message()}")
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error deleting scheduled message", e)
            Result.failure(e)
        }
    }

    suspend fun sendScheduledMessageNow(chatId: Long, messageId: Long): Result<Message> {
        return try {
            val response = messageApi.sendScheduledMessageNow(chatId, messageId)
            if (response.isSuccessful) {
                val message = response.body()?.toDomain()
                if (message == null) {
                    Result.failure(Exception("Empty body"))
                } else {
                    saveMessagesToDb(listOf(message))
                    Result.success(message)
                }
            } else {
                Log.e("ChatRepository", "Failed to send scheduled message: ${response.message()}")
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error sending scheduled message", e)
            Result.failure(e)
        }
    }
    
    suspend fun markMessageAsRead(messageId: Long) {
        val messageWithAttachments = messageDao.getMessageById(messageId)
        if (messageWithAttachments != null) {
            val msg = messageWithAttachments.message
            messageDao.updateReadStatusBySenderUpTo(
                chatId = msg.chatId,
                senderId = msg.senderId,
                upToSendTime = msg.sendTime,
                isRead = true
            )
        }
    }
    
    suspend fun markReadBySender(chatId: Long, senderId: Long, sendTime: Long) {
        messageDao.updateReadStatusBySenderUpTo(
            chatId = chatId,
            senderId = senderId,
            upToSendTime = sendTime,
            isRead = true
        )
    }
    
    suspend fun saveLocalMessage(message: Message) {
        val myId = userRepository.getMe().first().id
        val targetChatId = if (message.chatId == myId) message.senderId else message.chatId
        
        val existingChat = chatDao.getChatById(myId, targetChatId)
        if (existingChat == null) {
            fetchChatByIdFromServer(targetChatId)
        }
        saveMessagesToDb(listOf(message))
    }
    
    private suspend fun saveMessagesToDb(messages: List<Message>) {
        appDatabase.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) {
                messageDao.saveMessages(messages.map { it.toEntity() })
                messages.forEach { message ->
                    val attachments = message.attachments.map { attachment ->
                        val existingFile = fileRepository.getById(attachment.fileId)

                        val file = if (existingFile != null) {

                            if (
                                attachment.width != null &&
                                attachment.height != null &&
                                (existingFile.width != attachment.width ||
                                        existingFile.height != attachment.height)
                            ) {
                                fileRepository.updateFileDimensions(
                                    existingFile.id,
                                    attachment.width,
                                    attachment.height
                                )
                            }

                            existingFile
                        } else {
                            val newFile = FileEntity(
                                id = attachment.fileId,
                                name = attachment.name,
                                size = attachment.size,
                                path = attachment.localUri?.toString(),
                                status = attachment.status,
                                width = attachment.width,
                                height = attachment.height
                            )
                            fileRepository.upsert(newFile)
                            newFile
                        }

                        attachment.toEntity(file)
                    }
                    attachmentDao.upsertAttachments(attachments)
                }
            }
        }
    }
    
    suspend fun initFileUpload(chatId: Long, dto: FileInitRequestDto): FileInitResponseDto? {
        return try {
            val response = messageApi.initFileUpload(chatId, dto)
            if (response.isSuccessful) {
                response.body()
            } else {
                Log.e("ChatRepository", "Failed to init file upload: ${response.message()}")
                null
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error initializing file upload", e)
            null
        }
    }
    
    suspend fun confirmFileUpload(
        chatId: Long,
        attachments: List<AttachmentInputDto>,
        text: String? = null,
        replyToId: Long? = null,
        silent: Boolean = false,
        scheduledAt: Long? = null
    ): Result<Message> {
        return try {
            val dto = FileConfirmRequestDto(
                attachments = attachments,
                text = text,
                replyToId = replyToId?.toString(),
                silent = silent,
                scheduledAt = scheduledAt
            )
            val response = messageApi.confirmFileUpload(chatId, dto, socket.socketId.orEmpty())
            if (response.isSuccessful) {
                val sentMessage = response.body()?.toDomain()
                if (sentMessage != null) {
                    Result.success(sentMessage)
                } else {
                    Result.failure(Exception(""))
                }
            } else {
                Log.e("ChatRepository", "Failed to confirm file upload: ${response.message()}")
                Result.failure(Exception(""))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error confirming file upload", e)
            Result.failure(e)
        }
    }

    suspend fun forwardMessage(
        sourceChatId: Long,
        messageId: Long,
        targetChatIds: List<Long>,
        hideAuthor: Boolean = false,
        hideCaption: Boolean = false,
        fileIds: List<String> = emptyList(),
        silent: Boolean = false
    ): Result<List<Message>> {
        if (targetChatIds.isEmpty()) return Result.success(emptyList())
        return try {
            val request = ForwardMessageRequestDto(
                targetChatIds = targetChatIds.map { it.toString() },
                hideAuthor = hideAuthor,
                hideCaption = hideCaption,
                fileIds = fileIds,
                silent = silent
            )
            val response = messageApi.forwardMessage(
                sourceChatId,
                messageId,
                request,
                socket.socketId.orEmpty()
            )
            val body = response.body()
            if (response.isSuccessful && body != null) {
                val messages = body.map { it.toDomain() }
                saveMessagesToDb(messages)
                refreshChats()
                Result.success(messages)
            } else {
                Log.e("ChatRepository", "Failed to forward message: ${response.message()}")
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error forwarding message", e)
            Result.failure(e)
        }
    }
    
    suspend fun updateMessageId(oldId: Long, newId: Long) {
        messageDao.updateMessageId(oldId, newId)
    }

    suspend fun incrementCommentCount(messageId: Long) {
        messageDao.incrementCommentCount(messageId)
    }

    suspend fun decrementCommentCount(messageId: Long) {
        messageDao.decrementCommentCount(messageId)
    }

    suspend fun clearCommentCounts(chatId: Long) {
        messageDao.clearCommentCounts(chatId)
    }
    
    suspend fun updateMessageStatus(id: Long, status: MessageStatus) {
        messageDao.updateMessageStatus(id, status)
    }
    
    suspend fun getDownloadUrl(chatId: Long, messageId: Long, fileId: String): Result<String> {
        return try {
            val response = messageApi.getFileDownloadUrl(chatId, messageId, fileId)
            if (response.isSuccessful) {
                val downloadUrl = response.body()
                if (downloadUrl != null) {
                    Result.success(downloadUrl.downloadUrl)
                } else if (response.code() == 404) {
                    deleteLocalMessage(messageId)
                    Result.failure(Exception("Message not found"))
                } else {
                    Result.failure(Exception("Empty download url"))
                }
            } else {
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error getting download url", e)
            Result.failure(e)
        }
    }
    

    suspend fun markReadUpTo(chatId: Long, messageId: Long): Boolean {
        markLocalReadUpTo(messageId)
        
        return try {
            val response = messageApi.markRead(chatId, messageId)
            val state = response.body()
            if (!response.isSuccessful) return false
            
            applyUnreadState(
                chatId = chatId,
                unreadCount = state?.unreadCount ?: 0,
                firstUnreadMessageId = state?.firstUnreadMessageId
            )
            true
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error marking messages as read", e)
            false
        }
    }

    suspend fun markPostViewed(chatId: Long, messageId: Long) {
        messageDao.markViewedUpTo(chatId, messageId)
    }

    suspend fun updatePostViews(messageId: Long, views: Long) {
        messageDao.updateViews(messageId, views)
    }
    
    suspend fun markAllAsRead(chatId: Long): Boolean {
        return try {
            val response = messageApi.markAllRead(chatId, MarkReadRequestDto())
            if (!response.isSuccessful) return false
            
            val state = response.body()
            markAllLocalMessagesRead(chatId)
            applyUnreadState(
                chatId = chatId,
                unreadCount = state?.unreadCount ?: 0,
                firstUnreadMessageId = state?.firstUnreadMessageId
            )
            true
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error marking all messages as read", e)
            false
        }
    }

    suspend fun markChatsRead(chatIds: List<Long>): Boolean {
        if (chatIds.isEmpty()) return true
        return try {
            val myId = userRepository.getMe().first().id
            val request = MarkChatsRequestDto(chatIds.map { it.toString() })
            val response = chatApi.markChatsRead(request, socket.socketId.orEmpty())
            if (response.isSuccessful) {
                chatIds.forEach { chatId ->
                    messageDao.markAllIncomingRead(chatId, myId)
                    chatDao.clearUnread(myId, chatId)
                }
                true
            } else {
                Log.e("ChatRepository", "Failed to mark chats as read: ${response.message()}")
                false
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error marking chats as read", e)
            false
        }
    }
    

    suspend fun markChatsUnread(chatIds: List<Long>): Boolean {
        if (chatIds.isEmpty()) return true
        return try {
            val myId = userRepository.getMe().first().id
            val request = MarkChatsRequestDto(chatIds.map { it.toString() })
            val response = chatApi.markChatsUnread(request, socket.socketId.orEmpty())
            if (response.isSuccessful) {
                chatDao.setManuallyUnread(myId, chatIds, true)
                true
            } else {
                Log.e("ChatRepository", "Failed to mark chats as unread: ${response.message()}")
                false
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error marking chats as unread", e)
            false
        }
    }
    

    suspend fun applyUnreadState(
        chatId: Long,
        unreadCount: Int,
        firstUnreadMessageId: Long?,
        isManuallyUnread: Boolean = false
    ) {
        val myId = userRepository.getMe().firstOrNull()?.id ?: return
        chatDao.setUnreadState(myId, chatId, unreadCount, firstUnreadMessageId, isManuallyUnread)
    }
    

    suspend fun incrementUnread(chatId: Long, messageId: Long) {
        val myId = userRepository.getMe().firstOrNull()?.id ?: return
        chatDao.incrementUnread(myId, chatId, messageId)
    }
    
    private suspend fun markLocalReadUpTo(messageId: Long) {
        val myId = userRepository.getMe().firstOrNull()?.id ?: return
        val message = messageDao.getMessageById(messageId)?.message ?: return
        messageDao.markIncomingReadUpTo(
            chatId = message.chatId,
            myId = myId,
            upToSendTime = message.sendTime
        )
    }
    
    private suspend fun markAllLocalMessagesRead(chatId: Long) {
        val myId = userRepository.getMe().firstOrNull()?.id ?: return
        messageDao.markAllIncomingRead(chatId, myId)
    }
    
    suspend fun deleteMessage(
        chatId: Long,
        messageId: Long,
        deleteForRecipient: Boolean = false
    ): Result<Unit> {
        if (messageId < 0) {
            deleteLocalMessage(messageId)
            return Result.success(Unit)
        }
        return try {
            val response = messageApi.deleteMessage(
                chatId,
                messageId,
                DeleteMessageRequestDto(deleteForRecipient),
                socket.socketId.orEmpty()
            )
            if (response.isSuccessful) {
                deleteLocalMessage(messageId)
                Result.success(Unit)
            } else if (response.code() == 404) {
                deleteLocalMessage(messageId)
                Result.success(Unit)
            } else {
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error deleting message", e)
            Result.failure(e)
        }
    }
    
    suspend fun deleteLocalMessage(messageId: Long) {
        messageDao.deleteMessageById(messageId)
        messagePinDao.deleteByMessageId(messageId)
        readInfoCache.forget(messageId)
    }

    private val protectedViewerFiles = ConcurrentHashMap<String, Int>()
    private val pendingViewerFileDeletions = ConcurrentHashMap<String, String>()
    private val viewerFileLock = Any()
    private val _viewOnceAttachmentDeletions = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val viewOnceAttachmentDeletions: SharedFlow<String> = _viewOnceAttachmentDeletions.asSharedFlow()

    fun protectViewerFiles(fileIds: Collection<String>) {
        synchronized(viewerFileLock) {
            fileIds.forEach { fileId ->
                protectedViewerFiles.merge(fileId, 1, Int::plus)
            }
        }
    }

    suspend fun releaseViewerFiles(fileIds: Collection<String>) {
        fileIds.forEach { fileId ->
            val path = synchronized(viewerFileLock) {
                val remaining = (protectedViewerFiles[fileId] ?: 0) - 1

                if (remaining > 0) {
                    protectedViewerFiles[fileId] = remaining
                    null
                } else {
                    protectedViewerFiles.remove(fileId)
                    pendingViewerFileDeletions.remove(fileId)
                }
            }

            if (path == null) return@forEach

            path.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
            fileRepository.deleteFile(fileId)
        }
    }

    suspend fun deleteLocalAttachment(
        messageId: Long,
        fileId: String,
        messageDeleted: Boolean
    ) {
        _viewOnceAttachmentDeletions.emit(fileId)

        val file = fileRepository.getById(fileId)

        attachmentDao.deleteAttachment(messageId, fileId)

        if (messageDeleted || attachmentDao.getAttachmentsByMessageId(messageId).isEmpty()) {
            messageDao.deleteMessageById(messageId)
            messagePinDao.deleteByMessageId(messageId)
            readInfoCache.forget(messageId)
        }

        if (attachmentDao.countByFileId(fileId) > 0) return

        chatMediaDao.deleteByFileId(fileId)

        val keepForViewer = synchronized(viewerFileLock) {
            if ((protectedViewerFiles[fileId] ?: 0) <= 0) {
                false
            } else {
                pendingViewerFileDeletions.putIfAbsent(fileId, file?.path.orEmpty())
                true
            }
        }

        if (!keepForViewer) {
            file?.path?.let { runCatching { File(it).delete() } }
        }

        fileRepository.deleteFile(fileId)
    }

    suspend fun markViewOnceViewed(
        chatId: Long,
        messageId: Long,
        fileId: String
    ): Result<ViewOnceViewedDto?> {
        return try {
            val response = messageApi.markViewOnceViewed(chatId, messageId, fileId)
            val body = response.body()

            if (response.isSuccessful && body != null) {
                Result.success(body)
            } else if (response.code() == 404) {
                Result.success(null)
            } else {
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error marking view-once media as viewed", e)
            Result.failure(e)
        }
    }

    suspend fun reconcileViewOnceAttachments(chatId: Long) {
        val myId = userRepository.getMe().firstOrNull()?.id ?: return

        if (ChatType.fromId(chatId) != ChatType.PRIVATE || chatId == myId) return

        val localAttachments = try {
            attachmentDao.getConfirmedViewOnceAttachmentsForPrivateChat(myId, chatId)
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error loading local view-once media", e)
            return
        }

        if (localAttachments.isEmpty()) return

        val requestStartedAt = System.currentTimeMillis()

        val activeFileIds = try {
            val response = messageApi.getActiveViewOnceFileIds(chatId)

            if (!response.isSuccessful) return

            response.body()?.fileIds?.toSet() ?: return
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error loading active view-once media", e)
            return
        }

        localAttachments.forEach { record ->
            val attachment = record.attachment

            if (record.messageSendTime > requestStartedAt - RECONCILE_SEND_GRACE_MS) {
                return@forEach
            }

            if (!serverFileIdPattern.matches(attachment.fileId)) return@forEach
            if (attachment.fileId in activeFileIds) return@forEach

            try {
                deleteLocalAttachment(
                    messageId = attachment.messageId,
                    fileId = attachment.fileId,
                    messageDeleted = false
                )
            } catch (e: Exception) {
                Log.e("ChatRepository", "Error deleting stale view-once media", e)
            }
        }
    }
    
    suspend fun editMessage(
        chatId: Long,
        messageId: Long,
        text: String
    ): Result<Message> {
        return try {
            val request = EditMessageRequestDto(text = text)
            val response =
                messageApi.editTextMessage(chatId, messageId, request, socket.socketId.orEmpty())
            if (response.isSuccessful) {
                val editedMessage = response.body()?.toDomain()
                if (editedMessage != null) {
                    messageDao.updateMessageTextAndEditedAt(messageId, text, editedMessage.editedAt)
                    Result.success(editedMessage)
                } else {
                    Result.failure(Exception("Empty response"))
                }
            } else {
                Result.failure(Exception("Unsuccessful request ${response.errorBody()}"))
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error editing message", e)
            Result.failure(e)
        }
    }
    
    suspend fun updateLocalMessage(
        messageId: Long,
        text: String?,
        editedAt: Long?
    ) {
        if (text != null) {
            messageDao.updateMessageTextAndEditedAt(messageId, text, editedAt)
        }
    }

    suspend fun clearLocalHistory(chatId: Long) {
        userRepository.getMe().firstOrNull()?.id?.let { userId ->
            messageDao.clearChatHistory(userId, chatId)
        }
        readInfoCache.clear()
    }
    
    suspend fun deleteChatMessages(chatId: Long, clearForRecipient: Boolean = false): Boolean {
        return try {
            val response =
                messageApi.clearHistory(chatId, ClearHistoryRequestDto(clearForRecipient))
            clearLocalHistory(chatId)
            response.isSuccessful
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error clearing chat history", e)
            false
        }
    }
    
    suspend fun deleteLocalChat(chatId: Long) {
        val myId = userRepository.getMe().first().id
        chatDao.deleteChat(myId, chatId)
        clearLocalHistory(chatId)
    }
    
    suspend fun deleteChat(chatId: Long, deleteForRecipient: Boolean = false): Boolean {
        return try {
            val myId = userRepository.getMe().first().id
            val response = chatApi.deleteChat(chatId, DeleteChatRequestDto(deleteForRecipient))
            chatDao.deleteChat(myId, chatId)
            clearLocalHistory(chatId)
            response.isSuccessful
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error deleting chat $chatId", e)
            false
        }
    }
    
    suspend fun pinChats(chatIds: List<Long>): Boolean {
        return try {
            val myId = userRepository.getMe().first().id
            val request = PinChatsRequestDto(chatIds.map { it.toString() })
            val response = chatApi.pinChats(request)
            if (response.isSuccessful) {
                chatDao.updatePinnedStatus(myId, chatIds, true)
                true
            } else {
                Log.e("ChatRepository", "Failed to pin chats: ${response.message()}")
                false
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error pinning chats", e)
            false
        }
    }
    
    suspend fun unpinChats(chatIds: List<Long>): Boolean {
        return try {
            val myId = userRepository.getMe().first().id
            val request = PinChatsRequestDto(chatIds.map { it.toString() })
            val response = chatApi.unpinChats(request)
            if (response.isSuccessful) {
                chatDao.updatePinnedStatus(myId, chatIds, false)
                true
            } else {
                Log.e("ChatRepository", "Failed to unpin chats: ${response.message()}")
                false
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error unpinning chats", e)
            false
        }
    }
    
    suspend fun updateChatPinnedStatus(chatIds: List<Long>, isPinned: Boolean) {
        val myId = userRepository.getMe().first().id
        chatDao.updatePinnedStatus(myId, chatIds, isPinned)
    }
    
    suspend fun refreshOnlineUsers() {
        try {
            val response = chatApi.getOnlineUsers()
            if (response.isSuccessful) {
                val onlineIds = response.body().orEmpty().map { it.toLong() }
                onlineUsersTracker.replaceAll(onlineIds)
            }
        } catch (e: Exception) {
            Log.e("ChatRepository", "Error refreshing online users", e)
        }
    }
    
    suspend fun saveDraft(chatId: Long, text: String) {
        val myId = userRepository.getMe().first().id
        draftDao.upsertDraft(DraftEntity(userId = myId, chatId = chatId, text = text))
    }
    
    suspend fun deleteDraft(chatId: Long) {
        val myId = userRepository.getMe().first().id
        draftDao.deleteDraft(myId, chatId)
    }
    
    suspend fun deleteAllDrafts() {
        val myId = userRepository.getMe().first().id
        draftDao.deleteAllDrafts(myId)
    }
    
    fun getDraftFlow(userId: Long, chatId: Long): Flow<String?> {
        return draftDao.getDraftFlow(userId, chatId).map { it?.text }
    }

    private companion object {
        val serverFileIdPattern = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
        )
        const val RECONCILE_SEND_GRACE_MS = 30_000L
    }
}
