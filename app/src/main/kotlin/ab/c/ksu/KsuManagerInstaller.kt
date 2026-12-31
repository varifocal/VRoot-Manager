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
    }

    fun fetchLatestRelease(log: (String) -> Unit): ReleaseAssetInfo {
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
                if (name.endsWith("-release.apk") || name.endsWith(".apk")) {
                    val url = a.getString("browser_download_url")
                    log("Found KernelSU-Next $tag ($name)\n")
                    return ReleaseAssetInfo(tag, name, url)
                }
            }
            throw IllegalStateException("No APK asset found in KernelSU-Next release $tag")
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

        val bundledManager = extractBundledManager(workDir, log)
        var releaseTag = "bundled"
        val rawApk: File = try {
            val release = fetchLatestRelease(log)
            releaseTag = release.tag
            val dest = File(workDir, release.assetName)
            log("Downloading ${release.assetName}...\n")
            downloadFile(release.downloadUrl, dest)
            log("Downloaded ${dest.length() / 1024} KB.\n")
            val bundledCode = bundledManager?.let { apkVersionCode(it) }
            val releaseCode = apkVersionCode(dest)
            if (bundledManager != null && bundledCode != null &&
                (releaseCode == null || bundledCode >= releaseCode)
            ) {
                log("Bundled KernelSU-Next Manager ($bundledCode) matches or is newer than release ($releaseCode); using bundled.\n")
                dest.delete()
                releaseTag = "bundled-$bundledCode"
                bundledManager
            } else {
                dest
            }
        } catch (t: Throwable) {
            log("Online fetch failed (${t.message}); checking bundled KernelSU-Next Manager APK...\n")
            bundledManager
                ?: return false to "Manager download failed and no bundled APK available: ${t.message}"
        }

        val apkToInstall = if (spoofAsVRoot) {
            val spoofedApk = File(workDir, "VRoot-Next-$releaseTag.apk")
            try {
                AxmlSpoofer.spoofAndSign(
                    inputApk = rawApk,
                    outputApk = spoofedApk,
                    displayName = "VRoot",
                    stealthPackage = "com.vroot.sys",
                    log = log,
                )
                log("Note: kernelsu.ko enforces the official KernelSU-Next v2 certificate SHA-256 for manager crowning.\n")
                spoofedApk
            } catch (t: Throwable) {
                return false to "APK repack/sign failed: ${t.message}"
            }
        } else {
            rawApk
        }

        apkToInstall.setReadable(true, false)
        val quoted = "'" + apkToInstall.absolutePath.replace("'", "'\\''") + "'"
        log("Installing ${apkToInstall.name} via Shizuku pm install...\n")
        val cmd = "cp $quoted /data/local/tmp/vroot_mgr.apk && " +
            "pm install -r /data/local/tmp/vroot_mgr.apk 2>&1; " +
            "RC=\$?; rm -f /data/local/tmp/vroot_mgr.apk; exit \$RC"
        val (ok, out) = shell.runBlocking(cmd)
        log(out + "\n")
        val installed = ok && out.contains("Success")
        return if (installed) {
            val label = if (spoofAsVRoot) {
                "VRoot ($releaseTag, repacked)"
            } else {
                "KernelSU-Next Manager ($releaseTag)"
            }
            true to "Installed $label."
        } else {
            false to "Package install failed. Check output log."
        }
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

    private fun extractBundledManager(workDir: File, log: (String) -> Unit): File? {
        return try {
            val out = File(workDir, BUNDLED_MANAGER_ASSET)
            context.assets.open(BUNDLED_MANAGER_ASSET).use { input ->
                FileOutputStream(out).use { os -> input.copyTo(os) }
            }
            log("Extracted bundled $BUNDLED_MANAGER_ASSET (${out.length() / 1024} KB).\n")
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
