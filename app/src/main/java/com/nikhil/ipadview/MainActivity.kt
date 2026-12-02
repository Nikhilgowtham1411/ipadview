package com.nikhil.ipadview

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0E1116)
private val Card = Color(0xFF171C24)
private val Amber = Color(0xFFFFB300)
private val Green = Color(0xFF3DDC84)
private val Red = Color(0xFFFF5252)
private val Muted = Color(0xFF8B95A5)

private fun mainThread(block: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(block) }

// Bundled font so the app looks the same regardless of the phone's custom system font.
private val AppFont = FontFamily(
    Font(R.font.poppins_regular, FontWeight.Normal),
    Font(R.font.poppins_medium, FontWeight.SemiBold),
    Font(R.font.poppins_bold, FontWeight.Bold),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = AppFont),
        displayMedium = t.displayMedium.copy(fontFamily = AppFont),
        displaySmall = t.displaySmall.copy(fontFamily = AppFont),
        headlineLarge = t.headlineLarge.copy(fontFamily = AppFont),
        headlineMedium = t.headlineMedium.copy(fontFamily = AppFont),
        headlineSmall = t.headlineSmall.copy(fontFamily = AppFont),
        titleLarge = t.titleLarge.copy(fontFamily = AppFont),
        titleMedium = t.titleMedium.copy(fontFamily = AppFont),
        titleSmall = t.titleSmall.copy(fontFamily = AppFont),
        bodyLarge = t.bodyLarge.copy(fontFamily = AppFont),
        bodyMedium = t.bodyMedium.copy(fontFamily = AppFont),
        bodySmall = t.bodySmall.copy(fontFamily = AppFont),
        labelLarge = t.labelLarge.copy(fontFamily = AppFont),
        labelMedium = t.labelMedium.copy(fontFamily = AppFont),
        labelSmall = t.labelSmall.copy(fontFamily = AppFont),
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdbBridge.init(applicationContext)
        setContent { App() }
    }

    override fun onResume() {
        super.onResume()
        AdbBridge.refresh()
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var ratioIdx by remember { mutableIntStateOf(prefs.ratioIdx) }
    var scale by remember { mutableIntStateOf(prefs.scale) }
    var customA by remember { mutableStateOf(prefs.customA.toString()) }
    var customB by remember { mutableStateOf(prefs.customB.toString()) }
    var info by remember { mutableStateOf<DisplayController.Info?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var pairingHost by remember { mutableStateOf("") }
    var pairingPort by remember { mutableIntStateOf(0) }
    var pairingCode by remember { mutableStateOf("") }
    var pairingBusy by remember { mutableStateOf(false) }

    val status = AdbBridge.status
    val ready = status == AdbBridge.Status.READY
    val on = info?.overridden == true


    LaunchedEffect(status) {
        if (status == AdbBridge.Status.READY) DisplayController.read { info = it }
    }

    fun savePrefs() {
        prefs.ratioIdx = ratioIdx
        prefs.scale = scale
        customA.toIntOrNull()?.let { prefs.customA = it.coerceIn(1, 99) }
        customB.toIntOrNull()?.let { prefs.customB = it.coerceIn(1, 99) }
    }

    fun launchGame() {
        val i = ctx.packageManager.getLaunchIntentForPackage("com.pubg.imobile")
        if (i != null) ctx.startActivity(i) else msg = "BGMI is not installed."
    }

    fun turnOn(launch: Boolean) {
        savePrefs()
        val (a, b) = prefs.ratio()
        busy = true
        msg = ""
        DisplayController.enable(a, b, scale) {
            busy = false
            if (it == null) {
                msg = "Could not change the display. Check the connection."
            } else {
                info = it
                if (launch) launchGame()
            }
        }
    }

    fun turnOff() {
        busy = true
        msg = ""
        DisplayController.disable {
            busy = false
            if (it == null) msg = "Could not restore. Check the connection." else info = it
        }
    }

    MaterialTheme(
        typography = AppTypography,
        colorScheme = darkColorScheme(
            primary = Amber, onPrimary = Color.Black,
            background = Bg, surface = Bg, onSurface = Color.White,
            secondaryContainer = Color(0xFF3A2E0A), onSecondaryContainer = Amber,
        )
    ) {
        Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .statusBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("iPad View", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Switch your phone to an iPad-style aspect ratio for BGMI. One tap ON, one tap OFF.",
                    color = Muted, fontSize = 14.sp,
                )

                // Connection status
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    when (status) {
                                        AdbBridge.Status.READY -> Green
                                        AdbBridge.Status.NEEDS_SETUP -> Red
                                        else -> Amber
                                    }
                                )
                        )
                        Spacer(Modifier.size(10.dp))
                        Text(
                            when (status) {
                                AdbBridge.Status.READY -> "Connected"
                                AdbBridge.Status.NEEDS_SETUP -> "Not connected"
                                AdbBridge.Status.CONNECTING -> "Connecting..."
                            },
                            fontWeight = FontWeight.SemiBold, color = Color.White,
                        )
                    }
                    if (!ready) {
                        Text("1. Same Wi-Fi on phone. 2. Enable Developer options > Wireless debugging. 3. Tap Find pairing device, then open Pair device with pairing code. 4. Enter its 6-digit code below. After the first successful connection the app switches Wireless debugging ON by itself next time (Wi-Fi must be connected).", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                pairingHost = ""; pairingPort = 0; pairingCode = ""
                                AdbBridge.startPairing { host, port -> pairingHost = host; pairingPort = port }
                            }, colors = ButtonDefaults.buttonColors(containerColor = Amber)) { Text("Find pairing device") }
                            OutlinedButton(onClick = { AdbBridge.refresh() }) { Text("Connect", color = Amber) }
                        }
                        Text(if (pairingHost.isNotEmpty() && pairingPort > 0) "Pairing device found. Enter code below." else "Code entry is available. Find pairing device to detect the pairing port.", color = if (pairingHost.isNotEmpty()) Green else Muted, fontSize = 13.sp)
                        OutlinedTextField(value = pairingCode, onValueChange = { pairingCode = it.filter { ch -> ch.isDigit() }.take(6) }, label = { Text("6-digit pairing code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            pairingBusy = true
                            Thread {
                                val ok = AdbBridge.pairBlocking(pairingHost, pairingPort, pairingCode)
                                mainThread { pairingBusy = false; if (ok) { pairingHost = ""; pairingPort = 0; pairingCode = "" } }
                            }.start()
                        }, enabled = pairingHost.isNotEmpty() && pairingPort > 0 && pairingCode.length == 6 && !pairingBusy, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Amber)) {
                            Text(if (pairingBusy) "Pairing & connecting..." else "Pair & Connect")
                        }
                        OutlinedButton(onClick = {
                            try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                        }) { Text("Open Developer options", color = Amber) }
                        if (AdbBridge.pairMsg.isNotEmpty()) Text(AdbBridge.pairMsg, color = Amber, fontSize = 13.sp)
                    }
                }

                // Display info
                Panel {
                    Text("DISPLAY", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    val i = info
                    if (i == null) {
                        Text("Connect first to read the display.", color = Muted, fontSize = 14.sp)
                    } else {
                        Text("Screen: ${i.physW} x ${i.physH}", color = Color.White)
                        Text("Current: ${i.curW} x ${i.curH}", color = Color.White)
                        Text(
                            if (on) "iPad view is ON" else "iPad view is OFF",
                            color = if (on) Green else Muted, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Main toggle
                Button(
                    onClick = { if (on) turnOff() else turnOn(false) },
                    enabled = ready && !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (on) Red else Amber,
                        contentColor = if (on) Color.White else Color.Black,
                    ),
                ) {
                    Text(
                        if (busy) "Please wait..." else if (on) "TURN OFF (restore screen)" else "TURN ON iPad view",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    )
                }

                OutlinedButton(
                    onClick = { if (on) launchGame() else turnOn(true) },
                    enabled = ready && !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Amber),
                ) { Text(if (on) "Launch BGMI" else "Turn ON + launch BGMI", color = Amber, fontWeight = FontWeight.SemiBold) }

                if (msg.isNotEmpty()) Text(msg, color = Red, fontSize = 13.sp)

                // Aspect ratio
                Panel {
                    Text("ASPECT RATIO", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Prefs.PRESETS.forEachIndexed { idx, p ->
                            FilterChip(
                                selected = ratioIdx == idx,
                                onClick = { ratioIdx = idx; savePrefs() },
                                label = { Text(p.first) },
                                colors = chipColors(),
                            )
                        }
                    }
                    if (Prefs.PRESETS[ratioIdx].second == null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = customA, onValueChange = { customA = it.take(2); savePrefs() },
                                label = { Text("Wide") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            Text(":", color = Color.White, fontSize = 20.sp)
                            OutlinedTextField(
                                value = customB, onValueChange = { customB = it.take(2); savePrefs() },
                                label = { Text("Tall") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Render scale
                Panel {
                    Text("RENDER SCALE (lower = smoother FPS)", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Prefs.SCALES.forEach { s ->
                            FilterChip(
                                selected = scale == s,
                                onClick = { scale = s; savePrefs() },
                                label = { Text("$s%") },
                                colors = chipColors(),
                            )
                        }
                    }
                    Text(
                        "Changes apply the next time you turn iPad view ON. Turn it OFF and ON again to apply a new choice.",
                        color = Muted, fontSize = 12.sp,
                    )
                }

                Text(
                    "Tip: add the \"iPad View\" tile to your quick settings panel to switch ON/OFF without opening the app. " +
                        "Turn it ON before you open BGMI and OFF when you finish. " +
                        "Black bars on the sides are normal in this mode. If HUD buttons shift, adjust them once in BGMI > Settings > Customize layout.",
                    color = Muted, fontSize = 12.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    labelColor = Color.White,
    selectedContainerColor = Color(0xFF3A2E0A),
    selectedLabelColor = Amber,
)

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier =
    this.then(Modifier.horizontalScroll(rememberScrollState()))
