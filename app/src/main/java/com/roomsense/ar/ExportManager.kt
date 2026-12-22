package com.roomsense.ar

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object ExportManager {
    fun exportCsv(context: Context, session: ScanSession): File =
        write(context, session, "csv", ExportCodec.csv(session))

    fun exportJson(context: Context, session: ScanSession): File =
        write(context, session, "json", ExportCodec.json(session))

    private fun write(context: Context, session: ScanSession, extension: String, content: String): File {
        val dir = File(context.cacheDir, "exports")
        check(dir.isDirectory || dir.mkdirs()) { "Folder ekspor tidak tersedia." }
        val prefix = "roomsense_${session.id.take(8)}_"
        return File.createTempFile(prefix, ".$extension", dir).also {
            try {
                it.writeText(content, Charsets.UTF_8)
            } catch (e: Exception) {
                it.delete()
                throw e
            }
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("RoomSense export", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Bagikan hasil scan"))
    }
}
