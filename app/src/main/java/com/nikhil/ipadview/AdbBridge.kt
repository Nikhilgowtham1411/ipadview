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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object AdbBridge {
    enum class Status { NEEDS_SETUP, CONNECTING, READY }

    data class Endpoint(val host: String, val port: Int)

    var status by mutableStateOf(Status.NEEDS_SETUP)
        private set
    var pairMsg by mutableStateOf("")
        private set

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val onReady = ArrayList<() -> Unit>()
    private val onFail = ArrayList<() -> Unit>()

    @Volatile private var connecting = false
    @Volatile private var lastConnectDiagnostic = "Not connected yet."
    private var nsd: NsdManager? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    /**
     * Resolve the actual mDNS host address as well as the TLS connect port.
     * Connecting to 127.0.0.1 is unreliable: adbd advertises its Wi-Fi
     * interface address, which is the endpoint clients should use.
     */
    private fun findConnectEndpoint(timeoutMs: Long = 15000): Endpoint? {
        val manager = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        val wifi = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val multicastLock = wifi.createMulticastLock("iPadView-ADB-discovery")
        multicastLock.setReferenceCounted(false)
        try { multicastLock.acquire() } catch (_: Throwable) {}
        val latch = CountDownLatch(1)
        val result = AtomicReference<Endpoint?>(null)
        val resolving = AtomicBoolean(false)

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                lastConnectDiagnostic = "Connect service discovery could not start (NSD error $errorCode)."
                latch.countDown()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!resolving.compareAndSet(false, true)) return
                lastConnectDiagnostic = "Found ADB TLS service; resolving its address..."
                manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        lastConnectDiagnostic = "ADB TLS service was found but address resolution failed (NSD error $errorCode)."
                        resolving.set(false)
                    }
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val address = resolved.host?.hostAddress?.trim().orEmpty()
                        if (address.isNotEmpty() && resolved.port > 0) {
                            lastConnectDiagnostic = "ADB TLS endpoint found at $address:${resolved.port}; testing secure connection..."
                            result.compareAndSet(null, Endpoint(address, resolved.port))
                            latch.countDown()
                        } else {
                            lastConnectDiagnostic = "ADB TLS service resolved without a usable IP address or port."
                            resolving.set(false)
                        }
                    }
                })
            }
        }

        try {
            lastConnectDiagnostic = "Searching for Android's ADB TLS connect service..."
            manager.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
            val found = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!found && result.get() == null) {
                lastConnectDiagnostic = "Pairing is saved, but Android did not advertise its ADB TLS connect service on Wi-Fi. Check Wireless debugging is still ON and both apps are on the same Wi-Fi network."
            }
        } catch (e: Throwable) {
            lastConnectDiagnostic = "ADB service discovery error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}"
        } finally {
            try { manager.stopServiceDiscovery(listener) } catch (_: Throwable) {}
            try { if (multicastLock.isHeld) multicastLock.release() } catch (_: Throwable) {}
        }
        return result.get()
    }

    private fun tlsPortFromProperty(): Int = try {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", "service.adb.tls.port"))
        val t = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        t.toIntOrNull() ?: 0
    } catch (_: Throwable) {
        0
    }

    private fun hasSecureSettings(): Boolean =
        app.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Once the app holds WRITE_SECURE_SETTINGS it can switch Wireless debugging ON by itself. */
    private fun autoEnableWirelessDebugging() {
        try {
            if (!hasSecureSettings()) return
            val cr = app.contentResolver
            if (android.provider.Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 0) {
                android.provider.Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
                lastConnectDiagnostic = "Turned Wireless debugging ON automatically; waiting for it to start..."
                repeat(24) {
                    if (tlsPortFromProperty() > 0) return
                    Thread.sleep(500)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun grantSecureSettings(manager: AdbManager) {
        if (hasSecureSettings()) return
        try {
            val s = manager.openStream("shell:pm grant ${app.packageName} android.permission.WRITE_SECURE_SETTINGS")
            try {
                s.openInputStream().bufferedReader().readText()
            } finally {
                try { s.close() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }
    }

    private fun connectSelf(manager: AdbManager): Boolean {
        if (manager.isConnected) return true
        autoEnableWirelessDebugging()
        val ok = connectSelfInner(manager)
        if (ok) grantSecureSettings(manager)
        return ok
    }

    private fun connectSelfInner(manager: AdbManager): Boolean {
        if (manager.isConnected) return true
        // Fast paths: last working endpoint, then the port Android publishes in a system property.
        val sp = app.getSharedPreferences("adb", Context.MODE_PRIVATE)
        val cachedHost = sp.getString("host", null)
        val cachedPort = sp.getInt("port", 0)
        val candidates = ArrayList<Endpoint>()
        if (cachedHost != null && cachedPort > 0) candidates.add(Endpoint(cachedHost, cachedPort))
        val propPort = tlsPortFromProperty()
        if (propPort > 0) {
            candidates.add(Endpoint("127.0.0.1", propPort))
            if (cachedHost != null) candidates.add(Endpoint(cachedHost, propPort))
        }
        for (c in candidates) {
            try {
                if (manager.connect(c.host, c.port) || manager.isConnected) {
                    sp.edit().putString("host", c.host).putInt("port", c.port).apply()
                    lastConnectDiagnostic = "ADB TLS connection established."
                    return true
                }
            } catch (e: Throwable) {
                try { manager.disconnect() } catch (_: Throwable) {}
            }
        }
        // The bundled libadb 1.0.1 exposes connect(host, port), not connectTls().
        // Discover the Wireless Debugging TLS endpoint, then authenticate with that API.
        repeat(3) { attempt ->
            if (manager.isConnected) return true
            val endpoint = findConnectEndpoint(12000)
            if (endpoint != null) {
                // Loopback worked in testing; the Wi-Fi address is kept as a fallback.
                val bareHost = endpoint.host.substringBefore('%')
                val targets = listOf(Endpoint("127.0.0.1", endpoint.port), Endpoint(bareHost, endpoint.port)).distinct()
                val wasPaired = app.getSharedPreferences("adb", Context.MODE_PRIVATE).getBoolean("paired", false)
                val errors = StringBuilder()
                for (t in targets) {
                    try {
                        lastConnectDiagnostic = "Connecting to ADB TLS endpoint ${t.host}:${t.port}..."
                        if (manager.connect(t.host, t.port) || manager.isConnected) {
                            lastConnectDiagnostic = "ADB TLS connection established."
                            sp.edit().putString("host", t.host).putInt("port", t.port).apply()
                            return true
                        }
                        errors.append(" [${t.host}: handshake returned false]")
                    } catch (e: Throwable) {
                        errors.append(" [${t.host}: ${e.javaClass.simpleName}: ${e.message ?: "no details"}]")
                        try { manager.disconnect() } catch (_: Throwable) {}
                    }
                }
                lastConnectDiagnostic = (if (!wasPaired) {
                    "Not paired yet. Tap Start pairing, open Pair device with pairing code, then type the code in the notification."
                } else {
                    "Connection refused. Turn Wireless debugging OFF and ON once, or pair again."
                }) + errors
            } else {
                lastConnectDiagnostic = "ADB TLS service not found on Wi-Fi. Keep Wireless debugging enabled on the same network."
            }
            if (attempt < 2) Thread.sleep(1500)
        }
        return manager.isConnected
    }
    fun init(ctx: Context) {
        if (!::app.isInitialized) app = ctx.applicationContext
    }

    // All ADB work is serialized: concurrent connect()/disconnect() calls used to kill a live connection.
    private val lock = Any()

    var lastError by mutableStateOf("")
        private set

    private fun setErr(msg: String) {
        main.post { lastError = msg }
    }

    fun refresh() {
        if (connecting) return
        connecting = true
        status = Status.CONNECTING
        Thread {
            val ok = synchronized(lock) {
                try {
                    connectSelf(AdbManager.get(app))
                } catch (_: Throwable) {
                    false
                }
            }
            connecting = false
            main.post {
                status = if (ok) Status.READY else Status.NEEDS_SETUP
                pairMsg = if (ok) "Connected. ADB is ready." else lastConnectDiagnostic
                val callbacks = ArrayList(if (ok) onReady else onFail)
                onReady.clear()
                onFail.clear()
                callbacks.forEach { it() }
            }
        }.start()
    }

    fun whenReady(fail: () -> Unit = {}, action: () -> Unit) {
        if (status == Status.READY) action()
        else {
            onReady.add(action)
            onFail.add(fail)
            refresh()
        }
    }

    private fun runShell(manager: AdbManager, cmd: String): String {
        val stream = manager.openStream("shell:$cmd")
        try {
            return stream.openInputStream().bufferedReader().readText()
        } finally {
            try { stream.close() } catch (_: Throwable) {}
        }
    }

    fun exec(cmd: String, onDone: (String) -> Unit) {
        Thread {
            var connected = false
            val output = synchronized(lock) {
                try {
                    val manager = AdbManager.get(app)
                    if (!connectSelf(manager)) {
                        setErr(lastConnectDiagnostic)
                        "ERR: not connected"
                    } else {
                        connected = true
                        try {
                            runShell(manager, cmd)
                        } catch (e: Throwable) {
                            // Do not drop a live connection: just retry the command once.
                            Thread.sleep(400)
                            try {
                                runShell(manager, cmd)
                            } catch (e2: Throwable) {
                                setErr("Command failed: ${e2.javaClass.simpleName}: ${e2.message ?: "no details"}")
                                if (!manager.isConnected) connected = false
                                "ERR: ${e2.message ?: "ADB command failed"}"
                            }
                        }
                    }
                } catch (e: Throwable) {
                    setErr("ADB error: ${e.javaClass.simpleName}: ${e.message ?: "no details"}")
                    "ERR: ${e.message ?: "ADB command failed"}"
                }
            }
            main.post {
                if (output.startsWith("ERR:")) {
                    if (!connected) status = Status.NEEDS_SETUP
                } else {
                    lastError = ""
                    status = Status.READY
                }
                onDone(output)
            }
        }.start()
    }

    // Pairing: Wireless debugging > Pair device with pairing code.
    fun startPairing(onEndpointFound: (String, Int) -> Unit = { host, port -> PairNotifier.showInput(app, host, port) }) {
        stopPairing()
        pairMsg = "Waiting for the pairing dialog... Open Wireless debugging > Pair device with pairing code."
        val manager = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        nsd = manager
        val shown = AtomicBoolean(false)
        val listener = object : NsdManager.DiscoveryListener {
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
                if (!shown.compareAndSet(false, true)) return
                manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        shown.set(false)
                        main.post { pairMsg = "Could not resolve pairing service (error $errorCode). Keep the pairing-code window open and retry." }
                    }
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress?.trim().orEmpty()
                        if (host.isEmpty() || resolved.port <= 0) {
                            shown.set(false)
                            main.post { pairMsg = "Pairing service returned no network address. Retry pairing." }
                            return
                        }
                        main.post {
                            pairMsg = "Pairing device found. Enter the 6-digit code in iPad View."
                            onEndpointFound(host, resolved.port)
                        }
                    }
                })
            }
        }
        discovery = listener
        try {
            manager.discoverServices("_adb-tls-pairing._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Throwable) {
            pairMsg = "Could not start search: ${e.message ?: "NSD unavailable"}"
        }
    }

    fun stopPairing() {
        try { discovery?.let { nsd?.stopServiceDiscovery(it) } } catch (_: Throwable) {}
        discovery = null
    }

    /** Blocking; invoke from a background thread. */
    fun pairBlocking(host: String, port: Int, code: String): Boolean {
        return try {
            val manager = AdbManager.get(app)
            val paired = synchronized(lock) { try {
                manager.pair("127.0.0.1", port, code)
            } catch (e: Throwable) {
                if (host == "127.0.0.1") throw e
                manager.pair(host, port, code)
            } }
            if (paired) {
                app.getSharedPreferences("adb", Context.MODE_PRIVATE).edit().putBoolean("paired", true).apply()
                stopPairing()
                // Give adbd time to publish its separate TLS connect service.
                Thread.sleep(2500)
                val connected = synchronized(lock) { connectSelf(manager) }
                main.post {
                    status = if (connected) Status.READY else Status.NEEDS_SETUP
                    pairMsg = if (connected) "Paired and connected."
                    else "Pairing succeeded. $lastConnectDiagnostic"
                }
            } else {
                main.post { pairMsg = "Pairing failed. Check the code and try again." }
            }
            paired
        } catch (e: Throwable) {
            main.post { pairMsg = "Pairing error: ${e.message ?: "Unknown ADB error"}" }
            false
        }
    }
}

object PairNotifier {
    private const val CHANNEL = "pairing"
    private const val ID = 4242

    private fun nm(ctx: Context): NotificationManager {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Pairing", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        return manager
    }

    fun showInput(ctx: Context, host: String, port: Int) {
        val remoteInput = RemoteInput.Builder("code").setLabel("6-digit pairing code").build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val intent = Intent(ctx, PairReceiver::class.java)
            .putExtra("host", host)
            .putExtra("port", port)
        val pendingIntent = PendingIntent.getBroadcast(ctx, 1, intent, flags)
        val action = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_tile),
            "Enter pairing code",
            pendingIntent
        ).addRemoteInput(remoteInput).build()
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("iPad View: pairing")
            .setContentText("Tap Enter pairing code and type the 6-digit code.")
            .addAction(action)
            .setOnlyAlertOnce(true)
            .build()
        nm(ctx).notify(ID, notification)
    }

    fun result(ctx: Context, ok: Boolean) {
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(if (ok) "Paired" else "Pairing failed")
            .setContentText(if (ok) "Open iPad View and turn it ON." else "Open the pairing dialog again and retry.")
            .setTimeoutAfter(8000)
            .build()
        nm(ctx).notify(ID, notification)
    }

    fun cancel(ctx: Context) {
        nm(ctx).cancel(ID)
    }
}

class PairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("code")?.toString()?.trim()
        val host = intent.getStringExtra("host")?.trim().orEmpty()
        val port = intent.getIntExtra("port", 0)
        if (code.isNullOrEmpty() || host.isEmpty() || port == 0) return
        val pending = goAsync()
        AdbBridge.init(context)
        Thread {
            val ok = AdbBridge.pairBlocking(host, port, code)
            PairNotifier.result(context.applicationContext, ok)
            pending.finish()
        }.start()
    }
}
