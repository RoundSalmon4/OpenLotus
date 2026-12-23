package com.openlotus.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.openlotus.app.ble.BleDevice
import com.openlotus.app.ble.BleManager
import com.openlotus.app.ble.BleService
import com.openlotus.app.ble.BleServiceConnection
import com.openlotus.app.color.Calibration
import com.openlotus.app.color.ColorCal
import com.openlotus.app.data.SettingsStore
import com.openlotus.app.log.AppLog
import com.openlotus.protocol.Commands
import com.openlotus.protocol.Frame
import com.openlotus.protocol.LightMode
import com.openlotus.protocol.Mode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Calendar
import kotlin.collections.mutableSetOf
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val TAG = "ui"

// The stock app spaces timer frames one second apart. Writing them back to back
// leaves only the second timer on the strip.
private const val TIMER_WRITE_GAP_MS = 1000L

private fun defaultPresetList() = listOf(
    AndroidColor.rgb(255,0,0),
    AndroidColor.rgb(0,255,0),
    AndroidColor.rgb(0,0,255),
    AndroidColor.rgb(0,255,255),
    AndroidColor.rgb(255,255,0),
    AndroidColor.rgb(160,0,255),
    AndroidColor.rgb(255,255,255),
    AndroidColor.rgb(255,160,60),
)
private fun presetsToJson(list: List<Int>): String {
    val arr = org.json.JSONArray()
    list.forEach { arr.put(it) }
    return arr.toString()
}
private fun jsonToPresets(json: String): MutableList<Int> {
    if (json.isBlank()) return defaultPresetList().toMutableList()
    return try {
        val arr = org.json.JSONArray(json)
        val list = mutableListOf<Int>()
        for (i in 0 until arr.length()) list.add(arr.getInt(i))
        if (list.isEmpty()) defaultPresetList().toMutableList() else list
    } catch (e: Exception) {
        AppLog.e(TAG, "parse presets failed ${e.message}")
        defaultPresetList().toMutableList()
    }
}

@Composable
fun OpenLotusApp() {
    val context = LocalContext.current
    val serviceConnection = remember { BleServiceConnection() }
    var ble by remember { mutableStateOf<BleManager?>(null) }
    val scope = rememberCoroutineScope()
    val store = remember { SettingsStore(context) }
    val player = remember {
        SequencePlayer { frame -> ble?.send(frame) }.apply {
            isConnected = { ble?.connectedDevice != null }
        }
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    var moreRoute by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        context.startService(Intent(context, BleService::class.java))
        context.bindService(
            Intent(context, BleService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE,
        )
    }

    LaunchedEffect(serviceConnection.binder) {
        ble = serviceConnection.binder?.getBleManager()
    }

    DisposableEffect(Unit) {
        onDispose {
            context.unbindService(serviceConnection)
        }
    }

    // One place loads the saved calibration and pushes it into ColorCal, so every
    // send and every preview, in any tab, sees the same correction.
    LaunchedEffect(Unit) {
        store.settingsFlow.collect { s ->
            val cal = Calibration(s.calRedGain, s.calGreenGain, s.calBlueGain, s.calGamma)
            if (cal != ColorCal.current) {
                AppLog.d(
                    TAG,
                    "calibration loaded r=${s.calRedGain} g=${s.calGreenGain} b=${s.calBlueGain} gamma=${s.calGamma}",
                )
                ColorCal.current = cal
            }
        }
    }

    val permissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    var permissionsGranted by remember { mutableStateOf(hasAllPermissions(context, permissions)) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        AppLog.d("permissions", "result $result")
        permissionsGranted = hasAllPermissions(context, permissions)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionsGranted = hasAllPermissions(context, permissions)
    }

    // Keep the strip's clock close to the phone without asking. It is also sent
    // on connect and whenever timers are sent; this covers a long background gap.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val manager = ble ?: return@LifecycleEventEffect
        if (manager.connectedDevice == null) return@LifecycleEventEffect
        val now = Calendar.getInstance()
        AppLog.d(TAG, "clock sync on resume")
        manager.send(
            Commands.systemTime(
                now.get(Calendar.HOUR_OF_DAY),
                now.get(Calendar.MINUTE),
                now.get(Calendar.SECOND),
                now.get(Calendar.DAY_OF_WEEK) - 1,
            )
        )
    }
    LaunchedEffect(Unit) {
        if (!permissionsGranted) {
            AppLog.d(TAG, "requesting permissions ${permissions.toList()}")
            launcher.launch(permissions)
        } else {
            AppLog.d(TAG, "permissions already held")
        }
    }

    val connectedDevice = ble?.connectedDevice
    LaunchedEffect(connectedDevice) {
        if (connectedDevice != null) {
            AppLog.d(TAG, "remembering last device ${connectedDevice.address}")
            store.setLastDevice(connectedDevice.address, connectedDevice.name)
        }
    }

    // The strip only takes one timer reliably when frames are spaced. The stock
    // app waits a second after the clock and then sends timers a second apart,
    // otherwise the second write replaces the first. Keep that spacing here or
    // the off timer (sent second) is the only one that sticks.
    LaunchedEffect(connectedDevice) {
        val manager = ble ?: return@LaunchedEffect
        if (connectedDevice == null) return@LaunchedEffect
        val s = store.settingsFlow.first()
        val now = Calendar.getInstance()
        AppLog.d(
            TAG,
            "reconnect resend timers on=${s.timerOnEnabled} off=${s.timerOffEnabled}",
        )
        manager.send(
            Commands.systemTime(
                now.get(Calendar.HOUR_OF_DAY),
                now.get(Calendar.MINUTE),
                now.get(Calendar.SECOND),
                now.get(Calendar.DAY_OF_WEEK) - 1,
            )
        )
        if (s.timerKnown) {
            delay(TIMER_WRITE_GAP_MS)
            AppLog.d(TAG, "reconnect resend on timer")
            manager.send(Commands.schedule(s.timerOnHour, s.timerOnMinute, 0, 0, weeksWithEnable(s.timerOnEnabled, s.timerOnWeeks)))
            delay(TIMER_WRITE_GAP_MS)
            AppLog.d(TAG, "reconnect resend off timer")
            manager.send(Commands.schedule(s.timerOffHour, s.timerOffMinute, 0, 1, weeksWithEnable(s.timerOffEnabled, s.timerOffWeeks)))
        } else {
            // No stored timer state, for example right after a fresh install.
            // Sending defaults here would wipe a schedule the strip still keeps.
            AppLog.d(TAG, "timer state unknown, leaving the strip schedule alone")
        }
    }

    // Push the saved state on every connect, so the strip comes back the way it
    // was left instead of resetting to whatever the strip kept. Power is only
    // forced on when the app has never set it, otherwise a first connect would
    // switch a lit strip off.
    LaunchedEffect(connectedDevice) {
        val manager = ble ?: return@LaunchedEffect
        if (connectedDevice == null) return@LaunchedEffect
        val s = store.settingsFlow.first()
        val power = if (s.powerKnown) s.powerOn else true
        AppLog.d(
            TAG,
            "connect sync power=$power known=${s.powerKnown} brightness=${s.brightness} " +
                "mode=0x%02X rgb=${s.red},${s.green},${s.blue}".format(s.modeCode),
        )
        manager.send(Commands.power(power))
        manager.send(Commands.brightness(s.brightness, LightMode.ALL))
        val effect = Mode.entries.firstOrNull { it.code == s.modeCode && solidModeColors[it] == null }
        if (effect != null) {
            manager.send(Commands.mode(effect))
        } else {
            manager.send(ColorCal.frame(s.red, s.green, s.blue))
        }
    }

    LaunchedEffect(ble, permissionsGranted) {
        if (!permissionsGranted) return@LaunchedEffect
        if (ble?.connectedDevice != null) return@LaunchedEffect
        if (ble?.userDisconnected == true) {
            AppLog.d(TAG, "auto connect skipped, user disconnected")
            return@LaunchedEffect
        }
        val saved = store.settingsFlow.first()
        if (saved.lastDeviceAddress.isNotBlank()) {
            AppLog.d(TAG, "auto connecting to saved ${saved.lastDeviceAddress}")
            ble?.connect(BleDevice(saved.lastDeviceName, saved.lastDeviceAddress))
        }
    }

    DisposableEffect(Unit) {
        AppLog.d(TAG, "app composed")
        onDispose {
            // The BLE link belongs to the foreground service now. Only stop what
            // this composable owns, so a disposed UI does not tear down timers.
            AppLog.d(TAG, "app disposed, stopping player and scan")
            player.stop()
            ble?.stopScan()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (!permissionsGranted) {
            PermissionBanner(
                onRequest = {
                    AppLog.d(TAG, "request permissions pressed")
                    launcher.launch(permissions)
                },
                onSettings = {
                    AppLog.d(TAG, "open app settings pressed")
                    openAppSettings(context)
                },
            )
        }
        if (ble == null) {
            Text(
                "Initializing BLE service...",
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            val ble = ble!!
            ConnectionBar(ble)
            Box(modifier = Modifier.weight(1f)) {
                when (tab) {
                    0 -> LightsScreen(ble, player, scope, store)
                    1 -> ColorScreen(ble, player, scope, store)
                    2 -> SequenceScreen(ble, player, scope, store)
                    3 -> TimerScreen(ble, scope, store)
                    else -> MoreScreen(ble, scope, store, moreRoute) { moreRoute = it }
                }
            }
            AppNavigationBar(tab) { index ->
                AppLog.d(TAG, "nav $index")
                tab = index
                moreRoute = 0
            }
        }
    }
}

@Composable
private fun ConnectionBar(ble: BleManager) {
    val device = ble.connectedDevice
    val dotColor = if (device != null) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(dotColor))
        val sent = ble.lastWriteSentAt
        Text(
            when {
                device == null -> ble.status
                sent == null -> "Connected to ${device.name}"
                else -> "Connected to ${device.name}, last frame sent $sent"
            },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
        )
    }
}

