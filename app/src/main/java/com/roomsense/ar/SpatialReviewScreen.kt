package com.roomsense.ar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.floor

@Composable
fun SpatialReviewDialog(session: ScanSession, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val all = remember(session.id, session.samples) { SpatialReview.eligible(session) }
    val units = remember(all) { all.map { it.reading.unit }.distinct() }
    var chosenUnit by rememberSaveable(session.id) { mutableStateOf(units.firstOrNull().orEmpty()) }
    val unit = chosenUnit.takeIf { it in units } ?: units.firstOrNull().orEmpty()
    val points = remember(all, unit) { all.filter { it.reading.unit == unit } }
    val extreme = remember(points, session.mode) { SpatialReview.extreme(points, session.mode) }
    var selectedId by rememberSaveable(session.id, unit) { mutableStateOf(extreme?.id) }
    val selected = points.firstOrNull { it.id == selectedId } ?: extreme
    val selectedIndex = selected?.let { p -> points.indexOfFirst { it.id == p.id } } ?: -1
    var projectionName by rememberSaveable(session.id) { mutableStateOf(ReviewProjection.TOP.name) }
    val manual = session.coordinateSource == CoordinateSource.MANUAL
    val projection = if (manual) ReviewProjection.TOP else runCatching { ReviewProjection.valueOf(projectionName) }.getOrDefault(ReviewProjection.TOP)
    var zoom by rememberSaveable(session.id, unit, projectionName) { mutableFloatStateOf(1f) }
    var panX by rememberSaveable(session.id, unit, projectionName) { mutableFloatStateOf(0f) }
    var panY by rememberSaveable(session.id, unit, projectionName) { mutableFloatStateOf(0f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val bounds = remember(points, projection) { SpatialReview.bounds(points, projection) }
    var showArea by rememberSaveable(session.id) { mutableStateOf(true) }
    var field by remember { mutableStateOf(FloorMap.EMPTY) }
    LaunchedEffect(points, manual, showArea) {
        field = if (manual && showArea) withContext(Dispatchers.Default) {
            FloorMap.build(points, FloorMap.reviewBounds(points))
        } else FloorMap.EMPTY
    }
    val rendered = remember(points, selected?.id, extreme?.id) { SpatialReview.renderSubset(points, selected?.id, extreme?.id) }
    val links = remember(rendered, manual) { if (manual) emptyList() else rendered.zipWithNext().filter { (a, b) -> SpatialReview.linked(a, b) } }
    val density = LocalDensity.current
    val pointRadius = with(density) { 4.5.dp.toPx() }
    val tapRadius = with(density) { 24.dp.toPx() }
    val mapPad = with(density) { 22.dp.toPx() }
    val viewport = remember(bounds, projection, canvasSize, zoom, panX, panY, mapPad) {
        ReviewViewport(bounds, projection, canvasSize.width.toFloat(), canvasSize.height.toFloat(), zoom, panX, panY, mapPad)
    }
    fun reset() { zoom = 1f; panX = 0f; panY = 0f }
    fun choose(sample: RoomSample?) {
        selectedId = sample?.id
        // Reset the viewport so a newly selected off-screen point is visible.
        reset()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = scheme.background, contentColor = scheme.onBackground) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.ArrowBack, "Kembali ke detail sesi") }
                    Column(Modifier.weight(1f)) {
                        Text("Tinjauan spasial", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(session.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = ::reset) { Icon(Icons.Default.Refresh, "Reset tampilan") }
                }
                HorizontalDivider()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (manual) "Peta titik X/Z manual • posisi input pengguna, bukan hasil tracking atau GPS." else "Jejak sampel lokal ${if (session.coordinateSource == CoordinateSource.ARKIT) "ARKit" else "ARCore"} • bukan denah atau GPS.", style = MaterialTheme.typography.bodySmall)
                    if (points.isEmpty()) {
                        Text("Tidak ada sampel dengan nilai dan koordinat yang valid.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        if (units.size > 1) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { menu = true }) { Text("Unit: $unit") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    units.forEach { u ->
                                        DropdownMenuItem(text = { Text(u) }, onClick = { chosenUnit = u; menu = false })
                                    }
                                }
                            }
                        }
                        if (!manual) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReviewProjection.entries.forEach { item ->
                                FilterChip(selected = projection == item, onClick = { projectionName = item.name },
                                    label = { Text(item.label, maxLines = 1) }, modifier = Modifier.weight(1f))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${points.size} titik terukur · $unit", style = MaterialTheme.typography.labelMedium)
                            Text("Grid ${formatGrid(viewport.gridMetres)} m", style = MaterialTheme.typography.labelMedium)
                        }
                        Box(Modifier.fillMaxWidth().height(330.dp).clip(RoundedCornerShape(16.dp))
                            .background(scheme.surface)) {
                            Canvas(Modifier.fillMaxSize()
                                .onSizeChanged { canvasSize = it }
                                .semantics { contentDescription = "Peta lokal ${projection.label}, ${rendered.size} titik. Pilih titik melalui tombol sebelumnya, berikutnya, atau sentuh peta." }
                                .pointerInput(viewport, rendered) {
                                    detectTapGestures { tap ->
                                        viewport.nearest(rendered, tap.x, tap.y, tapRadius)?.let { selectedId = it.id }
                                    }
                                }
                                .pointerInput(zoom, canvasSize) {
                                    detectDragGestures { change, amount ->
                                        change.consume()
                                        val limitX = canvasSize.width * zoom
                                        val limitY = canvasSize.height * zoom
                                        panX = (panX + amount.x).coerceIn(-limitX, limitX)
                                        panY = (panY + amount.y).coerceIn(-limitY, limitY)
                                    }
                                }) {
                                drawFloor(field, viewport, session.mode, unit)
                                val step = viewport.gridMetres
                                val gridColor = scheme.outlineVariant.copy(alpha = .45f)
                                var x = floor(viewport.worldX(0f) / step) * step
                                repeat(64) {
                                    val xp = viewport.project(x, bounds.centerV).x
                                    if (xp > size.width) return@repeat
                                    if (xp >= 0f) drawLine(gridColor, Offset(xp, 0f), Offset(xp, size.height), strokeWidth = 1f)
                                    x += step
                                }
                                var v = floor(viewport.worldV(size.height) / step) * step
                                repeat(64) {
                                    val yp = viewport.project(bounds.centerX, v).y
                                    if (yp < 0f) return@repeat
                                    if (yp <= size.height) drawLine(gridColor, Offset(0f, yp), Offset(size.width, yp), strokeWidth = 1f)
                                    v += step
                                }
                                links.forEach { (a, b) ->
                                    val p = viewport.project(a); val q = viewport.project(b)
                                    drawLine(scheme.onSurfaceVariant.copy(alpha = .44f), Offset(p.x, p.y), Offset(q.x, q.y),
                                        strokeWidth = 2.dp.toPx())
                                }
                                rendered.forEach { sample ->
                                    val p = viewport.project(sample)
                                    val color = Color(HeatmapPalette.color(session.mode, sample.reading.unit, checkNotNull(sample.reading.value)))
                                    if (p.x in -tapRadius..size.width + tapRadius && p.y in -tapRadius..size.height + tapRadius) {
                                        drawCircle(color, pointRadius, Offset(p.x, p.y))
                                    }
                                }
                                extreme?.let { sample ->
                                    val p = viewport.project(sample)
                                    drawCircle(scheme.onSurface, pointRadius + 2.dp.toPx(), Offset(p.x, p.y), style = Stroke(1.5.dp.toPx()))
                                }
                                selected?.let { sample ->
                                    val p = viewport.project(sample)
                                    val center = Offset(p.x, p.y)
                                    drawCircle(Color(HeatmapPalette.color(session.mode, unit, checkNotNull(sample.reading.value))), pointRadius + 2.dp.toPx(), center)
                                    drawCircle(scheme.onSurface, pointRadius + 5.dp.toPx(), center, style = Stroke(2.dp.toPx()))
                                }
                            }
                            Surface(Modifier.align(Alignment.TopStart).padding(8.dp), shape = RoundedCornerShape(8.dp), color = scheme.surface.copy(alpha = .93f)) {
                                Text("+${projection.verticalAxis} ↑  •  +X →", Modifier.padding(7.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(if (rendered.size < points.size) "Tampilan ${rendered.size} dari ${points.size} titik. Semua sampel tersedia lewat navigasi titik dan ekspor."
                            else if (manual) "Geser untuk pan, sentuh titik untuk memilih. Titik tidak menyatakan jalur otomatis."
                            else "Geser untuk pan, sentuh titik untuk memilih. Garis hanya menghubungkan sampel berurutan yang berdekatan.",
                            style = MaterialTheme.typography.bodySmall)
                        if (manual) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Estimasi area di sekitar titik", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = showArea, onCheckedChange = { showArea = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(String.format(Locale.US, "%.1f×", zoom), style = MaterialTheme.typography.labelLarge)
                            Slider(value = zoom, onValueChange = { zoom = it; if (it <= 1.01f) { panX = 0f; panY = 0f } },
                                valueRange = 1f..4f, modifier = Modifier.weight(1f))
                            TextButton(onClick = ::reset) { Text("Reset") }
                        }
                        val scale = HeatmapPalette.scale(session.mode, unit)
                        Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(6.dp)).background(
                            Brush.horizontalGradient(listOf(Color(HeatmapPalette.COOL), Color(HeatmapPalette.MID), Color(HeatmapPalette.HOT)))))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${formatGrid(scale.favorable)} $unit", style = MaterialTheme.typography.labelSmall)
                            Text(formatGrid(scale.middle), style = MaterialTheme.typography.labelSmall)
                            Text("${formatGrid(scale.unfavorable)} $unit", style = MaterialTheme.typography.labelSmall)
                        }
                        selected?.let { sample ->
                            Surface(color = scheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Titik #${sample.index}${if (sample.id == extreme?.id) " • nilai ekstrem" else ""}",
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(sample.reading.displayText(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                    Text(if (manual) String.format(Locale.US, "X %.2f  ·  Z %.2f m (manual)", sample.x, sample.z)
                                        else String.format(Locale.US, "X %.2f  ·  Y %.2f  ·  Z %.2f m", sample.x, sample.y, sample.z),
                                        style = MaterialTheme.typography.bodySmall)
                                    Text(sample.timestampIso, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { choose(points.getOrNull(selectedIndex - 1)) },
                                enabled = selectedIndex > 0, modifier = Modifier.weight(1f)) { Text("Sebelumnya") }
                            OutlinedButton(onClick = { choose(points.getOrNull(selectedIndex + 1)) },
                                enabled = selectedIndex >= 0 && selectedIndex < points.lastIndex, modifier = Modifier.weight(1f)) { Text("Berikutnya") }
                        }
                        Button(onClick = { choose(extreme) }, enabled = extreme != null, modifier = Modifier.fillMaxWidth()) {
                            Text(when (session.mode) {
                                ScanMode.WIFI_RSSI -> "Lihat sinyal terlemah"
                                ScanMode.SOUND -> "Lihat level tertinggi"
                                else -> "Lihat latensi tertinggi"
                            })
                        }
                        Text(if (manual) "Lingkaran adalah sampel asli dengan posisi dari pengguna. Area transparan adalah estimasi dari titik terdekat dan tidak memperhitungkan dinding." else "Analisis sampel asli yang tersimpan; tidak mengembalikan anchor ke ruangan nyata dan tidak membuat estimasi baru.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun formatGrid(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString()
    else String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
