package com.roomsense.ar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SessionTransferPanel(
    sessionCount: Int,
    pointCount: Long,
    state: TransferUi,
    canImport: Boolean,
    canBackup: Boolean,
    onImport: () -> Unit,
    onBackup: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backup & pemulihan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("$sessionCount sesi · $pointCount titik", style = MaterialTheme.typography.labelMedium)
            Text("Simpan backup JSON di luar folder aplikasi. Impor file ekspor JSON lama atau backup; sesi yang sama tidak ditimpa atau digandakan.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = onBackup, enabled = canBackup && !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Backup semua sesi")
            }
            OutlinedButton(onClick = onImport, enabled = canImport && !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Impor JSON")
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (state.error) colors.error else colors.onSurfaceVariant)
            }
            Text("Batas file 16 MiB · 1.000 sesi · 30.000 titik per backup. CSV tetap dapat diekspor untuk analisis, tetapi tidak dapat dipulihkan.",
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
