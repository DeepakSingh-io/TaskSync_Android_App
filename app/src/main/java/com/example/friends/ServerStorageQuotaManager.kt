package com.example.friends

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Centralized server-side ephemeral relay & storage quota policy:
 *
 * 1. Chat Relay Backup (until recipient receives/downloads, or auto-deleted after 5 hours):
 *    - Text / emoji / symbols: deleted from server immediately once recipient receives & stores locally.
 *    - Pending undownloaded media per sender:
 *      • Max 5 Images   (< 50 MB each)
 *      • Max 1 Document (< 50 MB)
 *      • Max 1 Video    (< 50 MB)
 *      • Auto-deleted after 5 hours if not downloaded by recipient.
 *
 * 2. Status (active 24h per user):
 *    - Max 2 Videos (combined <= 150 MB)
 *    - Max 4 Images
 *    - Max 1 Audio
 *    - Max 1 Text
 *
 * 3. Calling Reserved Pool:
 *    - 500 MB reserved relay budget for active voice/video call sessions.
 */
object ServerStorageQuotaManager {
    const val CHAT_PENDING_EXPIRY_MILLIS: Long = 5L * 60L * 60L * 1000L // 5 hours
    const val MAX_CHAT_MEDIA_BYTES: Long = 50L * 1024L * 1024L          // 50 MB per chat attachment
    const val MAX_PENDING_CHAT_IMAGES: Int = 5
    const val MAX_PENDING_CHAT_DOCS: Int = 1
    const val MAX_PENDING_CHAT_VIDEOS: Int = 1

    const val MAX_STATUS_VIDEOS: Int = 2
    const val MAX_STATUS_VIDEO_COMBINED_BYTES: Long = 150L * 1024L * 1024L // 150 MB combined across up to 2 videos
    const val MAX_STATUS_IMAGES: Int = 4
    const val MAX_STATUS_AUDIOS: Int = 1
    const val MAX_STATUS_TEXTS: Int = 1

    const val CALL_RESERVED_STORAGE_BYTES: Long = 500L * 1024L * 1024L  // 500 MB reserved for calling

    private val callSessionBytes = ConcurrentHashMap<String, AtomicLong>()

    fun recordCallRelayBytes(callId: String, bytes: Long): Boolean {
        if (callId.isBlank() || bytes <= 0L) return true
        val counter = callSessionBytes.getOrPut(callId) { AtomicLong(0L) }
        val updated = counter.addAndGet(bytes)
        return updated <= CALL_RESERVED_STORAGE_BYTES
    }

    fun getCallRelayBytesUsed(callId: String): Long =
        callSessionBytes[callId]?.get() ?: 0L

    fun clearCallRelayUsage(callId: String) {
        if (callId.isNotBlank()) {
            callSessionBytes.remove(callId)
        }
    }

    fun validateChatMediaUpload(
        type: ChatMessageType,
        sizeBytes: Long,
        pendingCounts: PendingChatMediaCounts
    ): StorageLimitAlert? {
        if (sizeBytes >= MAX_CHAT_MEDIA_BYTES) {
            return StorageLimitAlert(
                title = "Server Running Out of Storage",
                message = "You can't send more messages right now. Each chat file must be below 50 MB.",
                quotaPills = listOf(
                    "File: ${MediaAttachmentHelper.formatByteSize(sizeBytes)} / <50 MB",
                    "Images: ${pendingCounts.images}/$MAX_PENDING_CHAT_IMAGES",
                    "Videos: ${pendingCounts.videos}/$MAX_PENDING_CHAT_VIDEOS",
                    "Docs: ${pendingCounts.documents}/$MAX_PENDING_CHAT_DOCS"
                ),
                hint = "Files clear automatically once downloaded or after 5 hours."
            )
        }
        val exceeded = when (type) {
            ChatMessageType.IMAGE -> pendingCounts.images >= MAX_PENDING_CHAT_IMAGES
            ChatMessageType.VIDEO -> pendingCounts.videos >= MAX_PENDING_CHAT_VIDEOS
            ChatMessageType.DOCUMENT -> pendingCounts.documents >= MAX_PENDING_CHAT_DOCS
            else -> false
        }
        if (!exceeded) return null

        val specificReason = when (type) {
            ChatMessageType.IMAGE -> "You already have ${pendingCounts.images}/$MAX_PENDING_CHAT_IMAGES pending images waiting to be downloaded."
            ChatMessageType.VIDEO -> "You already have ${pendingCounts.videos}/$MAX_PENDING_CHAT_VIDEOS pending video waiting to be downloaded."
            ChatMessageType.DOCUMENT -> "You already have ${pendingCounts.documents}/$MAX_PENDING_CHAT_DOCS pending document waiting to be downloaded."
            else -> "Your pending media queue on the server is full."
        }
        return StorageLimitAlert(
            title = "Server Running Out of Storage",
            message = "You can't send more messages until pending files are downloaded or expire.",
            quotaPills = listOf(
                "Images: ${pendingCounts.images}/$MAX_PENDING_CHAT_IMAGES",
                "Videos: ${pendingCounts.videos}/$MAX_PENDING_CHAT_VIDEOS",
                "Docs: ${pendingCounts.documents}/$MAX_PENDING_CHAT_DOCS",
                "Max: <50 MB each"
            ),
            hint = "$specificReason Undownloaded files are deleted automatically after 5 hours."
        )
    }

