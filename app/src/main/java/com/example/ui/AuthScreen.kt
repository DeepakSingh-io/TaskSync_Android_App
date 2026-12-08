package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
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
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.settings.LocalAppSettings
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private data class AuthTextSlide(
    val badge: String,
    val headline: String,
    val subtitle: String,
    val badgeIcon: ImageVector,
    val highlights: List<Triple<ImageVector, String, Color>>
)

@Composable
private fun AuthBrandEmblem(
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF2CCB67),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        shadowElevation = 4.dp,
        modifier = modifier.size(52.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_mediachat_whatsapp_media),
            contentDescription = stringResource(R.string.app_name),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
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
    val reducedAnimations = LocalAppSettings.current.reducedAnimations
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
            )
        )
    }

    // Virtual infinite page space so auto-sliding always moves smoothly forward without reversing
    val virtualPageCount = Int.MAX_VALUE
    val initialVirtualPage = remember(slides.size) {
        val mid = virtualPageCount / 2
        mid - (mid % slides.size)
    }
    val pagerState = rememberPagerState(
        initialPage = initialVirtualPage,
        pageCount = { virtualPageCount }
    )
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val currentRealPage = ((pagerState.currentPage % slides.size) + slides.size) % slides.size

    // Reset auto-slide timer whenever user finishes dragging or changes page so it never fights user input
    LaunchedEffect(pagerState.settledPage, isDragged, reducedAnimations) {
        if (!isDragged && !reducedAnimations) {
            delay(4500L)
            if (!pagerState.isScrollInProgress) {
                try {
                    pagerState.animateScrollToPage(
                        page = pagerState.settledPage + 1,
                        animationSpec = tween(
                            durationMillis = 620,
                            easing = FastOutSlowInEasing
                        )
                    )
                } catch (_: CancellationException) {
                    // User interrupted with a drag or dot tap; next LaunchedEffect cycle takes over cleanly
                }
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
                // Clean Brand Mark + App Name
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AuthBrandEmblem()
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(34.dp))

                // Smooth continuous auto-sliding feature pager with locked min height (zero vertical jump)
                HorizontalPager(
                    state = pagerState,
                    pageSpacing = 20.dp,
                    beyondViewportPageCount = 1,
                    verticalAlignment = Alignment.Top,
                    flingBehavior = PagerDefaults.flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_feature_banner_pager")
                ) { virtualPage ->
                    val slideIndex = ((virtualPage % slides.size) + slides.size) % slides.size
                    val slide = slides[slideIndex]
                    val rawOffset = (pagerState.currentPage - virtualPage) + pagerState.currentPageOffsetFraction
                    val clampedOffset = rawOffset.absoluteValue.coerceIn(0f, 1f)
                    val pageAlpha = if (reducedAnimations) 1f else (1f - (clampedOffset * 0.68f))
                    val pageScale = if (reducedAnimations) 1f else (1f - (clampedOffset * 0.045f))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 296.dp)
                            .graphicsLayer {
                                alpha = pageAlpha
                                scaleX = pageScale
                                scaleY = pageScale
                            }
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

                Spacer(modifier = Modifier.height(14.dp))

                // Smooth spring-damped pager indicator pills with accessible touch targets
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val tabNames = listOf("Chat", "Vault")
                    slides.forEachIndexed { index, _ ->
                        val selected = currentRealPage == index
                        val pillWidth by animateDpAsState(
                            targetValue = if (selected) 28.dp else 8.dp,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "dot_width_$index"
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (selected) heroAccent else Color(0xFF475569),
                            animationSpec = tween(durationMillis = 280),
                            label = "dot_color_$index"
                        )
                        val dotInteraction = remember { MutableInteractionSource() }
                        Box(
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .height(48.dp)
                                .widthIn(min = 24.dp)
                                .clickable(
                                    interactionSource = dotInteraction,
                                    indication = null
                                ) {
                                    val delta = index - currentRealPage
                                    if (delta != 0) {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                page = pagerState.currentPage + delta,
                                                animationSpec = tween(
                                                    durationMillis = if (reducedAnimations) 1 else 520,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )
                                        }
                                    }
                                }
                                .testTag("auth_banner_dot_${tabNames[index].lowercase()}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .height(8.dp)
                                    .width(pillWidth)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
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
