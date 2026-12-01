package com.nikhil.ipadview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object AdbBridge {

    enum class Status { NEEDS_SETUP, CONNECTING, READY }

    var status by mutableStateOf(Status.NEEDS_SETUP)
        private set

    var pairMsg by mutableStateOf("")
        private set

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val onReady = ArrayList<() -> Unit>()
    private val onFail = ArrayList<() -> Unit>()

    @Volatile
    private var connecting = false
    private var nsd: NsdManager? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    /** Finds this phone's own wireless-debugging connect port via mDNS. 0 if not found. */
    private fun findConnectPort(timeoutMs: Long): Int {
        val nm = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        val latch = CountDownLatch(1)
        val portRef = java.util.concurrent.atomic.AtomicInteger(0)
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                latch.countDown()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nm.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        if (portRef.compareAndSet(0, serviceInfo.port)) {
                            latch.countDown()
                        }
                    }
                })
            }
        }
        try {
            nm.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, l)
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        }
        try {
            nm.stopServiceDiscovery(l)
        } catch (_: Throwable) {
        }
        return portRef.get()
    }

    private fun connectSelf(m: AdbManager): Boolean {
        if (m.isConnected) return true
        val port = findConnectPort(5000)
        if (port == 0) return false
        return try {
            m.connect("127.0.0.1", port)
        } catch (_: Throwable) {
            false
        }
    }

    fun init(ctx: Context) {
        if (!::app.isInitialized) app = ctx.applicationContext
    }

    /** Try to (re)connect to this phone's own adbd over wireless debugging. */
    fun refresh() {
        if (connecting) return
        connecting = true
        status = Status.CONNECTING
        Thread {
            var ok = false
            try {
                val m = AdbManager.get(app)
                ok = connectSelf(m)
            } catch (_: Throwable) {
            }
            connecting = false
            main.post {
                status = if (ok) Status.READY else Status.NEEDS_SETUP
                val run = ArrayList(if (ok) onReady else onFail)
                onReady.clear()
                onFail.clear()
                run.forEach { it() }
            }
        }.start()
    }

    fun whenReady(fail: () -> Unit = {}, action: () -> Unit) {
        if (status == Status.READY) {
            action()
        } else {
            onReady.add(action)
            onFail.add(fail)
            refresh()
        }
    }

    fun exec(cmd: String, onDone: (String) -> Unit) {
        Thread {
            val r = try {
                val m = AdbManager.get(app)
                if (!connectSelf(m)) {
                    "ERR: not connected"
                } else {
                    val s = m.openStream("shell:$cmd")
                    try {
                        s.openInputStream().bufferedReader().readText()
                    } finally {
                        try {
                            s.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (e: Throwable) {
                "ERR: ${e.message}"
            }
            main.post {
                if (r.startsWith("ERR:")) status = Status.NEEDS_SETUP
                onDone(r)
            }
        }.start()
    }

    // ---------- Pairing (Wireless debugging > Pair device with pairing code) ----------

    fun startPairing() {
        stopPairing()
        pairMsg = "Waiting for the pairing dialog... Open Wireless debugging > Pair device with pairing code."
        val nm = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        nsd = nm
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post { pairMsg = "Could not search for the pairing dialog (error $errorCode)." }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                PairNotifier.cancel(app)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nm.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        PairNotifier.showInput(app, serviceInfo.port)
                        main.post { pairMsg = "Pairing dialog found. Type the 6-digit code in the notification." }
                    }
                })
            }
        }
        discovery = l
        try {
            nm.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Throwable) {
            pairMsg = "Could not start search: ${e.message}"
        }
    }

    fun stopPairing() {
        try {
            discovery?.let { nsd?.stopServiceDiscovery(it) }
        } catch (_: Throwable) {
        }
        discovery = null
    }

    /** Blocking. Call from a background thread. */
    fun pairBlocking(host: String, port: Int, code: String): Boolean {
        return try {
            val m = AdbManager.get(app)
            val paired = m.pair(host, port, code)
            if (paired) {
                Thread.sleep(800)
                val ok = connectSelf(m)
                main.post {
                    status = if (ok) Status.READY else Status.NEEDS_SETUP
                    pairMsg = if (ok) "Paired and connected." else "Paired. Now turn Wireless debugging OFF and ON, then tap Connect."
                }
            } else {
                main.post { pairMsg = "Pairing failed. Check the code and try again." }
            }
            paired
        } catch (e: Throwable) {
            main.post { pairMsg = "Pairing error: ${e.message}" }
            false
        }
    }
}

object PairNotifier {
    private const val CHANNEL = "pairing"
    private const val ID = 4242

    private fun nm(ctx: Context): NotificationManager {
        val n = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && n.getNotificationChannel(CHANNEL) == null) {
            n.createNotificationChannel(
                NotificationChannel(CHANNEL, "Pairing", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        return n
    }

    fun showInput(ctx: Context, port: Int) {
        val ri = RemoteInput.Builder("code").setLabel("6-digit pairing code").build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(
            ctx, 1,
            Intent(ctx, PairReceiver::class.java).putExtra("port", port),
            flags,
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_tile), "Enter pairing code", pi
        ).addRemoteInput(ri).build()
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("iPad View: pairing")
            .setContentText("Tap \"Enter pairing code\" and type the 6-digit code.")
            .addAction(action)
            .setOnlyAlertOnce(true)
            .build()
        nm(ctx).notify(ID, n)
    }

    fun result(ctx: Context, ok: Boolean) {
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(if (ok) "Paired" else "Pairing failed")
            .setContentText(if (ok) "Open iPad View and turn it ON." else "Open the pairing dialog again and retry.")
            .setTimeoutAfter(8000)
            .build()
        nm(ctx).notify(ID, n)
    }

    fun cancel(ctx: Context) {
        nm(ctx).cancel(ID)
    }
}

class PairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("code")?.toString()?.trim()
        val port = intent.getIntExtra("port", 0)
        if (code.isNullOrEmpty() || port == 0) return
        val pending = goAsync()
        AdbBridge.init(context)
        Thread {
            val ok = AdbBridge.pairBlocking("127.0.0.1", port, code)
            PairNotifier.result(context.applicationContext, ok)
            pending.finish()
        }.start()
    }
}
