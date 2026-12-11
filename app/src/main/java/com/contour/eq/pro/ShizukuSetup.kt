package com.contour.eq.pro

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.contour.eq.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

/**
 * One-tap setup through Shizuku: grants what the Pro engine needs, plus the
 * permissions the rest of the app would otherwise send you to Settings for.
 */
object ShizukuSetup {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE = 4711

    enum class State { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, READY }

    fun state(context: Context): State {
        val installed = try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!installed) return State.NOT_INSTALLED
        val alive = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!alive) return State.NOT_RUNNING
        val granted = try {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        return if (granted) State.READY else State.NEEDS_PERMISSION
    }

    /** Shows Shizuku's own "allow Contour EQ" prompt. Resolves to true if allowed. */
    suspend fun requestPermission(): Boolean = suspendCancellableCoroutine { cont ->
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST_CODE) return
                Shizuku.removeRequestPermissionResultListener(this)
                if (cont.isActive) cont.resume(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        cont.invokeOnCancellation { Shizuku.removeRequestPermissionResultListener(listener) }
        Shizuku.requestPermission(REQUEST_CODE)
    }

    /** The commands the setup runs; also shown as ADB commands for people without Shizuku. */
    fun commands(pkg: String): List<String> = buildList {
        add("pm grant $pkg android.permission.DUMP")
        add("pm grant $pkg android.permission.RECORD_AUDIO")
        add("appops set $pkg PROJECT_MEDIA allow")
        add("appops set $pkg GET_USAGE_STATS allow")
        add("dumpsys deviceidle whitelist +$pkg")
        if (Build.VERSION.SDK_INT >= 33) add("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        if (Build.VERSION.SDK_INT >= 31) add("pm grant $pkg android.permission.BLUETOOTH_CONNECT")
    }

    /** Runs every grant through Shizuku. Returns a short log. */
    suspend fun grantAll(context: Context): String = withContext(Dispatchers.IO) {
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("setup")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
        var connection: ServiceConnection? = null
        val shell: IShellService = withTimeout(15_000) {
            suspendCancellableCoroutine { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (binder != null && binder.pingBinder() && cont.isActive) cont.resume(IShellService.Stub.asInterface(binder))
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {}
                }
                connection = conn
                Shizuku.bindUserService(args, conn)
            }
        }
        val log = StringBuilder()
        try {
            for (cmd in commands(context.packageName)) {
                val out = try { shell.run(cmd) } catch (e: Exception) { "failed: ${e.message}" }
                log.appendLine("$ $cmd${if (out.isNotBlank()) "\n  $out" else ""}")
            }
        } finally {
            try { connection?.let { Shizuku.unbindUserService(args, it, true) } } catch (_: Throwable) {}
        }
        log.toString()
    }

    /** True when the one-time grants are in place (works whether done by Shizuku or ADB). */
    fun proReady(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
}
