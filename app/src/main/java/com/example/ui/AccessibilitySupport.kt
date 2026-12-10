package com.example.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.example.friends.ChatMessageType
import com.example.friends.DecryptedChatMessage
import com.example.friends.MediaAttachmentHelper
import com.example.friends.MessageDeliveryStatus
import com.example.vault.VaultFileItem

/**
 * True whenever either Android TalkBack / touch exploration is active OR the user enabled
 * "Screen Reader Compatibility" in Settings -> Accessibility.
 */
val LocalScreenReaderMode = staticCompositionLocalOf { false }

fun Modifier.accessibleHeading(): Modifier = semantics { heading() }

fun Modifier.accessibleLiveRegion(
    mode: LiveRegionMode = LiveRegionMode.Polite,
    description: String? = null
): Modifier = semantics {
    liveRegion = mode
    if (!description.isNullOrBlank()) {
        contentDescription = description
    }
}

fun Modifier.accessibleSwitchSemantics(
    label: String,
    checked: Boolean,
    subtitle: String = ""
): Modifier = semantics(mergeDescendants = true) {
    role = Role.Switch
    stateDescription = if (checked) "On" else "Off"
    contentDescription = buildString {
        append(label)
        if (subtitle.isNotBlank()) {
            append(". ")
            append(subtitle)
        }
    }
}

fun Modifier.accessibleButtonSemantics(
    label: String,
    state: String? = null
): Modifier = semantics(mergeDescendants = true) {
    role = Role.Button
    contentDescription = label
    if (!state.isNullOrBlank()) {
        stateDescription = state
    }
}

object AccessibilityDescriptions {

    fun chatMessageSummary(
        message: DecryptedChatMessage,
        timeText: String,
        isDownloaded: Boolean,
        downloadProgressPercent: Int?
    ): String {
        val sender = if (message.isMine) "You" else message.senderName.ifBlank { "Contact" }
        if (message.deletedForEveryone) {
            return "$sender deleted a message at $timeText"
        }
        val body = when (message.messageType) {
            ChatMessageType.TEXT -> message.plaintext
            ChatMessageType.IMAGE -> buildMediaLabel(
                kind = "Photo",
                name = message.attachmentName,
                sizeBytes = message.attachmentSizeBytes,
                durationSec = 0,
                caption = message.plaintext.takeIf { it != "Photo" },
                isDownloaded = isDownloaded,
                downloadProgressPercent = downloadProgressPercent
            )
            ChatMessageType.VIDEO -> buildMediaLabel(
                kind = "Video",
                name = message.attachmentName,
                sizeBytes = message.attachmentSizeBytes,
                durationSec = message.attachmentDurationSec,
                caption = message.plaintext.takeIf { it != "Video" },
                isDownloaded = isDownloaded,
                downloadProgressPercent = downloadProgressPercent
            )
            ChatMessageType.AUDIO -> buildMediaLabel(
                kind = "Audio message",
                name = message.attachmentName,
                sizeBytes = message.attachmentSizeBytes,
                durationSec = message.attachmentDurationSec,
                caption = message.plaintext.takeIf { it != "Audio" },
                isDownloaded = isDownloaded,
                downloadProgressPercent = downloadProgressPercent
            )
            ChatMessageType.DOCUMENT -> buildMediaLabel(
                kind = "Document",
                name = message.attachmentName,
                sizeBytes = message.attachmentSizeBytes,
                durationSec = 0,
                caption = message.plaintext.takeIf { it != message.attachmentName },
                isDownloaded = isDownloaded,
                downloadProgressPercent = downloadProgressPercent
            )
        }
        val statusSuffix = if (message.isMine) {
            when (message.deliveryStatus) {
                MessageDeliveryStatus.READ -> ", read"
                MessageDeliveryStatus.DELIVERED -> ", delivered"
                else -> ", sent"
            }
        } else {
            ""
        }
        return "$sender: $body, $timeText$statusSuffix"
    }

    private fun buildMediaLabel(
        kind: String,
        name: String?,
        sizeBytes: Long,
        durationSec: Int,
        caption: String?,
        isDownloaded: Boolean,
        downloadProgressPercent: Int?
    ): String = buildString {
        append(kind)
        if (!name.isNullOrBlank()) append(" $name")
        if (durationSec > 0) append(", duration ${MediaAttachmentHelper.formatSeconds(durationSec)}")
        if (sizeBytes > 0L) append(", size ${MediaAttachmentHelper.formatByteSize(sizeBytes)}")
        when {
            downloadProgressPercent != null -> append(", downloading $downloadProgressPercent percent, double tap to cancel")
            isDownloaded -> append(", downloaded, double tap to open")
            else -> append(", not downloaded, double tap to download")
        }
        if (!caption.isNullOrBlank()) append(". Caption: $caption")
    }

    fun vaultFileSummary(item: VaultFileItem, selected: Boolean): String = buildString {
        if (selected) append("Selected. ")
        append(item.originalName)
        append(", ")
        append(item.category.label)
        append(", ")
        append(MediaAttachmentHelper.formatByteSize(item.sizeBytes))
        append(", encrypted in private Vault. Double tap to preview.")
    }
}
