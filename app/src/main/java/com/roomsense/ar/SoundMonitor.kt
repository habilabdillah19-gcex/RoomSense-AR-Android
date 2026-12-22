package com.roomsense.ar

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/** The UI checks RECORD_AUDIO before calling start. No PCM audio is stored. */
class SoundMonitor(private val scope: CoroutineScope) {
    private val _reading = MutableStateFlow(SensorReading())
    val reading: StateFlow<SensorReading> = _reading
    private val resourceLock = Mutex()
    private val stateLock = Any()
    private var generation = 0L
    private var job: Job? = null

    private fun publish(token: Long, reading: SensorReading) = synchronized(stateLock) {
        if (generation == token) _reading.value = reading
    }

    @SuppressLint("MissingPermission")
    fun start(offsetDb: Double?) {
        require(offsetDb == null || offsetDb.isFinite())
        stop()
        val token = synchronized(stateLock) { generation }
        job = scope.launch(Dispatchers.IO) {
            resourceLock.withLock {
                var recorder: AudioRecord? = null
                try {
                    val sampleRate = 16000
                    val minimum = AudioRecord.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    check(minimum > 0) { "Ukuran buffer audio tidak valid ($minimum)." }
                    val bufferSize = maxOf(minimum, sampleRate / 5 * 2)
                    val audio = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
                    recorder = audio
                    check(audio.state == AudioRecord.STATE_INITIALIZED) { "Mikrofon tidak dapat diinisialisasi." }
                    audio.startRecording()
                    check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Mikrofon tidak mulai merekam." }
                    val buffer = ShortArray(1600)
                    var sumSquares = 0.0
                    var count = 0
                    var smoothed: Double? = null
                    var lastAudioAt = SystemClock.elapsedRealtime()
                    while (currentCoroutineContext().isActive) {
                        val read = audio.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                        check(read >= 0) { "Pembacaan mikrofon gagal ($read)." }
                        if (read > 0) {
                            lastAudioAt = SystemClock.elapsedRealtime()
                            for (i in 0 until read) {
                                val sample = buffer[i] / 32768.0
                                sumSquares += sample * sample
                            }
                            count += read
                            if (count >= 3200) { // ~200 ms RMS window
                                val dbfs = MeasurementMath.dbfs(sumSquares, count)
                                val filtered = smoothed?.let { it * 0.7 + dbfs * 0.3 } ?: dbfs
                                smoothed = filtered
                                publish(token, SensorReading(
                                    status = ReadingStatus.VALID,
                                    value = MeasurementMath.calibratedDb(filtered, offsetDb),
                                    unit = if (offsetDb == null) "dBFS" else "dB SPL (est.)",
                                    source = "microphone_rms",
                                    timestampIso = Instant.now().toString(),
                                    elapsedMs = lastAudioAt,
                                    rawDbfs = filtered,
                                    calibrationOffsetDb = offsetDb,
                                    detail = if (offsetDb == null) "Belum dikalibrasi" else "Offset referensi; bukan meter tersertifikasi"
                                ))
                                sumSquares = 0.0
                                count = 0
                            }
                        } else if (SystemClock.elapsedRealtime() - lastAudioAt > 2500) {
                            publish(token, SensorReading(ReadingStatus.UNAVAILABLE, detail = "Tidak ada data audio"))
                        }
                        delay(20)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    publish(token, SensorReading(ReadingStatus.ERROR, detail = e.message ?: "Mikrofon tidak tersedia"))
                } finally {
                    recorder?.let { audio ->
                        runCatching {
                            if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
                        }
                        runCatching { audio.release() }
                    }
                }
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            generation++
            _reading.value = SensorReading()
        }
        job?.cancel()
        job = null
    }
}