    fun validateStatusUpload(
        mediaType: StatusMediaType,
        newMediaSizeBytes: Long,
        myActiveStatuses: List<FriendStatus>
    ): StorageLimitAlert? {
        val now = System.currentTimeMillis()
        val active = myActiveStatuses.filter { it.expiresAtMillis > now }
        val videoStatuses = active.filter { it.mediaTypeEnum == StatusMediaType.VIDEO }
        val imageCount = active.count { it.mediaTypeEnum == StatusMediaType.IMAGE }
        val audioCount = active.count { it.mediaTypeEnum == StatusMediaType.AUDIO }
        val textCount = active.count { it.mediaTypeEnum == StatusMediaType.TEXT }
        val videoUsedBytes = videoStatuses.sumOf { it.mediaSizeBytes.coerceAtLeast(0L) }

        val reason: String? = when (mediaType) {
            StatusMediaType.VIDEO -> when {
                videoStatuses.size >= MAX_STATUS_VIDEOS ->
                    "You can only have $MAX_STATUS_VIDEOS active video statuses at a time."
                videoUsedBytes + newMediaSizeBytes > MAX_STATUS_VIDEO_COMBINED_BYTES ->
                    "Your active status videos would exceed the 150 MB combined video limit."
                else -> null
            }
            StatusMediaType.IMAGE ->
                if (imageCount >= MAX_STATUS_IMAGES) "You can only have $MAX_STATUS_IMAGES active image statuses at a time." else null
            StatusMediaType.AUDIO ->
                if (audioCount >= MAX_STATUS_AUDIOS) "You can only have $MAX_STATUS_AUDIOS active audio status at a time." else null
            StatusMediaType.TEXT ->
                if (textCount >= MAX_STATUS_TEXTS) "You can only have $MAX_STATUS_TEXTS active text status at a time." else null
        }

        if (reason == null) return null

        return StorageLimitAlert(
            title = "Server Running Out of Storage",
            message = "You can't post more statuses right now.",
            quotaPills = listOf(
                "Videos: ${videoStatuses.size}/$MAX_STATUS_VIDEOS (${MediaAttachmentHelper.formatByteSize(videoUsedBytes)} / 150 MB)",
                "Images: $imageCount/$MAX_STATUS_IMAGES",
                "Audio: $audioCount/$MAX_STATUS_AUDIOS",
                "Text: $textCount/$MAX_STATUS_TEXTS"
            ),
            hint = "$reason Delete an existing status or wait for it to expire."
        )
    }

    fun callStorageLimitAlert(): StorageLimitAlert = StorageLimitAlert(
        title = "Server Running Out of Storage",
        message = "This call reached the 500 MB reserved calling relay limit.",
        quotaPills = listOf("Calling Reserved Pool: 500 MB / 500 MB"),
        hint = "Video frame relay has been paused to keep the call stable."
    )
}

data class PendingChatMediaCounts(
    val images: Int = 0,
    val videos: Int = 0,
    val documents: Int = 0
)

data class StorageLimitAlert(
    val title: String,
    val message: String,
    val quotaPills: List<String> = emptyList(),
    val hint: String = ""
)

@Composable
fun ServerStorageLimitDialog(
    alert: StorageLimitAlert,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = Color.Transparent,
            shadowElevation = 14.dp,
            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        colors = listOf(BrandHeroNavy, BrandHeroNavyDeep)
                    )
                )
                .testTag("server_storage_limit_dialog")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFFF59E0B).copy(alpha = 0.30f),
                                    Color(0xFFEF4444).copy(alpha = 0.14f)
                                )
                            )
                        )
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(32.dp)
                    )
                }

                Text(
                    text = alert.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = alert.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                    textAlign = TextAlign.Center
                )

                if (alert.quotaPills.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Storage,
                                    contentDescription = null,
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Server Relay Limits",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF38BDF8)
                                )
                            }
                            alert.quotaPills.forEach { pill ->
                                Text(
                                    text = "• $pill",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.90f)
                                )
                            }
                        }
                    }
                }

                if (alert.hint.isNotBlank()) {
                    Text(
                        text = alert.hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.68f),
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFF59E0B),
                        contentColor = Color(0xFF0B1424)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("server_storage_limit_ok_button")
                ) {
                    Text(
                        text = "Got It",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
