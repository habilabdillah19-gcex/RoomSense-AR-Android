package com.roomsense.ar

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** UI mutations and renderer callbacks arrive on the main thread. IO is serialized. */
class RoomSenseViewModel(application: Application) : AndroidViewModel(application) {
    private val sound = SoundMonitor(viewModelScope)
    private val network = PingMonitor(application, viewModelScope)
    val soundReading = sound.reading
    val networkReading = network.reading

    private val store = SessionStore(application)
    private val pendingSave = Channel<List<ScanSession>>(Channel.CONFLATED)
    private val _sessions = MutableStateFlow<List<ScanSession>>(emptyList())
    val sessions: StateFlow<List<ScanSession>> = _sessions
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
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
                if (loaded != restored) pendingSave.trySend(restored)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _storageError.value = "Riwayat gagal dibaca. Scan baru dinonaktifkan agar data tidak tertimpa."
            }
            for (snapshot in pendingSave) {
                try {
                    withContext(Dispatchers.IO) { store.save(snapshot) }
                    _storageError.value = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _storageError.value = "Gagal menyimpan sesi. Segera ekspor data dan coba simpan lagi."
                }
            }
        }
    }

    fun updateArStatus(status: ArStatus) {
        val active = _sessions.value.firstOrNull { it.id == _activeId.value }
        if (active != null && status.frameId != active.frameId) stopScan()
        _arStatus.value = status
    }

    fun startScan(mode: ScanMode, name: String, offsetDb: Double?, target: TcpTarget?): String? {
        if (!_ready.value) return "Riwayat belum siap."
        if (_storageError.value != null) return "Selesaikan masalah penyimpanan terlebih dahulu."
        if (_activeId.value != null) return "Sesi sedang berjalan."
        val status = _arStatus.value
        val frameId = status.frameId ?: return "AR belum siap."
        if (!status.tracking) return "Tunggu sampai tracking AR aktif."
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
        if (frameId != session.frameId || sample.mode != session.mode || sample.index != session.samples.size + 1) return
        updateSessions(_sessions.value.map { if (it.id == id) it.copy(samples = it.samples + sample) else it })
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
        if (_ready.value) pendingSave.trySend(_sessions.value)
    }

    fun deleteSession(id: String) {
        if (id == _activeId.value || !_ready.value) return
        updateSessions(_sessions.value.filterNot { it.id == id })
    }

    private fun updateSessions(sessions: List<ScanSession>) {
        _sessions.value = sessions
        pendingSave.trySend(sessions)
    }

    override fun onCleared() {
        sound.stop()
        network.stop()
        pendingSave.close()
        super.onCleared()
    }
}
