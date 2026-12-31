package ab.c.ksu

import android.content.Context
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
            "https://api.github.com/repos/tiann/KernelSU/releases/latest"
    }

    fun fetchLatestRelease(log: (String) -> Unit): ReleaseAssetInfo {
        log("Querying official tiann/KernelSU latest release...\n")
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
                    log("Found $tag ($name)\n")
                    return ReleaseAssetInfo(tag, name, url)
                }
            }
            throw IllegalStateException("No APK asset found in KernelSU release $tag")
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

        val release = try {
            fetchLatestRelease(log)
        } catch (t: Throwable) {
            return false to "Release lookup failed: ${t.message}"
        }

        val rawApk = File(workDir, release.assetName)
        try {
            log("Downloading ${release.assetName}...\n")
            downloadFile(release.downloadUrl, rawApk)
            log("Downloaded ${rawApk.length() / 1024} KB.\n")
        } catch (t: Throwable) {
            return false to "Download failed: ${t.message}"
        }

        val apkToInstall = if (spoofAsVRoot) {
            val spoofedApk = File(workDir, "VRoot-${release.tag}.apk")
            try {
                AxmlSpoofer.spoofAndSign(
                    inputApk = rawApk,
                    outputApk = spoofedApk,
                    displayName = "VRoot",
                    stealthPackage = "com.vroot.sys",
                    log = log,
                )
                log("Note: kernelsu-patched.ko enforces the official v2 certificate SHA-256 for manager crowning.\n")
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
            val label = if (spoofAsVRoot) "VRoot (${release.tag}, repacked)" else "KernelSU Manager (${release.tag})"
            true to "Installed $label."
        } else {
            false to "Package install failed. Check output log."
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
