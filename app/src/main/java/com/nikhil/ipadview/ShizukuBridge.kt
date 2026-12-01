package com.nikhil.ipadview

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku

object ShizukuBridge {

    enum class Status { NOT_RUNNING, NEEDS_PERMISSION, CONNECTING, READY }

    var status by mutableStateOf(Status.NOT_RUNNING)
        private set

    private var service: IShellService? = null
    private var inited = false
    private var binding = false
    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayList<() -> Unit>()

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName("com.nikhil.ipadview", ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .version(1)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) {
                service = IShellService.Stub.asInterface(binder)
                status = Status.READY
                val run = ArrayList(pending)
                pending.clear()
                run.forEach { it() }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            binding = false
            refresh()
        }
    }

    fun init() {
        if (inited) return
        inited = true
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            binding = false
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
    }

    fun refresh() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                service = null
                status = Status.NOT_RUNNING
                return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                status = Status.NEEDS_PERMISSION
                return
            }
            if (service != null) {
                status = Status.READY
                return
            }
            status = Status.CONNECTING
            if (!binding) {
                binding = true
                Shizuku.bindUserService(args, conn)
            }
        } catch (e: Throwable) {
            status = Status.NOT_RUNNING
        }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(1001)
        } catch (_: Throwable) {
        }
    }

    /** Runs [action] now if connected, otherwise as soon as the service connects. */
    fun whenReady(action: () -> Unit) {
        if (service != null) {
            action()
        } else {
            pending.add(action)
            refresh()
        }
    }

    fun exec(cmd: String, onDone: (String) -> Unit) {
        val s = service
        if (s == null) {
            onDone("ERR: Shizuku not connected")
            return
        }
        Thread {
            val r = try {
                s.exec(cmd)
            } catch (e: Throwable) {
                "ERR: ${e.message}"
            }
            main.post { onDone(r) }
        }.start()
    }
}
