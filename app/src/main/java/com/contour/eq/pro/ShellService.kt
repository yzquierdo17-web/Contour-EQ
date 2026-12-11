package com.contour.eq.pro

import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's process with shell (ADB-level) rights. Contour only uses it
 * for the one-time setup grants, then lets it go.
 */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun run(command: String): String = try {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        out.trim()
    } catch (e: Exception) {
        "error: ${e.message}"
    }
}
