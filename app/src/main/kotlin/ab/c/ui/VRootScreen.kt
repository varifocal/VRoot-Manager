@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package ab.c.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ab.c.R
import ab.c.ksu.RootState
import ab.c.shizuku.ShizukuStatus

data class VRootUiState(
    val shizuku: ShizukuStatus = ShizukuStatus(),
    val rootState: RootState = RootState.UNKNOWN,
    val busy: Boolean = false,
    val statusMessage: String? = null,
    val logText: String = "",
    val autoInstallManager: Boolean = true,
    val spoofManagerAsVRoot: Boolean = false,
    val autoInstallRootHide: Boolean = true,
)

@Composable
fun VRootScreen(
    state: VRootUiState,
    onInstallRoot: () -> Unit,
    onCheckRoot: () -> Unit,
    onInstallManagerOnly: () -> Unit,
    onInstallRootHideOnly: () -> Unit,
    onRefreshShizuku: () -> Unit,
    onToggleAutoManager: (Boolean) -> Unit,
    onToggleSpoofVRoot: (Boolean) -> Unit,
    onToggleAutoRootHide: (Boolean) -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.surfaceContainer,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            val isLandscape = maxWidth >= 600.dp

            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    ControlsColumn(
                        state = state,
                        appeared = appeared,
                        onInstallRoot = onInstallRoot,
                        onCheckRoot = onCheckRoot,
                        onInstallManagerOnly = onInstallManagerOnly,
                        onInstallRootHideOnly = onInstallRootHideOnly,
                        onRefreshShizuku = onRefreshShizuku,
                        onToggleAutoManager = onToggleAutoManager,
                        onToggleSpoofVRoot = onToggleSpoofVRoot,
                        onToggleAutoRootHide = onToggleAutoRootHide,
                        modifier = Modifier
                            .weight(0.52f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                    )

                    LogConsoleCard(
                        logText = state.logText,
                        busy = state.busy,
                        onCopyLog = onCopyLog,
                        onClearLog = onClearLog,
                        modifier = Modifier
                            .weight(0.48f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ControlsColumn(
                        state = state,
                        appeared = appeared,
                        onInstallRoot = onInstallRoot,
                        onCheckRoot = onCheckRoot,
                        onInstallManagerOnly = onInstallManagerOnly,
                        onInstallRootHideOnly = onInstallRootHideOnly,
                        onRefreshShizuku = onRefreshShizuku,
                        onToggleAutoManager = onToggleAutoManager,
                        onToggleSpoofVRoot = onToggleSpoofVRoot,
                        onToggleAutoRootHide = onToggleAutoRootHide,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    LogConsoleCard(
                        logText = state.logText,
                        busy = state.busy,
                        onCopyLog = onCopyLog,
                        onClearLog = onClearLog,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 340.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ControlsColumn(
    state: VRootUiState,
    appeared: Boolean,
    onInstallRoot: () -> Unit,
    onCheckRoot: () -> Unit,
    onInstallManagerOnly: () -> Unit,
    onInstallRootHideOnly: () -> Unit,
    onRefreshShizuku: () -> Unit,
    onToggleAutoManager: (Boolean) -> Unit,
    onToggleSpoofVRoot: (Boolean) -> Unit,
    onToggleAutoRootHide: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_vroot_logo),
                    contentDescription = "VRoot Manager",
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "VRoot Manager",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = state.shizuku.summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.shizuku.running && state.shizuku.granted) {
                        colors.primary
                    } else {
                        colors.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                label = when (state.rootState) {
                    RootState.LOADED -> "Root active"
                    RootState.NOT_LOADED -> "Unrooted"
                    RootState.UNKNOWN -> "Standby"
                },
                active = state.rootState == RootState.LOADED,
            )
        }

        AnimatedVisibility(
            visible = appeared,
            enter = fadeIn(tween(220, easing = AospEasings.EmphasizedDecelerate)) +
                slideInVertically(tween(280, easing = AospEasings.EmphasizedDecelerate)) { it / 6 },
        ) {
            HeroRootCard(
                state = state,
                onInstallRoot = onInstallRoot,
            )
        }

        AnimatedVisibility(
            visible = appeared,
            enter = fadeIn(tween(260, delayMillis = 50, easing = AospEasings.EmphasizedDecelerate)) +
                slideInVertically(tween(300, delayMillis = 50, easing = AospEasings.EmphasizedDecelerate)) { it / 6 },
        ) {
            VdexGroup(
                title = "Post-root pipeline",
                rows = listOf(
                    { shape ->
                        VdexSwitchItem(
                            title = "Install matching KernelSU-Next Manager",
                            summary = "Install bundled manager matching the loaded kernel; avoids older-release downgrades and duplicate managers",
                            icon = Icons.Rounded.Download,
                            checked = state.autoInstallManager,
                            onCheckedChange = onToggleAutoManager,
                            shape = shape,
                            enabled = !state.busy,
                        )
                    },
                    { shape ->
                        VdexSwitchItem(
                            title = "Spoof manager package",
                            summary = "Install the official-signed spoofed manager (random package ID) and remove conflicting managers",
                            icon = Icons.Rounded.VisibilityOff,
                            checked = state.spoofManagerAsVRoot,
                            onCheckedChange = onToggleSpoofVRoot,
                            shape = shape,
                            enabled = !state.busy,
                        )
                    },
                    { shape ->
                        VdexSwitchItem(
                            title = "Auto-install RootHide + hides",
                            summary = "Hot-install RootHide, enable SELinux hide/AVC spoof/kernel umount, disable sulog, and clean root artifacts",
                            icon = Icons.Rounded.Shield,
                            checked = state.autoInstallRootHide,
                            onCheckedChange = onToggleAutoRootHide,
                            shape = shape,
                            enabled = !state.busy,
                        )
                    },
                ),
            )
        }

        AnimatedVisibility(
            visible = appeared,
            enter = fadeIn(tween(280, delayMillis = 100, easing = AospEasings.EmphasizedDecelerate)) +
                slideInVertically(tween(320, delayMillis = 100, easing = AospEasings.EmphasizedDecelerate)) { it / 6 },
        ) {
            VdexGroup(
                title = "Quick actions",
                rows = listOf(
                    { shape ->
                        VdexListItem(
                            title = "Check root status",
                            summary = "Verify su access, KernelSU-Next module, ksud UAPI, and RootHide",
                            icon = Icons.Rounded.CheckCircle,
                            shape = shape,
                            enabled = !state.busy,
                            onClick = onCheckRoot,
                        )
                    },
                    { shape ->
                        VdexListItem(
                            title = if (state.spoofManagerAsVRoot) {
                                "Install official spoofed manager"
                            } else {
                                "Install matching KernelSU-Next Manager"
                            },
                            summary = "Use bundled official-signed APK matching the loaded kernel; removes duplicate managers",
                            icon = Icons.Rounded.Download,
                            shape = shape,
                            enabled = !state.busy,
                            onClick = onInstallManagerOnly,
                        )
                    },
                    { shape ->
                        VdexListItem(
                            title = "Apply RootHide + hiding settings",
                            summary = "Hot-install RootHide; enable SELinux hide, kernel umount, AVC spoof; disable sulog; clean artifacts",
                            icon = Icons.Rounded.Shield,
                            shape = shape,
                            enabled = !state.busy,
                            onClick = onInstallRootHideOnly,
                        )
                    },
                    { shape ->
                        VdexListItem(
                            title = if (state.shizuku.running && !state.shizuku.granted) {
                                "Grant Shizuku permission"
                            } else {
                                "Refresh Shizuku status"
                            },
                            summary = "Root resets on reboot; restart Shizuku to re-apply",
                            icon = Icons.Rounded.Refresh,
                            shape = shape,
                            enabled = !state.busy,
                            onClick = onRefreshShizuku,
                        )
                    },
                ),
            )
        }
    }
}

@Composable
private fun HeroRootCard(
    state: VRootUiState,
    onInstallRoot: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isActive = state.rootState == RootState.LOADED
    val heroIconBg by animateColorAsState(
        targetValue = when {
            isActive -> colors.primaryContainer
            state.shizuku.running && state.shizuku.granted -> colors.secondaryContainer
            else -> colors.surfaceContainerHighest
        },
        animationSpec = AospMotion.effectsFast(),
        label = "heroBg",
    )
    val heroIconTint by animateColorAsState(
        targetValue = when {
            isActive -> colors.onPrimaryContainer
            state.shizuku.running && state.shizuku.granted -> colors.onSecondaryContainer
            else -> colors.onSurfaceVariant
        },
        animationSpec = AospMotion.effectsFast(),
        label = "heroTint",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isActive) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant.copy(alpha = 0.25f),
        animationSpec = AospMotion.effectsFast(),
        label = "heroBorder",
    )
    val bounce = remember { AospBounceableImpl(bounceSize = 4.dp) }
    val interaction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(colors.surfaceContainerHigh)
            .border(1.dp, borderColor, RoundedCornerShape(28.dp))
            .animateContentSize(animationSpec = AospMotion.spatialExpressive())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(heroIconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    isActive -> Icons.Rounded.VerifiedUser
                    state.shizuku.running -> Icons.Rounded.Security
                    else -> Icons.Rounded.ErrorOutline
                },
                contentDescription = null,
                tint = heroIconTint,
                modifier = Modifier.size(24.dp),
            )
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = when (state.rootState) {
                    RootState.LOADED -> "KernelSU-Next active"
                    RootState.NOT_LOADED -> "Ready to root"
                    RootState.UNKNOWN -> "KernelSU-Next late-load"
                },
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.statusMessage ?: "Late-load KernelSU-Next via Shizuku (shell uid 2000)",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Button(
            onClick = onInstallRoot,
            enabled = !state.busy,
            shape = CircleShape,
            interactionSource = interaction,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
            ),
            modifier = Modifier.aospBounceable(
                bounceable = bounce,
                previousBounceable = null,
                nextBounceable = null,
                orientation = Orientation.Horizontal,
                bounceEnd = false,
                interactionSource = interaction,
            ),
        ) {
            AnimatedContent(targetState = state.busy, label = "cta") { isBusy ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Working", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Install root", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (active) colors.primaryContainer else colors.surfaceContainerHighest,
        animationSpec = AospMotion.effectsFast(),
        label = "pillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
        animationSpec = AospMotion.effectsFast(),
        label = "pillFg",
    )
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun LogConsoleCard(
    logText: String,
    busy: Boolean,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val logScroll = rememberScrollState()
    val pulseTransition = rememberInfiniteTransition(label = "liveDot")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "dotAlpha",
    )

    LaunchedEffect(logText) {
        logScroll.animateScrollTo(logScroll.maxValue)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Output log",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                if (busy) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalIconButton(
                    onClick = onCopyLog,
                    enabled = logText.isNotEmpty(),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy log",
                        modifier = Modifier.size(16.dp),
                    )
                }
                FilledTonalIconButton(
                    onClick = onClearLog,
                    enabled = logText.isNotEmpty() && !busy,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear log",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceContainerLowest)
                .verticalScroll(logScroll)
                .padding(14.dp),
        ) {
            if (logText.isEmpty()) {
                Text(
                    text = "Ready. Tap Install root or Check root status to stream shell output here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            } else {
                SelectionContainer {
                    Text(
                        text = logText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.onSurface,
                    )
                }
            }
        }
    }
}
