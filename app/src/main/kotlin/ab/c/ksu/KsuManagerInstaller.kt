package ab.c.ksu

import android.content.Context
import android.os.Build
import ab.c.shizuku.ShizukuShellRunner
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

data class ReleaseAssetInfo(
    val tag: String,
    val assetName: String,
    val downloadUrl: String,
)

class KsuManagerInstaller(
    private val context: Context,
    private val shell: ShizukuShellRunner,
) {
    companion object {
        private const val LATEST_RELEASE_API =
            "https://api.github.com/repos/KernelSU-Next/KernelSU-Next/releases/latest"
        private const val BUNDLED_MANAGER_ASSET = "ksunext-manager.apk"
        private const val BUNDLED_SPOOFED_MANAGER_ASSET = "ksunext-manager-spoofed.apk"
        private const val PREFS_NAME = "vroot_manager"
        private const val PREF_LAST_SPOOFED_MANAGER = "last_spoofed_manager_pkg"
        private const val OFFICIAL_MANAGER_PACKAGE = "com.rifsxd.ksunext"
        private const val LEGACY_VROOT_PACKAGE = "com.vroot.sys"
    }

    private data class ManagerSelection(
        val apk: File,
        val label: String,
        val packageName: String,
        val versionCode: Long?,
    )

    fun fetchLatestRelease(log: (String) -> Unit, spoofed: Boolean = false): ReleaseAssetInfo {
        log("Querying official KernelSU-Next/KernelSU-Next latest release...\n")
        val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "VRootManager/3.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "latest")
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                val isApk = name.endsWith("-release.apk") || name.endsWith(".apk")
                val isSpoofed = name.contains("-spoofed")
                if (isApk && isSpoofed == spoofed) {
                    val url = a.getString("browser_download_url")
                    log("Found KernelSU-Next $tag ($name)\n")
                    return ReleaseAssetInfo(tag, name, url)
                }
            }
            throw IllegalStateException(
                "No ${if (spoofed) "spoofed " else ""}APK asset found in KernelSU-Next release $tag"
            )
        } finally {
            conn.disconnect()
        }
    }

    fun downloadAndInstall(
        spoofAsVRoot: Boolean,
        log: (String) -> Unit,
    ): Pair<Boolean, String> {
        val baseDir = context.getExternalFilesDir(null)
            ?: return false to "External storage unavailable"
        val workDir = File(baseDir, "manager").apply { mkdirs() }

        val selection = selectManager(spoofAsVRoot, workDir, log)
            ?: return false to "Manager download failed and no bundled matching APK is available."
        val apkToInstall = selection.apk
        val targetPackage = selection.packageName
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Installing two official-signed KernelSU-Next managers (normal + spoofed) leaves the
        // kernel crowning only one of them while the other shows "Not installed". Remove any
        // conflicting manager package before installing the selected one.
        val cleanup = buildString {
            append("TARGET='").append(targetPackage.replace("'", "'\\''")).append("'\n")
            append("for p in \$(pm list packages -3 --show-versioncode 2>/dev/null | ")
            append("sed -n 's/^package:\\([^ ]*\\) versionCode:\\([0-9]*\\)$/\\1 \\2/p'); do\n")
            append("  set -- \$p; pkg=\$1; vc=\$2\n")
            append("  [ \"\$pkg\" = \"\$TARGET\" ] && continue\n")
            append("  if [ \"\$vc\" -ge 30000 ] && [ \"\$vc\" -le 40000 ]; then\n")
            append("    vn=\$(dumpsys package \"\$pkg\" 2>/dev/null | ")
            append("sed -n 's/^[[:space:]]*versionName=//p' | head -n 1)\n")
            append("    case \"\$vn\" in v3.*) pm uninstall \"\$pkg\" >/dev/null 2>&1 || true;; esac\n")
            append("  fi\n")
            append("done\n")
            append("pm uninstall ").append(LEGACY_VROOT_PACKAGE).append(" >/dev/null 2>&1 || true\n")
        }

        apkToInstall.setReadable(true, false)
        val quoted = "'" + apkToInstall.absolutePath.replace("'", "'\\''") + "'"
        val explicitCleanup = prefs.getString(PREF_LAST_SPOOFED_MANAGER, null)
            ?.takeIf { it != targetPackage }
            ?.let { "pm uninstall '" + it.replace("'", "'\\''") + "' >/dev/null 2>&1 || true\n" }
            ?: ""
        val installCmd = cleanup + explicitCleanup +
            "cp $quoted /data/local/tmp/vroot_mgr.apk && " +
            "pm install -r /data/local/tmp/vroot_mgr.apk 2>&1; " +
            "RC=\$?; rm -f /data/local/tmp/vroot_mgr.apk; exit \$RC"
        log("Installing ${apkToInstall.name} ($targetPackage) via Shizuku...\n")
        val (ok, out) = shell.runBlocking(installCmd)
        log(out + "\n")
        val installed = ok && out.contains("Success")
        if (installed) {
            prefs.edit().apply {
                if (spoofAsVRoot) {
                    putString(PREF_LAST_SPOOFED_MANAGER, targetPackage)
                } else {
                    remove(PREF_LAST_SPOOFED_MANAGER)
                }
            }.apply()
            try {
                workDir.listFiles()?.forEach { it.deleteRecursively() }
            } catch (_: Throwable) {
            }
        }
        val kind = if (spoofAsVRoot) "official-signed spoofed Manager" else "KernelSU-Next Manager"
        return if (installed) {
            true to "Installed $kind ($selection.label, ${selection.versionCode ?: "unknown"}, $targetPackage)."
        } else {
            false to "Package install failed. Check output log."
        }
    }

    private fun selectManager(
        spoofAsVRoot: Boolean,
        workDir: File,
        log: (String) -> Unit,
    ): ManagerSelection? {
        val assetName = if (spoofAsVRoot) BUNDLED_SPOOFED_MANAGER_ASSET else BUNDLED_MANAGER_ASSET
        val bundledManager = extractBundledManager(workDir, assetName, log)
        var label = "bundled"
        val chosen: File = try {
            val release = fetchLatestRelease(log, spoofed = spoofAsVRoot)
            label = release.tag
            val dest = File(workDir, release.assetName)
            log("Downloading ${release.assetName}...\n")
            downloadFile(release.downloadUrl, dest)
            log("Downloaded ${dest.length() / 1024} KB.\n")
            val bundledCode = bundledManager?.let { apkVersionCode(it) }
            val releaseCode = apkVersionCode(dest)
            if (bundledManager != null && bundledCode != null &&
                (releaseCode == null || bundledCode >= releaseCode)
            ) {
                log("Bundled manager ($bundledCode) matches or is newer than release ($releaseCode); using bundled.\n")
                dest.delete()
                label = "bundled-$bundledCode"
                bundledManager
            } else {
                dest
            }
        } catch (t: Throwable) {
            log("Online fetch failed (${t.message}); using bundled manager APK...\n")
            bundledManager ?: return null
        }
        val packageName = apkPackageName(chosen) ?: run {
            log("Could not read package name from ${chosen.name}\n")
            return null
        }
        return ManagerSelection(chosen, label, packageName, apkVersionCode(chosen))
    }

    @Suppress("DEPRECATION")
    private fun apkVersionCode(file: File): Long? {
        return try {
            val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun apkPackageName(file: File): String? {
        return try {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractBundledManager(
        workDir: File,
        assetName: String,
        log: (String) -> Unit,
    ): File? {
        return try {
            val out = File(workDir, assetName)
            context.assets.open(assetName).use { input ->
                FileOutputStream(out).use { os -> input.copyTo(os) }
            }
            log("Extracted bundled $assetName (${out.length() / 1024} KB).\n")
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadFile(url: String, dest: File) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VRootManager/3.0")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
