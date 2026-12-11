package com.example.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.friends.ChatMessageType
import com.example.friends.FriendGroup
import com.example.friends.FriendRecord
import com.example.friends.GroupChatMessage
import com.example.friends.MediaAttachmentHelper
import com.example.friends.UserPresence
import com.example.settings.LocalAppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val GroupAvatarPalette = listOf(
    Color(0xFF0D9488),
    Color(0xFF2563EB),
    Color(0xFF7C3AED),
    Color(0xFFD97706),
    Color(0xFFDB2777),
    Color(0xFF059669),
    Color(0xFFDC2626),
    Color(0xFF4F46E5)
)

private val SenderNamePalette = listOf(
    Color(0xFF0F766E),
    Color(0xFF1D4ED8),
    Color(0xFF7C3AED),
    Color(0xFFB45309),
    Color(0xFFBE185D),
    Color(0xFF047857)
)

@Composable
fun GroupAvatar(
    name: String,
    colorIndex: Int,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val bgColor = GroupAvatarPalette[colorIndex.mod(GroupAvatarPalette.size)]
    val initials = remember(name) {
        name.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "G" }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(bgColor, bgColor.copy(alpha = 0.78f))
                )
            )
    ) {
        if (initials.length <= 2 && name.isNotBlank()) {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.36f).sp,
                maxLines = 1
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Group,
                contentDescription = name,
                tint = Color.White,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

@Composable
fun GroupChatListRow(
    group: FriendGroup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timeLabel = remember(group.lastMessageAtMillis) {
        if (group.lastMessageAtMillis <= 0L) ""
        else SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(group.lastMessageAtMillis))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("group_chat_row_${group.id}")
    ) {
        Box {
            GroupAvatar(
                name = group.name,
                colorIndex = group.avatarColorIndex,
                size = 52.dp
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .size(20.dp)
                    .align(Alignment.BottomEnd)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Group,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (timeLabel.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = group.lastMessagePreview.ifBlank { "${group.memberUids.size} members" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = "${group.memberUids.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

/**
 * WhatsApp-style two-step New Group dialog:
 * Step 1: Select friends with search + removable avatar chips
 * Step 2: Enter group name, optional description, and accent color -> Create Group
 */
@Composable
fun CreateGroupDialog(
    friends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    onCreateGroup: (name: String, selectedFriends: List<FriendRecord>, description: String, colorIndex: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var step by remember { mutableIntStateOf(1) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedUids by remember { mutableStateOf<Set<String>>(emptySet()) }
    var groupName by remember { mutableStateOf("") }
    var groupDescription by remember { mutableStateOf("") }
    var colorIndex by remember { mutableIntStateOf(0) }

    val selectedFriends = remember(friends, selectedUids) {
        friends.filter { it.friendUid in selectedUids }
    }
    val filteredFriends = remember(friends, presences, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) friends
        else friends.filter { f ->
            f.resolvedDisplayName(presences[f.friendUid]).lowercase().contains(q) ||
                f.friendHandle.lowercase().contains(q)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .heightIn(max = 640.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                ) {
                    IconButton(
                        onClick = { if (step == 2) step = 1 else onDismiss() },
                        modifier = Modifier.testTag("create_group_back_button")
                    ) {
                        Icon(
                            imageVector = if (step == 2) Icons.AutoMirrored.Filled.ArrowBack else Icons.Filled.Close,
                            contentDescription = if (step == 2) "Back" else "Close"
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (step == 1) "New Group" else "Group Details",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (step == 1) {
                                if (selectedUids.isEmpty()) "Select people to add" else "${selectedUids.size} selected"
                            } else {
                                "${selectedFriends.size + 1} participants including you"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (step == 1) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search contacts") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("create_group_search_input")
                    )

                    if (selectedFriends.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(selectedFriends, key = { it.friendUid }) { friend ->
                                val name = friend.resolvedDisplayName(presences[friend.friendUid])
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.clickable {
                                        selectedUids = selectedUids - friend.friendUid
                                    }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
                                    ) {
                                        UserAvatar(
                                            name = name,
                                            avatarBase64 = presences[friend.friendUid]?.avatarBase64,
                                            size = 24.dp
                                        )
                                        Text(
                                            text = name.substringBefore(" "),
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1
                                        )
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Remove $name",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }

                    if (friends.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(28.dp)
                        ) {
                            Text(
                                text = "Add contacts first to create a group.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                        ) {
                            items(filteredFriends, key = { it.friendUid }) { friend ->
                                val isSelected = friend.friendUid in selectedUids
                                val name = friend.resolvedDisplayName(presences[friend.friendUid])
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedUids = if (isSelected) {
                                                selectedUids - friend.friendUid
                                            } else {
                                                selectedUids + friend.friendUid
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                        .testTag("create_group_pick_${friend.friendUid}")
                                ) {
                                    UserAvatar(
                                        name = name,
                                        avatarBase64 = presences[friend.friendUid]?.avatarBase64,
                                        size = 44.dp
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (friend.friendHandle.isNotBlank()) {
                                            Text(
                                                text = friend.friendHandle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) MaterialTheme.colorScheme.primary
                                                else Color.Transparent
                                            )
                                            .border(
                                                width = 2.dp,
                                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.outline,
                                                shape = CircleShape
                                            )
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { step = 2 },
                            enabled = selectedUids.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.testTag("create_group_next_button")
                        ) {
                            Text("Next (${selectedUids.size})")
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            GroupAvatar(
                                name = groupName.ifBlank { "Group" },
                                colorIndex = colorIndex,
                                size = 56.dp
                            )
                            OutlinedTextField(
                                value = groupName,
                                onValueChange = { if (it.length <= 64) groupName = it },
                                label = { Text("Group Name") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("create_group_name_input")
                            )
                        }

                        OutlinedTextField(
                            value = groupDescription,
                            onValueChange = { if (it.length <= 200) groupDescription = it },
                            label = { Text("Description (optional)") },
                            maxLines = 2,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_group_desc_input")
                        )

                        Text(
                            text = "Group Color",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            GroupAvatarPalette.forEachIndexed { idx, col ->
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(col)
                                        .border(
                                            width = if (idx == colorIndex) 2.5.dp else 0.dp,
                                            color = if (idx == colorIndex) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                            shape = CircleShape
                                        )
                                        .clickable { colorIndex = idx }
                                ) {
                                    if (idx == colorIndex) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected color",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            TextButton(onClick = { step = 1 }) { Text("Back") }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    if (groupName.trim().isNotEmpty()) {
                                        onCreateGroup(groupName.trim(), selectedFriends, groupDescription.trim(), colorIndex)
                                    }
                                },
                                enabled = groupName.trim().isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("create_group_confirm_button")
                            ) {
                                Text("Create Group")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Multi-select "Add People" dialog inside an existing Group Chat (like WhatsApp).
 */
@Composable
fun AddPeopleToGroupDialog(
    group: FriendGroup,
    allFriends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    onAddSelected: (List<FriendRecord>) -> Unit,
    onDismiss: () -> Unit
) {
    val eligibleFriends = remember(allFriends, group.memberUids) {
        allFriends.filter { it.friendUid !in group.memberUids }
    }
    var searchQuery by remember { mutableStateOf("") }
    var selectedUids by remember { mutableStateOf<Set<String>>(emptySet()) }

    val filtered = remember(eligibleFriends, presences, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) eligibleFriends
        else eligibleFriends.filter { f ->
            f.resolvedDisplayName(presences[f.friendUid]).lowercase().contains(q) ||
                f.friendHandle.lowercase().contains(q)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 500.dp)
                .heightIn(max = 600.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Add People",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Add contacts to ${group.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (eligibleFriends.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp)
                    ) {
                        Text(
                            text = "All of your contacts are already in this group.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search contacts") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    ) {
                        items(filtered, key = { it.friendUid }) { friend ->
                            val isSelected = friend.friendUid in selectedUids
                            val name = friend.resolvedDisplayName(presences[friend.friendUid])
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedUids = if (isSelected) selectedUids - friend.friendUid else selectedUids + friend.friendUid
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("add_people_pick_${friend.friendUid}")
                            ) {
                                UserAvatar(
                                    name = name,
                                    avatarBase64 = presences[friend.friendUid]?.avatarBase64,
                                    size = 42.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                        .border(
                                            width = 2.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                            shape = CircleShape
                                        )
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val chosen = eligibleFriends.filter { it.friendUid in selectedUids }
                            if (chosen.isNotEmpty()) {
                                onAddSelected(chosen)
                            }
                        },
                        enabled = selectedUids.isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("add_people_confirm_button")
                    ) {
                        Text("Add (${selectedUids.size})")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupChatScreen(
    state: GroupChatUiState,
    currentUserId: String,
    allFriends: List<FriendRecord>,
    presences: Map<String, UserPresence>,
    onBack: () -> Unit,
    onSendMessage: (String) -> Unit,
    onSendMediaAttachment: (ChatMessageType, Uri, String) -> Unit,
    onDownloadAttachment: suspend (GroupChatMessage) -> Result<File>,
    onDeleteMessage: (String) -> Unit,
    onAddPeople: (List<FriendRecord>) -> Unit,
    onRemoveMember: (String) -> Unit,
    onRenameGroup: (String) -> Unit,
    onLeaveGroup: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val group = state.group ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appSettings = LocalAppSettings.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.35f

    BackHandler(onBack = onBack)

    var draftText by remember { mutableStateOf("") }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showGroupInfo by remember { mutableStateOf(false) }
    var showAddPeople by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var deletingMessage by remember { mutableStateOf<GroupChatMessage?>(null) }
    var downloadingIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onSendMediaAttachment(ChatMessageType.IMAGE, uri, "")
    }
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onSendMediaAttachment(ChatMessageType.VIDEO, uri, "")
    }
    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri).orEmpty()
            val msgType = if (mime.startsWith("audio/")) ChatMessageType.AUDIO else ChatMessageType.DOCUMENT
            onSendMediaAttachment(msgType, uri, "")
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Top Header Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("group_chat_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showGroupInfo = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .testTag("group_chat_header_info")
                ) {
                    GroupAvatar(
                        name = group.name,
                        colorIndex = group.avatarColorIndex,
                        size = 40.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${group.memberUids.size} members • Tap for group info",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { showAddPeople = true },
                    modifier = Modifier.testTag("group_chat_add_people_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PersonAdd,
                        contentDescription = "Add people to group",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Messages Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .applyChatCanvasAppearance(
                    wallpaper = appSettings.chatWallpaperStyle,
                    pattern = appSettings.chatBackgroundPattern,
                    isDark = isDark,
                    defaultSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (appSettings.chatBubbleStyle.compactSpacing) 4.dp else 8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (state.messages.isEmpty()) {
                    item(key = "group_empty_banner") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                                ) {
                                    GroupAvatar(name = group.name, colorIndex = group.avatarColorIndex, size = 48.dp)
                                    Text(
                                        text = group.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${group.memberUids.size} members",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FilledTonalButton(
                                        onClick = { showAddPeople = true },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Add People")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(state.messages, key = { it.id }) { msg ->
                        val isMine = msg.senderUid == currentUserId
                        val localPath = state.localFilePaths[msg.id]
                        val isDownloading = msg.id in downloadingIds
                        val corner = appSettings.chatBubbleStyle.cornerDp.dp
                        val shape = if (isMine) {
                            RoundedCornerShape(topStart = corner, topEnd = 4.dp, bottomStart = corner, bottomEnd = corner)
                        } else {
                            RoundedCornerShape(topStart = 4.dp, topEnd = corner, bottomStart = corner, bottomEnd = corner)
                        }
                        val senderColor = SenderNamePalette[msg.senderUid.hashCode().mod(SenderNamePalette.size)]
                        val timeText = remember(msg.timestampMillis) {
                            SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(msg.timestampMillis))
                        }

                        Row(
                            horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Surface(
                                shape = shape,
                                color = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = 0.6.dp,
                                    color = if (isMine) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                                    else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .widthIn(max = 310.dp)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            if (isMine && !msg.deletedForEveryone) {
                                                deletingMessage = msg
                                            }
                                        }
                                    )
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    if (!isMine) {
                                        Text(
                                            text = msg.senderName.ifBlank { group.memberDisplayName(msg.senderUid) },
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = senderColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (msg.deletedForEveryone) {
                                        Text(
                                            text = "This message was deleted",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontStyle = FontStyle.Italic,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        if (msg.messageTypeEnum != ChatMessageType.TEXT) {
                                            val localFile = localPath?.let(::File)?.takeIf { it.exists() }
                                            if (msg.messageTypeEnum == ChatMessageType.IMAGE && localFile != null) {
                                                val bmp = remember(localFile.absolutePath) {
                                                    runCatching { BitmapFactory.decodeFile(localFile.absolutePath) }.getOrNull()
                                                }
                                                if (bmp != null) {
                                                    Image(
                                                        bitmap = bmp.asImageBitmap(),
                                                        contentDescription = msg.attachmentName ?: "Photo",
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .heightIn(max = 220.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .clickable {
                                                                runCatching {
                                                                    context.startActivity(
                                                                        MediaAttachmentHelper.buildOpenDocumentIntent(
                                                                            context,
                                                                            localFile,
                                                                            msg.attachmentMimeType ?: "image/jpeg"
                                                                        )
                                                                    )
                                                                }
                                                            }
                                                    )
                                                }
                                            } else {
                                                val icon = when (msg.messageTypeEnum) {
                                                    ChatMessageType.IMAGE -> Icons.Filled.Image
                                                    ChatMessageType.VIDEO -> Icons.Filled.Videocam
                                                    ChatMessageType.AUDIO -> Icons.Filled.AudioFile
                                                    else -> Icons.Filled.Description
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable(enabled = !isDownloading) {
                                                            if (localFile != null) {
                                                                runCatching {
                                                                    context.startActivity(
                                                                        MediaAttachmentHelper.buildOpenDocumentIntent(
                                                                            context,
                                                                            localFile,
                                                                            msg.attachmentMimeType ?: "*/*"
                                                                        )
                                                                    )
                                                                }.onFailure {
                                                                    onFeedback("Saved in MediaChat app storage")
                                                                }
                                                            } else {
                                                                downloadingIds = downloadingIds + msg.id
                                                                scope.launch {
                                                                    val res = onDownloadAttachment(msg)
                                                                    downloadingIds = downloadingIds - msg.id
                                                                    res.onSuccess { file ->
                                                                        onFeedback("Saved to MediaChat app storage")
                                                                        if (msg.messageTypeEnum != ChatMessageType.IMAGE) {
                                                                            runCatching {
                                                                                context.startActivity(
                                                                                    MediaAttachmentHelper.buildOpenDocumentIntent(
                                                                                        context,
                                                                                        file,
                                                                                        msg.attachmentMimeType ?: "*/*"
                                                                                    )
                                                                                )
                                                                            }
                                                                        }
                                                                    }.onFailure { err ->
                                                                        onFeedback(err.message ?: "Download failed")
                                                                    }
                                                                }
                                                            }
                                                        }
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.padding(10.dp)
                                                    ) {
                                                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = msg.attachmentName?.ifBlank { msg.messageTypeEnum.name } ?: msg.messageTypeEnum.name,
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = if (localFile != null) "Saved in MediaChat storage • Tap to open"
                                                                else "${MediaAttachmentHelper.formatByteSize(msg.attachmentSizeBytes)} • Tap to download",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        if (isDownloading) {
                                                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                                        } else if (localFile == null) {
                                                            Icon(Icons.Filled.Download, contentDescription = "Download", modifier = Modifier.size(18.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (msg.text.isNotBlank()) {
                                            Text(
                                                text = msg.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }

                                    Text(
                                        text = timeText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.align(Alignment.End)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Composer
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Box {
                    IconButton(
                        onClick = { showAttachMenu = true },
                        enabled = !state.isSending,
                        modifier = Modifier.testTag("group_chat_attach_button")
                    ) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "Attach media")
                    }
                    DropdownMenu(
                        expanded = showAttachMenu,
                        onDismissRequest = { showAttachMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Photo") },
                            leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                            onClick = {
                                showAttachMenu = false
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Video") },
                            leadingIcon = { Icon(Icons.Filled.Videocam, contentDescription = null) },
                            onClick = {
                                showAttachMenu = false
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Audio or Document") },
                            leadingIcon = { Icon(Icons.Filled.Description, contentDescription = null) },
                            onClick = {
                                showAttachMenu = false
                                docPicker.launch(arrayOf("*/*"))
                            }
                        )
                    }
                }

                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    placeholder = { Text("Message ${group.name}") },
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("group_chat_message_input")
                )

                Surface(
                    onClick = {
                        val cleaned = draftText.trim()
                        if (cleaned.isNotEmpty() && !state.isSending) {
                            draftText = ""
                            onSendMessage(cleaned)
                        }
                    },
                    enabled = draftText.trim().isNotEmpty() && !state.isSending,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("group_chat_send_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isSending) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send group message",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Group Info & Members Sheet
    if (showGroupInfo) {
        val amAdmin = group.isAdmin(currentUserId)
        Dialog(
            onDismissRequest = { showGroupInfo = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
                    .widthIn(max = 500.dp)
                    .heightIn(max = 620.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                    ) {
                        IconButton(onClick = { showGroupInfo = false }) {
                            Icon(Icons.Filled.Close, contentDescription = "Close group info")
                        }
                        Text(
                            text = "Group Info",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        if (amAdmin) {
                            IconButton(
                                onClick = { showRenameDialog = true },
                                modifier = Modifier.testTag("group_info_rename_button")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Rename group")
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        item(key = "info_header") {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                GroupAvatar(name = group.name, colorIndex = group.avatarColorIndex, size = 72.dp)
                                Text(
                                    text = group.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                if (group.description.isNotBlank()) {
                                    Text(
                                        text = group.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${group.memberUids.size} participants",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        item(key = "info_add_people") {
                            FilledTonalButton(
                                onClick = {
                                    showGroupInfo = false
                                    showAddPeople = true
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("group_info_add_people_button")
                            ) {
                                Icon(Icons.Filled.PersonAdd, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Add People to Group", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        item(key = "members_title") {
                            Text(
                                text = "Members",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        items(group.memberUids, key = { it }) { memberUid ->
                            val isMe = memberUid == currentUserId
                            val isMemberAdmin = group.isAdmin(memberUid)
                            val label = if (isMe) "${group.memberDisplayName(memberUid)} (You)" else group.memberDisplayName(memberUid)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                UserAvatar(
                                    name = group.memberDisplayName(memberUid),
                                    avatarBase64 = presences[memberUid]?.avatarBase64,
                                    size = 40.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isMemberAdmin) {
                                        Text(
                                            text = "Group Admin",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                if (amAdmin && !isMe && memberUid != group.createdByUid) {
                                    IconButton(
                                        onClick = { onRemoveMember(memberUid) },
                                        modifier = Modifier.testTag("group_remove_member_$memberUid")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.PersonRemove,
                                            contentDescription = "Remove member",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "leave_group") {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { showLeaveConfirm = true },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("group_info_leave_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Leave Group", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddPeople) {
        AddPeopleToGroupDialog(
            group = group,
            allFriends = allFriends,
            presences = presences,
            onAddSelected = { chosen ->
                showAddPeople = false
                onAddPeople(chosen)
            },
            onDismiss = { showAddPeople = false }
        )
    }

    if (showRenameDialog) {
        var nameDraft by remember(group.name) { mutableStateOf(group.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Group") },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { if (it.length <= 64) nameDraft = it },
                    label = { Text("Group Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = nameDraft.trim()
                        if (cleaned.isNotEmpty()) {
                            onRenameGroup(cleaned)
                            showRenameDialog = false
                        }
                    },
                    enabled = nameDraft.trim().isNotEmpty()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            title = { Text("Leave \"${group.name}\"?") },
            text = { Text("You will stop receiving messages from this group unless someone adds you again.") },
            confirmButton = {
                Button(
                    onClick = {
                        showLeaveConfirm = false
                        showGroupInfo = false
                        onLeaveGroup()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Leave") }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (deletingMessage != null) {
        val target = deletingMessage!!
        AlertDialog(
            onDismissRequest = { deletingMessage = null },
            title = { Text("Delete message for everyone?") },
            text = { Text("This message will be removed for all group members.") },
            confirmButton = {
                Button(
                    onClick = {
                        deletingMessage = null
                        onDeleteMessage(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deletingMessage = null }) { Text("Cancel") }
            }
        )
    }
}
