package com.roomsense.ar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.ar.core.ArCoreApk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = remember { getSharedPreferences("roomsense_settings", Context.MODE_PRIVATE) }
            var theme by rememberSaveable { mutableStateOf(prefs.getString("theme", "SYSTEM") ?: "SYSTEM") }
            val dark = when (theme) {
                "LIGHT" -> false
                "DARK" -> true
                else -> isSystemInDarkTheme()
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme(
                primary = Color(0xFF9BE0D2), onPrimary = Color(0xFF00382E),
                background = Color(0xFF0B1321), surface = Color(0xFF182334),
                onSurface = Color(0xFFF1F5F9), onSurfaceVariant = Color(0xFFCBD5E1)
            ) else lightColorScheme(
                primary = Color(0xFF006B5B), onPrimary = Color.White,
                background = Color(0xFFF0F6F5), surface = Color(0xFFF9FCFC),
                onSurface = Color(0xFF132D32), onSurfaceVariant = Color(0xFF40575A)
            )) {
                RoomSenseScreen(this, theme = theme, onThemeChange = {
                    theme = it
                    prefs.edit().putString("theme", it).apply()
                })
            }
        }
    }
}

private fun permitted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomSenseScreen(
    activity: ComponentActivity,
    model: RoomSenseViewModel = viewModel(),
    theme: String = "SYSTEM",
    onThemeChange: (String) -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val panel = scheme.surface.copy(alpha = .94f)
    val muted = scheme.onSurfaceVariant
    val activeColor = scheme.primary
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("roomsense_settings", Context.MODE_PRIVATE) }
    val sessions by model.sessions.collectAsStateWithLifecycle()
    val activeId by model.activeId.collectAsStateWithLifecycle()
    val ready by model.ready.collectAsStateWithLifecycle()
    val storageError by model.storageError.collectAsStateWithLifecycle()
    val transfer by model.transferUi.collectAsStateWithLifecycle()
    val ar by model.arStatus.collectAsStateWithLifecycle()
    val clearTrigger by model.clearTrigger.collectAsStateWithLifecycle()
    val soundReading by model.soundReading.collectAsStateWithLifecycle()
    val networkReading by model.networkReading.collectAsStateWithLifecycle()

    var modeName by rememberSaveable { mutableStateOf(ScanMode.SOUND.name) }
    val mode = ScanMode.valueOf(modeName)
    var sessionName by rememberSaveable { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf(prefs.getString("local_host", "").orEmpty()) }
    var port by rememberSaveable { mutableStateOf(prefs.getString("local_port", "443").orEmpty()) }
    var calibrationOffset by rememberSaveable { mutableStateOf(prefs.getString("sound_offset", null)?.toDoubleOrNull()) }
    var hasCamera by remember { mutableStateOf(permitted(context, Manifest.permission.CAMERA)) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewId by rememberSaveable { mutableStateOf<String?>(null) }
    var compareId by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraAttempt by rememberSaveable { mutableIntStateOf(0) }
    var availabilityAttempt by remember { mutableIntStateOf(0) }
    var availability by remember { mutableStateOf<ArCoreApk.Availability?>(null) }
    var checkingAr by remember { mutableStateOf(true) }
    var preferManual by rememberSaveable { mutableStateOf(false) }
    var runtimeUnsupported by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ar.unsupported) {
        if (ar.unsupported) { runtimeUnsupported = true; preferManual = true }
    }
    LaunchedEffect(activity, availabilityAttempt) {
        checkingAr = true
        // Optional AR: never invoke requestInstall until device support is known.
        repeat(16) {
            val result = runCatching { ArCoreApk.getInstance().checkAvailability(activity) }.getOrNull()
            availability = result
            if (result == null || !result.isTransient) {
                checkingAr = false
                return@LaunchedEffect
            }
            delay(250)
        }
        checkingAr = false
    }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var visualizationName by rememberSaveable {
        mutableStateOf(prefs.getString("visualization_mode", VisualizationMode.HEATMAP.name) ?: VisualizationMode.HEATMAP.name)
    }
    var opacity by rememberSaveable { mutableFloatStateOf(prefs.getFloat("visualization_opacity", .65f).coerceIn(.15f, 1f)) }
    var radiusM by rememberSaveable { mutableFloatStateOf(prefs.getFloat("visualization_radius", .075f).coerceIn(.04f, .16f)) }
    var showMeasured by rememberSaveable { mutableStateOf(prefs.getBoolean("visualization_measured", true)) }
    var visualSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var heatStats by remember { mutableStateOf(HeatmapStats()) }
    var focus by rememberSaveable { mutableStateOf(false) }
    var themeDraft by rememberSaveable { mutableStateOf(theme) }
    val visualMode = runCatching { VisualizationMode.valueOf(visualizationName) }.getOrDefault(VisualizationMode.HEATMAP)
    val visualization = VisualizationOptions(visualMode, opacity, radiusM, showMeasured)
    LaunchedEffect(visualization) {
        delay(300)
        prefs.edit().putString("visualization_mode", visualMode.name)
            .putFloat("visualization_opacity", opacity).putFloat("visualization_radius", radiusM)
            .putBoolean("visualization_measured", showMeasured).apply()
    }
    LaunchedEffect(hasCamera) { if (!hasCamera) heatStats = HeatmapStats() }
    val activeSession = sessions.firstOrNull { it.id == activeId }
    val scanning = activeId != null
    val arSupported = availability?.isSupported == true && !ar.unsupported && !runtimeUnsupported
    val useAr = activeSession?.let { it.coordinateSource == CoordinateSource.ARCORE }
        ?: (arSupported && !preferManual)
    LaunchedEffect(useAr) {
        if (!useAr) { focus = false; heatStats = HeatmapStats() }
    }
    val currentMode = activeSession?.mode ?: mode
    val reading = if (currentMode == ScanMode.SOUND) soundReading else networkReading
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(scanning) {
        while (scanning) {
            nowMs = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val shownReading = if (reading.status == ReadingStatus.VALID &&
        nowMs - reading.elapsedMs > (if (currentMode == ScanMode.SOUND) 1200 else 2500)) {
        SensorReading(ReadingStatus.UNAVAILABLE, detail = "Menunggu pembacaan terbaru")
    } else reading
    val lastSession = activeSession ?: sessions.firstOrNull {
        it.mode == currentMode &&
            it.coordinateSource == (if (useAr) CoordinateSource.ARCORE else CoordinateSource.MANUAL)
    }
    val latestSample = lastSession?.samples?.lastOrNull()
    val manualCanRecord = activeSession?.let { session ->
        session.coordinateSource == CoordinateSource.MANUAL &&
            reading.isFresh(maxOf(nowMs, reading.elapsedMs), if (currentMode == ScanMode.SOUND) 1200L else 2500L) &&
            reading.elapsedMs >= session.startedElapsedMs &&
            reading.elapsedMs > (session.samples.lastOrNull()?.reading?.elapsedMs ?: -1L) &&
            storageError == null
    } ?: false

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
        notice = if (granted) "Arahkan kamera ke permukaan bertekstur untuk tracking." else "Izin kamera diperlukan untuk pemetaan AR."
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice = if (granted) "Izin mikrofon diberikan. Mulai scan kembali." else "Izin mikrofon diperlukan untuk mode suara."
    }

    val importDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importFrom)
    }
    val backupDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(model::backupTo)
    }

    DisposableEffect(activity, model) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> hasCamera = permitted(context, Manifest.permission.CAMERA)
                Lifecycle.Event.ON_PAUSE -> {
                    model.stopScan()
                    model.updateArStatus(ArStatus("AR dijeda"))
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            model.stopScan()
        }
    }

    fun startScan() {
        notice = null
        if (useAr && !hasCamera) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        if (useAr && !ar.tracking) {
            notice = "Tunggu AR tracking aktif. Gerakkan kamera perlahan."
            return
        }
        if (mode == ScanMode.SOUND && !permitted(context, Manifest.permission.RECORD_AUDIO)) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val target = try {
            when (mode) {
                ScanMode.TCP_PUBLIC -> TcpTarget("1.1.1.1", 443)
                ScanMode.TCP_LOCAL -> TcpTarget(host.trim(), port.toIntOrNull() ?: 0)
                else -> null
            }
        } catch (e: IllegalArgumentException) {
            notice = e.message
            settingsOpen = true
            return
        }
        if (!useAr) preferManual = true
        notice = model.startScan(mode, sessionName, calibrationOffset, target, manual = !useAr)
    }

    fun export(session: ScanSession, json: Boolean) {
        if (exporting) return
        exporting = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (json) ExportManager.exportJson(context, session) else ExportManager.exportCsv(context, session)
                }
                ExportManager.shareFile(context, file, if (json) "application/json" else "text/csv")
                Toast.makeText(context, "Ekspor ${session.samples.size} titik siap dibagikan", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Ekspor gagal. Coba lagi."
            } finally {
                exporting = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(scheme.background)) {
        if (useAr && hasCamera) {
            key(cameraAttempt) {
            ArCameraView(activity = activity,
                request = activeSession?.let { ScanRequest(it.id, it.mode, it.startedElapsedMs, reading) },
                clearTrigger = clearTrigger, visualization = visualization,
                onVisualizationChanged = { heatStats = it }, onSampleRecorded = model::record,
                onTrackingStatus = model::updateArStatus, modifier = Modifier.fillMaxSize())
            }
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(color = panel, contentColor = scheme.onSurface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("RoomSense AR", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(8.dp).background(if ((useAr && ar.tracking) || !useAr) Color(0xFF34D399) else Color(0xFFFBBF24), CircleShape))
                                Text(if (useAr) ar.message else "Mode manual 2D", style = MaterialTheme.typography.labelSmall, maxLines = 2)
                            }
                        }
                        if (useAr) IconButton(onClick = { focus = !focus }) {
                            Icon(if (focus) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                if (focus) "Tampilkan kontrol lengkap" else "Mode fokus kamera")
                        }
                        if (!focus || !useAr) {
                        IconButton(onClick = { historyOpen = true }) {
                            Icon(Icons.Default.History, "Riwayat sesi")
                        }
                        IconButton(onClick = { settingsOpen = true }, enabled = !scanning) {
                            Icon(Icons.Default.Settings, "Pengaturan scan")
                        }
                        }
                    }
                    if (!focus || !useAr) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = useAr, onClick = {
                                preferManual = false
                                model.updateArStatus(ArStatus("Menyiapkan kamera AR…"))
                                cameraAttempt++
                            }, enabled = arSupported && !scanning && !useAr,
                                label = { Text("AR 3D") }, modifier = Modifier.weight(1f))
                            FilterChip(selected = !useAr, onClick = { preferManual = true; notice = null },
                                enabled = !scanning && useAr, label = { Text("Manual 2D") }, modifier = Modifier.weight(1f))
                        }
                        if (!arSupported) {
                            Text(when {
                                checkingAr -> "Memeriksa dukungan AR. Pengukuran manual tetap tersedia."
                                availability == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE || ar.unsupported || runtimeUnsupported ->
                                    "Perangkat tidak mendukung ARCore. Gunakan mode manual tanpa layanan AR."
                                else -> "Dukungan AR belum terverifikasi. Pengukuran manual tetap tersedia."
                            }, style = MaterialTheme.typography.labelSmall, color = muted)
                            if (!checkingAr && !scanning && !ar.unsupported && !runtimeUnsupported &&
                                availability != ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) {
                                TextButton(onClick = { availabilityAttempt++ }) { Text("Periksa dukungan AR lagi") }
                            }
                        }
                    }
                    if (focus && useAr) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(if (scanning) shownReading.displayText() else currentMode.shortLabel,
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${heatStats.measured} titik AR", color = muted, style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                    HorizontalDivider(color = scheme.outlineVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Box(modifier = Modifier.weight(1f)) {
                            TextButton(onClick = { modeMenu = true }, enabled = !scanning) {
                                Text(currentMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                Icon(Icons.Default.ArrowDropDown, null)
                            }
                            DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                                ScanMode.entries.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.label) }, onClick = {
                                        modeName = item.name
                                        modeMenu = false
                                        notice = null
                                    })
                                }
                            }
                        }
                        Text(if (scanning) "SCAN AKTIF" else "SIAP SCAN",
                            color = if (scanning) activeColor else muted,
                            style = MaterialTheme.typography.labelMedium)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(if (scanning) shownReading.displayText() else "—",
                                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            val metricDetail = when (currentMode) {
                                ScanMode.SOUND -> if (calibrationOffset == null) "dBFS · belum dikalibrasi" else "dB SPL estimasi"
                                ScanMode.TCP_PUBLIC -> "TCP · 1.1.1.1:443"
                                ScanMode.TCP_LOCAL -> "TCP · ${host.ifBlank { "atur target" }}:$port"
                                ScanMode.WIFI_RSSI -> "RSSI · jaringan Wi-Fi aktif"
                            }
                            Text(metricDetail, color = muted, style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${lastSession?.samples?.size ?: 0}", style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold)
                            Text("Titik sesi", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (scanning && shownReading.detail.isNotBlank()) {
                        Text(shownReading.detail, color = muted, style = MaterialTheme.typography.labelSmall)
                    }
                    if (useAr) {
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VisualizationMode.entries.forEach { item ->
                            FilterChip(
                                selected = visualMode == item,
                                onClick = { visualizationName = item.name },
                                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        IconButton(onClick = { visualSettingsOpen = true }) {
                            Icon(Icons.Default.Tune, "Pengaturan visualisasi AR")
                        }
                    }
                    val defaultUnit = when (currentMode) {
                        ScanMode.SOUND -> if (calibrationOffset == null) "dBFS" else "dB SPL (est.)"
                        ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> "ms"
                        ScanMode.WIFI_RSSI -> "dBm"
                    }
                    HeatmapLegend(heatStats, currentMode, defaultUnit, visualMode)
                    }
                    }
                }
            }

            if (!useAr) {
                ManualMeasurementPanel(lastSession?.takeIf { it.coordinateSource == CoordinateSource.MANUAL },
                    scanning = scanning, canRecord = manualCanRecord,
                    onRecord = { position -> notice = model.recordManual(position) })
            }
            if (useAr && !hasCamera) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Kamera diperlukan", style = MaterialTheme.typography.titleMedium)
                        Text("Izinkan akses kamera untuk tracking posisi dan visualisasi 3D.")
                        Button(onClick = { cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("Izinkan kamera") }
                    }
                }
            }
            if (useAr && hasCamera && !ar.tracking && ar.guidance != null && !focus) {
                Surface(color = panel, contentColor = scheme.onSurface, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(ar.guidance.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        if (ar.canRetry && !scanning) TextButton(onClick = {
                            heatStats = HeatmapStats()
                            model.updateArStatus(ArStatus("Menyiapkan ulang kamera…"))
                            cameraAttempt++
                        }) { Text("Coba ulang kamera") }
                    }
                }
            }
            storageError?.let {
                Surface(color = scheme.errorContainer, contentColor = scheme.onErrorContainer, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                        if (ready) TextButton(onClick = model::retrySave) { Text("Coba simpan lagi") }
                    }
                }
            }
            notice?.let {
                Surface(color = panel, contentColor = scheme.onSurface, shape = RoundedCornerShape(12.dp)) {
                    Text(it, Modifier.fillMaxWidth().padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
            }

            }

            Surface(color = panel, contentColor = scheme.onSurface, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (lastSession != null && !focus) {
                        Text(lastSession.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        latestSample?.let { sample ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(10.dp).background(Color(sample.reading.value?.let { HeatmapPalette.color(sample.mode, sample.reading.unit, it) }
                                    ?: MeasurementMath.color(sample.mode, sample.reading)), CircleShape))
                                Text("Titik #${sample.index} · ${sample.reading.displayText()}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (!scanning && lastSession.samples.isNotEmpty()) {
                            OutlinedButton(onClick = { selectedId = lastSession.id; historyOpen = true; reviewId = lastSession.id },
                                modifier = Modifier.fillMaxWidth()) { Text("Tinjauan spasial") }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { export(lastSession, false) }, enabled = !exporting, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp)); Text("CSV")
                                }
                                OutlinedButton(onClick = { export(lastSession, true) }, enabled = !exporting, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp)); Text("JSON")
                                }
                            }
                        }
                    }
                    if (scanning && !focus && useAr) Text("Bergerak perlahan setiap 0,4 m. Lihat kembali jalur yang sudah dipindai.",
                        style = MaterialTheme.typography.labelSmall, color = muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { if (scanning) model.stopScan() else startScan() },
                            enabled = scanning || ready && storageError == null && !transfer.busy,
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                            Icon(if (scanning) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (scanning) "Akhiri scan" else "Mulai scan")
                        }
                        if (useAr) OutlinedIconButton(onClick = model::clearMarkers, enabled = !scanning) {
                            Icon(Icons.Default.Refresh, "Bersihkan marker AR; riwayat tetap tersimpan")
                        }
                    }
                }
            }
        }
    }

    if (visualSettingsOpen) {
        AlertDialog(onDismissRequest = { visualSettingsOpen = false },
            title = { Text("Pengaturan visualisasi") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Opasitas")
                        Text("${(opacity * 100).roundToInt()}%")
                    }
                    Slider(value = opacity, onValueChange = { opacity = it }, valueRange = .15f..1f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Diameter marker")
                        Text("${(radiusM * 200).roundToInt()} cm")
                    }
                    Slider(value = radiusM, onValueChange = { radiusM = it }, valueRange = 0.04f..0.16f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Titik pengukuran asli")
                            Text("Tampilkan pusat sampel pada heatmap", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = showMeasured, onCheckedChange = { showMeasured = it },
                            enabled = visualMode == VisualizationMode.HEATMAP)
                    }
                    Text("Heatmap menggunakan interpolasi IDW di sekitar jalur pengukuran. Area transparan adalah estimasi; ekspor tetap hanya memuat titik asli.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Warna bukan ambang keselamatan. Tidak ada occlusion oleh benda nyata atau model propagasi melalui dinding.",
                        style = MaterialTheme.typography.bodySmall, color = muted)
                    TextButton(onClick = { opacity = .65f; radiusM = .075f; showMeasured = true }) {
                        Text("Reset visualisasi")
                    }
                }
            }, confirmButton = { TextButton(onClick = { visualSettingsOpen = false }) { Text("Selesai") } })
    }

    if (settingsOpen) {
        LaunchedEffect(Unit) { themeDraft = theme }
        var draftName by remember { mutableStateOf(sessionName) }
        var draftHost by remember { mutableStateOf(host) }
        var draftPort by remember { mutableStateOf(port) }
        var raw by remember { mutableStateOf("") }
        var reference by remember { mutableStateOf("") }
        var offset by remember { mutableStateOf(calibrationOffset) }
        var formError by remember { mutableStateOf<String?>(null) }

        AlertDialog(onDismissRequest = { settingsOpen = false }, title = { Text("Pengaturan sesi") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tema aplikasi", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("SYSTEM" to "Sistem", "LIGHT" to "Terang", "DARK" to "Gelap").forEach { (key, title) ->
                            FilterChip(selected = themeDraft == key, onClick = { themeDraft = key },
                                label = { Text(title, maxLines = 1) }, modifier = Modifier.weight(1f))
                        }
                    }
                    OutlinedTextField(draftName, { draftName = it.take(80) }, label = { Text("Nama sesi (opsional)") }, singleLine = true)
                    if (mode == ScanMode.TCP_LOCAL) {
                        OutlinedTextField(draftHost, { draftHost = it.take(253) }, label = { Text("IP / hostname lokal") }, singleLine = true)
                        OutlinedTextField(draftPort, { draftPort = it.take(5) }, label = { Text("Port TCP") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        Text("Gunakan perangkat milik Anda dengan layanan TCP aktif pada port tersebut.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (mode == ScanMode.SOUND) {
                        Text("Kalibrasi suara", style = MaterialTheme.typography.titleMedium)
                        Text("Catat dBFS RoomSense dan dB SPL dari alat referensi pada posisi dan waktu yang sama. Offset menghasilkan estimasi, bukan pengukuran tersertifikasi.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(raw, { raw = it }, label = { Text("dBFS yang terbaca") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), singleLine = true)
                        OutlinedTextField(reference, { reference = it }, label = { Text("dB SPL alat referensi") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val r = raw.replace(',', '.').toDoubleOrNull()
                                val ref = reference.replace(',', '.').toDoubleOrNull()
                                if (r == null || r !in -120.0..0.0 || ref == null || ref !in 0.0..160.0) {
                                    formError = "Masukkan dBFS (-120 sampai 0) dan nilai referensi yang valid."
                                } else {
                                    offset = ref - r
                                    formError = null
                                }
                            }) { Text("Hitung offset") }
                            TextButton(onClick = { offset = null; formError = null; raw = ""; reference = "" }) { Text("Reset") }
                        }
                        Text(offset?.let { String.format(Locale.US, "Offset: %+.1f dB", it) } ?: "Mode dBFS (belum terkalibrasi)")
                    }
                    formError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = {
                if (mode == ScanMode.TCP_LOCAL) {
                    try { TcpTarget(draftHost.trim(), draftPort.toIntOrNull() ?: 0) }
                    catch (e: IllegalArgumentException) { formError = e.message; return@TextButton }
                }
                sessionName = draftName; host = draftHost.trim(); port = draftPort; calibrationOffset = offset
                prefs.edit().putString("local_host", host).putString("local_port", port)
                    .putString("sound_offset", offset?.toString()).apply()
                onThemeChange(themeDraft)
                settingsOpen = false
            }) { Text("Simpan") } },
            dismissButton = { TextButton(onClick = { settingsOpen = false }) { Text("Batal") } }
        )
    }

    if (historyOpen && reviewId == null && compareId == null) {
        val selectedSession = sessions.firstOrNull { it.id == selectedId }
        var filter by remember { mutableStateOf<ScanMode?>(null) }
        var filterMenu by remember { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { historyOpen = false; selectedId = null },
            title = { Text(selectedSession?.name ?: "Riwayat sesi") },
            text = {
                if (selectedSession != null) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${selectedSession.mode.label} · ${selectedSession.samples.size} titik")
                        Text("Mulai: ${localDate(selectedSession.startedAt)}", style = MaterialTheme.typography.bodySmall)
                        Text("Selesai: ${selectedSession.endedAt?.let(::localDate) ?: "Berjalan"}", style = MaterialTheme.typography.bodySmall)
                        val summaries = remember(selectedSession.samples) { SessionSummary.calculate(selectedSession.samples) }
                        summaries.forEach { summary ->
                            Surface(color = scheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text("${summary.count} titik terukur · ${summary.unit}", style = MaterialTheme.typography.labelMedium)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Statistic("Min", summary.minimum)
                                        Statistic("Rata-rata", summary.mean)
                                        Statistic("Maks", summary.maximum)
                                    }
                                }
                            }
                        }
                        if (summaries.isEmpty()) Text("Belum ada pembacaan valid.", style = MaterialTheme.typography.bodySmall)
                        Text("${selectedSession.coordinateSource.title} (meter). Frame: ${selectedSession.frameId.take(16)}", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { reviewId = selectedSession.id },
                            enabled = selectedSession.endedAt != null && selectedSession.samples.isNotEmpty() && !scanning,
                            modifier = Modifier.fillMaxWidth()) { Text("Tinjauan spasial") }
                        OutlinedButton(onClick = { compareId = selectedSession.id },
                            enabled = SessionComparison.candidates(selectedSession, sessions).isNotEmpty() && !scanning,
                            modifier = Modifier.fillMaxWidth()) { Text("Bandingkan dengan sesi lain") }
                        LazyColumn(Modifier.heightIn(max = 210.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(selectedSession.samples.asReversed(), key = { it.id }) { s ->
                                Text("#${s.index} · ${s.reading.displayText()}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { export(selectedSession, false) },
                                enabled = selectedSession.samples.isNotEmpty() && selectedSession.endedAt != null && !exporting) { Text("CSV") }
                            OutlinedButton(onClick = { export(selectedSession, true) },
                                enabled = selectedSession.samples.isNotEmpty() && selectedSession.endedAt != null && !exporting) { Text("JSON") }
                            IconButton(onClick = { deleteId = selectedSession.id },
                                enabled = selectedSession.endedAt != null && !transfer.busy) { Icon(Icons.Default.Delete, "Hapus sesi") }
                        }
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SessionTransferPanel(
                            sessionCount = sessions.size,
                            pointCount = sessions.sumOf { it.samples.size.toLong() },
                            state = transfer,
                            canImport = ready && !scanning && storageError == null && !exporting,
                            canBackup = ready && !scanning && sessions.isNotEmpty() && !exporting,
                            onBackup = {
                                model.clearTransferMessage()
                                backupDocument.launch("RoomSense-backup-${Instant.now().toString().take(10)}.json")
                            },
                            onImport = {
                                model.clearTransferMessage()
                                importDocument.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }
                        )
                        Box {
                            TextButton(onClick = { filterMenu = true }) { Text(filter?.label ?: "Semua mode"); Icon(Icons.Default.ArrowDropDown, null) }
                            DropdownMenu(filterMenu, onDismissRequest = { filterMenu = false }) {
                                DropdownMenuItem(text = { Text("Semua mode") }, onClick = { filter = null; filterMenu = false })
                                ScanMode.entries.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.label) }, onClick = { filter = item; filterMenu = false })
                                }
                            }
                        }
                        OutlinedTextField(query, { query = it.take(100) },
                            label = { Text("Cari nama atau tanggal sesi") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                        val filtered = sessions.filter {
                            (filter == null || it.mode == filter) &&
                                (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) ||
                                    localDate(it.startedAt).contains(query.trim(), ignoreCase = true) ||
                                    it.startedAt.contains(query.trim(), ignoreCase = true))
                        }
                        if (filtered.isEmpty()) Text("Belum ada sesi untuk ditampilkan.")
                        LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(filtered, key = { it.id }) { session ->
                                OutlinedCard(onClick = { selectedId = session.id }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(session.name, fontWeight = FontWeight.SemiBold)
                                        Text("${session.mode.label} • ${session.samples.size} titik", style = MaterialTheme.typography.bodySmall)
                                        Text(session.coordinateSource.title, style = MaterialTheme.typography.labelSmall)
                                        Text(if (session.endedAt == null) "Sedang berjalan" else localDate(session.startedAt),
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { if (selectedId != null) selectedId = null else historyOpen = false }) {
                Text(if (selectedId != null) "Kembali" else "Tutup")
            } }
        )
    }

    val reviewSession = sessions.firstOrNull { it.id == reviewId && it.endedAt != null }
    if (reviewSession != null && !scanning) {
        SpatialReviewDialog(reviewSession, onDismiss = { reviewId = null })
    } else if (reviewId != null && ready) {
        LaunchedEffect(reviewId) { reviewId = null }
    }

    val compareSession = sessions.firstOrNull { it.id == compareId && it.endedAt != null }
    if (compareSession != null && !scanning) {
        SessionComparisonDialog(compareSession, sessions, onDismiss = { compareId = null })
    } else if (compareId != null && ready) {
        LaunchedEffect(compareId) { compareId = null }
    }

    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("Hapus sesi ini?") },
            text = { Text("Seluruh sampel sesi ini akan dihapus dari riwayat di perangkat. File yang sebelumnya dibagikan tidak dihapus.") },
            confirmButton = { TextButton(onClick = { model.deleteSession(id); deleteId = null; selectedId = null }, enabled = !transfer.busy) { Text("Hapus") } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Batal") } })
    }
}


