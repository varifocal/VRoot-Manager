package ab.c.ksu

import android.content.Context
import ab.c.shizuku.ShizukuShellRunner
import java.io.File
import java.io.FileOutputStream

enum class RootState { UNKNOWN, LOADED, NOT_LOADED }

class KsuInstallerEngine(
    private val context: Context,
    private val shell: ShizukuShellRunner,
) {
    companion object {
        private val CORE_ASSETS = arrayOf("cred_slot_ksu", "ksud", "kernelsu-patched.ko")
        private const val ROOTHIDE_ZIP = "roothide.zip"
    }

    fun extractCoreAssets(): File {
        val base = context.getExternalFilesDir(null)
            ?: throw IllegalStateException("External storage is unavailable")
        val dir = File(base, "payload")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("Failed to create $dir")
        }
        val buffer = ByteArray(65536)
        for (name in CORE_ASSETS) {
            val out = File(dir, name)
            context.assets.open(name).use { input ->
                FileOutputStream(out).use { os ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        os.write(buffer, 0, read)
                    }
                }
            }
            out.setReadable(true, false)
            out.setExecutable(name == CORE_ASSETS[0], false)
        }
        return dir
    }

    fun extractRootHideZip(): File {
        val base = context.getExternalFilesDir(null)
            ?: throw IllegalStateException("External storage is unavailable")
        val dir = File(base, "modules")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IllegalStateException("Failed to create $dir")
        }
        val out = File(dir, ROOTHIDE_ZIP)
        context.assets.open(ROOTHIDE_ZIP).use { input ->
            FileOutputStream(out).use { os -> input.copyTo(os) }
        }
        out.setReadable(true, false)
        return out
    }

    fun buildInstallCommand(dir: File): String {
        val staged = shellQuote(dir.absolutePath)
        val loader = CORE_ASSETS[0]
        return "set -u\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo ALREADY_LOADED; exit 20; fi\n" +
            "P=$staged\n" +
            "D=/data/local/tmp/ksu-installer-loader\n" +
            "mkdir -p /data/local/tmp || exit 11\n" +
            "cp \"\$P/$loader\" \"\$D\" || exit 12\n" +
            "cp \"\$P/ksud\" /data/local/tmp/ksud || exit 13\n" +
            "cp \"\$P/kernelsu-patched.ko\" /data/local/tmp/kernelsu-patched.ko || exit 14\n" +
            "chmod 755 \"\$D\" /data/local/tmp/ksud || exit 15\n" +
            "/data/local/tmp/ksud -V 2>&1 || true\n" +
            "echo STAGE_OK\n" +
            "\"\$D\"\n" +
            "echo LOADER_RC=\$?\n" +
            "sleep 4\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo MODULE_LOADED; " +
            "else echo MODULE_MISSING; fi\n" +
            "/system/bin/su -c id 2>&1 || echo 'su: unavailable'\n"
    }

    fun buildCheckCommand(): String {
        return "id\n" +
            "echo ---\n" +
            "if command -v su >/dev/null 2>&1; then su -c id 2>&1; " +
            "else echo 'su: not found'; fi\n" +
            "echo ---\n" +
            "if [ -x /data/adb/ksud ]; then /data/adb/ksud -V 2>&1; " +
            "elif [ -x /data/local/tmp/ksud ]; then /data/local/tmp/ksud -V 2>&1; fi\n" +
            "if grep -q '^kernelsu ' /proc/modules; then echo MODULE_LOADED; " +
            "else echo MODULE_MISSING; fi\n" +
            "if [ -d /data/adb/modules/roothide ]; then echo ROOTHIDE_PRESENT; " +
            "else echo ROOTHIDE_MISSING; fi\n"
    }

    fun installRootHide(log: (String) -> Unit): Pair<Boolean, String> {
        val zipFile = try {
            extractRootHideZip()
        } catch (t: Throwable) {
            return false to "Failed to extract roothide.zip: $t"
        }
        val quoted = shellQuote(zipFile.absolutePath)
        log("Installing RootHide module...\n")
        val cmd = "cp $quoted /data/local/tmp/roothide.zip && " +
            "if [ -x /data/adb/ksud ]; then /system/bin/su -c '/data/adb/ksud module install /data/local/tmp/roothide.zip' 2>&1; " +
            "elif [ -x /data/local/tmp/ksud ]; then /system/bin/su -c '/data/local/tmp/ksud module install /data/local/tmp/roothide.zip' 2>&1; " +
            "else /system/bin/su -c 'mkdir -p /data/adb/modules/roothide && unzip -o /data/local/tmp/roothide.zip -d /data/adb/modules/roothide && chmod 755 /data/adb/modules/roothide/*.sh' 2>&1; fi; " +
            "RC=\$?; rm -f /data/local/tmp/roothide.zip; " +
            "if [ \$RC -eq 0 ]; then echo ROOTHIDE_INSTALLED; fi; exit \$RC"
        val (ok, out) = shell.runBlocking(cmd)
        log(out + "\n")
        return if (ok && (out.contains("ROOTHIDE_INSTALLED") || out.contains("__RC__=0"))) {
            true to "RootHide module installed."
        } else {
            false to "RootHide installation failed. Ensure root is loaded first."
        }
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"
}
