package com.roomsense.ar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun SessionComparisonDialog(session: ScanSession, sessions: List<ScanSession>, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val candidates = remember(session, sessions) { SessionComparison.candidates(session, sessions) }
    var otherId by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    val other = candidates.firstOrNull { it.id == otherId }
    val result = remember(session, other) { other?.let { SessionComparison.of(session, it) } }

    Dialog(onDismissRequest = { if (other != null) otherId = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = scheme.background, contentColor = scheme.onBackground) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { if (other != null) otherId = null else onDismiss() }) {
                        Icon(Icons.Default.ArrowBack, if (other != null) "Pilih sesi lain" else "Kembali ke detail sesi")
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Bandingkan sesi", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(session.mode.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (other == null || result == null) {
                        Text("Pilih sesi pembanding untuk \"${session.name}\".")
                        if (candidates.isEmpty()) Text("Belum ada sesi selesai lain dengan mode dan unit yang sama.",
                            style = MaterialTheme.typography.bodySmall)
                        candidates.forEach { item ->
                            OutlinedCard(onClick = { otherId = item.id }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(item.name, fontWeight = FontWeight.SemiBold)
                                    Text("${item.samples.size} titik • ${localDate(item.startedAt)}", style = MaterialTheme.typography.bodySmall)
                                    Text(item.coordinateSource.title, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    } else {
                        val (before, after) = SessionComparison.ordered(session, other)
                        ComparisonResult(before, after, result)
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonResult(before: ScanSession, after: ScanSession, result: SessionComparison) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when (result.verdict) {
                ComparisonVerdict.BETTER -> "Rata-rata membaik"
                ComparisonVerdict.SIMILAR -> "Rata-rata hampir sama"
                ComparisonVerdict.WORSE -> "Rata-rata memburuk"
            }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(signed(result.meanDelta, result.deltaUnit), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Titik terburuk: ${plain(result.worstBefore)} menjadi ${plain(result.worstAfter)} ${result.unit} (${signed(result.worstDelta, result.deltaUnit)})",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    SessionColumn("Sebelum", before, result.before, result.bandsBefore)
    SessionColumn("Sesudah", after, result.after, result.bandsAfter)
    Text("Hanya sebaran nilai yang dibandingkan. Titik asal tiap sesi berbeda, jadi posisi titik tidak dicocokkan. Agar adil, lewati rute yang sama pada kedua sesi.",
        style = MaterialTheme.typography.bodySmall)
    Text("Selisih rata-rata di bawah ${plain(SessionComparison.similarWithin(before.mode))} ${result.deltaUnit} dianggap hampir sama. Ini aturan tampilan, bukan uji statistik.",
        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
}

@Composable
private fun SessionColumn(label: String, session: ScanSession, summary: SessionSummary, bands: BandShare) {
    val scheme = MaterialTheme.colorScheme
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            Text(session.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${localDate(session.startedAt)} • ${summary.count} titik", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("Min" to summary.minimum, "Rata-rata" to summary.mean, "Maks" to summary.maximum).forEach { (title, value) ->
                    Column {
                        Text(title, style = MaterialTheme.typography.labelSmall)
                        Text("${plain(value)} ${summary.unit}", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            val shares = listOf(
                Triple("Baik", bands.good, HeatmapPalette.COOL),
                Triple("Sedang", bands.fair, HeatmapPalette.MID),
                Triple("Buruk", bands.poor, HeatmapPalette.HOT)
            )
            val text = shares.joinToString(" · ") { (name, share, _) -> "$name ${(share * 100).roundToInt()}%" }
            Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(6.dp)).semantics { contentDescription = text }) {
                shares.filter { it.second > 0 }.forEach { (_, share, color) ->
                    Box(Modifier.weight(share.toFloat()).fillMaxHeight().background(Color(color)))
                }
            }
            Text(text, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun plain(value: Double) = String.format(Locale.US, "%.1f", value)
private fun signed(value: Double, unit: String) = String.format(Locale.US, "%+.1f %s", value, unit)
