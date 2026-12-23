package com.roomsense.ar

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant

data class ImportMerge(
    val sessions: List<ScanSession>,
    val added: Int,
    val duplicates: Int,
    val conflicts: Int
)

/** User-selected RoomSense v1 JSON only. Imported sessions are never live AR sessions. */
object SessionTransfer {
    const val MAX_BYTES = 16 * 1024 * 1024
    const val MAX_SESSIONS = 1000
    const val MAX_SAMPLES = 30_000
    private val safeId = Regex("[A-Za-z0-9._:-]{1,128}")

    fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) {
                val next = input.read()
                if (next < 0) break
                require(output.size() < MAX_BYTES) { "File melebihi batas 16 MiB." }
                output.write(next)
            } else {
                require(n <= MAX_BYTES - output.size()) { "File melebihi batas 16 MiB." }
                output.write(buffer, 0, n)
            }
        }
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): List<ScanSession> {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "File kosong atau melebihi batas 16 MiB." }
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: Exception) {
            throw IllegalArgumentException("File bukan JSON UTF-8 yang valid.")
        }
        checkDepth(text)
        val root = JSONObject(text)
        require(versionOne(root)) { "Versi JSON RoomSense tidak didukung." }
        require(root.has("sessions") != root.has("session_id")) { "Pilih file JSON ekspor atau backup RoomSense." }
        val objects = if (root.has("sessions")) {
            val arr = root.getJSONArray("sessions")
            require(arr.length() in 1..MAX_SESSIONS) { "Jumlah sesi dalam backup tidak didukung." }
            List(arr.length()) { arr.getJSONObject(it) }
        } else listOf(root)
        var total = 0
        val ids = HashSet<String>()
        return objects.map { obj ->
            require(versionOne(obj) && obj.optString("coordinate_system") ==
                CoordinateSource.fromFrameId(obj.optString("frame_id")).jsonLabel) {
                "Format atau sistem koordinat sesi tidak didukung."
            }
            val samples = obj.getJSONArray("samples")
            require(samples.length() <= MAX_SAMPLES - total) { "Backup melebihi 30.000 sampel." }
            total += samples.length()
            for (i in 0 until samples.length()) {
                val item = samples.getJSONObject(i)
                val index = item.opt("index")
                require(index is Number && index.toDouble().let { it in 1.0..Int.MAX_VALUE.toDouble() && it % 1.0 == 0.0 }) {
                    "Indeks sampel tidak valid."
                }
                val measurement = item.getJSONObject("measurement")
                require(isFiniteNumber(measurement.opt("value"))) { "Nilai pengukuran tidak valid." }
                listOf("raw_dbfs", "calibration_offset_db").forEach { field ->
                    require(measurement.isNull(field) || isFiniteNumber(measurement.opt(field))) { "Kalibrasi tidak valid." }
                }
                val position = item.getJSONObject("position")
                require(listOf("x", "y", "z").all { isFiniteNumber(position.opt(it)) }) { "Koordinat tidak valid." }
            }
            ExportCodec.readSession(obj).also { session ->
                validate(session)
                require(ids.add(session.id)) { "Backup memiliki ID sesi ganda." }
            }
        }
    }

    fun encode(sessions: List<ScanSession>): ByteArray {
        require(sessions.size in 1..MAX_SESSIONS) { "Backup harus berisi 1–1.000 sesi selesai." }
        require(sessions.sumOf { it.samples.size.toLong() } <= MAX_SAMPLES.toLong()) { "Backup melebihi 30.000 sampel. Ekspor sesi secara terpisah." }
        val ids = HashSet<String>()
        sessions.forEach {
            validate(it)
            require(ids.add(it.id)) { "ID sesi ganda; backup tidak dibuat." }
        }
        val bytes = ExportCodec.sessionsJson(sessions).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Backup melebihi batas 16 MiB. Ekspor sesi secara terpisah." }
        return bytes
    }

    /** Same ID + same persisted contents = duplicate. Same ID + changed contents = conflict, never overwrite. */
    fun merge(existing: List<ScanSession>, imported: List<ScanSession>): ImportMerge {
        val known = existing.associateBy { it.id }.toMutableMap()
        val added = ArrayList<ScanSession>()
        var duplicates = 0
        var conflicts = 0
        for (session in imported) {
            val old = known[session.id]
            if (old == null) {
                val completed = persisted(session)
                known[session.id] = completed
                added.add(completed)
            } else if (persisted(old) == persisted(session)) duplicates++
            else conflicts++
        }
        // Sort by actual instant, not lexicographical text with varying fractional seconds.
        val merged = if (added.isEmpty()) existing else (existing + added).sortedByDescending {
            runCatching { Instant.parse(it.startedAt) }.getOrDefault(Instant.EPOCH)
        }
        return ImportMerge(merged, added.size, duplicates, conflicts)
    }

    private fun persisted(session: ScanSession): ScanSession = session.copy(
        startedElapsedMs = 0,
        samples = session.samples.sortedBy { it.index }.map { sample ->
            sample.copy(reading = sample.reading.copy(elapsedMs = 0))
        }
    )

    private fun validate(session: ScanSession) {
        require(safeId.matches(session.id) && safeId.matches(session.frameId)) { "ID sesi atau frame tidak valid." }
        require(session.name.isNotBlank() && session.name.length <= 256) { "Nama sesi tidak valid." }
        require(validTime(session.startedAt) && session.endedAt?.let(::validTime) == true) {
            "Hanya sesi selesai dengan timestamp valid yang dapat dipulihkan."
        }
        val ids = HashSet<String>()
        val indexes = HashSet<Int>()
        val expectedUnits = when (session.mode) {
            ScanMode.SOUND -> setOf("dBFS", "dB SPL (est.)", "dB SPL")
            ScanMode.WIFI_RSSI -> setOf("dBm")
            ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> setOf("ms")
        }
        for (sample in session.samples) {
            val r = sample.reading
            require(sample.sessionId == session.id && sample.mode == session.mode &&
                safeId.matches(sample.id) && ids.add(sample.id) && sample.index > 0 && indexes.add(sample.index)) {
                "Identitas atau mode sampel tidak konsisten."
            }
            require(sample.x.isFinite() && sample.y.isFinite() && sample.z.isFinite()) { "Koordinat sampel tidak valid." }
            if (session.coordinateSource == CoordinateSource.MANUAL) {
                require(sample.y == 0f && ManualPosition.isValid(sample.x, sample.z)) { "Koordinat manual harus berada pada bidang X/Z, Y=0." }
            }
            require(r.status == ReadingStatus.VALID && r.value?.isFinite() == true &&
                r.unit in expectedUnits && (r.rawDbfs == null || r.rawDbfs.isFinite()) &&
                (r.calibrationOffsetDb == null || r.calibrationOffsetDb.isFinite())) { "Nilai atau unit sampel tidak valid." }
            require(validTime(sample.timestampIso) && validTime(r.timestampIso)) { "Timestamp sampel tidak valid." }
            require(r.source.length <= 512 && r.detail.length <= 1024) { "Metadata sampel terlalu panjang." }
        }
    }

    private fun isFiniteNumber(value: Any?): Boolean = value is Number && value.toDouble().isFinite()
    private fun versionOne(obj: JSONObject): Boolean = (obj.opt("schema_version") as? Number)?.toDouble() == 1.0
    private fun validTime(value: String): Boolean = value.length <= 64 && runCatching { Instant.parse(value) }.isSuccess

    /** Reject deeply nested data before handing it to the platform JSON parser. */
    private fun checkDepth(text: String) {
        val stack = CharArray(32)
        var depth = 0
        var started = false
        var finished = false
        var quoted = false
        var escaped = false
        for (c in text) {
            if (quoted) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> quoted = false
                }
            } else {
                if (depth == 0) {
                    if (c.isWhitespace()) continue
                    require(!finished && !started && c == '{') { "File harus berisi satu objek JSON RoomSense." }
                    started = true
                }
                when (c) {
                    '"' -> quoted = true
                    '{', '[' -> {
                        require(depth < stack.size) { "Struktur JSON terlalu dalam." }
                        stack[depth++] = c
                    }
                    '}', ']' -> {
                        require(depth > 0 && stack[depth - 1] == (if (c == '}') '{' else '[')) { "Struktur JSON tidak valid." }
                        depth--
                        if (depth == 0) finished = true
                    }
                }
            }
        }
        require(started && finished && depth == 0 && !quoted && !escaped) { "Struktur JSON tidak lengkap." }
    }
}
