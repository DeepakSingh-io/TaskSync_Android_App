package com.example.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.settings.AppSettingsStore
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep

/**
 * Tracks short-lived in-app external Android system flows (file/folder pickers, Photo Picker,
 * ringtone picker, permission dialogs) so returning to MainActivity does not falsely trigger App Lock.
 */
object AppLockGuard {
    @Volatile
    private var suppressUntilMillis: Long = 0L

    fun beginExternalFlow(graceMillis: Long = 60_000L) {
        suppressUntilMillis = System.currentTimeMillis() + graceMillis
    }

    fun consumeExternalFlowSuppression(): Boolean {
        val now = System.currentTimeMillis()
        if (suppressUntilMillis > now) {
            suppressUntilMillis = 0L
            return true
        }
        suppressUntilMillis = 0L
        return false
    }
}

/**
 * Full-screen App Lock gate backed directly by the Android device screen lock
 * (fingerprint, face, PIN, pattern, or password) via KeyguardManager.
 */
@Composable
fun AppLockOverlay(
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showRetryControls by remember { mutableStateOf(false) }
    var hasLaunchedInitialPrompt by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = true) {
        // Prevent dismissing App Lock with the system back button
    }

    val deviceLockLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            errorText = null
            showRetryControls = false
            onUnlocked()
        } else {
            showRetryControls = true
            errorText = "Tap below to unlock with your device lock."
        }
    }

    val launchDeviceLock: () -> Unit = {
        val intent = AppSettingsStore.createDeviceCredentialIntent(
            context = context,
            title = "Unlock MediaChat",
            subtitle = "Use your device screen lock to continue"
        )
        if (intent != null) {
            showRetryControls = false
            errorText = null
            runCatching { deviceLockLauncher.launch(intent) }
                .onFailure {
                    showRetryControls = true
                    errorText = "Unable to open device lock prompt. Tap to retry."
                }
        } else {
            // Device no longer has a screen lock configured — disable stale lock state and unlock cleanly
            AppSettingsStore.update(context) {
                it.copy(appLockEnabled = false, biometricUnlockEnabled = false)
            }
            onUnlocked()
        }
    }

    LaunchedEffect(Unit) {
        if (!hasLaunchedInitialPrompt) {
            hasLaunchedInitialPrompt = true
            launchDeviceLock()
        }
    }

    // Seamless full-screen protective veil during App Lock opening — no popup card or dialog flash
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
            .padding(24.dp)
            .testTag("app_lock_overlay")
    ) {
        if (showRetryControls) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 360.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_mediachat_whatsapp_media),
                    contentDescription = "MediaChat app icon",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                )

                Text(
                    text = "MediaChat Locked",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.accessibleHeading()
                )

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.accessibleLiveRegion()
                    )
                }

                Button(
                    onClick = launchDeviceLock,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("app_lock_biometric_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Unlock", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
