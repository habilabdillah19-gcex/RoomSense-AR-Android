package com.roomsense.ar

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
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
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant

/** A TCP connect measurement, not ICMP. Only one explicit endpoint is probed. */
class PingMonitor(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val _reading = MutableStateFlow(SensorReading())
    val reading: StateFlow<SensorReading> = _reading
    private val resourceLock = Mutex()
    private val stateLock = Any()
    private var generation = 0L
    private var activeSocket: Socket? = null
    private var job: Job? = null

    fun start(mode: ScanMode, target: TcpTarget?) {
        require(mode != ScanMode.SOUND)
        require(mode == ScanMode.WIFI_RSSI || target != null)
        stop()
        val token = synchronized(stateLock) { generation }
        job = scope.launch(Dispatchers.IO) {
            resourceLock.withLock {
                while (currentCoroutineContext().isActive) {
                    val result = if (mode == ScanMode.WIFI_RSSI) measureRssi() else measureTcp(token, checkNotNull(target))
                    synchronized(stateLock) { if (generation == token) _reading.value = result }
                    delay(1000)
                }
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            generation++
            _reading.value = SensorReading()
            runCatching { activeSocket?.close() }
            activeSocket = null
        }
        job?.cancel()
        job = null
    }

    private fun measureTcp(token: Long, target: TcpTarget): SensorReading {
        val source = "tcp_connect:${target}"
        return try {
            // DNS resolution is outside the TCP timing; a DNS failure is not a timeout reading.
            val address = InetSocketAddress(target.host, target.port)
            if (address.isUnresolved) throw UnknownHostException(target.host)
            Socket().use { socket ->
                synchronized(stateLock) {
                    if (token != generation) throw CancellationException()
                    activeSocket = socket
                }
                try {
                    val start = System.nanoTime()
                    socket.connect(address, 2000)
                    valid((System.nanoTime() - start) / 1_000_000.0, "ms", source)
                } finally {
                    synchronized(stateLock) { if (activeSocket === socket) activeSocket = null }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            SensorReading(ReadingStatus.TIMEOUT, source = source, detail = "Koneksi TCP melebihi 2 detik")
        } catch (_: UnknownHostException) {
            SensorReading(ReadingStatus.ERROR, source = source, detail = "Hostname tidak ditemukan")
        } catch (_: ConnectException) {
            SensorReading(ReadingStatus.ERROR, source = source, detail = "Koneksi ditolak atau tidak dapat dijangkau")
        } catch (_: Exception) {
            SensorReading(ReadingStatus.ERROR, source = source, detail = "Koneksi TCP gagal")
        }
    }

    @Suppress("DEPRECATION")
    private fun measureRssi(): SensorReading {
        return try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
                ?: return SensorReading(ReadingStatus.UNAVAILABLE, detail = "Layanan jaringan tidak tersedia")
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                return SensorReading(ReadingStatus.UNAVAILABLE, detail = "Jaringan aktif bukan Wi-Fi")
            }
            val info = if (Build.VERSION.SDK_INT >= 31) caps.transportInfo as? WifiInfo
                else app.getSystemService(WifiManager::class.java)?.connectionInfo
            val rssi = info?.rssi
            if (rssi == null || rssi !in -126..-1)
                SensorReading(ReadingStatus.UNAVAILABLE, detail = "RSSI Wi-Fi tidak tersedia")
            else valid(rssi.toDouble(), "dBm", "wifi_rssi")
        } catch (_: Exception) {
            SensorReading(ReadingStatus.ERROR, detail = "Tidak dapat membaca kekuatan sinyal Wi-Fi")
        }
    }

    private fun valid(value: Double, unit: String, source: String) = SensorReading(
        status = ReadingStatus.VALID, value = value, unit = unit, source = source,
        timestampIso = Instant.now().toString(), elapsedMs = SystemClock.elapsedRealtime()
    )
}
