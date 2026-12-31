package ab.c.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import ab.c.IUserService
import ab.c.UserService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

data class ShizukuStatus(
    val running: Boolean = false,
    val granted: Boolean = false,
    val apiVersion: Int? = null,
    val summary: String = "Checking Shizuku...",
)

class ShizukuShellRunner(private val context: Context) {

    fun queryStatus(): ShizukuStatus {
        return try {
            if (!Shizuku.pingBinder()) {
                ShizukuStatus(
                    running = false,
                    granted = false,
                    apiVersion = null,
                    summary = "Shizuku not running",
                )
            } else {
                val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                val ver = Shizuku.getVersion()
                ShizukuStatus(
                    running = true,
                    granted = granted,
                    apiVersion = ver,
                    summary = if (granted) {
                        "API $ver · Granted"
                    } else {
                        "API $ver · Permission required"
                    },
                )
            }
        } catch (t: Throwable) {
            ShizukuStatus(
                running = false,
                granted = false,
                apiVersion = null,
                summary = "Shizuku error: ${t.message ?: t.javaClass.simpleName}",
            )
        }
    }

    fun hasPermission(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun runBlocking(command: String): Pair<Boolean, String> {
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, UserService::class.java.name)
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
            return false to "Failed to bind UserService: $t"
        }

        return try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                false to "UserService startup timed out"
            } else {
                val out = holder[0]?.run(command)
                (out != null) to (out ?: "No output from UserService")
            }
        } catch (t: Throwable) {
            false to "UserService error: $t"
        } finally {
            try {
                Shizuku.unbindUserService(args, connection, true)
            } catch (_: Throwable) {
            }
        }
    }
}
