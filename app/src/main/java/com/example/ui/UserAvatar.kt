package com.example.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.friends.MediaAttachmentHelper

/**
 * Reusable circular user avatar that displays a Base64-encoded profile photo if available,
 * falling back to styled initials, with optional 24-hour status ring and green online dot.
 */
@Composable
fun UserAvatar(
    name: String,
    avatarBase64: String?,
    size: Dp = 48.dp,
    isOnline: Boolean = false,
    hasActiveStatusRing: Boolean = false,
    statusRingColor: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(avatarBase64) {
        MediaAttachmentHelper.decodeBase64Bitmap(avatarBase64)?.asImageBitmap()
    }
    val initials = remember(name) {
        name.trim().split(" ").filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "U" }
    }

    Box(modifier = modifier.size(size)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .then(
                    if (hasActiveStatusRing) {
                        Modifier
                            .border(2.5.dp, statusRingColor, CircleShape)
                            .padding(3.5.dp)
                            .clip(CircleShape)
                    } else {
                        Modifier
                    }
                )
                .background(containerColor)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "$name profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = initials,
                    style = when {
                        size >= 80.dp -> MaterialTheme.typography.headlineMedium
                        size >= 48.dp -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    },
                    fontWeight = FontWeight.Bold,
                    color = contentColor
                )
            }
        }

        if (isOnline) {
            val dotSize = (size * 0.27f).coerceIn(10.dp, 16.dp)
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(Color(0xFF22C55E))
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        }
    }
}

/**
 * Clean full-screen viewer for inspecting a user's profile picture.
 * Shows only a back arrow (and optional update/remove photo icons for own profile).
 */
@Composable
fun FullScreenAvatarViewerDialog(
    name: String,
    subtitle: String? = null,
    avatarBase64: String?,
    onUpdateAvatar: (() -> Unit)? = null,
    onRemoveAvatar: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val bitmap = remember(avatarBase64) {
        MediaAttachmentHelper.decodeBase64Bitmap(avatarBase64)?.asImageBitmap()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "$name full profile photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .align(Alignment.Center)
                )
            } else {
                UserAvatar(
                    name = name,
                    avatarBase64 = null,
                    size = 160.dp,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("avatar_viewer_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (onUpdateAvatar != null) {
                        IconButton(
                            onClick = {
                                onDismiss()
                                onUpdateAvatar()
                            },
                            modifier = Modifier.testTag("avatar_viewer_update_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CameraAlt,
                                contentDescription = "Update profile photo",
                                tint = Color.White
                            )
                        }
                    }
                    if (onRemoveAvatar != null && !avatarBase64.isNullOrBlank()) {
                        IconButton(
                            onClick = {
                                onRemoveAvatar()
                                onDismiss()
                            },
                            modifier = Modifier.testTag("avatar_viewer_remove_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Remove profile photo",
                                tint = Color(0xFFFCA5A5)
                            )
                        }
                    }
                }
            }
        }
    }
}
