package dev.auriya.app.ui.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.auriya.app.R
import dev.auriya.app.data.stats.BenchmarkRecorder
import dev.auriya.app.discord.DiscordAuthManager
import dev.auriya.app.discord.DiscordConnectionStatus
import dev.auriya.app.discord.DiscordLastSession
import dev.auriya.app.discord.DiscordLoginState
import dev.auriya.app.discord.DiscordProtocolCodec
import dev.auriya.app.discord.DiscordRpcPrefs
import dev.auriya.app.discord.DiscordRuntimeStatus
import dev.auriya.app.discord.DiscordUserProfile
import dev.auriya.app.service.DiscordPresenceCoordinator
import dev.auriya.app.service.DiscordPresenceService
import dev.auriya.app.ui.components.AuriyaDragHandle
import dev.auriya.app.ui.components.AuriyaModalBottomSheet
import dev.auriya.app.ui.components.LocalAuriyaHaptics
import dev.auriya.app.ui.components.LocalBlurIntensityDp
import dev.auriya.app.ui.components.LocalCardCornerDp
import dev.auriya.app.ui.components.MaterialShapes
import dev.auriya.app.ui.components.SettingsSubsection
import dev.auriya.app.ui.components.SwitchSettingItem
import dev.auriya.app.ui.components.expressiveItemShapeFor
import dev.auriya.app.ui.components.itemShapeFor
import dev.auriya.app.ui.components.monetCardColor
import dev.auriya.app.ui.components.monetTonalButtonColors
import dev.auriya.app.ui.components.rememberExpandedSheetState
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private val InfoIconBoxShape = RoundedCornerShape(14.dp)

@Composable
internal fun DiscordSettingsContent() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = LocalAuriyaHaptics.current
    val auth = remember(context) { DiscordAuthManager.getInstance(context) }
    val benchmarkRecorder = remember(context) { BenchmarkRecorder.getInstance(context) }

    val prefs by auth.prefs.collectAsStateWithLifecycle(initialValue = DiscordRpcPrefs())
    val signedIn by auth.signedIn.collectAsStateWithLifecycle(initialValue = false)
    val profile by auth.profile.collectAsStateWithLifecycle(initialValue = null)
    val loginState by auth.loginState.collectAsStateWithLifecycle()
    val lastSession by auth.lastSession.collectAsStateWithLifecycle()
    val benchmarkSessions by benchmarkRecorder.sessions.collectAsStateWithLifecycle()
    val runtime by DiscordPresenceCoordinator.runtime.collectAsStateWithLifecycle()

    var showInfoSheet by remember { mutableStateOf(false) }
    val hasClientId = prefs.customClientId.isNotBlank() || auth.isConfigured
    val latestRecordedBenchmark =
        remember(benchmarkSessions) {
            benchmarkSessions.maxByOrNull { it.endTimeEpoch }
        }
    val fallbackLastSession =
        lastSession
            ?: latestRecordedBenchmark?.let { bench ->
                DiscordLastSession(
                    packageName = bench.packageName,
                    gameName = bench.appLabel,
                    mode = bench.profile.replaceFirstChar { it.uppercaseChar() },
                    durationSeconds = bench.durationSeconds,
                )
            }

    LaunchedEffect(signedIn) {
        if (signedIn) {
            auth.refreshProfileIfNeeded()
        }
    }

    DisposableEffect(lifecycleOwner, auth) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    scope.launch {
                        // Allow DiscordAuthActivity redirect coroutine to finish before clearing UI wait state.
                        delay(1_500L)
                        auth.cancelBrowserWaitIfPending()
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showInfoSheet) {
        DiscordHowItWorksSheet(
            onDismiss = { showInfoSheet = false },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DiscordProfilePresenceCard(
            prefs = prefs,
            signedIn = signedIn,
            profile = profile,
            loginState = loginState,
            runtime = runtime,
            lastSession = fallbackLastSession,
            isConfigured = hasClientId,
            onShowInfo = {
                haptics.click()
                showInfoSheet = true
            },
            onConnect = {
                haptics.confirm()
                scope.launch {
                    val url = auth.startOAuthAuthorizeUrl() ?: return@launch
                    runCatching {
                        val intent =
                            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        context.startActivity(intent)
                    }.onFailure { err ->
                        auth.failBrowserLaunch(err.localizedMessage ?: "Unable to open browser.")
                    }
                }
            },
            onDismissError = auth::dismissLoginError,
        )

        SettingsSubsection(title = stringResource(R.string.discord_sec_behavior)) {
            SwitchSettingItem(
                title = stringResource(R.string.discord_enable_title),
                subtitle = stringResource(R.string.discord_enable_desc),
                checked = prefs.enabled,
                onCheckedChange = { enabled ->
                    scope.launch { auth.setEnabled(enabled) }
                    if (!enabled) DiscordPresenceService.stopNow(context)
                },
                icon = Icons.Rounded.SportsEsports,
                iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = expressiveItemShapeFor(0, 3),
            )

            SwitchSettingItem(
                title = stringResource(R.string.discord_show_mode_title),
                subtitle = stringResource(R.string.discord_show_mode_desc),
                checked = prefs.showMode,
                onCheckedChange = { show -> scope.launch { auth.setShowMode(show) } },
                icon = Icons.Rounded.Speed,
                shape = expressiveItemShapeFor(1, 3),
            )

            SwitchSettingItem(
                title = stringResource(R.string.discord_show_timer_title),
                subtitle = stringResource(R.string.discord_show_timer_desc),
                checked = prefs.showTimestamp,
                onCheckedChange = { show -> scope.launch { auth.setShowTimestamp(show) } },
                icon = Icons.Rounded.Schedule,
                shape = expressiveItemShapeFor(2, 3),
            )
        }
    }
}