@Composable
private fun HeatmapLegend(
    stats: HeatmapStats,
    fallbackMode: ScanMode,
    fallbackUnit: String,
    viewMode: VisualizationMode
) {
    val mode = stats.mode ?: fallbackMode
    val unit = stats.unit.ifBlank { fallbackUnit }
    val scale = HeatmapPalette.scale(mode, unit)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun tick(value: Double) = if (value % 1.0 == 0.0) String.format(Locale.US, "%.0f", value)
        else String.format(Locale.US, "%.1f", value)
    Column(Modifier.fillMaxWidth().padding(bottom = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${mode.shortLabel} · ${scale.unit}", style = MaterialTheme.typography.labelSmall, color = muted)
            Text(if (viewMode == VisualizationMode.HEATMAP) "${stats.measured} asli · ${stats.estimated} estimasi"
                else "${stats.measured} titik aktif", style = MaterialTheme.typography.labelSmall, color = muted)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).background(
            Brush.horizontalGradient(listOf(Color(HeatmapPalette.COOL), Color(HeatmapPalette.MID), Color(HeatmapPalette.HOT))),
            RoundedCornerShape(6.dp)
        ))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tick(scale.favorable), style = MaterialTheme.typography.labelSmall)
            Text(tick(scale.middle), style = MaterialTheme.typography.labelSmall)
            Text(tick(scale.unfavorable), style = MaterialTheme.typography.labelSmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (mode == ScanMode.WIFI_RSSI) "Kuat" else "Rendah", style = MaterialTheme.typography.labelSmall, color = muted)
            Text(if (mode == ScanMode.WIFI_RSSI) "Lemah" else "Tinggi", style = MaterialTheme.typography.labelSmall, color = muted)
        }
        stats.extremeMeasured?.let { v ->
            val label = when (mode) {
                ScanMode.SOUND -> "Suara tertinggi"
                ScanMode.WIFI_RSSI -> "Sinyal terlemah"
                else -> "Latensi tertinggi"
            }
            Text("$label (terukur): ${String.format(Locale.US, "%.1f", v)} ${scale.unit}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
        }
        if (viewMode == VisualizationMode.HEATMAP && stats.measured < 2) {
            Text("Butuh ≥2 titik berdekatan untuk interpolasi.", style = MaterialTheme.typography.labelSmall, color = muted)
        }
    }
}

internal fun localDate(iso: String): String = runCatching {
    DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm", Locale.getDefault())
        .withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
}.getOrDefault(iso)

@Composable
private fun Statistic(label: String, value: Double) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text(String.format(Locale.US, "%.1f", value), fontWeight = FontWeight.SemiBold)
    }
}
