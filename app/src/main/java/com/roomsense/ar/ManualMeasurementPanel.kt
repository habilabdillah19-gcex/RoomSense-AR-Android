package com.roomsense.ar

import androidx.compose.foundation.Canvas
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.floor

/** No camera/AR dependency: position is explicitly supplied by the operator. */
@Composable
internal fun ManualMeasurementPanel(
    session: ScanSession?,
    scanning: Boolean,
    canRecord: Boolean,
    onRecord: (ManualPosition) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var x by rememberSaveable(session?.id) { mutableStateOf("0") }
    var z by rememberSaveable(session?.id) { mutableStateOf("0") }
    val position = ManualPosition.parse(x, z)
    val points = remember(session) { session?.let(SpatialReview::eligible).orEmpty() }
    val rendered = remember(points) { SpatialReview.renderSubset(points, points.lastOrNull()?.id, null) }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("roomsense_settings", Context.MODE_PRIVATE) }
    var roomWidth by rememberSaveable { mutableStateOf(prefs.getString("room_width", "5").orEmpty()) }
    var roomDepth by rememberSaveable { mutableStateOf(prefs.getString("room_depth", "4").orEmpty()) }
    var showArea by rememberSaveable { mutableStateOf(prefs.getBoolean("floor_area", true)) }
    val parsedRoom = RoomSize.parse(roomWidth, roomDepth)
    val room = parsedRoom ?: RoomSize()
    LaunchedEffect(roomWidth, roomDepth, showArea) {
        if (parsedRoom != null) prefs.edit().putString("room_width", roomWidth).putString("room_depth", roomDepth)
            .putBoolean("floor_area", showArea).apply()
    }
    val bounds = remember(points, room) { room.boundsWith(points) }
    var field by remember { mutableStateOf(FloorMap.EMPTY) }
    LaunchedEffect(points, bounds, showArea) {
        field = if (showArea) withContext(Dispatchers.Default) {
            FloorMap.build(points, bounds)
        } else FloorMap.EMPTY
    }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val mapPad = with(LocalDensity.current) { 24.dp.toPx() }
    val viewport = remember(bounds, canvasSize, mapPad) {
        ReviewViewport(bounds, ReviewProjection.TOP, canvasSize.width.toFloat(), canvasSize.height.toFloat(), paddingPx = mapPad)
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Pemetaan 2D manual", style = MaterialTheme.typography.titleMedium)
            Text("Pilih satu sudut ruangan sebagai titik asal (0,0) dan isi ukuran ruangan. Saat scan, berdiri di satu tempat, sentuh tempat itu di peta, lalu simpan titik.",
                style = MaterialTheme.typography.bodySmall)
            Text("Posisi tidak dilacak oleh kamera. Y=0 adalah bidang denah, bukan tinggi terukur.",
                style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            if (!scanning) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(roomWidth, { roomWidth = it.take(6) }, label = { Text("Lebar X (m)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f))
                    OutlinedTextField(roomDepth, { roomDepth = it.take(6) }, label = { Text("Panjang Z (m)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f))
                }
                if (parsedRoom == null) Text("Ukuran ruangan harus 1–100 m.", color = scheme.error,
                    style = MaterialTheme.typography.labelSmall)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(x, { x = it.take(14) }, label = { Text("X (m)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f))
                    OutlinedTextField(z, { z = it.take(14) }, label = { Text("Z (m)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f))
                }
                if (position == null) Text("Masukkan angka hingga ±1.000 m.", color = scheme.error,
                    style = MaterialTheme.typography.labelSmall)
                Button(onClick = { position?.let(onRecord) }, enabled = position != null && canRecord,
                    modifier = Modifier.fillMaxWidth()) { Text("Simpan titik pengukuran") }
                if (!canRecord) Text("Tunggu pembacaan sensor baru yang valid.", style = MaterialTheme.typography.labelSmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Titik tercatat: ${points.size}", style = MaterialTheme.typography.labelLarge)
                Text("+Z ↑    +X →", style = MaterialTheme.typography.labelMedium)
            }
            Canvas(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp))
                .background(scheme.surfaceVariant.copy(alpha = .55f))
                .onSizeChanged { canvasSize = it }
                .pointerInput(viewport, scanning) {
                    if (scanning) detectTapGestures { tap ->
                        FloorMap.position(viewport, tap.x, tap.y)?.let { x = it.x.toString(); z = it.z.toString() }
                    }
                }
                .semantics { contentDescription = "Peta 2D koordinat manual, ${points.size} titik pengukuran. Posisi juga dapat diketik pada kolom X dan Z." }) {
                val mode = points.lastOrNull()?.mode
                if (mode != null) drawFloor(field, viewport, mode, points.last().reading.unit)
                val step = viewport.gridMetres
                var gx = floor(viewport.worldX(0f) / step) * step
                var gz = floor(viewport.worldV(size.height) / step) * step
                repeat(64) {
                    val xp = viewport.project(gx, bounds.centerV).x
                    if (xp in 0f..size.width) drawLine(scheme.outlineVariant, Offset(xp, 0f), Offset(xp, size.height))
                    gx += step
                    val yp = viewport.project(bounds.centerX, gz).y
                    if (yp in 0f..size.height) drawLine(scheme.outlineVariant, Offset(0f, yp), Offset(size.width, yp))
                    gz += step
                }
                val corner = viewport.project(0.0, room.depth.toDouble())
                val opposite = viewport.project(room.width.toDouble(), 0.0)
                drawRect(scheme.onSurfaceVariant, Offset(corner.x, corner.y),
                    Size(opposite.x - corner.x, opposite.y - corner.y), style = Stroke(1.5.dp.toPx()))
                rendered.forEach { p ->
                    val pixel = viewport.project(p)
                    val center = Offset(pixel.x, pixel.y)
                    val color = Color(HeatmapPalette.color(p.mode, p.reading.unit, checkNotNull(p.reading.value)))
                    drawCircle(color, 5.dp.toPx(), center)
                    drawCircle(scheme.surface, 5.dp.toPx(), center, style = Stroke(1.dp.toPx()))
                }
                if (scanning && position != null) {
                    val p = viewport.project(position.x.toDouble(), position.z.toDouble())
                    val arm = 13.dp.toPx()
                    drawCircle(scheme.primary, 9.dp.toPx(), Offset(p.x, p.y), style = Stroke(2.5.dp.toPx()))
                    drawLine(scheme.primary, Offset(p.x - arm, p.y), Offset(p.x + arm, p.y), 1.5.dp.toPx())
                    drawLine(scheme.primary, Offset(p.x, p.y - arm), Offset(p.x, p.y + arm), 1.5.dp.toPx())
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Estimasi area di sekitar titik", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Switch(checked = showArea, onCheckedChange = { showArea = it })
            }
            points.lastOrNull()?.let {
                Text(String.format(Locale.US, "Titik #%d · X %.2f, Z %.2f m · %s",
                    it.index, it.x, it.z, it.reading.displayText()), style = MaterialTheme.typography.bodySmall)
            }
            Text("Lingkaran adalah nilai asli. Area transparan adalah estimasi dari titik terdekat, muncul setelah dua posisi, dan tidak memperhitungkan dinding. Ekspor hanya memuat titik asli.",
                style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}

internal fun DrawScope.drawFloor(field: FloorField, viewport: ReviewViewport, mode: ScanMode, unit: String) {
    if (field.cells.isEmpty()) return
    // Squares overlap by a pixel to hide seams, so transparency applies to the layer, not to each one.
    val side = (field.cellMetres * viewport.pixelsPerMetre).toFloat() + 1f
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = .45f })
        field.cells.forEach { cell ->
            val p = viewport.project(cell.x, cell.z)
            drawRect(Color(HeatmapPalette.color(mode, unit, cell.value)), Offset(p.x - side / 2, p.y - side / 2), Size(side, side))
        }
        canvas.restore()
    }
}