@Composable
private fun DiscordProfilePresenceCard(
    prefs: DiscordRpcPrefs,
    signedIn: Boolean,
    profile: DiscordUserProfile?,
    loginState: DiscordLoginState,
    runtime: DiscordRuntimeStatus,
    lastSession: DiscordLastSession?,
    isConfigured: Boolean,
    onShowInfo: () -> Unit,
    onConnect: () -> Unit,
    onDismissError: () -> Unit,
) {
    val cardColor = monetCardColor(tintRatio = 0.16f)
    val cardCorner = LocalCardCornerDp.current
    val blurDp = LocalBlurIntensityDp.current

    val accentTint =
        profile?.accentColor?.let { rgb ->
            lerp(Color(rgb or 0xFF000000.toInt()), MaterialTheme.colorScheme.primaryContainer, 0.35f)
        } ?: MaterialTheme.colorScheme.primaryContainer
    val tertiaryTint = MaterialTheme.colorScheme.tertiaryContainer
    val secondaryTint = MaterialTheme.colorScheme.secondaryContainer
    val cardShape = RoundedCornerShape(cardCorner)

    Surface(
        shape = cardShape,
        color = cardColor,
        modifier = Modifier.fillMaxWidth().clip(cardShape),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Ambient blurred Monet glow orbs behind translucent card surfaces
            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .background(cardColor),
                )
                Box(
                    modifier =
                        Modifier
                            .size(190.dp)
                            .align(Alignment.TopEnd)
                            .offset(x = 38.dp, y = 48.dp)
                            .blur {
                                blurRadiusSpec = BlurRadiusSpec.uniform((blurDp * 1.4f).coerceAtLeast(24.dp))
                                edgeTreatment = BlurredEdgeTreatment.Unbounded
                            }
                            .background(
                                Brush.radialGradient(
                                    listOf(accentTint.copy(alpha = 0.38f), Color.Transparent),
                                ),
                                CircleShape,
                            ),
                )
                Box(
                    modifier =
                        Modifier
                            .size(170.dp)
                            .align(Alignment.BottomStart)
                            .offset(x = (-34).dp, y = 24.dp)
                            .blur {
                                blurRadiusSpec = BlurRadiusSpec.uniform((blurDp * 1.4f).coerceAtLeast(24.dp))
                                edgeTreatment = BlurredEdgeTreatment.Unbounded
                            }
                            .background(
                                Brush.radialGradient(
                                    listOf(tertiaryTint.copy(alpha = 0.32f), Color.Transparent),
                                ),
                                CircleShape,
                            ),
                )
            }

            // Soft frosted glass wash over the ambient orbs
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    cardColor.copy(alpha = 0.42f),
                                    cardColor.copy(alpha = 0.72f),
                                ),
                            ),
                        ),
            )

            // Top Discord-style banner strip
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                        .background(Brush.linearGradient(listOf(accentTint, secondaryTint, tertiaryTint))),
            ) {
                val bannerUrl = profile?.bannerUrl
                if (signedIn && bannerUrl != null) {
                    AsyncImage(
                        model = bannerUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(34.dp),
                ) {
                    IconButton(
                        onClick = onShowInfo,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.discord_info_content_desc),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(top = 52.dp, bottom = 18.dp),
            ) {
                // Overlapping avatar with smooth circular cutout ring and status dot
                Box(modifier = Modifier.size(78.dp)) {
                    Surface(
                        shape = CircleShape,
                        color = cardColor,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(modifier = Modifier.padding(4.dp)) {
                            val avatarUrl = profile?.avatarUrl
                            if (signedIn && avatarUrl != null) {
                                AsyncImage(
                                    model = avatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            } else {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.SportsEsports,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (signedIn) {
                        val dotColor =
                            when (runtime.connection) {
                                DiscordConnectionStatus.LIVE -> Color(0xFF23A55A)
                                DiscordConnectionStatus.CONNECTING -> MaterialTheme.colorScheme.primary
                                DiscordConnectionStatus.ERROR,
                                DiscordConnectionStatus.AUTH_EXPIRED -> MaterialTheme.colorScheme.error
                                else ->
                                    if (prefs.enabled) {
                                        Color(0xFF23A55A)
                                    } else {
                                        MaterialTheme.colorScheme.outline
                                    }
                            }
                        Surface(
                            shape = CircleShape,
                            color = cardColor,
                            modifier = Modifier.size(20.dp).align(Alignment.BottomEnd),
                        ) {
                            Box(
                                modifier = Modifier.padding(3.dp).fillMaxSize().clip(CircleShape).background(dotColor),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text =
                            if (signedIn && profile != null) {
                                profile.displayLabel
                            } else {
                                stringResource(R.string.settings_discord_title)
                            },
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.90f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = stringResource(R.string.discord_badge_auriya),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text =
                        when {
                            loginState == DiscordLoginState.InBrowser ->
                                stringResource(R.string.discord_login_browser)
                            loginState == DiscordLoginState.Finishing ->
                                stringResource(R.string.discord_login_finishing)
                            loginState is DiscordLoginState.Failed -> loginState.message
                            signedIn -> "@${profile?.username ?: "discord"}"
                            !isConfigured -> stringResource(R.string.discord_not_configured)
                            else -> stringResource(R.string.discord_not_connected)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (loginState is DiscordLoginState.Failed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )

                Spacer(modifier = Modifier.height(14.dp))

                EmbeddedActivitySubCard(
                    prefs = prefs,
                    runtime = runtime,
                    lastSession = lastSession,
                )

                if (loginState is DiscordLoginState.Failed) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onDismissError,
                        shape = CircleShape,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(text = stringResource(R.string.common_reset))
                    }
                }

                if (!signedIn) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onConnect,
                        enabled = isConfigured && loginState !is DiscordLoginState.Finishing,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.discord_connect_btn),
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmbeddedActivitySubCard(
    prefs: DiscordRpcPrefs,
    runtime: DiscordRuntimeStatus,
    lastSession: DiscordLastSession?,
) {
    val context = LocalContext.current
    val isLive =
        runtime.activeGameName != null &&
            (runtime.connection == DiscordConnectionStatus.LIVE || runtime.connection == DiscordConnectionStatus.CONNECTING)

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isLive, runtime.startedAtMs) {
        if (!isLive || runtime.startedAtMs == null) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val activePkg =
        when {
            isLive -> runtime.activePackage
            lastSession != null -> lastSession.packageName
            else -> null
        }
    val gameTitle =
        when {
            isLive -> runtime.activeGameName.orEmpty()
            lastSession != null -> lastSession.gameName
            else -> stringResource(R.string.discord_no_recent_game)
        }
    val modeLabel =
        when {
            isLive -> "Auriya: ${runtime.activeMode ?: "Performance"}"
            lastSession != null -> "Auriya: ${lastSession.mode}"
            else -> stringResource(R.string.discord_no_recent_game_sub)
        }
    val durationLabel =
        when {
            isLive && runtime.startedAtMs != null -> {
                val sec = ((nowMs - runtime.startedAtMs).coerceAtLeast(0L)) / 1_000L
                stringResource(R.string.discord_elapsed_fmt, DiscordProtocolCodec.formatDurationSeconds(sec))
            }
            lastSession != null -> {
                stringResource(
                    R.string.discord_played_fmt,
                    DiscordProtocolCodec.formatDurationSeconds(lastSession.durationSeconds),
                )
            }
            else -> null
        }

    val appIconBitmap =
        remember(activePkg) {
            if (activePkg.isNullOrBlank()) return@remember null
            runCatching {
                val info =
                    context.packageManager.getApplicationInfo(
                        activePkg,
                        PackageManager.ApplicationInfoFlags.of(0),
                    )
                context.packageManager.getApplicationIcon(info).toBitmap(width = 128, height = 128).asImageBitmap()
            }.getOrNull()
        }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text =
                    stringResource(
                        if (isLive) R.string.discord_preview_header else R.string.discord_last_played_header,
                    ),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (appIconBitmap != null) {
                    Image(
                        bitmap = appIconBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(54.dp).clip(MaterialShapes.Puffy),
                    )
                } else {
                    Surface(
                        shape = MaterialShapes.Puffy,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(54.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.SportsEsports,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = gameTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (prefs.showMode || (!isLive && lastSession == null)) {
                        Text(
                            text = modeLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (prefs.showTimestamp && durationLabel != null) {
                        Text(
                            text = durationLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (isLive) Color(0xFF23A55A) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscordHowItWorksSheet(
    onDismiss: () -> Unit,
) {
    val haptics = LocalAuriyaHaptics.current
    val sheetState = rememberExpandedSheetState()

    AuriyaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { AuriyaDragHandle() },
        shape = SheetTopShape,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.discord_info_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.discord_info_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                DiscordInfoDetailRow(
                    icon = Icons.Rounded.VerifiedUser,
                    title = stringResource(R.string.discord_info_privacy_title),
                    body = stringResource(R.string.discord_info_privacy_desc),
                    shape = itemShapeFor(0, 4),
                )
                DiscordInfoDetailRow(
                    icon = Icons.Rounded.SportsEsports,
                    title = stringResource(R.string.discord_info_auto_title),
                    body = stringResource(R.string.discord_info_auto_desc),
                    shape = itemShapeFor(1, 4),
                )
                DiscordInfoDetailRow(
                    icon = Icons.Rounded.Speed,
                    title = stringResource(R.string.discord_info_detail_title),
                    body = stringResource(R.string.discord_info_detail_desc),
                    shape = itemShapeFor(2, 4),
                )
                DiscordInfoDetailRow(
                    icon = Icons.Rounded.Lock,
                    title = stringResource(R.string.discord_info_oauth_title),
                    body = stringResource(R.string.discord_info_oauth_desc),
                    shape = itemShapeFor(3, 4),
                )
            }

            FilledTonalButton(
                onClick = {
                    haptics.click()
                    onDismiss()
                },
                shape = CircleShape,
                colors = monetTonalButtonColors(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.ota_action_done),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun DiscordInfoDetailRow(
    icon: ImageVector,
    title: String,
    body: String,
    shape: RoundedCornerShape,
) {
    Surface(
        shape = shape,
        color = monetCardColor(tintRatio = 0.14f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = InfoIconBoxShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
