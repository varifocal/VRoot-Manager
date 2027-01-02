package ab.c

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ab.c.ksu.KsuInstallerEngine
import ab.c.ksu.KsuManagerInstaller
import ab.c.ksu.RootState
import ab.c.shizuku.ShizukuShellRunner
import ab.c.ui.VRootScreen
import ab.c.ui.VRootUiState
import ab.c.ui.VdexAppTheme
import rikka.shizuku.Shizuku

private enum class PendingAction { NONE, INSTALL_ROOT, CHECK_ROOT, INSTALL_MANAGER, INSTALL_ROOTHIDE }

class MainActivity : ComponentActivity() {
    companion object {
        private const val REQ_PERMISSION = 1
    }

    private lateinit var shell: ShizukuShellRunner
    private lateinit var engine: KsuInstallerEngine
    private lateinit var managerInstaller: KsuManagerInstaller

    private var uiState by mutableStateOf(VRootUiState())
    private val logBuffer = StringBuilder()
    private var pendingAction = PendingAction.NONE

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshShizuku() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener { refreshShizuku() }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, grant ->
        onPermissionResult(code, grant)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        shell = ShizukuShellRunner(this)
        engine = KsuInstallerEngine(this, shell)
        managerInstaller = KsuManagerInstaller(this, shell)

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)

        setContent {
            VdexAppTheme {
                VRootScreen(
                    state = uiState,
                    onInstallRoot = { triggerAction(PendingAction.INSTALL_ROOT) },
                    onCheckRoot = { triggerAction(PendingAction.CHECK_ROOT) },
                    onInstallManagerOnly = { triggerAction(PendingAction.INSTALL_MANAGER) },
                    onInstallRootHideOnly = { triggerAction(PendingAction.INSTALL_ROOTHIDE) },
                    onRefreshShizuku = ::onRefreshShizuku,
                    onToggleAutoManager = { uiState = uiState.copy(autoInstallManager = it) },
                    onToggleSpoofVRoot = { uiState = uiState.copy(spoofManagerAsVRoot = it) },
                    onToggleAutoRootHide = { uiState = uiState.copy(autoInstallRootHide = it) },
                    onCopyLog = ::copyLog,
                    onClearLog = ::clearLog,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshShizuku()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    private fun refreshShizuku() {
        runOnUiThread {
            uiState = uiState.copy(shizuku = shell.queryStatus())
        }
    }

    private fun onRefreshShizuku() {
        refreshShizuku()
        val s = shell.queryStatus()
        if (s.running && !s.granted) {
            ensureShizukuPermission()
        }
    }

    private fun ensureShizukuPermission(): Boolean {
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
            refreshShizuku()
            if (grantResult != PackageManager.PERMISSION_GRANTED) {
                appendLog("Shizuku permission denied.\n")
                pendingAction = PendingAction.NONE
                return@runOnUiThread
            }
            val next = pendingAction
            pendingAction = PendingAction.NONE
            executeAction(next)
        }
    }

    private fun triggerAction(action: PendingAction) {
        if (uiState.busy) return
        if (!ensureShizukuPermission()) {
            pendingAction = action
            return
        }
        executeAction(action)
    }

    private fun executeAction(action: PendingAction) {
        when (action) {
            PendingAction.INSTALL_ROOT -> runInstallPipeline()
            PendingAction.CHECK_ROOT -> runCheckRoot()
            PendingAction.INSTALL_MANAGER -> runInstallManagerOnly()
            PendingAction.INSTALL_ROOTHIDE -> runInstallRootHideOnly()
            PendingAction.NONE -> Unit
        }
    }

    private fun runInstallPipeline() {
        if (uiState.busy || !shell.hasPermission()) return
        val autoManager = uiState.autoInstallManager
        val spoofVRoot = uiState.spoofManagerAsVRoot
        val autoRootHide = uiState.autoInstallRootHide

        startOperation("Extracting assets...")
        Thread({
            val dir = try {
                appendLog("Extracting core assets...\n")
                engine.extractCoreAssets()
            } catch (t: Throwable) {
                finishOperation("Preparation failed: $t", uiState.rootState)
                return@Thread
            }

            setStatus("Loading KernelSU-Next via Shizuku...")
            appendLog("Starting KernelSU-Next late-load (shell via Shizuku)...\n")
            val (ok, out) = shell.runBlocking(engine.buildInstallCommand(dir))
            appendLog(out + "\n")

            val alreadyLoaded = out.contains("ALREADY_LOADED")
            val loaded = alreadyLoaded || (ok && out.contains("MODULE_LOADED"))
            val newRootState = if (loaded) RootState.LOADED else RootState.NOT_LOADED

            if (!loaded) {
                finishOperation("KernelSU-Next installation failed. Check log.", newRootState)
                return@Thread
            }

            if (alreadyLoaded) {
                appendLog("KernelSU-Next is already loaded in this boot session.\n")
            } else {
                appendLog("KernelSU-Next module loaded successfully.\n")
            }

            if (autoRootHide) {
                setStatus("Installing root-hiding module and settings...")
                val (_, rhMsg) = engine.installRootHide(dir, ::appendLog)
                appendLog("$rhMsg\n")
            }

            if (autoManager) {
                setStatus(if (spoofVRoot) "Installing official spoofed manager..." else "Installing matching KernelSU-Next Manager...")
                val (_, mgrMsg) = managerInstaller.downloadAndInstall(spoofVRoot, ::appendLog)
                appendLog("$mgrMsg\n")
            }

            try {
                dir.deleteRecursively()
            } catch (_: Throwable) {
            }

            val summary = if (alreadyLoaded) {
                "KernelSU-Next active. Post-root tasks finished."
            } else {
                "Done: KernelSU-Next loaded and active."
            }
            finishOperation(summary, newRootState)
        }, "vroot-install").start()
    }

    private fun runCheckRoot() {
        if (uiState.busy || !shell.hasPermission()) return
        startOperation("Checking root status...")
        Thread({
            appendLog("Checking uid, su, ksud, /proc/modules, and RootHide...\n")
            val (_, out) = shell.runBlocking(engine.buildCheckCommand())
            appendLog(out + "\n")
            val newState = when {
                out.contains("MODULE_LOADED") -> RootState.LOADED
                out.contains("MODULE_MISSING") -> RootState.NOT_LOADED
                else -> uiState.rootState
            }
            finishOperation(
                if (newState == RootState.LOADED) "KernelSU-Next is active." else "KernelSU-Next is not loaded.",
                newState,
            )
        }, "vroot-check").start()
    }

    private fun runInstallManagerOnly() {
        if (uiState.busy || !shell.hasPermission()) return
        val spoof = uiState.spoofManagerAsVRoot
        startOperation(if (spoof) "Installing official spoofed manager..." else "Installing matching KernelSU-Next Manager...")
        Thread({
            val (_, msg) = managerInstaller.downloadAndInstall(spoof, ::appendLog)
            finishOperation(msg, uiState.rootState)
        }, "vroot-manager").start()
    }

    private fun runInstallRootHideOnly() {
        if (uiState.busy || !shell.hasPermission()) return
        startOperation("Installing root-hiding module and settings...")
        Thread({
            val (_, msg) = engine.installRootHide(null, ::appendLog)
            finishOperation(msg, uiState.rootState)
        }, "vroot-roothide").start()
    }

    private fun startOperation(status: String) {
        clearLog()
        uiState = uiState.copy(busy = true, statusMessage = status)
    }

    private fun setStatus(status: String) {
        runOnUiThread {
            uiState = uiState.copy(statusMessage = status)
        }
    }

    private fun finishOperation(message: String, rootState: RootState) {
        runOnUiThread {
            appendLog("\n$message\n")
            uiState = uiState.copy(
                busy = false,
                rootState = rootState,
                statusMessage = message,
                shizuku = shell.queryStatus(),
            )
            toast(message)
        }
    }

    private fun clearLog() {
        logBuffer.setLength(0)
        uiState = uiState.copy(logText = "")
    }

    private fun copyLog() {
        if (uiState.logText.isBlank()) {
            toast("Log is empty")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("VRoot Manager Log", uiState.logText))
        toast("Log copied to clipboard")
    }

    private fun appendLog(text: String?) {
        if (text.isNullOrEmpty()) return
        runOnUiThread {
            logBuffer.append(text)
            if (logBuffer.length > 400_000) {
                logBuffer.delete(0, logBuffer.length - 300_000)
            }
            uiState = uiState.copy(logText = logBuffer.toString())
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
