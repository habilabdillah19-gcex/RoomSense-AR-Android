package com.roomsense.ar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
    val bounds = remember(points) { SpatialReview.bounds(points, ReviewProjection.TOP) }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Pemetaan 2D manual", style = MaterialTheme.typography.titleMedium)
            Text("Tentukan titik asal (0,0) di ruangan. Ukur jarak X dan Z dalam meter dari titik asal; pindahkan perangkat, tunggu pembacaan stabil, lalu simpan titik.",
                style = MaterialTheme.typography.bodySmall)
            Text("Posisi tidak dilacak oleh kamera. Y=0 adalah bidang denah, bukan tinggi terukur.",
                style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            if (scanning) {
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
            Canvas(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp))
                .background(scheme.surfaceVariant.copy(alpha = .55f))
                .semantics { contentDescription = "Peta 2D koordinat manual, ${points.size} titik pengukuran." }) {
                val viewport = ReviewViewport(bounds, ReviewProjection.TOP, size.width, size.height,
                    paddingPx = 24.dp.toPx())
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
                rendered.forEach { p ->
                    val pixel = viewport.project(p)
                    val center = Offset(pixel.x, pixel.y)
                    val color = Color(HeatmapPalette.color(p.mode, p.reading.unit, checkNotNull(p.reading.value)))
                    drawCircle(color, 5.dp.toPx(), center)
                    if (p.id == points.lastOrNull()?.id) drawCircle(scheme.onSurface, 8.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                }
            }
            points.lastOrNull()?.let {
                Text(String.format(Locale.US, "Titik #%d · X %.2f, Z %.2f m · %s",
                    it.index, it.x, it.z, it.reading.displayText()), style = MaterialTheme.typography.bodySmall)
            }
            Text("Warna menunjukkan nilai sampel asli; bukan heatmap AR atau denah hasil sensor. Tinjauan spasial tersedia setelah sesi diakhiri.",
                style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}
