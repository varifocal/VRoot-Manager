@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package ab.c

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ab.c.ui.AospBounceableImpl
import ab.c.ui.AospMotion
import ab.c.ui.VdexAppTheme
import ab.c.ui.VdexGroup
import ab.c.ui.VdexListItem
import ab.c.ui.aospBounceable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

private enum class PendingAction { NONE, INSTALL, CHECK }

private enum class RootState { UNKNOWN, LOADED, NOT_LOADED }

private data class ShizukuUiState(
    val running: Boolean = false,
    val granted: Boolean = false,
    val apiVersion: Int? = null,
    val detail: String = "Checking Shizuku...",
)

class MainActivity : ComponentActivity() {
    companion object {
        private const val REQ_PERMISSION = 1
        private val PAYLOADS = arrayOf("cred_slot_ksu", "ksud", "kernelsu-patched.ko")
    }

    private var shizukuState by mutableStateOf(ShizukuUiState())
    private var rootState by mutableStateOf(RootState.UNKNOWN)
    private var busy by mutableStateOf(false)
    private var statusMessage by mutableStateOf<String?>(null)
    private var logText by mutableStateOf("")

    private val logBuffer = StringBuilder()
    private var pendingAction = PendingAction.NONE

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshShizukuStatus() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener { refreshShizukuStatus() }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, grant ->
        onPermissionResult(code, grant)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)

        setContent {
            VdexAppTheme {
                KsuInstallerScreen(
                    shizuku = shizukuState,
                    rootState = rootState,
                    busy = busy,
                    statusMessage = statusMessage,
                    logText = logText,
                    onInstallClick = ::onInstallPressed,
                    onCheckClick = ::onCheckPressed,
                    onRefreshShizuku = ::onRefreshShizukuPressed,
                    onCopyLog = ::copyLogToClipboard,
                    onClearLog = ::clearLog,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuStatus()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    private fun refreshShizukuStatus() {
        runOnUiThread {
            try {
                if (!Shizuku.pingBinder()) {
                    shizukuState = ShizukuUiState(
                        running = false,
                        granted = false,
                        apiVersion = null,
                        detail = "Shizuku not running",
                    )
                    return@runOnUiThread
                }
                val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                val ver = Shizuku.getVersion()
                shizukuState = ShizukuUiState(
                    running = true,
                    granted = granted,
                    apiVersion = ver,
                    detail = if (granted) {
                        "Shizuku API $ver · Permission granted"
                    } else {
                        "Shizuku API $ver · Permission needed"
                    },
                )
            } catch (t: Throwable) {
                shizukuState = ShizukuUiState(
                    running = false,
                    granted = false,
                    apiVersion = null,
                    detail = "Shizuku error: ${t.message ?: t.javaClass.simpleName}",
                )
            }
        }
    }

    private fun onRefreshShizukuPressed() {
        refreshShizukuStatus()
        if (shizukuState.running && !shizukuState.granted) {
            ensureShizukuAndPermission()
        }
    }

    private fun ensureShizukuAndPermission(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) {
                toast("Shizuku is not running")
                false
            } else if (Shizuku.isPreV11()) {
                toast("Shizuku 11 or newer is required")
                false
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                true
            } else {
                Shizuku.requestPermission(REQ_PERMISSION)
                toast("Approve permission in Shizuku")
                false
            }
        } catch (t: Throwable) {
            toast("Shizuku error: ${t.message ?: t}")
            false
        }
    }

    private fun onPermissionResult(requestCode: Int, grantResult: Int) {
        runOnUiThread {
            if (requestCode != REQ_PERMISSION) return@runOnUiThread
            refreshShizukuStatus()
            if (grantResult != PackageManager.PERMISSION_GRANTED) {
                appendLog("Shizuku permission denied.\n")
                pendingAction = PendingAction.NONE
                return@runOnUiThread
            }
            val action = pendingAction
            pendingAction = PendingAction.NONE
            when (action) {
                PendingAction.INSTALL -> doInstall()
                PendingAction.CHECK -> doCheck()
                PendingAction.NONE -> Unit
            }
        }
    }

    private fun hasPermission(): Boolean {
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            appendLog("Shizuku error: $t\n")
            false
        }
    }

    private fun onInstallPressed() {
        if (busy) return
        if (!ensureShizukuAndPermission()) {
            pendingAction = PendingAction.INSTALL
            return
        }
        doInstall()
    }

    private fun onCheckPressed() {
        if (busy) return
        if (!ensureShizukuAndPermission()) {
            pendingAction = PendingAction.CHECK
            return
        }
        doCheck()
    }

    private fun doInstall() {
        if (busy || !hasPermission()) return
        busy = true
        statusMessage = "Extracting payloads..."
        clearLog()
        appendLog("Extracting payloads...\n")
        Thread({
            val dir = try {
                extractPayloads()
            } catch (t: Throwable) {
                runOnUiThread { endOperation("Preparation failed: $t", false) }
                return@Thread
            }
            runOnUiThread {
                statusMessage = "Running installer via Shizuku..."
                appendLog("Starting installation (shell via Shizuku)...\n")
                runAsShell(buildInstallCommand(dir)) { ok, out ->
                    appendLog(out)
                    when {
                        out != null && out.contains("ALREADY_LOADED") -> {
                            rootState = RootState.LOADED
                            endOperation(
                                "KernelSU is already loaded. Reboot if you want a clean reinstall.",
                                false,
                            )
                        }
                        ok && out != null && out.contains("MODULE_LOADED") -> {
                            rootState = RootState.LOADED
                            endOperation("Done: KernelSU loaded and root is active.", true)
                        }
                        else -> {
                            rootState = RootState.NOT_LOADED
                            endOperation("Installation failed. Check the output log.", false)
                        }
                    }
                }
            }
        }, "payload-extract").start()
    }

    private fun doCheck() {
        if (busy || !hasPermission()) return
        busy = true
        statusMessage = "Checking root status..."
        clearLog()
        appendLog("Checking status...\n")
        runAsShell(buildCheckCommand()) { ok, out ->
            appendLog(out)
            if (out != null && out.contains("MODULE_LOADED")) {
                rootState = RootState.LOADED
            } else if (out != null && out.contains("MODULE_MISSING")) {
                rootState = RootState.NOT_LOADED
            }
            endOperation("Check finished.", ok)
        }
    }

    private fun extractPayloads(): File {
        val base = getExternalFilesDir(null)
            ?: throw IllegalStateException("External storage is unavailable")
        val dir = File(base, "payload")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("Failed to create $dir")
        }
        val buffer = ByteArray(65536)
        for (name in PAYLOADS) {
            val out = File(dir, name)
            assets.open(name).use { input ->
                FileOutputStream(out).use { os ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        os.write(buffer, 0, read)
                    }
                }
            }
            out.setReadable(true, false)
            out.setExecutable(name == "cred_slot_ksu", false)
        }
        return dir
    }

    private fun buildInstallCommand(dir: File): String {
        val payload = shellQuote(dir.absolutePath)
        return "set -u\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo ALREADY_LOADED; exit 20; fi\n" +
            "P=$payload\n" +
            "D=/data/local/tmp/ksu-installer-exploit\n" +
            "mkdir -p /data/local/tmp || exit 11\n" +
            "cp \"\$P/cred_slot_ksu\" \"\$D\" || exit 12\n" +
            "cp \"\$P/ksud\" /data/local/tmp/ksud || exit 13\n" +
            "cp \"\$P/kernelsu-patched.ko\" /data/local/tmp/kernelsu-patched.ko || exit 14\n" +
            "chmod 755 \"\$D\" || exit 15\n" +
            "echo STAGE_OK\n" +
            "\"\$D\"\n" +
            "echo EXPLOIT_RC=\$?\n" +
            "sleep 4\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo MODULE_LOADED; " +
            "else echo MODULE_MISSING; fi\n" +
            "/system/bin/su -c id 2>&1 || echo 'su: unavailable'\n"
    }

    private fun buildCheckCommand(): String {
        return "id\n" +
            "echo ---\n" +
            "if command -v su >/dev/null 2>&1; then su -c id 2>&1; " +
            "else echo 'su: not found'; fi\n" +
            "echo ---\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo MODULE_LOADED; " +
            "else echo MODULE_MISSING; fi\n"
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private fun runAsShell(command: String, callback: (Boolean, String?) -> Unit) {
        val args = Shizuku.UserServiceArgs(
            ComponentName(packageName, UserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("svc")
            .version(1)
        val holder = arrayOfNulls<IUserService>(1)
        val latch = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                holder[0] = IUserService.Stub.asInterface(binder)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            callback(false, "Failed to start UserService: $t")
            return
        }
        Thread({
            var output: String?
            var ok: Boolean
            try {
                if (!latch.await(30, TimeUnit.SECONDS)) {
                    throw IllegalStateException("UserService startup timed out")
                }
                output = holder[0]?.run(command)
                ok = output != null
            } catch (t: Throwable) {
                output = "UserService error: $t"
                ok = false
            }
            val okFinal = ok
            val outFinal = output
            runOnUiThread {
                try {
                    Shizuku.unbindUserService(args, connection, true)
                } catch (_: Throwable) {
                }
                callback(okFinal, outFinal)
            }
        }, "user-service-run").start()
    }

    private fun endOperation(message: String, success: Boolean) {
        busy = false
        statusMessage = message
        appendLog("\n$message\n")
        toast(message)
        refreshShizukuStatus()
    }

    private fun clearLog() {
        logBuffer.setLength(0)
        logText = ""
    }

    private fun copyLogToClipboard() {
        if (logText.isBlank()) {
            toast("Log is empty")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("KSU Installer Log", logText))
        toast("Log copied to clipboard")
    }

    private fun appendLog(text: String?) {
        if (text.isNullOrEmpty()) return
        runOnUiThread {
            logBuffer.append(text)
            if (logBuffer.length > 400_000) {
                logBuffer.delete(0, logBuffer.length - 300_000)
            }
            logText = logBuffer.toString()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun KsuInstallerScreen(
    shizuku: ShizukuUiState,
    rootState: RootState,
    busy: Boolean,
    statusMessage: String?,
    logText: String,
    onInstallClick: () -> Unit,
    onCheckClick: () -> Unit,
    onRefreshShizuku: () -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pageScroll = rememberScrollState()
    val logScroll = rememberScrollState()

    LaunchedEffect(logText) {
        logScroll.animateScrollTo(logScroll.maxValue)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(pageScroll)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "KSU Installer",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )

            val heroIconBg by animateColorAsState(
                targetValue = when {
                    rootState == RootState.LOADED -> colors.primaryContainer
                    shizuku.running && shizuku.granted -> colors.secondaryContainer
                    else -> colors.surfaceContainerHighest
                },
                animationSpec = AospMotion.effectsFast(),
                label = "heroIconBg",
            )
            val heroIconTint by animateColorAsState(
                targetValue = when {
                    rootState == RootState.LOADED -> colors.onPrimaryContainer
                    shizuku.running && shizuku.granted -> colors.onSecondaryContainer
                    else -> colors.onSurfaceVariant
                },
                animationSpec = AospMotion.effectsFast(),
                label = "heroIconTint",
            )
            val installBounce = remember { AospBounceableImpl(bounceSize = 4.dp) }
            val installInteraction = remember { MutableInteractionSource() }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(colors.surfaceContainerHigh)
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
                            rootState == RootState.LOADED -> Icons.Rounded.VerifiedUser
                            shizuku.running -> Icons.Rounded.Security
                            else -> Icons.Rounded.ErrorOutline
                        },
                        contentDescription = null,
                        tint = heroIconTint,
                        modifier = Modifier.size(24.dp),
                    )
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        text = when (rootState) {
                            RootState.LOADED -> "KernelSU active"
                            RootState.NOT_LOADED -> "Not loaded"
                            RootState.UNKNOWN -> "KernelSU"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusMessage ?: shizuku.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Button(
                    onClick = onInstallClick,
                    enabled = !busy,
                    shape = CircleShape,
                    interactionSource = installInteraction,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                    modifier = Modifier.aospBounceable(
                        bounceable = installBounce,
                        previousBounceable = null,
                        nextBounceable = null,
                        orientation = Orientation.Horizontal,
                        bounceEnd = false,
                        interactionSource = installInteraction,
                    ),
                ) {
                    AnimatedContent(
                        targetState = busy,
                        label = "installCta",
                    ) { isBusy ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Running", style = MaterialTheme.typography.labelLarge)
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

            VdexGroup(
                title = "Actions",
                rows = listOf(
                    { shape ->
                        VdexListItem(
                            title = "Check root status",
                            summary = "Verify su access and whether the kernelsu module is loaded",
                            icon = Icons.Rounded.CheckCircle,
                            shape = shape,
                            enabled = !busy,
                            onClick = onCheckClick,
                        )
                    },
                    { shape ->
                        VdexListItem(
                            title = if (shizuku.running && !shizuku.granted) {
                                "Grant Shizuku permission"
                            } else {
                                "Refresh Shizuku status"
                            },
                            summary = shizuku.detail,
                            icon = Icons.Rounded.Refresh,
                            shape = shape,
                            enabled = !busy,
                            onClick = onRefreshShizuku,
                        )
                    },
                ),
            )

            VdexGroup(
                title = "About this installer",
                rows = listOf(
                    { shape ->
                        VdexListItem(
                            title = "Temporary late-load via Shizuku",
                            summary = "Installs KernelSU (CVE-2026-99491) by running as shell (uid 2000) through Shizuku. Root resets after a reboot; restart Shizuku and run Install root again.",
                            icon = Icons.Rounded.Info,
                            shape = shape,
                        )
                    },
                ),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp),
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
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.primary,
                        )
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
                        .heightIn(min = 180.dp, max = 340.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.surfaceContainerHigh)
                        .verticalScroll(logScroll)
                        .padding(16.dp),
                ) {
                    if (logText.isEmpty()) {
                        Text(
                            text = "Tap Install root or Check root status to see output here.",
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

            Spacer(Modifier.height(8.dp))
        }
    }
}
