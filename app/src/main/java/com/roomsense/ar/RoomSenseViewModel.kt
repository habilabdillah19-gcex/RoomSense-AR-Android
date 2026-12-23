package com.roomsense.ar

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import org.json.JSONException

data class TransferUi(val busy: Boolean = false, val message: String? = null, val error: Boolean = false)

private data class SaveRequest(val sessions: List<ScanSession>, val committed: CompletableDeferred<Boolean>? = null)

/** UI mutations and renderer callbacks arrive on the main thread. IO is serialized. */
class RoomSenseViewModel(application: Application) : AndroidViewModel(application) {
    private val sound = SoundMonitor(viewModelScope)
    private val network = PingMonitor(application, viewModelScope)
    val soundReading = sound.reading
    val networkReading = network.reading

    private val store = SessionStore(application)
    private val pendingSave = Channel<SaveRequest>(Channel.CONFLATED)
    private val _sessions = MutableStateFlow<List<ScanSession>>(emptyList())
    val sessions: StateFlow<List<ScanSession>> = _sessions
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
    private val _transferUi = MutableStateFlow(TransferUi())
    val transferUi: StateFlow<TransferUi> = _transferUi
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError
    private val _arStatus = MutableStateFlow(ArStatus("Izinkan kamera untuk menyiapkan AR"))
    val arStatus: StateFlow<ArStatus> = _arStatus
    private val _clearTrigger = MutableStateFlow(0)
    val clearTrigger: StateFlow<Int> = _clearTrigger