@Composable
private fun DeviceScreen(ble: BleManager) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Status: ${ble.status}", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { AppLog.d(TAG, "scan pressed"); ble.startScan() }) { Text("Scan") }
            OutlinedButton(onClick = { AppLog.d(TAG, "stop scan pressed"); ble.stopScan() }) { Text("Stop") }
            OutlinedButton(
                onClick = { AppLog.d(TAG, "disconnect pressed"); ble.disconnect() },
                enabled = ble.connectedDevice != null,
            ) { Text("Disconnect") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    AppLog.d(TAG, "reconnect pressed")
                    ble.reconnectLast()
                },
                enabled = ble.connectedDevice == null && ble.hasLastDevice,
            ) { Text("Reconnect last strip") }
        }
        Spacer(Modifier.height(12.dp))
        if (ble.devices.isEmpty()) {
            Text(
                "No strips found yet. Power the strip on and keep the phone close.",
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ble.devices, key = { it.address }) { device ->
                    DeviceRow(device, ble.connectedDevice?.address == device.address) {
                        AppLog.d(TAG, "connect pressed for ${device.address}")
                        ble.connect(device)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: BleDevice, connected: Boolean, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text(device.address, style = MaterialTheme.typography.bodySmall)
            }
            if (connected) {
                Text("connected", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private val sequenceSaver = listSaver<MutableList<SequenceStep>, Int>(
    save = { list -> list.flatMap { listOf(it.color, it.dwellMs.toInt()) } },
    restore = { flat ->
        flat.chunked(2)
            .filter { it.size == 2 }
            .map { SequenceStep(it[0], it[1].toLong()) }
            .toMutableStateList()
    },
)


private fun sendCal(ble: BleManager, r: Int, g: Int, b: Int) {
    val (dr, dg, db) = ColorCal.drive(r, g, b)
    ble.send(Commands.color(dr, dg, db))
}

// Solid modes are just fixed colors, so they go out through the calibrated
// color path. Sending the firmware color mode instead would skip calibration
// and leave the strip brighter and more green than the app shows.
private val solidModeColors: Map<Mode, Int> = mapOf(
    Mode.STATIC_RED to AndroidColor.rgb(255, 0, 0),
    Mode.STATIC_GREEN to AndroidColor.rgb(0, 255, 0),
    Mode.STATIC_BLUE to AndroidColor.rgb(0, 0, 255),
    Mode.STATIC_CYAN to AndroidColor.rgb(0, 255, 255),
    Mode.STATIC_YELLOW to AndroidColor.rgb(255, 255, 0),
    Mode.STATIC_PURPLE to AndroidColor.rgb(160, 0, 255),
    Mode.STATIC_WHITE to AndroidColor.rgb(255, 255, 255),
)

private fun holdText(ms: Int): String = when {
    ms < 1000 -> "$ms ms"
    ms < 60000 -> "%.1f s".format(ms / 1000f)
    else -> "%d min".format(ms / 60000)
}

// The hold slider is logarithmic so the common half second to five second
// range is usable instead of squeezed into the first pixels.
private fun holdToSlider(ms: Int): Float =
    (ln(ms.coerceIn(100, 60000) / 100.0) / ln(600.0)).toFloat().coerceIn(0f, 1f)

private fun sliderToHold(fraction: Float): Int =
    (100.0 * 600.0.pow(fraction.toDouble())).roundToInt().coerceIn(100, 60000)

@Composable
private fun LightsScreen(
    ble: BleManager,
    player: SequencePlayer,
    scope: CoroutineScope,
    store: SettingsStore,
) {
    val connected = ble.connectedDevice != null
    var brightness by rememberSaveable { mutableStateOf(60) }
    var speed by rememberSaveable { mutableStateOf(50) }
    var powerOn by rememberSaveable { mutableStateOf(false) }
    var modeCode by rememberSaveable { mutableStateOf(0) }
    var seeded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        val loaded = store.settingsFlow.first()
        brightness = loaded.brightness
        speed = loaded.speed
        // Until the switch has been touched the app has no power state of its
        // own, and the connect sync turns the strip on, so show it as on.
        powerOn = loaded.powerOn || !loaded.powerKnown
        modeCode = loaded.modeCode
        seeded = true
    }

    fun applyMode(mode: Mode) {
        player.stop()
        val solid = solidModeColors[mode]
        if (solid != null) {
            val r = AndroidColor.red(solid)
            val g = AndroidColor.green(solid)
            val b = AndroidColor.blue(solid)
            AppLog.d(TAG, "effect ${mode.name} as color")
            ble.send(ColorCal.frame(r, g, b))
            modeCode = 0
            scope.launch {
                store.setColor(r, g, b)
                store.setModeCode(0)
            }
        } else {
            AppLog.d(TAG, "effect ${mode.name} (0x%02X)".format(mode.code))
            modeCode = mode.code
            ble.send(Commands.mode(mode))
            scope.launch { store.setModeCode(mode.code) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!connected) {
            Text(
                "No strip connected. Open More, then Devices, and tap your strip.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (powerOn) "Power is on" else "Power is off",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = powerOn,
                onCheckedChange = { on ->
                    AppLog.d(TAG, "power ${if (on) "on" else "off"}")
                    powerOn = on
                    ble.send(Commands.power(on))
                    scope.launch { store.setPowerOn(on) }
                },
                enabled = connected,
            )
        }

        LabeledSlider(
            label = "Brightness $brightness%",
            value = brightness.toFloat(),
            range = 0f..100f,
            enabled = connected,
            onChange = { brightness = it.toInt() },
            onFinished = {
                AppLog.d(TAG, "brightness $brightness")
                ble.send(Commands.brightness(brightness, LightMode.ALL))
                scope.launch { store.setBrightness(brightness) }
            },
        )

        LabeledSlider(
            label = "Effect speed $speed%",
            value = speed.toFloat(),
            range = 0f..100f,
            enabled = connected,
            onChange = { speed = it.toInt() },
            onFinished = {
                AppLog.d(TAG, "speed $speed")
                ble.send(Commands.speed(speed))
                scope.launch { store.setSpeed(speed) }
            },
        )
        Text(
            "Speed only changes the animated effects. A solid color and the sequence ignore it.",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()
        Text("Effects", style = MaterialTheme.typography.titleSmall)
        Text(
            "Solid colors go through calibration. The animated effects run inside the strip " +
                "and use its own colors.",
            style = MaterialTheme.typography.bodySmall,
        )
        Mode.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { mode ->
                    val solid = solidModeColors.containsKey(mode)
                    OutlinedButton(
                        onClick = { applyMode(mode) },
                        enabled = connected,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Text(
                            if (solid) modeLabel(mode).removePrefix("Static ") else modeLabel(mode),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (modeCode != 0) {
            Mode.entries.firstOrNull { it.code == modeCode }?.let {
                Text("Running ${modeLabel(it)} on the strip.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ColorScreen(
    ble: BleManager,
    player: SequencePlayer,
    scope: CoroutineScope,
    store: SettingsStore,
) {
    val connected = ble.connectedDevice != null
    var red by rememberSaveable { mutableStateOf(255) }
    var green by rememberSaveable { mutableStateOf(80) }
    var blue by rememberSaveable { mutableStateOf(0) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var showPresetEditor by rememberSaveable { mutableStateOf(false) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    var lastSentNote by remember { mutableStateOf("") }
    var lastLiveSend by remember { mutableStateOf(0L) }
    val presetColors = remember { mutableStateListOf<Int>() }

    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        val loaded = store.settingsFlow.first()
        red = loaded.red
        green = loaded.green
        blue = loaded.blue
        presetColors.clear()
        presetColors.addAll(jsonToPresets(loaded.presetColors))
        seeded = true
    }

    fun stampSent(note: String) {
        val now = Calendar.getInstance()
        lastSentNote = "%s at %02d:%02d:%02d".format(
            note,
            now.get(Calendar.HOUR_OF_DAY),
            now.get(Calendar.MINUTE),
            now.get(Calendar.SECOND),
        )
    }

    fun pickColor(r: Int, g: Int, b: Int) {
        red = r
        green = g
        blue = b
        player.stop()
        sendCal(ble, r, g, b)
        stampSent(hex(AndroidColor.rgb(r, g, b)))
        scope.launch {
            store.setColor(r, g, b)
            store.setModeCode(0)
        }
    }

    val achieved = ColorCal.packed(red, green, blue)
    val clipped = ColorCal.clippedChannels(red, green, blue)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!connected) {
            Text(
                "No strip connected. Open More, then Devices, and tap your strip.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Text("Color", style = MaterialTheme.typography.titleSmall)
        Text(
            "This is what the strip will show. The sliders change it as you drag.",
            style = MaterialTheme.typography.bodySmall,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(Color(achieved))
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium),
        )
        Text("Hex ${hex(achieved)}", style = MaterialTheme.typography.bodySmall)

        if (clipped.isNotEmpty()) {
            Text(
                "Picked ${hex(AndroidColor.rgb(red, green, blue))}, but the strip cannot reach it: " +
                    "the ${clipped.joinToString(" and ")} channel tops out lower at this brightness. " +
                    "It will show the color above instead.",
                style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.error),
            )
        }

        OutlinedButton(
            onClick = {
                AppLog.d(TAG, "open color picker")
                showPicker = true
            },
            enabled = connected,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Pick a color")
        }
        if (lastSentNote.isNotEmpty()) {
            Text("Sent $lastSentNote", style = MaterialTheme.typography.bodySmall)
        }

        if (showPicker) {
            ColorPickerDialog(
                initialRed = red,
                initialGreen = green,
                initialBlue = blue,
                onDismiss = { showPicker = false },
                onConfirm = { r, g, b ->
                    AppLog.d(TAG, "picker color $r,$g,$b")
                    pickColor(r, g, b)
                    showPicker = false
                },
                onLive = { r, g, b ->
                    red = r
                    green = g
                    blue = b
                    if (connected) {
                        val now = System.currentTimeMillis()
                        if (now - lastLiveSend > 80L) {
                            lastLiveSend = now
                            player.stop()
                            sendCal(ble, r, g, b)
                            stampSent(hex(AndroidColor.rgb(r, g, b)))
                        }
                    }
                },
            )
        }

        HorizontalDivider()
        Text("Red, green, blue", style = MaterialTheme.typography.titleSmall)
        Text(
            "These are the values you picked, before calibration. The swatch above shows what " +
                "reaches the strip.",
            style = MaterialTheme.typography.bodySmall,
        )
        LabeledSlider("Red $red", red.toFloat(), 0f..255f, connected, { red = it.toInt() }, {
            AppLog.d(TAG, "color $red,$green,$blue")
            pickColor(red, green, blue)
        })
        LabeledSlider("Green $green", green.toFloat(), 0f..255f, connected, { green = it.toInt() }, {
            AppLog.d(TAG, "color $red,$green,$blue")
            pickColor(red, green, blue)
        })
        LabeledSlider("Blue $blue", blue.toFloat(), 0f..255f, connected, { blue = it.toInt() }, {
            AppLog.d(TAG, "color $red,$green,$blue")
            pickColor(red, green, blue)
        })

        HorizontalDivider()
        Text("Quick colors", style = MaterialTheme.typography.titleSmall)
        Text("Tap a swatch to put that color on the strip.", style = MaterialTheme.typography.bodySmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(presetColors.size) { i ->
                val argb = presetColors[i]
                val shown = ColorCal.packed(argb)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(shown))
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable {
                            AppLog.d(TAG, "preset apply ${hex(argb)}")
                            pickColor(
                                AndroidColor.red(argb),
                                AndroidColor.green(argb),
                                AndroidColor.blue(argb),
                            )
                        },
                )
            }
        }
        if (showPresetEditor) {
            PresetEditorDialog(
                presets = presetColors,
                onDismiss = { showPresetEditor = false },
                onChange = {
                    scope.launch { store.setPresetColors(presetsToJson(presetColors)) }
                },
                currentRgb = { AndroidColor.rgb(red, green, blue) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showPresetEditor = true }) {
                Text("Edit quick colors")
            }
            OutlinedButton(onClick = {
                val argb = AndroidColor.rgb(red, green, blue)
                AppLog.d(TAG, "add preset ${hex(argb)}")
                presetColors.add(argb)
                scope.launch { store.setPresetColors(presetsToJson(presetColors)) }
            }) {
                Text("Save current")
            }
        }
    }
}

@Composable
private fun SequenceScreen(
    ble: BleManager,
    player: SequencePlayer,
    scope: CoroutineScope,
    store: SettingsStore,
) {
    val connected = ble.connectedDevice != null
    var defaultDwell by rememberSaveable { mutableStateOf(800) }
    var fadeMs by rememberSaveable { mutableStateOf(0) }
    var transition by rememberSaveable { mutableStateOf(0) }
    val transitionType = Transition.entries.getOrElse(transition) { Transition.CROSSFADE }
    var selected by rememberSaveable { mutableStateOf(-1) }
    val sequence = rememberSaveable(saver = sequenceSaver) { mutableStateListOf<SequenceStep>() }
    var seeded by rememberSaveable { mutableStateOf(false) }
    var currentColor by remember { mutableStateOf(AndroidColor.rgb(255, 255, 255)) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var pickerTarget by rememberSaveable { mutableStateOf(-1) }
    val quickColors = remember { mutableStateListOf<Int>() }

    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        val loaded = store.settingsFlow.first()
        defaultDwell = loaded.dwellMs
        fadeMs = loaded.fadeMs
        transition = loaded.transition
        currentColor = AndroidColor.rgb(loaded.red, loaded.green, loaded.blue)
        quickColors.clear()
        quickColors.addAll(jsonToPresets(loaded.presetColors))
        selected = -1
        sequence.clear()
        sequence.addAll(jsonToSequence(loaded.sequenceJson).map { SequenceStep(it.first, it.second.toLong()) })
        seeded = true
    }

    // Keep the color used by Add current color in step with the Color tab.
    LaunchedEffect(Unit) {
        store.settingsFlow.collect { s ->
            currentColor = AndroidColor.rgb(s.red, s.green, s.blue)
        }
    }

    val persistSequence: () -> Unit = {
        scope.launch {
            store.setSequenceJson(sequenceToJson(sequence.map { it.color to it.dwellMs.toInt() }))
        }
    }

    // Send the touched step shortly after the last edit. Debounced rather than
    // throttled so the final value always reaches the strip, not a mid-drag one.
    fun sendSequencePreview() {
        if (!connected) return
        previewJob?.cancel()
        previewJob = scope.launch {
            delay(80)
            val step = if (selected in sequence.indices) sequence[selected] else sequence.firstOrNull()
            step?.color?.let { argb ->
                AppLog.d(TAG, "sequence preview ${hex(argb)}")
                sendCal(ble, argb.shr(16) and 0xFF, argb.shr(8) and 0xFF, argb and 0xFF)
            }
        }
    }

    fun addStep(argb: Int) {
        AppLog.d(TAG, "sequence add color ${hex(argb)}")
        sequence.add(SequenceStep(argb, defaultDwell.toLong()))
        selected = sequence.lastIndex
        persistSequence()
        sendSequencePreview()
        if (player.playing) {
            player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
        }
    }

    fun setStepColor(index: Int, argb: Int) {
        if (index !in sequence.indices) return
        AppLog.d(TAG, "sequence set color $index ${hex(argb)}")
        sequence[index] = sequence[index].copy(color = argb)
        selected = index
        persistSequence()
        sendSequencePreview()
        if (player.playing) {
            player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!connected) {
            Text(
                "No strip connected. Open More, then Devices, and tap your strip.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text("Color sequence", style = MaterialTheme.typography.titleSmall)
        Text(
            "Play colors from the phone. Hold and transition come from the app, so the sequence " +
                "pauses if the link drops.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Add a color", style = MaterialTheme.typography.bodySmall)
        if (quickColors.isEmpty()) {
            Text(
                "No quick colors saved yet. Use Pick a color below, or save swatches on the Color tab.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(quickColors.size) { i ->
                    val argb = quickColors[i]
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(ColorCal.packed(argb)))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable {
                                addStep(argb)
                            },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { addStep(currentColor) }) {
                Text("Add current color")
            }
            OutlinedButton(onClick = {
                pickerTarget = -1
                showPicker = true
            }) {
                Text("Pick a color...")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { addStep(0x000000) }) {
                Text("Add off")
            }
            OutlinedButton(
                onClick = {
                    pickerTarget = selected
                    showPicker = true
                },
                enabled = selected in sequence.indices,
            ) {
                Text("Change selected color")
            }
        }
        if (showPicker) {
            val editing = pickerTarget in sequence.indices
            val base = if (editing) sequence[pickerTarget].color else currentColor
            ColorPickerDialog(
                initialRed = AndroidColor.red(base),
                initialGreen = AndroidColor.green(base),
                initialBlue = AndroidColor.blue(base),
                onDismiss = { showPicker = false },
                onConfirm = { r, g, b ->
                    val argb = AndroidColor.rgb(r, g, b)
                    if (editing) setStepColor(pickerTarget, argb) else addStep(argb)
                    showPicker = false
                },
            )
        }
        val nowPlaying = if (player.playing) sequence.getOrNull(player.currentIndex)?.color else null
        Text(
            if (nowPlaying != null) {
                "Playing step ${player.currentIndex + 1} of ${sequence.size}, ${hex(ColorCal.packed(nowPlaying))}"
            } else {
                "Not playing"
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (sequence.isEmpty()) {
            Text("No colors yet. Add the current color from the Color tab.", style = MaterialTheme.typography.bodySmall)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(sequence.size) { index ->
                    val step = sequence[index]
                    val active = player.playing && player.currentIndex == index
                    val isSelected = selected == index
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(ColorCal.packed(step.color)))
                            .border(
                                width = when {
                                    active -> 3.dp
                                    isSelected -> 2.dp
                                    else -> 1.dp
                                },
                                color = when {
                                    active -> MaterialTheme.colorScheme.primary
                                    isSelected -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            )
                            .clickable {
                                AppLog.d(TAG, "sequence select $index ${hex(step.color)}")
                                selected = index
                            },
                    )
                }
            }
        }
        Text(
            if (selected in sequence.indices) {
                "Selected step ${selected + 1}: ${hex(ColorCal.packed(sequence[selected].color))}, " +
                    "held ${holdText(sequence[selected].dwellMs.toInt())}"
            } else {
                "No step selected"
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (selected in sequence.indices) {
                        AppLog.d(TAG, "sequence recolor $selected ${hex(currentColor)}")
                        sequence[selected] = sequence[selected].copy(color = currentColor)
                        persistSequence()
                        sendSequencePreview()
                    }
                },
                enabled = selected in sequence.indices,
            ) {
                Text("Use current color")
            }
            OutlinedButton(
                onClick = {
                    if (selected in sequence.indices) {
                        AppLog.d(TAG, "sequence remove selected $selected")
                        sequence.removeAt(selected)
                        selected = -1
                        persistSequence()
                        sendSequencePreview()
                    }
                },
                enabled = selected in sequence.indices,
            ) {
                Text("Remove")
            }
            OutlinedButton(onClick = {
                AppLog.d(TAG, "sequence clear")
                sequence.clear()
                selected = -1
                player.stop()
                persistSequence()
                sendSequencePreview()
            }) {
                Text("Clear")
            }
        }
        HorizontalDivider()
        Text("Timing", style = MaterialTheme.typography.titleSmall)
        val totalMs = sequence.sumOf { it.dwellMs }.toInt()
        Text(
            if (sequence.isEmpty()) {
                "Add colors above to build the sequence."
            } else {
                "Cycle ${holdText(totalMs)} across ${sequence.size} colors. " +
                    "Each step's hold is shown on the selected line above."
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (selected in sequence.indices) {
            val stepMs = sequence[selected].dwellMs.toInt()
            LabeledSlider(
                label = "Hold step ${selected + 1}: ${holdText(stepMs)}",
                value = holdToSlider(stepMs),
                range = 0f..1f,
                enabled = true,
                onChange = { value ->
                    sequence[selected] = sequence[selected].copy(dwellMs = sliderToHold(value).toLong())
                },
                onFinished = {
                    AppLog.d(TAG, "step $selected dwell ${sequence[selected].dwellMs}")
                    persistSequence()
                    sendSequencePreview()
                    if (player.playing) {
                        player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
                    }
                },
            )
            OutlinedButton(onClick = {
                val v = sequence[selected].dwellMs
                AppLog.d(TAG, "apply step hold $v to all")
                defaultDwell = v.toInt()
                for (i in sequence.indices) {
                    sequence[i] = sequence[i].copy(dwellMs = v)
                }
                scope.launch { store.setDwell(defaultDwell) }
                persistSequence()
                sendSequencePreview()
                if (player.playing) {
                    player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
                }
            }) {
                Text("Use this hold for every step")
            }
        }
        LabeledSlider(
            label = "Set every color to ${holdText(defaultDwell)}",
            value = holdToSlider(defaultDwell),
            range = 0f..1f,
            enabled = true,
            onChange = { value ->
                val v = sliderToHold(value)
                defaultDwell = v
                for (i in sequence.indices) {
                    sequence[i] = sequence[i].copy(dwellMs = v.toLong())
                }
            },
            onFinished = {
                AppLog.d(TAG, "default dwell $defaultDwell")
                scope.launch { store.setDwell(defaultDwell) }
                persistSequence()
                sendSequencePreview()
                if (player.playing) {
                    player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
                }
            },
        )
        Text("Transition between colors", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Transition.entries.forEach { option ->
                val selected = transitionType == option
                OutlinedButton(
                    onClick = {
                        transition = option.ordinal
                        if (option != Transition.CUT && fadeMs <= 0) {
                            fadeMs = 500
                            scope.launch { store.setFade(fadeMs) }
                        }
                        scope.launch { store.setTransition(option.ordinal) }
                        AppLog.d(TAG, "transition ${option.label} fade=$fadeMs")
                        if (player.playing) {
                            player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), option)
                        }
                    },
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    ),
                ) {
                    Text(option.label)
                }
            }
        }
        LabeledSlider(
            label = if (transitionType == Transition.CUT || fadeMs <= 0) {
                "Transition off"
            } else {
                "Transition ${holdText(fadeMs)}"
            },
            value = fadeMs.toFloat(),
            range = 0f..3000f,
            enabled = transitionType != Transition.CUT,
            onChange = { fadeMs = it.toInt() },
            onFinished = {
                AppLog.d(TAG, "transition ${transitionType.label} $fadeMs")
                scope.launch { store.setFade(fadeMs) }
                if (player.playing) {
                    player.start(scope, sequence.toList(), player.currentIndex, fadeMs.toLong(), transitionType)
                }
            },
        )
        Text(
            "Crossfade blends the two colors in linear light. Gradual moves through the hue " +
                "between them, which looks more like the strip's own gradual effects. Both are " +
                "sent from the phone, so the smoothness is limited by Bluetooth.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(
            onClick = {
                if (player.playing) {
                    AppLog.d(TAG, "sequence stop, restore ${hex(currentColor)}")
                    player.stop()
                    sendCal(
                        ble,
                        (currentColor shr 16) and 0xFF,
                        (currentColor shr 8) and 0xFF,
                        currentColor and 0xFF,
                    )
                } else {
                    AppLog.d(TAG, "sequence start, steps=${sequence.size}")
                    player.toggle(scope, sequence.toList(), 0, fadeMs.toLong(), transitionType)
                }
            },
            enabled = player.playing || (connected && sequence.isNotEmpty()),
        ) {
            Text(if (player.playing) "Stop sequence" else "Start sequence")
        }
    }
}

@Composable
private fun MoreScreen(
    ble: BleManager,
    scope: CoroutineScope,
    store: SettingsStore,
    route: Int,
    onRoute: (Int) -> Unit,
) {
    if (route == 0) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("More", style = MaterialTheme.typography.titleSmall)
            MoreRow("Devices", "Scan, connect, disconnect") { onRoute(1) }
            MoreRow("Strip clock", "Timers need the strip's own clock") { onRoute(2) }
            MoreRow("Color correction", "Make the strip match what you pick") { onRoute(3) }
            MoreRow("Backup and restore", "Export or import your settings") { onRoute(5) }
            MoreRow("Two-channel test", "Check if the receiver has two outputs") { onRoute(6) }
            MoreRow("Log", "Every frame the app sent") { onRoute(4) }
            HorizontalDivider()
            Text("Status: ${ble.status}", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val title = when (route) {
        1 -> "Devices"
        2 -> "Strip clock"
        3 -> "Color correction"
        5 -> "Backup and restore"
        6 -> "Two-channel test"
        else -> "Log"
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { onRoute(0) }) { Text("Back") }
            Text(title, style = MaterialTheme.typography.titleSmall)
        }
        Box(modifier = Modifier.weight(1f)) {
            when (route) {
                1 -> DeviceScreen(ble)
                2 -> ClockScreen(ble)
                3 -> CalibrateScreen(ble, scope, store)
                5 -> BackupScreen(scope, store)
                6 -> TwoChannelTestScreen(ble)
                else -> LogScreen()
            }
        }
    }
}

@Composable
private fun MoreRow(title: String, subtitle: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TwoChannelTestScreen(ble: BleManager) {
    val connected = ble.connectedDevice != null
    var note by remember { mutableStateOf("") }

    fun sendTwo(first: Triple<Int, Int, Int>, second: Triple<Int, Int, Int>) {
        val f1 = Commands.colorForLamp(first.first, first.second, first.third, 1)
        val f2 = Commands.colorForLamp(second.first, second.second, second.third, 2)
        AppLog.d(TAG, "two channel test lamp1=${Frame.hex(f1)} lamp2=${Frame.hex(f2)}")
        ble.send(f1)
        ble.send(f2)
        note = "Sent lamp 1 and lamp 2. Look at both strips."
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Two-channel test", style = MaterialTheme.typography.titleSmall)
        Text(
            "The stock app can address two lamps by appending a selector byte to the color frame. " +
                "That only separates the strips if they are wired to two outputs. If both are on " +
                "the same output they share the signal and will always match.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(
            onClick = { sendTwo(Triple(255, 0, 0), Triple(0, 255, 0)) },
            enabled = connected,
        ) {
            Text("Lamp 1 red, lamp 2 green")
        }
        Button(
            onClick = { sendTwo(Triple(0, 255, 0), Triple(255, 0, 0)) },
            enabled = connected,
        ) {
            Text("Lamp 1 green, lamp 2 red")
        }
        OutlinedButton(
            onClick = {
                val frame = Commands.colorForLamp(255, 255, 255, 3)
                AppLog.d(TAG, "two channel test both=${Frame.hex(frame)}")
                ble.send(frame)
                note = "Sent white to both."
            },
            enabled = connected,
        ) {
            Text("Both white")
        }
        if (note.isNotEmpty()) {
            Text(note, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Each press logs the exact frame in the Log tab. If both strips show the same color, " +
                "the receiver has one output and a second controller is needed for different colors.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun BackupScreen(scope: CoroutineScope, store: SettingsStore) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val json = store.exportJson()
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                note = "Exported settings to the selected file."
                AppLog.d(TAG, "settings exported")
            } catch (e: Exception) {
                note = "Export failed: ${e.message}"
                AppLog.e(TAG, "settings export failed", e)
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    .orEmpty()
                store.importJson(text)
                note = "Imported. Restart the app so every screen reloads the new values."
                AppLog.d(TAG, "settings imported")
            } catch (e: Exception) {
                note = "Import failed: ${e.message}"
                AppLog.e(TAG, "settings import failed", e)
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Backup and restore", style = MaterialTheme.typography.titleSmall)
        Text(
            "Exports colors, quick colors, sequence, timers and calibration to a JSON file. " +
                "The strip keeps its own timer schedule, this backs up what the app knows. " +
                "Use it before reinstalling a debug build, which can wipe app data.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { exportLauncher.launch("openlotus-settings.json") }) {
            Text("Export settings")
        }
        Button(onClick = { importLauncher.launch(arrayOf("application/json")) }) {
            Text("Import settings")
        }
        if (note.isNotEmpty()) {
            Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ClockScreen(ble: BleManager) {
    val connected = ble.connectedDevice != null
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "The strip runs its own clock. It is set automatically when the app connects, when the " +
                "app comes back to the foreground, and whenever you send timers. You should not need " +
                "this button.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Use it if the timer fired at the wrong time after the phone's clock changed or the " +
                "strip sat unplugged.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(
            onClick = {
                val current = Calendar.getInstance()
                val weekday = current.get(Calendar.DAY_OF_WEEK) - 1
                AppLog.d(TAG, "sync clock pressed, weekday $weekday")
                ble.send(
                    Commands.systemTime(
                        current.get(Calendar.HOUR_OF_DAY),
                        current.get(Calendar.MINUTE),
                        current.get(Calendar.SECOND),
                        weekday,
                    )
                )
            },
            enabled = connected,
        ) {
            Text("Send the phone's time now")
        }
        ble.lastWriteSentAt?.let {
            Text("Last frame sent at $it", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AppNavigationBar(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Lights", "Color", "Sequence", "Timers", "More")
    // The shell already pads for the system bars, so the bar itself must not.
    NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
        labels.forEachIndexed { index, label ->
            NavigationBarItem(
                selected = selected == index,
                onClick = { onSelect(index) },
                icon = { Text(label.take(1), style = MaterialTheme.typography.titleSmall) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}


@Composable
private fun LogScreen() {
    val listState = rememberLazyListState()
    val count = AppLog.lines.size
    LaunchedEffect(count) {
        if (count > 0) {
            listState.scrollToItem(count - 1)
        }
    }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                AppLog.d(TAG, "log cleared")
                AppLog.clear()
            }) { Text("Clear") }
            Text("$count lines kept, logcat has everything", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(AppLog.lines) { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
    steps: Int = 0,
) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value,
            onValueChange = {
                onChange(it)
            },
            onValueChangeFinished = {
                AppLog.t(TAG, "slider $label finished")
                onFinished()
            },
            valueRange = range,
            steps = steps,
            enabled = enabled,
        )
    }
}

@Composable
private fun PresetEditorDialog(
    presets: MutableList<Int>,
    onDismiss: () -> Unit,
    onChange: () -> Unit,
    currentRgb: () -> Int,
) {
    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Edit presets", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Presets are the quick swatches under the sequence. They only change the list here.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (presets.isEmpty()) {
                    Text("No presets yet", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                        items(presets.size) { i ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color(presets[i]))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                )
                                Text(hex(presets[i]), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = {
                                    val argb = currentRgb()
                                    AppLog.d(TAG, "preset $i replace ${hex(argb)}")
                                    presets[i] = argb
                                    onChange()
                                }) {
                                    Text("Set current")
                                }
                                OutlinedButton(onClick = {
                                    AppLog.d(TAG, "preset $i remove")
                                    presets.removeAt(i)
                                    onChange()
                                }) {
                                    Text("Remove")
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val argb = currentRgb()
                        AppLog.d(TAG, "preset add ${hex(argb)}")
                        presets.add(argb)
                        onChange()
                    }) {
                        Text("Add current color")
                    }
                    Button(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun ColorPickerDialog(
    initialRed: Int,
    initialGreen: Int,
    initialBlue: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int, Int) -> Unit,
    onLive: ((Int,Int,Int)->Unit)? = null,
) {
    val initial = remember {
        FloatArray(3).also { AndroidColor.colorToHSV(AndroidColor.rgb(initialRed, initialGreen, initialBlue), it) }
    }
    var hue by remember { mutableStateOf(initial[0]) }
    var saturation by remember { mutableStateOf(initial[1]) }
    var value by remember { mutableStateOf(initial[2]) }
    val rgb = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))

    Dialog(onDismissRequest = onDismiss) {
        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Pick a color", style = MaterialTheme.typography.titleSmall)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(Color(rgb))
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        hex(rgb),
                        color = if (AndroidColor.red(rgb) + AndroidColor.green(rgb) + AndroidColor.blue(rgb) > 380) Color.Black else Color.White,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                LabeledSlider(
                    label = "Hue ${hue.roundToInt()} degrees",
                    value = hue,
                    range = 0f..360f,
                    enabled = true,
                    onChange = {
                        hue = it
                        onLive?.invoke(
                            AndroidColor.red(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                            AndroidColor.green(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                            AndroidColor.blue(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                        )
                    },
                    onFinished = {},
                )
                LabeledSlider(
                    label = "Saturation ${(saturation * 100).roundToInt()}%",
                    value = saturation,
                    range = 0f..1f,
                    enabled = true,
                    onChange = {
                        saturation = it
                        onLive?.invoke(
                            AndroidColor.red(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                            AndroidColor.green(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                            AndroidColor.blue(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))),
                        )
                    },
                    onFinished = {},
                )
                LabeledSlider(
                    label = "Value ${(value * 100).roundToInt()}%",
                    value = value,
                    range = 0f..1f,
                    enabled = true,
                    onChange = {
                        value = it
                        val nr = AndroidColor.red(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
                        val ng = AndroidColor.green(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
                        val nb = AndroidColor.blue(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
                        onLive?.invoke(nr, ng, nb)
                    },
                    onFinished = {},
                )
                Text(
                    "Drag the sliders to change the color. The strip updates as you go.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        onClick = {
                            onConfirm(
                                AndroidColor.red(rgb),
                                AndroidColor.green(rgb),
                                AndroidColor.blue(rgb),
                            )
                        },
                    ) { Text("Use color") }
                }
            }
        }
    }
}

@Composable
private fun CalibrateScreen(ble: BleManager, scope: CoroutineScope, store: SettingsStore) {
    val connected = ble.connectedDevice != null
    var redGain by rememberSaveable { mutableStateOf(1f) }
    var greenGain by rememberSaveable { mutableStateOf(1f) }
    var blueGain by rememberSaveable { mutableStateOf(1f) }
    var gamma by rememberSaveable { mutableStateOf(1f) }
    var stage by rememberSaveable { mutableStateOf(0) }
    var patchIndex by rememberSaveable { mutableStateOf(0) }
    var previewOnStrip by rememberSaveable { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    // The calibration that is actually stored, so leaving the tab can undo a
    // preview without racing the save that may still be landing.
    var savedCal by remember { mutableStateOf(Calibration()) }
    // Track which patches the user has confirmed as matching
    var confirmedPatches by rememberSaveable { mutableStateOf(mutableSetOf<Int>()) }
    // Step 2 test level. Some strips have a dim floor that cannot reach 64, so
    // the user can pick a brighter gray instead of being stuck.
    var dimLevel by rememberSaveable { mutableStateOf(64) }

    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        val loaded = store.settingsFlow.first()
        redGain = loaded.calRedGain
        greenGain = loaded.calGreenGain
        blueGain = loaded.calBlueGain
        gamma = loaded.calGamma
        savedCal = Calibration(loaded.calRedGain, loaded.calGreenGain, loaded.calBlueGain, loaded.calGamma)
        AppLog.d(
            TAG,
            "cal loaded from store r=${loaded.calRedGain} g=${loaded.calGreenGain} b=${loaded.calBlueGain} gamma=${loaded.calGamma}",
        )
        seeded = true
    }

    // Patch definitions for calibration wizard
    @Suppress("UNUSED_PARAMETER")
    data class CalibrationPatch(
        val name: String,
        val target: Triple<Int, Int, Int>,
        val hint: String,
    )

    // Patch definitions: the color the strip should produce and what to change
    // when it does not match. Warm white and amber are here because they are
    // the colors that exposed the old gain direction.
    val patches = listOf(
        CalibrationPatch("White", Triple(255, 255, 255), "Raise a channel that looks too strong, lower one that is missing."),
        CalibrationPatch("Gray", Triple(128, 128, 128), "Adjust gamma in step 2 if only the dim end is off."),
        CalibrationPatch("Warm white", Triple(255, 190, 120), "Too green: raise green. Too pink: raise blue."),
        CalibrationPatch("Amber", Triple(255, 128, 0), "Too yellow: raise green. Too red: raise blue."),
        CalibrationPatch("Red", Triple(255, 0, 0), "Too orange: raise green. Too pink: raise blue."),
        CalibrationPatch("Green", Triple(0, 255, 0), "Too yellow: raise red. Too cyan: raise blue."),
        CalibrationPatch("Blue", Triple(0, 0, 255), "Too cyan: raise red. Too purple: raise green."),
        CalibrationPatch("Yellow", Triple(255, 255, 0), "Too green: raise red. Too orange: raise blue."),
        CalibrationPatch("Cyan", Triple(0, 255, 255), "Too green: raise red. Too blue: raise green."),
        CalibrationPatch("Magenta", Triple(255, 0, 255), "Too red: raise green. Too blue: raise red."),
        CalibrationPatch("Orange", Triple(255, 128, 0), "Too yellow: raise blue. Too red: raise green."),
    )

    // Current target color based on stage
    val target: Triple<Int, Int, Int> = when (stage) {
        0 -> Triple(255, 255, 255)
        1 -> Triple(dimLevel, dimLevel, dimLevel)
        2 -> patches[patchIndex.coerceIn(0, patches.lastIndex)].target
        else -> Triple(255, 255, 255)
    }

    // Current patch hint (for step 3)
    val currentPatchHint: String = when (stage) {
        2 -> patches[patchIndex.coerceIn(0, patches.lastIndex)].hint
        else -> ""
    }

    // Current patch name (for step 3)
    val currentPatchName: String = when (stage) {
        2 -> patches[patchIndex.coerceIn(0, patches.lastIndex)].name
        else -> ""
    }

    // Whether current patch is confirmed
    val isCurrentPatchConfirmed: Boolean = confirmedPatches.contains(patchIndex)

    fun applyCal() {
        ColorCal.current = Calibration(redGain, greenGain, blueGain, gamma)
    }

    fun sendTarget() {
        if (!previewOnStrip) return
        applyCal()
        val (r, g, b) = target
        val frame = ColorCal.frame(r, g, b)
        AppLog.d(
            TAG,
            "cal send frame=${Frame.hex(frame)} cal=${ColorCal.current} " +
                "target=#${hex(AndroidColor.rgb(r, g, b))} " +
                "drive=#${hex(ColorCal.drivePacked(r, g, b))} " +
                "achieved=#${hex(ColorCal.packed(r, g, b))}",
        )
        if (connected) ble.send(frame)
    }

    fun restoreSavedColor() {
        ColorCal.current = savedCal
        scope.launch {
            val s = store.settingsFlow.first()
            if (ble.connectedDevice != null) {
                ble.send(ColorCal.frame(s.red, s.green, s.blue))
                AppLog.d(TAG, "cal preview off, restored color ${s.red},${s.green},${s.blue}")
            }
        }
    }

    // Only push a patch to the strip while the user asked for it. Entering the
    // tab used to send white and leave the strip white.
    LaunchedEffect(stage, patchIndex, connected, previewOnStrip) {
        if (connected && previewOnStrip) sendTarget()
    }

    DisposableEffect(Unit) {
        onDispose {
            if (previewOnStrip) restoreSavedColor()
        }
    }

    // Stepper labels
    val stepLabels = listOf("White Balance", "Gamma / Dim", "Color Check")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!connected) {
            Text("Connect to a strip first.", style = MaterialTheme.typography.bodyMedium)
        }

        // Progress stepper
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            stepLabels.forEachIndexed { index, label ->
                val isCurrent = stage == index
                val isDone = stage > index || (stage == 3 && index < 3)
                val color = if (isDone) MaterialTheme.colorScheme.primary
                else if (isCurrent) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.outline
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = if (isDone || isCurrent) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall.copy(color = color),
                        textAlign = TextAlign.Center,
                    )
                }
                if (index < stepLabels.lastIndex) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.dp)
                            .background(if (stage > index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                            .padding(top = 10.dp),
                    )
                }
            }
        }

        HorizontalDivider()

        Text("Calibrate the strip", style = MaterialTheme.typography.titleSmall)
        Text(
            "The strip's red, green and blue are not even, so the same numbers look different on it. " +
                "You tune that once by eye here, and from then on the app works backwards from the " +
                "color you pick. Whatever color you pick, including warm white, is what the strip is " +
                "asked to produce.",
            style = MaterialTheme.typography.bodySmall,
        )

        Text(
            "For the cleanest result, set Brightness to 100% on the Lights tab first. Calibration " +
                "stores channel strengths, brightness is applied separately.",
            style = MaterialTheme.typography.bodySmall,
        )

        Text(
            "If your calibration was saved by an older version it was reset to neutral, because the " +
                "old numbers pointed the wrong way. Running the steps once fixes it.",
            style = MaterialTheme.typography.bodySmall,
        )

        // Reference swatch (target color on phone screen)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(MaterialTheme.shapes.small)
                .background(Color(AndroidColor.rgb(target.first, target.second, target.third)))
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Match the light to this",
                color = if (target.first + target.second + target.third > 380) Color.Black else Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }

        // What the strip will actually produce for the patch, after clipping.
        val localCal = Calibration(redGain, greenGain, blueGain, gamma)
        val achieved = AndroidColor.rgb(
            localCal.achieved(target.first, localCal.redGain),
            localCal.achieved(target.second, localCal.greenGain),
            localCal.achieved(target.third, localCal.blueGain),
        )
        val clipped = listOf("red", "green", "blue").filterIndexed { i, _ ->
            val value = listOf(target.first, target.second, target.third)[i]
            val gain = listOf(redGain, greenGain, blueGain)[i]
            localCal.isClipped(value, gain)
        }
        Text(
            "The strip will show ${hex(achieved)} for this patch." +
                if (clipped.isEmpty()) "" else
                    " It cannot reach the ${clipped.joinToString(" and ")} value here, so that part is capped.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (previewOnStrip) {
            OutlinedButton(
                onClick = {
                    previewOnStrip = false
                    AppLog.d(TAG, "cal preview on strip false")
                    restoreSavedColor()
                },
                enabled = connected,
            ) {
                Text("Stop following on the strip")
            }
            Text(
                "Slider changes are sent live. Leaving this tab restores your saved color.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Button(
                onClick = {
                    previewOnStrip = true
                    AppLog.d(TAG, "cal preview on strip true")
                    sendTarget()
                },
                enabled = connected,
            ) {
                Text("Send this color to the strip")
            }
            Text(
                "Sends the color shown above so you can compare it with the light. After that, " +
                    "slider changes follow live until you stop.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    applyCal()
                    savedCal = ColorCal.current
                    AppLog.d(TAG, "save calibration r=$redGain g=$greenGain b=$blueGain gamma=$gamma")
                    scope.launch { store.setCalibration(redGain, greenGain, blueGain, gamma) }
                    stage = 3
                },
                enabled = connected,
            ) { Text("Save calibration") }
            OutlinedButton(
                onClick = {
                    AppLog.d(TAG, "cal reset all")
                    redGain = 1f
                    greenGain = 1f
                    blueGain = 1f
                    gamma = 1f
                    confirmedPatches.clear()
                    applyCal()
                    sendTarget()
                },
            ) { Text("Reset to neutral") }
        }
        Text(
            "Save works from any step. The color check below is a checklist, not a gate.",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()

        when (stage) {
            0 -> { // Step 1: White Balance
                Text("Step 1 of 3: White balance", style = MaterialTheme.typography.titleSmall)
                Text(
                    "A channel that looks too strong is raised here: the app then sends it less. " +
                        "Press Send this color to the strip above, then move one slider at a time.",
                    style = MaterialTheme.typography.bodySmall,
                )

                // Red gain slider
                LabeledSlider(
                    label = "Red strength ${"%.2f".format(redGain)} (raise if the white looks pink)",
                    value = redGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        redGain = it
                        AppLog.d(TAG, "cal slider redGain=$redGain")
                    },
                    onFinished = { sendTarget() },
                )
                // Green gain slider
                LabeledSlider(
                    label = "Green strength ${"%.2f".format(greenGain)} (raise if the white looks green, the usual fix)",
                    value = greenGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        greenGain = it
                        AppLog.d(TAG, "cal slider greenGain=$greenGain")
                    },
                    onFinished = { sendTarget() },
                )
                // Blue gain slider
                LabeledSlider(
                    label = "Blue strength ${"%.2f".format(blueGain)} (raise if the white looks blue or cold)",
                    value = blueGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        blueGain = it
                        AppLog.d(TAG, "cal slider blueGain=$blueGain")
                    },
                    onFinished = { sendTarget() },
                )

                Text(
                    "If one channel cannot be balanced out, the closest white is fine. You can run " +
                        "calibration again later without breaking anything.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        AppLog.d(TAG, "cal reset gains")
                        redGain = 1f; greenGain = 1f; blueGain = 1f
                        applyCal()
                        sendTarget()
                    }) { Text("Reset gains to 1.00") }
                    Button(
                        onClick = { AppLog.d(TAG, "cal to step 2"); stage = 1 },
                        enabled = connected,
                    ) { Text("White looks neutral") }
                }
            }

            1 -> { // Step 2: Gamma / Dim Level
                Text("Step 2 of 3: Dim curve", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Match the dim patch on screen to the light. Press Send this color to the strip " +
                        "above to put the gray on the light. If the strip cannot go that dim, or the " +
                        "tint will not clear, pick a brighter test level or accept the closest match " +
                        "and continue.",
                    style = MaterialTheme.typography.bodySmall,
                )

                Text("Test level", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(64, 96, 128, 160).forEach { level ->
                        OutlinedButton(
                            onClick = {
                                AppLog.d(TAG, "cal dim level $level")
                                dimLevel = level
                                sendTarget()
                            },
                            enabled = connected,
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (dimLevel == level) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            ),
                        ) {
                            Text("$level")
                        }
                    }
                }

                LabeledSlider(
                    label = "Gamma ${"%.2f".format(gamma)} (1.00 sends values straight)",
                    value = gamma,
                    range = Calibration.MIN_GAMMA..Calibration.MAX_GAMMA,
                    enabled = connected,
                    onChange = {
                        gamma = it
                        AppLog.d(TAG, "cal slider gamma=$gamma")
                    },
                    onFinished = { sendTarget() },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        AppLog.d(TAG, "cal reset gamma")
                        gamma = 1f
                        applyCal()
                        sendTarget()
                    }) { Text("Reset gamma to 1.00") }
                    OutlinedButton(onClick = { AppLog.d(TAG, "cal back to step 1"); stage = 0 }) {
                        Text("Back")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { AppLog.d(TAG, "cal to step 3"); patchIndex = 0; stage = 2 },
                        enabled = connected,
                    ) { Text("Gray matches") }
                    OutlinedButton(
                        onClick = {
                            AppLog.d(TAG, "cal accept closest dim")
                            patchIndex = 0
                            stage = 2
                        },
                        enabled = connected,
                    ) { Text("Use closest match") }
                }
            }

            2 -> { // Step 3: Color verification
                Text("Step 3 of 3: Color check", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Step through these patches. Use Send this color to the strip above, then Next to " +
                        "load the next patch and send it. Adjusting a strength here is the same value " +
                        "as step 1, so a change also fixes the others.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "If the strip cannot reach a patch, accept the closest and move on. You can redo " +
                        "this at any time, and saving never requires every patch to match.",
                    style = MaterialTheme.typography.bodySmall,
                )

                Text(
                    "Patch ${patchIndex + 1} of ${patches.size}: $currentPatchName",
                    style = MaterialTheme.typography.titleSmall,
                )

                // Patch hint
                if (currentPatchHint.isNotBlank()) {
                    Text(
                        "Hint: $currentPatchHint",
                        style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.secondary),
                    )
                }

                // Navigation
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { patchIndex = (patchIndex - 1 + patches.size) % patches.size },
                        enabled = patchIndex > 0,
                    ) { Text("Previous") }
                    if (patchIndex < patches.lastIndex) {
                        OutlinedButton(
                            onClick = { patchIndex += 1 },
                        ) { Text("Next") }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            AppLog.d(TAG, "cal patch $patchIndex confirmed")
                            confirmedPatches.add(patchIndex)
                            if (patchIndex < patches.lastIndex) patchIndex += 1
                        },
                        enabled = connected,
                        colors = if (isCurrentPatchConfirmed)
                            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        else ButtonDefaults.buttonColors(),
                    ) {
                        Text(if (isCurrentPatchConfirmed) "Matches, confirmed" else "This matches")
                    }
                    OutlinedButton(
                        onClick = { AppLog.d(TAG, "cal back to white"); stage = 0 },
                    ) { Text("Back to white") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            AppLog.d(TAG, "cal accept closest patch $patchIndex")
                            confirmedPatches.add(patchIndex)
                            if (patchIndex < patches.lastIndex) patchIndex += 1
                        },
                        enabled = connected,
                    ) { Text("Closest possible") }
                }

                LabeledSlider(
                    label = "Red strength ${"%.2f".format(redGain)}",
                    value = redGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        redGain = it
                        AppLog.d(TAG, "cal slider redGain=$redGain")
                    },
                    onFinished = { sendTarget() },
                )
                LabeledSlider(
                    label = "Green strength ${"%.2f".format(greenGain)}",
                    value = greenGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        greenGain = it
                        AppLog.d(TAG, "cal slider greenGain=$greenGain")
                    },
                    onFinished = { sendTarget() },
                )
                LabeledSlider(
                    label = "Blue strength ${"%.2f".format(blueGain)}",
                    value = blueGain,
                    range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                    enabled = connected,
                    onChange = {
                        blueGain = it
                        AppLog.d(TAG, "cal slider blueGain=$blueGain")
                    },
                    onFinished = { sendTarget() },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { AppLog.d(TAG, "cal reset step 3"); confirmedPatches.clear() }) {
                        Text("Clear ${confirmedPatches.size} of ${patches.size} confirmed")
                    }
                }
            }

            else -> { // stage == 3: Saved
                Text("Saved", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Done. Every color you pick, every quick color and the whole sequence are sent " +
                        "through this correction, so what you pick is what the strip shows.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = {
                    AppLog.d(TAG, "cal run again")
                    stage = 0
                    patchIndex = 0
                    confirmedPatches.clear()
                }) {
                    Text("Run calibration again")
                }
            }
        }

        // Manual sliders (collapsible, always available)
        OutlinedButton(onClick = {
            AppLog.d(TAG, "cal advanced toggle $showAdvanced")
            showAdvanced = !showAdvanced
        }) {
            Text(if (showAdvanced) "Hide manual sliders" else "Show manual sliders")
        }
        if (showAdvanced) {
            Text(
                "Same values as the steps above, in one place. Raise a channel when the strip shows " +
                    "too much of it, because a raised strength means less of that channel is sent. " +
                    "Gamma shapes the dim end only.",
                style = MaterialTheme.typography.bodySmall,
            )
            LabeledSlider(
                label = "Red strength ${"%.2f".format(redGain)}",
                value = redGain,
                range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                enabled = true,
                onChange = {
                    redGain = it
                    AppLog.d(TAG, "cal slider redGain=$redGain")
                },
                onFinished = { sendTarget() },
            )
            LabeledSlider(
                label = "Green strength ${"%.2f".format(greenGain)}",
                value = greenGain,
                range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                enabled = true,
                onChange = {
                    greenGain = it
                    AppLog.d(TAG, "cal slider greenGain=$greenGain")
                },
                onFinished = { sendTarget() },
            )
            LabeledSlider(
                label = "Blue strength ${"%.2f".format(blueGain)}",
                value = blueGain,
                range = Calibration.MIN_GAIN..Calibration.MAX_GAIN,
                enabled = true,
                onChange = {
                    blueGain = it
                    AppLog.d(TAG, "cal slider blueGain=$blueGain")
                },
                onFinished = { sendTarget() },
            )
            LabeledSlider(
                label = "Gamma ${"%.2f".format(gamma)}",
                value = gamma,
                range = Calibration.MIN_GAMMA..Calibration.MAX_GAMMA,
                enabled = true,
                onChange = {
                    gamma = it
                    AppLog.d(TAG, "cal slider gamma=$gamma")
                },
                onFinished = { sendTarget() },
            )
            OutlinedButton(onClick = {
                AppLog.d(TAG, "cal reset all manual")
                redGain = 1f
                greenGain = 1f
                blueGain = 1f
                gamma = 1f
                confirmedPatches.clear()
                applyCal()
                sendTarget()
            }) {
                Text("Reset every value to neutral")
            }
        }

        val currentCal = Calibration(redGain, greenGain, blueGain, gamma)
        Text(
            "Current: red ${"%.2f".format(redGain)} green ${"%.2f".format(greenGain)} " +
                "blue ${"%.2f".format(blueGain)} gamma ${"%.2f".format(gamma)}. " +
                "Top reachable value: red ${currentCal.ceiling(redGain)}, " +
                "green ${currentCal.ceiling(greenGain)}, blue ${currentCal.ceiling(blueGain)}.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private val weekdayLabels = listOf("M", "T", "W", "T", "F", "S", "S")
@Composable
private fun TimerScreen(ble: BleManager, scope: CoroutineScope, store: SettingsStore) {
    val connected = ble.connectedDevice != null
    var onEnabled by rememberSaveable { mutableStateOf(false) }
    var onHour by rememberSaveable { mutableStateOf(8) }
    var onMinute by rememberSaveable { mutableStateOf(0) }
    var onWeeks by rememberSaveable { mutableStateOf(0x7F) }
    var offEnabled by rememberSaveable { mutableStateOf(false) }
    var offHour by rememberSaveable { mutableStateOf(23) }
    var offMinute by rememberSaveable { mutableStateOf(0) }
    var offWeeks by rememberSaveable { mutableStateOf(0x7F) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    var timerJob by remember { mutableStateOf<Job?>(null) }
    var lastSentAt by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        if (seeded) return@LaunchedEffect
        val loaded = store.settingsFlow.first()
        onEnabled = loaded.timerOnEnabled
        onHour = loaded.timerOnHour
        onMinute = loaded.timerOnMinute
        // An empty day set means an off timer on the strip, so show every day.
        onWeeks = loaded.timerOnWeeks.takeIf { (it and 0x7F) != 0 } ?: 0x7F
        offEnabled = loaded.timerOffEnabled
        offHour = loaded.timerOffHour
        offMinute = loaded.timerOffMinute
        offWeeks = loaded.timerOffWeeks.takeIf { (it and 0x7F) != 0 } ?: 0x7F
        seeded = true
    }

    fun stampSent() {
        val now = Calendar.getInstance()
        lastSentAt = "%02d:%02d:%02d".format(
            now.get(Calendar.HOUR_OF_DAY),
            now.get(Calendar.MINUTE),
            now.get(Calendar.SECOND),
        )
    }

    // Reconnect resend now lives in OpenLotusApp so it runs on every tab.

    // Send the timer frames shortly after the last change. Debounced rather than
    // throttled so the final slider value always lands. The clock is sent on
    // connect, on foreground and from the button, not on every slider tick.
    // Timers are spaced one second apart like the stock app, otherwise the
    // strip keeps only the last one (the off timer) and the on timer is lost.
    fun sendTimers() {
        if (!connected) return
        timerJob?.cancel()
        timerJob = scope.launch {
            delay(120)
            AppLog.d(
                TAG,
                "timer preview on=$onEnabled $onHour:$onMinute w=$onWeeks off=$offEnabled $offHour:$offMinute w=$offWeeks",
            )
            // Send both every time. A disabled timer must reach the strip too,
            // otherwise toggling it off would leave the old enabled timer there.
            ble.send(Commands.schedule(onHour, onMinute, 0, 0, weeksWithEnable(onEnabled, onWeeks)))
            delay(TIMER_WRITE_GAP_MS)
            ble.send(Commands.schedule(offHour, offMinute, 0, 1, weeksWithEnable(offEnabled, offWeeks)))
            stampSent()
        }
    }

    // Store writes happen when a drag ends, not on every tick, so a slider drag
    // does not queue a burst of DataStore writes.
    fun persistTimer(on: Boolean) {
        scope.launch {
            if (on) {
                store.setTimer(on = true, enabled = onEnabled, hour = onHour, minute = onMinute, weeks = onWeeks)
            } else {
                store.setTimer(on = false, enabled = offEnabled, hour = offHour, minute = offMinute, weeks = offWeeks)
            }
        }
    }

    // Rewrite one timer and read it back. Making it the last write means the
    // readback is about this timer, which the strip only returns one at a time.
    fun verifyTimer(on: Boolean) {
        if (!connected) return
        // A queued timer change could write right after this check and confuse
        // the readback, so cancel it and verify the current values.
        timerJob?.cancel()
        val hour = if (on) onHour else offHour
        val minute = if (on) onMinute else offMinute
        val enabled = if (on) onEnabled else offEnabled
        val weeks = if (on) onWeeks else offWeeks
        AppLog.d(TAG, "verify timer ${if (on) "on" else "off"} $hour:$minute")
        ble.send(Commands.schedule(hour, minute, 0, if (on) 0 else 1, weeksWithEnable(enabled, weeks)))
        stampSent()
        persistTimer(on)
        scope.launch {
            // The read can land while the write is still in flight, so try twice.
            repeat(2) {
                delay(700)
                ble.readState()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!connected) {
            Text("Connect to a strip first.", style = MaterialTheme.typography.bodyMedium)
        }
        Text("Timer", style = MaterialTheme.typography.titleSmall)
        Text(
            "The strip keeps and runs these two times itself, so they still fire when the phone is away. " +
                "Pick your days, then send once. The clock is set automatically when the app connects or " +
                "comes back to the foreground, and whenever you send timers.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Changing color or mode does not clear the timers. They only switch power on and off, " +
                "they do not restore a color.",
            style = MaterialTheme.typography.bodySmall,
        )
        TimerEditor(
            title = "Turn on at",
            enabled = onEnabled,
            onEnabledChange = { on ->
                onEnabled = on
                if (on && (onWeeks and 0x7F) == 0) onWeeks = 0x7F
                persistTimer(true)
                if (connected) sendTimers()
            },
            hour = onHour,
            onHourChange = { onHour = it; if (connected) sendTimers() },
            minute = onMinute,
            onMinuteChange = { onMinute = it; if (connected) sendTimers() },
            weeks = onWeeks,
            onWeeksChange = { w ->
                onWeeks = if (onEnabled && (w and 0x7F) == 0) 0x7F else w
                persistTimer(true)
                if (connected) sendTimers()
            },
            onCommit = { persistTimer(true) },
        )
        HorizontalDivider()
        TimerEditor(
            title = "Turn off at",
            enabled = offEnabled,
            onEnabledChange = { on ->
                offEnabled = on
                if (on && (offWeeks and 0x7F) == 0) offWeeks = 0x7F
                persistTimer(false)
                if (connected) sendTimers()
            },
            hour = offHour,
            onHourChange = { offHour = it; if (connected) sendTimers() },
            minute = offMinute,
            onMinuteChange = { offMinute = it; if (connected) sendTimers() },
            weeks = offWeeks,
            onWeeksChange = { w ->
                offWeeks = if (offEnabled && (w and 0x7F) == 0) 0x7F else w
                persistTimer(false)
                if (connected) sendTimers()
            },
            onCommit = { persistTimer(false) },
        )
        Button(
            onClick = {
                val now = Calendar.getInstance()
                val weekday = now.get(Calendar.DAY_OF_WEEK) - 1
                AppLog.d(
                    TAG,
                    "send timers on=$onEnabled $onHour:$onMinute w=$onWeeks " +
                        "off=$offEnabled $offHour:$offMinute w=$offWeeks",
                )
                timerJob?.cancel()
                timerJob = scope.launch {
                    ble.send(
                        Commands.systemTime(
                            now.get(Calendar.HOUR_OF_DAY),
                            now.get(Calendar.MINUTE),
                            now.get(Calendar.SECOND),
                            weekday,
                        )
                    )
                    delay(TIMER_WRITE_GAP_MS)
                    ble.send(Commands.schedule(onHour, onMinute, 0, 0, weeksWithEnable(onEnabled, onWeeks)))
                    delay(TIMER_WRITE_GAP_MS)
                    ble.send(Commands.schedule(offHour, offMinute, 0, 1, weeksWithEnable(offEnabled, offWeeks)))
                    stampSent()
                    persistTimer(true)
                    persistTimer(false)
                }
            },
            enabled = connected,
        ) {
            Text("Send timers and clock")
        }
        ble.lastWriteSentAt?.let {
            Text("Last frame sent at $it", style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider()
        Text("Delivery", style = MaterialTheme.typography.titleSmall)
        Text(
            "A completed write means the frame reached the strip's Bluetooth stack. The firmware " +
                "can still ignore a value, so the readback is the real confirmation. The strip " +
                "returns one timer per read, so use Check to confirm each one.",
            style = MaterialTheme.typography.bodySmall,
        )
        TimerStatus(
            title = "Turn on timer",
            hour = onHour,
            minute = onMinute,
            weeks = onWeeks,
            enabled = onEnabled,
            sentAt = lastSentAt,
            readback = ble.stripOnTimerSummary,
            connected = connected,
            onCheck = { verifyTimer(true) },
        )
        TimerStatus(
            title = "Turn off timer",
            hour = offHour,
            minute = offMinute,
            weeks = offWeeks,
            enabled = offEnabled,
            sentAt = lastSentAt,
            readback = ble.stripOffTimerSummary,
            connected = connected,
            onCheck = { verifyTimer(false) },
        )
        OutlinedButton(
            onClick = {
                AppLog.d(TAG, "read state pressed")
                ble.readState()
            },
            enabled = connected,
        ) {
            Text("Read state from strip")
        }
    }
}

@Composable
private fun TimerStatus(
    title: String,
    hour: Int,
    minute: Int,
    weeks: Int,
    enabled: Boolean,
    sentAt: String,
    readback: String?,
    connected: Boolean,
    onCheck: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                "Set to %02d:%02d, %s, %s".format(
                    hour,
                    minute,
                    weekdaysText(weeks),
                    if (enabled) "enabled" else "off",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (sentAt.isEmpty()) "Not sent in this session yet" else "Sent at $sentAt, the link reported the write complete",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                readback?.let { "Strip reports: $it" } ?: "No readback for this timer yet",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onCheck, enabled = connected) {
                Text("Check this timer")
            }
        }
    }
}

private fun weekdaysText(weeks: Int): String {
    val bits = weeks and 0x7F
    return when (bits) {
        0x7F -> "every day"
        0 -> "no days"
        else -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
            .filterIndexed { index, _ -> (bits and (1 shl index)) != 0 }
            .joinToString(", ")
    }
}

@Composable
private fun TimerEditor(
    title: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    hour: Int,
    onHourChange: (Int) -> Unit,
    minute: Int,
    onMinuteChange: (Int) -> Unit,
    weeks: Int,
    onWeeksChange: (Int) -> Unit,
    onCommit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        LabeledSlider(
            label = "Hour $hour",
            value = hour.toFloat(),
            range = 0f..23f,
            enabled = enabled,
            onChange = { onHourChange(it.toInt()) },
            onFinished = onCommit,
            steps = 22,
        )
        LabeledSlider(
            label = "Minute $minute",
            value = minute.toFloat(),
            range = 0f..59f,
            enabled = enabled,
            onChange = { onMinuteChange(it.toInt()) },
            onFinished = onCommit,
            steps = 58,
        )
        WeekdayPicker(weeks = weeks, enabled = enabled, onChange = onWeeksChange)
    }
}

@Composable
private fun WeekdayPicker(weeks: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        weekdayLabels.forEachIndexed { index, label ->
            val selected = (weeks and (1 shl index)) != 0
            OutlinedButton(
                onClick = {
                    val next = if (selected) weeks and (1 shl index).inv() else weeks or (1 shl index)
                    AppLog.d(TAG, "timer weekday $index -> ${Integer.toBinaryString(next)}")
                    onChange(next)
                },
                enabled = enabled,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.weight(1f).height(40.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                ),
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun weeksWithEnable(enabled: Boolean, weeks: Int): Int {
    // Bit 7 is the enable flag, bits 0 to 6 are the weekdays. An enabled timer
    // with no days selected is off on the strip (0x80), which is why the app
    // defaults an empty selection to every day. Disabled timers send zero so the
    // strip clears them.
    if (!enabled) return 0
    val days = weeks and 0x7F
    val effectiveDays = if (days == 0) 0x7F else days
    return effectiveDays or 0x80
}

@Composable
private fun PermissionBanner(onRequest: () -> Unit, onSettings: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
    ) {
        Text(
            "Bluetooth permission is needed to find and control the strip.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRequest) { Text("Grant") }
            OutlinedButton(onClick = onSettings) { Text("App settings") }
        }
    }
}

private fun hasAllPermissions(context: android.content.Context, permissions: Array<String>): Boolean {
    val granted = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    AppLog.v(TAG, "hasAllPermissions = $granted")
    return granted
}

private fun openAppSettings(context: android.content.Context) {
    AppLog.d(TAG, "opening app settings")
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

private fun modeLabel(mode: Mode): String =
    mode.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

private fun hex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

