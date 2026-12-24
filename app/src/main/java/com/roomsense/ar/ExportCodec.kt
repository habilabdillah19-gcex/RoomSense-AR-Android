package com.roomsense.ar

import org.json.JSONArray
import org.json.JSONObject

/** v1 session schema: explicit non-geographic ARCore, ARKit or user-entered floor coordinates. */
object ExportCodec {
    fun csv(session: ScanSession): String = buildString {
        appendLine("session_id,session_name,frame_id,coordinate_system,session_started_at,session_ended_at,sample_id,index,timestamp_iso,measured_at,mode,status,value_numeric,unit,source,raw_dbfs,calibration_offset_db,label,pos_x_m,pos_y_m,pos_z_m")
        session.samples.sortedBy { it.index }.forEach { sample ->
            val r = sample.reading
            appendLine(listOf(
                cell(session.id), cell(session.name, protectFormula = true), cell(session.frameId), cell(session.coordinateSource.jsonLabel),
                cell(session.startedAt), cell(session.endedAt.orEmpty()), cell(sample.id), sample.index.toString(),
                cell(sample.timestampIso), cell(r.timestampIso), cell(sample.mode.name), cell(r.status.name),
                number(r.value), cell(r.unit), cell(r.source, protectFormula = true),
                number(r.rawDbfs), number(r.calibrationOffsetDb), cell(r.displayText(), protectFormula = true),
                number(sample.x.toDouble()), number(sample.y.toDouble()), number(sample.z.toDouble())
            ).joinToString(","))
        }
    }

    // CSV quoting plus spreadsheet formula protection for user-controlled strings.
    internal fun cell(value: String, protectFormula: Boolean = false): String {
        val safe = if (protectFormula && (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@') ||
                value.firstOrNull() in listOf('\r', '\n', '\t'))) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    private fun number(value: Double?): String = value?.takeIf { it.isFinite() }?.toString().orEmpty()

    fun json(session: ScanSession): String = sessionObject(session).toString(2)

    fun sessionsJson(sessions: List<ScanSession>): String =
        JSONObject().put("schema_version", 1).put("sessions", JSONArray().apply {
            sessions.forEach { put(sessionObject(it)) }
        }).toString()

    fun readSessions(text: String): List<ScanSession> {
        val root = JSONObject(text)
        require(root.getInt("schema_version") == 1) { "Versi penyimpanan sesi tidak didukung." }
        val array = root.getJSONArray("sessions")
        return List(array.length()) { readSession(array.getJSONObject(it)) }
    }

    private fun sessionObject(session: ScanSession): JSONObject = JSONObject().apply {
        put("schema_version", 1)
        put("session_id", session.id)
        put("name", session.name)
        put("frame_id", session.frameId)
        put("coordinate_system", session.coordinateSource.jsonLabel)
        put("mode", session.mode.name)
        put("started_at", session.startedAt)
        put("ended_at", session.endedAt ?: JSONObject.NULL)
        put("samples", JSONArray().apply {
            session.samples.sortedBy { it.index }.forEach { s ->
                put(JSONObject().apply {
                    put("sample_id", s.id)
                    put("session_id", s.sessionId)
                    put("index", s.index)
                    put("timestamp", s.timestampIso)
                    put("mode", s.mode.name)
                    put("measurement", JSONObject().apply {
                        put("status", s.reading.status.name)
                        putFinite("value", s.reading.value)
                        put("unit", s.reading.unit)
                        put("source", s.reading.source)
                        put("measured_at", s.reading.timestampIso)
                        putFinite("raw_dbfs", s.reading.rawDbfs)
                        putFinite("calibration_offset_db", s.reading.calibrationOffsetDb)
                        put("detail", s.reading.detail)
                        put("label", s.reading.displayText())
                    })
                    put("position", JSONObject().apply {
                        putFinite("x", s.x.toDouble())
                        putFinite("y", s.y.toDouble())
                        putFinite("z", s.z.toDouble())
                    })
                })
            }
        })
    }

    internal fun readSession(o: JSONObject): ScanSession {
        val id = o.getString("session_id")
        val frameId = o.getString("frame_id")
        val coordinateSource = CoordinateSource.fromFrameId(frameId)
        require(o.getString("coordinate_system") == coordinateSource.jsonLabel) { "Sumber koordinat tidak cocok dengan frame sesi." }
        val mode = ScanMode.valueOf(o.getString("mode"))
        val samples = o.getJSONArray("samples")
        val items = List(samples.length()) { i ->
            val item = samples.getJSONObject(i)
            require(item.getString("session_id") == id)
            require(ScanMode.valueOf(item.getString("mode")) == mode)
            val r = item.getJSONObject("measurement")
            val pos = item.getJSONObject("position")
            RoomSample(
                id = item.getString("sample_id"),
                sessionId = id,
                index = item.getInt("index"),
                timestampIso = item.getString("timestamp"),
                mode = mode,
                reading = SensorReading(
                    status = ReadingStatus.valueOf(r.getString("status")),
                    value = r.nullableDouble("value"),
                    unit = r.getString("unit"),
                    source = r.getString("source"),
                    timestampIso = r.getString("measured_at"),
                    rawDbfs = r.nullableDouble("raw_dbfs"),
                    calibrationOffsetDb = r.nullableDouble("calibration_offset_db"),
                    detail = r.optString("detail")
                ),
                x = pos.getDouble("x").toFloat(), y = pos.getDouble("y").toFloat(), z = pos.getDouble("z").toFloat()
            )
        }
        return ScanSession(id = id, name = o.getString("name"), frameId = frameId,
            mode = mode, startedAt = o.getString("started_at"),
            endedAt = if (o.isNull("ended_at")) null else o.getString("ended_at"), samples = items)
    }

    private fun JSONObject.putFinite(key: String, value: Double?) {
        put(key, value?.takeIf { it.isFinite() } ?: JSONObject.NULL)
    }
    private fun JSONObject.nullableDouble(key: String): Double? =
        if (isNull(key)) null else getDouble(key).takeIf { it.isFinite() }
}