    init {
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { store.load() }
                // An interrupted process cannot resume its old AR coordinate frame.
                val restored = loaded.map { s ->
                    if (s.endedAt == null) s.copy(endedAt = s.samples.lastOrNull()?.timestampIso ?: s.startedAt) else s
                }
                _sessions.value = restored
                _ready.value = true
                if (loaded != restored) pendingSave.trySend(SaveRequest(restored))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _storageError.value = "Riwayat gagal dibaca. Scan baru dinonaktifkan agar data tidak tertimpa."
            }
            for (request in pendingSave) {
                try {
                    withContext(Dispatchers.IO) { store.save(request.sessions) }
                    _storageError.value = null
                    request.committed?.complete(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _storageError.value = "Gagal menyimpan sesi. Segera ekspor data dan coba simpan lagi."
                    request.committed?.complete(false)
                }
            }
        }
    }

    fun updateArStatus(status: ArStatus) {
        val active = _sessions.value.firstOrNull { it.id == _activeId.value }
        if (active != null && active.coordinateSource == CoordinateSource.ARCORE && status.frameId != active.frameId) stopScan()
        _arStatus.value = status
    }

    fun startScan(mode: ScanMode, name: String, offsetDb: Double?, target: TcpTarget?, manual: Boolean = false): String? {
        if (_transferUi.value.busy) return "Tunggu hingga proses backup atau impor selesai."
        if (!_ready.value) return "Riwayat belum siap."
        if (_storageError.value != null) return "Selesaikan masalah penyimpanan terlebih dahulu."
        if (_activeId.value != null) return "Sesi sedang berjalan."
        val status = _arStatus.value
        val frameId = if (manual) CoordinateSource.newManualFrameId() else {
            if (!status.tracking || status.unsupported) return "Tunggu sampai tracking AR aktif."
            status.frameId ?: return "AR belum siap."
        }
        if (mode in setOf(ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL) && target == null) return "Target TCP belum valid."
        val session = ScanSession(name = name.trim().ifBlank { "Scan ${_sessions.value.size + 1}" },
            frameId = frameId, mode = mode, startedElapsedMs = SystemClock.elapsedRealtime())
        _activeId.value = session.id
        updateSessions(listOf(session) + _sessions.value)
        if (mode == ScanMode.SOUND) sound.start(offsetDb) else network.start(mode, target)
        return null
    }

    fun record(sample: RoomSample, frameId: String) {
        val id = _activeId.value ?: return
        if (sample.sessionId != id || sample.reading.status != ReadingStatus.VALID) return
        val session = _sessions.value.firstOrNull { it.id == id } ?: return
        if (session.coordinateSource != CoordinateSource.ARCORE || frameId != session.frameId ||
            sample.mode != session.mode || sample.index != session.samples.size + 1) return
        updateSessions(_sessions.value.map { if (it.id == id) it.copy(samples = it.samples + sample) else it })
    }

    fun recordManual(position: ManualPosition): String? {
        val id = _activeId.value ?: return "Mulai sesi manual terlebih dahulu."
        val session = _sessions.value.firstOrNull { it.id == id } ?: return "Sesi belum tersedia."
        if (_storageError.value != null) return "Selesaikan masalah penyimpanan terlebih dahulu."
        val reading = if (session.mode == ScanMode.SOUND) soundReading.value else networkReading.value
        val sample = try {
            ManualCapture.capture(session, position, reading, SystemClock.elapsedRealtime(), Instant.now().toString())
        } catch (e: IllegalArgumentException) {
            return e.message
        }
        updateSessions(_sessions.value.map { if (it.id == id) it.copy(samples = it.samples + sample) else it })
        return null
    }

    fun stopScan() {
        val id = _activeId.value
        _activeId.value = null
        sound.stop()
        network.stop()
        if (id != null) updateSessions(_sessions.value.map {
            if (it.id == id) it.copy(endedAt = Instant.now().toString()) else it
        })
    }

    fun clearMarkers() {
        // The user can clear the view without deleting recorded history.
        stopScan()
        _clearTrigger.value++
    }

    fun retrySave() {
        if (_ready.value && !_transferUi.value.busy) pendingSave.trySend(SaveRequest(_sessions.value))
    }

    fun deleteSession(id: String) {
        if (id == _activeId.value || !_ready.value || _transferUi.value.busy) return
        updateSessions(_sessions.value.filterNot { it.id == id })
    }

    fun clearTransferMessage() {
        if (!_transferUi.value.busy) _transferUi.value = TransferUi()
    }

    fun backupTo(uri: Uri) {
        if (!beginTransfer(importing = false)) return
        val snapshot = _sessions.value
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    SessionTransfer.encode(snapshot)
                }
                withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    checkNotNull(resolver.openOutputStream(uri, "wt")) { "File tujuan tidak tersedia." }.use {
                        it.write(bytes)
                        it.flush()
                    }
                }
                _transferUi.value = TransferUi(message = "Backup tersimpan: ${snapshot.size} sesi, ${snapshot.sumOf { it.samples.size.toLong() }} titik. Simpan file di luar folder aplikasi.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _transferUi.value = TransferUi(message = e.message ?: "Backup tidak dapat dibuat.", error = true)
            } catch (_: Exception) {
                _transferUi.value = TransferUi(message = "Backup gagal ditulis. Jangan gunakan file tujuan yang belum lengkap.", error = true)
            }
        }
    }

    fun importFrom(uri: Uri) {
        if (!beginTransfer(importing = true)) return
        viewModelScope.launch {
            try {
                val incoming = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val bytes = checkNotNull(resolver.openInputStream(uri)) { "File tidak tersedia." }.use(SessionTransfer::readBounded)
                    SessionTransfer.decode(bytes)
                }
                val existing = _sessions.value
                val merge = withContext(Dispatchers.Default) { SessionTransfer.merge(existing, incoming) }
                if (merge.added > 0) {
                    // All mutations are blocked while this transfer is busy. Only the serial
                    // writer may touch AtomicFile; publish restored sessions after commit succeeds.
                    val committed = CompletableDeferred<Boolean>()
                    check(pendingSave.trySend(SaveRequest(merge.sessions, committed)).isSuccess)
                    if (!committed.await()) {
                        _transferUi.value = TransferUi(message = "Impor gagal disimpan. Sesi lama tidak diganti.", error = true)
                        return@launch
                    }
                    _sessions.value = merge.sessions
                }
                _transferUi.value = TransferUi(
                    message = "${merge.added} sesi dipulihkan · ${merge.duplicates} duplikat dilewati · ${merge.conflicts} konflik dilewati. Sesi lama tetap tersimpan.",
                    error = merge.conflicts > 0
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: JSONException) {
                _transferUi.value = TransferUi(message = "File bukan JSON ekspor atau backup RoomSense yang lengkap.", error = true)
            } catch (e: IllegalArgumentException) {
                _transferUi.value = TransferUi(message = e.message ?: "JSON tidak valid.", error = true)
            } catch (_: Exception) {
                _transferUi.value = TransferUi(message = "Impor gagal. Sesi lama tidak diganti.", error = true)
            }
        }
    }

    private fun beginTransfer(importing: Boolean): Boolean {
        if (_transferUi.value.busy) return false
        if (!_ready.value || _activeId.value != null || (importing && _storageError.value != null)) {
            _transferUi.value = TransferUi(message = "Akhiri scan dan pastikan riwayat siap sebelum transfer.", error = true)
            return false
        }
        _transferUi.value = TransferUi(busy = true, message = if (importing) "Memvalidasi dan memulihkan sesi…" else "Menyiapkan backup…")
        return true
    }

    private fun updateSessions(sessions: List<ScanSession>) {
        _sessions.value = sessions
        pendingSave.trySend(SaveRequest(sessions))
    }

    override fun onCleared() {
        sound.stop()
        network.stop()
        pendingSave.close()
        super.onCleared()
    }
}
