package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AssignmentTurnedIn
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.auth.onGoogleSignInClicked
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class AuthTextSlide(
    val badge: String,
    val headline: String,
    val subtitle: String,
    val badgeIcon: ImageVector,
    val highlights: List<Triple<ImageVector, String, Color>>
)

@Composable
private fun AuthBrandEmblem(
    accent: Color,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accent,
                        Color(0xFF0E7490),
                        Color(0xFF1E3A8A)
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.size(30.dp)) {
            val w = size.width
            val h = size.height
            // Outer sleek chat-shield rounded contour
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(w * 0.06f, h * 0.08f),
                size = Size(w * 0.88f, h * 0.72f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.28f, w * 0.28f),
                style = Stroke(width = w * 0.08f)
            )
            // Primary geometric speech bubble body
            val bubblePath = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.22f, h * 0.16f)
                lineTo(w * 0.78f, h * 0.16f)
                quadraticTo(w * 0.90f, h * 0.16f, w * 0.90f, h * 0.30f)
                lineTo(w * 0.90f, h * 0.62f)
                quadraticTo(w * 0.90f, h * 0.76f, w * 0.76f, h * 0.76f)
                lineTo(w * 0.44f, h * 0.76f)
                lineTo(w * 0.24f, h * 0.92f)
                lineTo(w * 0.27f, h * 0.76f)
                lineTo(w * 0.22f, h * 0.76f)
                quadraticTo(w * 0.10f, h * 0.76f, w * 0.10f, h * 0.62f)
                lineTo(w * 0.10f, h * 0.30f)
                quadraticTo(w * 0.10f, h * 0.16f, w * 0.22f, h * 0.16f)
                close()
            }
            drawPath(path = bubblePath, color = Color.White)

            // Crisp play-spark triangle inside the bubble symbolizing Media + Chat
            val playPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.42f, h * 0.31f)
                lineTo(w * 0.67f, h * 0.46f)
                lineTo(w * 0.42f, h * 0.61f)
                close()
            }
            drawPath(path = playPath, color = Color(0xFF0B1F3A))
        }
    }
}

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
    statusBannerMessage: String? = null,
    onDismissStatusBanner: () -> Unit = {},
    gracePopupMessage: String? = null,
    onDismissGracePopup: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isLoading by remember { mutableStateOf(false) }
    val isCheckingAutoSignIn = false
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val heroAccent = com.example.ui.theme.LocalAppThemeAccent.current.darkPrimary
    val slides = remember(heroAccent) {
        listOf(
            AuthTextSlide(
                badge = "ENCRYPTED CHAT",
                headline = "Private chats, live calls & 24h status.",
                subtitle = "Connect by unique ID with zero-knowledge end-to-end encrypted messages, voice notes, media sharing, and crystal-clear WebRTC calls.",
                badgeIcon = Icons.AutoMirrored.Filled.Chat,
                highlights = listOf(
                    Triple(Icons.Filled.Lock, "End-to-end encrypted messages & media", heroAccent),
                    Triple(Icons.Filled.Call, "Direct WebRTC audio & video calls", Color(0xFF93C5FD)),
                    Triple(Icons.AutoMirrored.Filled.Chat, "24-hour text, photo, video & audio statuses", Color(0xFFFBBF24))
                )
            ),
            AuthTextSlide(
                badge = "PRIVATE VAULT",
                headline = "Zero-knowledge vault built on your device.",
                subtitle = "Lock photos, videos, audio, and documents locally with AES-256-GCM encryption, recovery key protection, and instant auto-lock.",
                badgeIcon = Icons.Filled.EnhancedEncryption,
                highlights = listOf(
                    Triple(Icons.Filled.EnhancedEncryption, "AES-256-GCM local encryption — keys never leave device", heroAccent),
                    Triple(Icons.Filled.Security, "Instant lock when switching away or timing out", Color(0xFF93C5FD)),
                    Triple(Icons.Filled.FolderSpecial, "Private local storage with recovery key protection", Color(0xFFFBBF24))
                )
            ),
            AuthTextSlide(
                badge = "CUSTOM ALARMS",
                headline = "Exact alarms that never miss a beat.",
                subtitle = "Schedule reliable alarms with custom days, repeat schedules, and full control over snooze and alert sounds.",
                badgeIcon = Icons.Filled.CloudSync,
                highlights = listOf(
                    Triple(Icons.Filled.CheckCircle, "Custom day & time schedules with reliable ringing", heroAccent),
                    Triple(Icons.Filled.CloudOff, "Works reliably even without an internet connection", Color(0xFFFBBF24)),
                    Triple(Icons.Filled.Lock, "Built directly into your private workspace", Color(0xFF93C5FD))
                )
            )
        )
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()

    // Auto-slide text info smoothly every 4 seconds while user is not dragging
    LaunchedEffect(isDragged) {
        if (!isDragged) {
            while (true) {
                delay(4000L)
                val nextPage = (pagerState.currentPage + 1) % slides.size
                pagerState.animateScrollToPage(
                    page = nextPage,
                    animationSpec = tween(durationMillis = 520)
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(BrandHeroNavy, BrandHeroNavyDeep)
                )
            )
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp)
                .widthIn(max = 520.dp)
                .align(Alignment.Center),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                // Clean Brand Mark + App Name (no 4-option subtitle beside logo)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AuthBrandEmblem(accent = heroAccent)
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(34.dp))

                // Text-only auto-sliding info pager (no image banners)
                HorizontalPager(
                    state = pagerState,
                    pageSpacing = 16.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_feature_banner_pager")
                ) { page ->
                    val slide = slides[page]
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = slide.badgeIcon,
                                contentDescription = null,
                                tint = heroAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = slide.badge,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = heroAccent
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = slide.headline,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = slide.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFCBD5E1)
                        )

                        Spacer(modifier = Modifier.height(22.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            slide.highlights.forEach { (icon, title, tint) ->
                                AuthFeatureRow(
                                    icon = icon,
                                    title = title,
                                    tint = tint
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(26.dp))

                // Pager indicator dots
                Row(
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val tabNames = listOf("Chat", "Vault", "Alarms")
                    slides.forEachIndexed { index, _ ->
                        val selected = pagerState.currentPage == index
                        val pillWidth by animateDpAsState(
                            targetValue = if (selected) 28.dp else 8.dp,
                            label = "dot_width_$index"
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (selected) heroAccent else Color(0xFF475569),
                            label = "dot_color_$index"
                        )
                        Box(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .height(8.dp)
                                .width(pillWidth)
                                .clip(CircleShape)
                                .background(dotColor)
                                .clickable {
                                    scope.launch { pagerState.animateScrollToPage(index) }
                                }
                                .testTag("auth_banner_dot_${tabNames[index].lowercase()}")
                        )
                    }
                }
            }

            Column(modifier = Modifier.padding(top = 26.dp)) {
                if (!statusBannerMessage.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFF1E293B),
                        contentColor = Color(0xFFF8FAFC),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                            .testTag("auth_status_banner")
                    ) {
                        Text(
                            text = statusBannerMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                if (errorMessage != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                    ) {
                        Text(
                            text = errorMessage ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                Button(
                    onClick = {
                        errorMessage = null
                        onDismissStatusBanner()
                        isLoading = true
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                isLoading = false
                                onAuthSuccess()
                            },
                            onAuthError = { msg ->
                                isLoading = false
                                errorMessage = msg
                            },
                            scope = scope,
                            onAuthCancelled = {
                                isLoading = false
                            }
                        )
                    },
                    enabled = !isLoading && !isCheckingAutoSignIn,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color(0xFFDADCE0)),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF1F2937),
                        disabledContainerColor = Color.White.copy(alpha = 0.7f),
                        disabledContentColor = Color(0xFF4B5563)
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("google_sign_in_button")
                ) {
                    if (isLoading || isCheckingAutoSignIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color(0xFF4285F4),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.auth_signing_in),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1F2937)
                        )
                    } else {
                        GoogleLogoMark(modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.auth_sign_in_google),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1F2937)
                        )
                    }
                }
            }
        }
    }

    if (!gracePopupMessage.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = onDismissGracePopup,
            title = { Text("7-Day Login Grace Period") },
            text = { Text(gracePopupMessage) },
            confirmButton = {
                TextButton(
                    onClick = onDismissGracePopup,
                    modifier = Modifier.testTag("delete_grace_popup_ok_button")
                ) {
                    Text("OK")
                }
            },
            modifier = Modifier.testTag("delete_grace_period_popup")
        )
    }
}

@Composable
private fun AuthFeatureRow(
    icon: ImageVector,
    title: String,
    tint: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.16f))
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = Color(0xFFF1F5F9)
        )
    }
}

@Composable
private fun GoogleLogoMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.21f
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Butt)

        // Red (top-left to top-right)
        drawArc(
            color = Color(0xFFEA4335),
            startAngle = 215f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke
        )
        // Yellow (left)
        drawArc(
            color = Color(0xFFFBBC05),
            startAngle = 145f,
            sweepAngle = 72f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke
        )
        // Green (bottom)
        drawArc(
            color = Color(0xFF34A853),
            startAngle = 42f,
            sweepAngle = 105f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke
        )
        // Blue (right arc)
        drawArc(
            color = Color(0xFF4285F4),
            startAngle = -8f,
            sweepAngle = 54f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke
        )
        // Blue horizontal crossbar of the "G"
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.52f, size.height * 0.50f),
            end = Offset(size.width - inset * 0.45f, size.height * 0.50f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Butt
        )
    }
}
