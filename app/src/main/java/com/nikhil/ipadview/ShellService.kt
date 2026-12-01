package com.nikhil.ipadview

import kotlin.system.exitProcess

/** Runs inside the Shizuku shell process (adb-level privileges). */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): String {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", "($command) 2>&1"))
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out
        } catch (e: Throwable) {
            "ERR: ${e.message}"
        }
    }
}
