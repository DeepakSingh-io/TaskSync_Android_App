package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

/**
 * Privacy & Policy sub-page: comprehensive, transparent breakdown of how MediaChat
 * handles account data, encryption, local vault, Android permissions,
 * data retention, and user controls.
 */
@Composable
internal fun SettingsPrivacyPolicySubPage(
    selectedAccent: AppThemeAccent,
    onCopySuccess: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current

    LazyColumn(
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
    ) {
        item(key = "privacy_header") {
            SettingsSubPageHeader(title = "Privacy & Policy", onBack = onBack)
        }

        // Top Summary Banner
        item(key = "privacy_hero_card") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.GppGood,
                                contentDescription = null,
                                tint = selectedAccent.darkPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "PRIVACY COMMITMENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = selectedAccent.darkPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "MediaChat Privacy Policy",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Effective Date: December 2026 • Version ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }

                    Text(
                        text = "MediaChat is designed with privacy at its core. We never sell your personal data, never serve third-party ads, and protect your chats and local vault files with strong encryption.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE2E8F0)
                    )
                }
            }
        }

        item(key = "policy_data_collected") {
            PolicySectionCard(
                icon = Icons.Filled.Policy,
                title = "1. Information We Collect",
                items = listOf(
                    "Account & Identity: When you sign in with Google, we store your Google account UID, email address, display name, optional profile photo, and generated Unique Profile ID so friends can find and connect with you.",
                    "Social & Call Metadata: Friend lists, pending requests, blocked user records, optional online presence status, 24-hour status updates, and call history timestamps/durations.",
                    "Push Delivery Token: A Firebase Cloud Messaging (FCM) device token is associated with your signed-in account so MediaChat can deliver incoming message and call alerts while the app is closed. Tokens are detached when you sign out."
                )
            )
        }

        item(key = "policy_encryption_vault") {
            PolicySectionCard(
                icon = Icons.Filled.Lock,
                title = "2. Encryption & Local Vault",
                items = listOf(
                    "End-to-End Encrypted Chats: Direct messages and media attachments sent in Chats are encrypted using per-conversation ECDH / AES-GCM cryptographic keys prior to cloud storage.",
                    "Zero-Knowledge Local Storage Vault: Files placed in the Storage Vault are encrypted strictly on your device using AES-256-GCM derived from your Vault password and protected recovery key. Decrypted files are never uploaded to our servers."
                )
            )
        }

        item(key = "policy_permissions") {
            PolicySectionCard(
                icon = Icons.Filled.Security,
                title = "3. Device Permissions & Purpose",
                items = listOf(
                    "Microphone & Camera: Requested only when placing or answering voice/video calls or sending voice notes.",
                    "Notifications: Used to alert you of incoming calls and new encrypted messages. Configurable anytime in Settings > Notifications.",
                    "Photo Picker & Storage Access Framework (SAF): MediaChat uses Android's zero-permission system pickers so the app accesses only the specific photos, documents, or vault folder you explicitly select.",
                    "Foreground Services: Used to keep active voice/video calls connected while minimized and ring for incoming calls reliably."
                )
            )
        }

        item(key = "policy_sharing") {
            PolicySectionCard(
                icon = Icons.Filled.CloudSync,
                title = "4. How We Use & Share Information",
                items = listOf(
                    "Core Service Delivery: Your data is used exclusively to synchronize your account, deliver encrypted messages, connect WebRTC / cloud-relayed calls, and deliver push alerts.",
                    "No Selling & No Ad Tracking: We do not sell, rent, or trade your personal information, messages, or media to advertisers or data brokers.",
                    "Cloud Infrastructure: Authentication and synced records are hosted securely on Google Firebase (Firebase Authentication, Cloud Firestore, and Firebase Cloud Messaging) protected by per-user access control rules."
                )
            )
        }

        item(key = "policy_retention_rights") {
            PolicySectionCard(
                icon = Icons.Filled.Storage,
                title = "5. Data Retention & Your Privacy Controls",
                items = listOf(
                    "Full User Control: You can edit or delete statuses, call history entries, and chat messages (for yourself or for everyone) at any time.",
                    "Visibility & Blocking: Control Online Visibility, Last Seen, Profile Visibility, Read Receipts, and Blocked Users inside Settings > Privacy & Security.",
                    "Account Deletion (7-Day Grace Period): You may permanently delete your account from Settings > Account & Profile > Delete Account. Your account is signed out immediately and permanently purged after a 7-day grace period unless you sign back in to cancel."
                )
            )
        }

        item(key = "policy_children_updates") {
            PolicySectionCard(
                icon = Icons.Filled.VerifiedUser,
                title = "6. Children's Privacy & Policy Changes",
                items = listOf(
                    "Age Requirement: MediaChat is not directed to children under 13 (or the minimum digital consent age in your jurisdiction), and we do not knowingly collect personal data from children.",
                    "Policy Updates: When we update this Privacy Policy to reflect new features or legal requirements, we update the effective date above and keep the full policy accessible inside Settings > Privacy & Security > Privacy Policy.",
                    "Terms of Use: By using MediaChat, you agree to use messaging and calling features lawfully and respectfully."
                )
            )
        }

        item(key = "policy_copy_action") {
            OutlinedButton(
                onClick = {
                    val summary = buildString {
                        appendLine("MediaChat Privacy & Policy (Effective December 2026, v${BuildConfig.VERSION_NAME})")
                        appendLine("- Account & Chats: Google Sign-In identity and encrypted chats synced securely via Firebase.")
                        appendLine("- Encryption: End-to-end encrypted chats and AES-256-GCM on-device Private Vault.")
                        appendLine("- Permissions: Camera/Mic for calls, Notifications for alerts, zero-permission Photo/Document pickers.")
                        appendLine("- No data selling or third-party ads. Permanent account deletion available in Settings with a 7-day grace period.")
                    }
                    clipboard.setText(AnnotatedString(summary))
                    onCopySuccess("Copied Privacy Policy summary")
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(48.dp)
                    .testTag("privacy_copy_summary_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Copy Privacy Policy Summary")
            }
        }
    }
}

@Composable
private fun PolicySectionCard(
    icon: ImageVector,
    title: String,
    items: List<String>
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            items.forEach { paragraph ->
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 7.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = paragraph,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
