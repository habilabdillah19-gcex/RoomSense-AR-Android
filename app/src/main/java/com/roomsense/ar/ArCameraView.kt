package com.roomsense.ar

import android.app.Activity
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ArCameraView(
    activity: androidx.activity.ComponentActivity,
    request: ScanRequest?,
    clearTrigger: Int,
    visualization: VisualizationOptions,
    onVisualizationChanged: (HeatmapStats) -> Unit,
    onSampleRecorded: (RoomSample, String) -> Unit,
    onTrackingStatus: (ArStatus) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestSample by rememberUpdatedState(onSampleRecorded)
    val latestStatus by rememberUpdatedState(onTrackingStatus)
    val latestVisualization by rememberUpdatedState(onVisualizationChanged)
    val renderer = remember(activity) {
        ArRenderer(activity, { sample, frameId -> latestSample(sample, frameId) },
            { latestStatus(it) }, { latestVisualization(it) })
    }
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }

    SideEffect { renderer.updateRequest(request, clearTrigger, visualization) }

    AndroidView(modifier = modifier, factory = { ctx ->
        GLSurfaceView(ctx).apply {
            // Depth buffer is required for the spheres.
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            view = this
        }
    })

    DisposableEffect(activity, view) {
        val surface = view
        if (surface == null) {
            onDispose { }
        } else {
            val controller = ArSessionController(activity, surface, renderer)
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> controller.resume()
                    Lifecycle.Event.ON_PAUSE -> controller.pause()
                    Lifecycle.Event.ON_DESTROY -> controller.close()
                    else -> Unit
                }
            }
            // addObserver dispatches the current lifecycle state, including ON_RESUME
            // when the owner is already resumed. Do not request ARCore installation twice.
            activity.lifecycle.addObserver(observer)
            onDispose {
                activity.lifecycle.removeObserver(observer)
                controller.close()
            }
        }
    }
}

/** Session lifecycle is run on the UI thread; the GL thread is stopped before pause/close. */
private class ArSessionController(
    private val activity: Activity,
    private val view: GLSurfaceView,
    private val renderer: ArRenderer
) {
    private var session: Session? = null
    private var installRequested = false
    private var resumed = false
    private var closed = false

    fun resume() {
        if (closed || resumed) return
        // Ensure no GL work can race with session creation/resume.
        view.onPause()
        try {
            if (session == null) {
                val availability = ArCoreApk.getInstance().checkAvailability(activity)
                if (!availability.isSupported) {
                    renderer.report(if (availability == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE)
                        arSetupFailure("UnavailableDeviceNotCompatibleException")
                    else ArStatus("Dukungan AR belum terverifikasi",
                        guidance = "Gunakan mode manual 2D atau coba periksa ulang.", canRetry = true))
                    return
                }
                when (ArCoreApk.getInstance().requestInstall(activity, !installRequested)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                        installRequested = true
                        renderer.report(ArStatus("Instal Google Play Services for AR",
                            guidance = "Selesaikan instalasi layanan AR, lalu kembali ke RoomSense.", canRetry = true))
                        return
                    }
                    ArCoreApk.InstallStatus.INSTALLED -> Unit
                    else -> return
                }
                val newSession = Session(activity)
                session = newSession
                newSession.configure(Config(newSession).apply {
                    focusMode = Config.FocusMode.AUTO
                    planeFindingMode = Config.PlaneFindingMode.DISABLED
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                })
                renderer.attachSession(newSession, UUID.randomUUID().toString())
            }
            renderer.prepareResume()
            session?.resume()
            resumed = true
            renderer.report(ArStatus("Mencari tracking AR…", renderer.frameId))
            view.onResume()
        } catch (e: Exception) {
            // Keep the UI and stored sessions available if ARCore is unavailable.
            pause()
            renderer.detachSession()
            runCatching { session?.close() }
            session = null
            renderer.report(arSetupFailure(e.javaClass.simpleName))
        }
    }

    fun pause() {
        if (closed) return
        // onPause blocks until the render thread has stopped.
        view.onPause()
        runCatching { session?.pause() }
        resumed = false
        renderer.report(ArStatus("AR dijeda", renderer.frameId))
    }

    fun close() {
        if (closed) return
        pause()
        closed = true
        renderer.detachSession()
        runCatching { session?.close() }
        session = null
        renderer.releaseCallbacks()
    }
}

private data class Marker(val anchor: Anchor, val index: Int, val mode: ScanMode, val unit: String, val value: Double)
private data class TrackedMarker(val marker: Marker, val sample: SpatialValue)
private data class RenderRequest(val scan: ScanRequest?, val clearTrigger: Int, val visualization: VisualizationOptions)
private data class FieldResult(val generation: Long, val cells: List<HeatCell>)
private data class HeatBlob(val position: Vec3, val color: Long, val alpha: Float)

private class ArRenderer(
    private val activity: Activity,
    private val onSample: (RoomSample, String) -> Unit,
    private val onStatus: (ArStatus) -> Unit,
    private val onVisualization: (HeatmapStats) -> Unit
) : GLSurfaceView.Renderer {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var alive = true
    @Volatile private var session: Session? = null
    @Volatile var frameId: String? = null
        private set
    @Volatile private var request = RenderRequest(null, 0, VisualizationOptions())

    private var lastStatus: ArStatus? = null
    private val statusLock = Any()
    private var texture = 0
    private var boundTexture = false
    private var backgroundProgram = 0
    private var sphereProgram = 0
    private var heatProgram = 0
    // Program bindings belong to the current EGL context. Resolve them once per context.
    private val attribLocations = HashMap<Pair<Int, String>, Int>()
    private val uniformLocations = HashMap<Pair<Int, String>, Int>()
    private fun attrib(program: Int, name: String): Int =
        attribLocations.getOrPut(program to name) { GLES20.glGetAttribLocation(program, name) }
    private fun uniform(program: Int, name: String): Int =
        uniformLocations.getOrPut(program to name) { GLES20.glGetUniformLocation(program, name) }
    // The worker receives immutable numeric snapshots, never ARCore Anchor references.
    private val fieldWorker = Executors.newSingleThreadExecutor()
    private val fieldInFlight = AtomicBoolean(false)
    private val completedField = AtomicReference<FieldResult?>(null)
    private var fieldGeneration = 0L
    private var fieldCells: List<HeatCell> = emptyList()
    private var lastTrackedIds: List<Int> = emptyList()
    private var nextFieldMs = 0L
    private var lastFieldInput: List<SpatialValue> = emptyList()
    private var lastStats: HeatmapStats? = null
    private val heatVertices: FloatBuffer = ByteBuffer.allocateDirect(
        (SpatialHeatmap.MAX_SAMPLES + SpatialHeatmap.MAX_CELLS) * 6 * HEAT_STRIDE * 4
    ).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var width = 1
    private var height = 1
    private var previousRotation = -1
    private var geometryDirty = true
    private var glError = false
    private val markers = ArrayDeque<Marker>()
    private var activeSessionId: String? = null
    private var clearVersion = 0
    private var lastPosition: FloatArray? = null
    private var lastReadingTime = -1L
    private var sampleCounter = 0

    private val quad = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = floatBuffer(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
    private val sphere = createSphere(12, 16)
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val mvp = FloatArray(16)

    fun updateRequest(scan: ScanRequest?, clearTrigger: Int, visualization: VisualizationOptions) {
        request = RenderRequest(scan, clearTrigger, visualization)
    }

    fun attachSession(newSession: Session, id: String) {
        // Called before resume; the render thread does not use this session until assigned.
        frameId = id
        boundTexture = false
        geometryDirty = true
        session = newSession
    }

    fun prepareResume() {
        boundTexture = false
        geometryDirty = true
    }

    fun detachSession() {
        // UI thread only after GLSurfaceView.onPause().
        clearMarkers()
        session = null
        frameId = null
        activeSessionId = null
    }

    fun releaseCallbacks() {
        alive = false
        fieldWorker.shutdownNow()
        completedField.set(null)
        main.removeCallbacksAndMessages(null)
    }

    fun report(status: ArStatus) {
        synchronized(statusLock) {
            if (lastStatus == status || !alive) return
            lastStatus = status
            main.post { if (alive) onStatus(status) }
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.04f, 0.06f, 0.09f, 1f)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for (parameter in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, parameter, GLES20.GL_CLAMP_TO_EDGE)
        }
        for (parameter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, parameter, GLES20.GL_LINEAR)
        }
        boundTexture = false
        geometryDirty = true
        glError = false
        attribLocations.clear()
        uniformLocations.clear()
        try {
            backgroundProgram = createProgram(BACKGROUND_VERTEX, BACKGROUND_FRAGMENT)
            sphereProgram = createProgram(SPHERE_VERTEX, SPHERE_FRAGMENT)
            heatProgram = createProgram(HEAT_VERTEX, HEAT_FRAGMENT)
        } catch (e: Exception) {
            glError = true
            report(ArStatus("Renderer AR tidak tersedia", frameId, guidance = "Coba ulang kamera. Jika masalah berlanjut, riwayat tetap dapat dibuka.", canRetry = true))
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        geometryDirty = true
        GLES20.glViewport(0, 0, this.width, this.height)
    }

    @Suppress("DEPRECATION")
    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val pending = request
        if (clearVersion != pending.clearTrigger) {
            clearVersion = pending.clearTrigger
            clearMarkers()
            activeSessionId = null
        }
        val current = session ?: return
        val id = frameId ?: return
        if (glError || texture == 0) return
        try {
            val rotation = activity.windowManager.defaultDisplay.rotation
            if (geometryDirty || previousRotation != rotation) {
                current.setDisplayGeometry(rotation, width, height)
                geometryDirty = false
                previousRotation = rotation
            }
            if (!boundTexture) {
                current.setCameraTextureName(texture)
                boundTexture = true
            }
            val frame = current.update()
            if (frame.timestamp != 0L) drawBackground(frame)
            val camera = frame.camera
            val tracking = camera.trackingState == TrackingState.TRACKING
            report(if (tracking) ArStatus("AR tracking aktif · koordinat lokal", id, true)
                else trackingStatus(camera.trackingFailureReason.name, id))
            if (!tracking || frame.timestamp == 0L) {
                if (lastTrackedIds.isNotEmpty()) {
                    invalidateField()
                    lastTrackedIds = emptyList()
                }
                reportVisualization(HeatmapStats())
                return
            }
            pending.scan?.let { scan -> recordIfReady(current, camera, scan, id) }
            drawVisualization(camera, pending.visualization)
        } catch (e: Exception) {
            report(ArStatus("AR terganggu", id, guidance = "Coba ulang kamera setelah mengakhiri scan; ekspor sesi tetap tersedia.", canRetry = true))
        }
    }

    private fun recordIfReady(current: Session, camera: Camera, scan: ScanRequest, id: String) {
        if (activeSessionId != scan.sessionId) {
            clearMarkers()
            activeSessionId = scan.sessionId
        }
        val reading = scan.reading
        val maxAge = if (scan.mode == ScanMode.SOUND) 1200L else 2500L
        if (!reading.isFresh(SystemClock.elapsedRealtime(), maxAge) ||
            reading.elapsedMs < scan.startedElapsedMs || reading.elapsedMs <= lastReadingTime) return
        val pose = camera.pose
        val pos = floatArrayOf(pose.tx(), pose.ty(), pose.tz())
        if (!MeasurementMath.shouldSample(lastPosition, pos)) return

        // The measurement is made at the phone position, not at an arbitrary point in front of it.
        // The marker becomes visible after the user moves away and looks back.
        // Bound native ARCore anchors; older samples remain in the exported session.
        if (markers.size >= MAX_MARKERS) runCatching { markers.removeFirst().anchor.detach() }
        val anchor = current.createAnchor(pose)
        sampleCounter++
        markers.addLast(Marker(anchor, sampleCounter, scan.mode, reading.unit, checkNotNull(reading.value)))
        lastPosition = pos
        lastReadingTime = reading.elapsedMs
        val sample = RoomSample(
            sessionId = scan.sessionId, index = sampleCounter, timestampIso = Instant.now().toString(),
            mode = scan.mode, reading = reading, x = pos[0], y = pos[1], z = pos[2]
        )
        main.post { if (alive) onSample(sample, id) }
    }

    private fun clearMarkers() {
        markers.forEach { runCatching { it.anchor.detach() } }
        markers.clear()
        invalidateField()
        lastTrackedIds = emptyList()
        reportVisualization(HeatmapStats())
        sampleCounter = 0
        lastPosition = null
        lastReadingTime = -1L
    }

    private fun drawBackground(frame: Frame) {
        if (frame.hasDisplayGeometryChanged()) {
            quad.position(0)
            uv.position(0)
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                quad, Coordinates2d.TEXTURE_NORMALIZED, uv)
        }
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(backgroundProgram)
        val position = attrib(backgroundProgram, "a_Position")
        val texCoord = attrib(backgroundProgram, "a_TexCoord")
        quad.position(0)
        uv.position(0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniform1i(uniform(backgroundProgram, "sTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDisableVertexAttribArray(texCoord)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun invalidateField() {
        fieldGeneration++
        fieldCells = emptyList()
        completedField.set(null)
        nextFieldMs = 0L
        lastFieldInput = emptyList()
    }

    private fun reportVisualization(stats: HeatmapStats) {
        synchronized(statusLock) {
            if (!alive || lastStats == stats) return
            lastStats = stats
            main.post { if (alive) onVisualization(stats) }
        }
    }

    private fun drawVisualization(camera: Camera, options: VisualizationOptions) {
        camera.getProjectionMatrix(projection, 0, 0.05f, 100f)
        camera.getViewMatrix(view, 0)
        val tracked = markers.mapNotNull { marker ->
            if (marker.anchor.trackingState != TrackingState.TRACKING) return@mapNotNull null
            val p = marker.anchor.pose
            val position = Vec3(p.tx(), p.ty(), p.tz())
            if (!position.finite()) null else TrackedMarker(marker, SpatialValue(marker.index, position, marker.value))
        }
        val ids = tracked.map { it.marker.index }
        if (ids != lastTrackedIds) {
            // Drop estimates as soon as a source anchor is lost or a new session starts.
            invalidateField()
            lastTrackedIds = ids
        }
        val first = tracked.firstOrNull()
        if (first == null) {
            reportVisualization(HeatmapStats())
            return
        }
        val mode = first.marker.mode
        val unit = first.marker.unit
        val values = tracked.map { it.sample }
        if (options.mode == VisualizationMode.HEATMAP) {
            completedField.getAndSet(null)?.let {
                if (it.generation == fieldGeneration) fieldCells = it.cells
            }
            val now = SystemClock.elapsedRealtime()
            val changed = values.size != lastFieldInput.size || values.indices.any { i ->
                val previous = lastFieldInput[i]
                values[i].index != previous.index || values[i].value != previous.value ||
                    values[i].position.distanceSquared(previous.position) > .0009f
            }
            if (changed && now >= nextFieldMs && values.size >= 2 && fieldInFlight.compareAndSet(false, true)) {
                lastFieldInput = values
                val gen = fieldGeneration
                nextFieldMs = now + 500L
                fieldWorker.execute {
                    try {
                        val cells = SpatialHeatmap.build(values)
                        if (alive) completedField.set(FieldResult(gen, cells))
                    } finally {
                        fieldInFlight.set(false)
                    }
                }
            }
            drawHeatmap(values, fieldCells, mode, unit, options)
        }
        // Real sample centers are deliberately distinguishable from translucent estimates.
        if (options.mode == VisualizationMode.POINT_CLOUD || options.showMeasured) {
            drawMarkers(tracked, options, mode, unit)
        }
        reportVisualization(HeatmapStats(mode, unit, values.size,
            if (options.mode == VisualizationMode.HEATMAP) fieldCells.size else 0,
            HeatmapPalette.extreme(mode, values)))
    }

    private fun depth(p: Vec3): Float = view[2] * p.x + view[6] * p.y + view[10] * p.z + view[14]

    private fun drawHeatmap(
        values: List<SpatialValue>, cells: List<HeatCell>, mode: ScanMode, unit: String,
        options: VisualizationOptions
    ) {
        val blobs = ArrayList<HeatBlob>(values.size + cells.size)
        values.forEach {
            blobs.add(HeatBlob(it.position, HeatmapPalette.color(mode, unit, it.value), options.safeOpacity * .76f))
        }
        cells.forEach {
            blobs.add(HeatBlob(it.position, HeatmapPalette.color(mode, unit, it.value), options.safeOpacity * .34f))
        }
        // Correct back-to-front alpha compositing in camera space.
        blobs.sortBy { depth(it.position) }
        heatVertices.clear()
        for (blob in blobs) {
            val rgb = blob.color
            val r = ((rgb shr 16) and 255).toFloat() / 255f
            val g = ((rgb shr 8) and 255).toFloat() / 255f
            val b = (rgb and 255).toFloat() / 255f
            for (i in BILLBOARD_CORNERS.indices step 2) {
                heatVertices.put(blob.position.x).put(blob.position.y).put(blob.position.z)
                heatVertices.put(BILLBOARD_CORNERS[i]).put(BILLBOARD_CORNERS[i + 1])
                heatVertices.put(r).put(g).put(b).put(blob.alpha)
            }
        }
        heatVertices.flip()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(heatProgram)
        GLES20.glUniformMatrix4fv(uniform(heatProgram, "u_View"), 1, false, view, 0)
        GLES20.glUniformMatrix4fv(uniform(heatProgram, "u_Projection"), 1, false, projection, 0)
        GLES20.glUniform1f(uniform(heatProgram, "u_Radius"), .14f + options.safeRadius * 1.2f)
        val center = attrib(heatProgram, "a_Center")
        val corner = attrib(heatProgram, "a_Corner")
        val color = attrib(heatProgram, "a_Color")
        for (attribute in intArrayOf(center, corner, color)) GLES20.glEnableVertexAttribArray(attribute)
        val stride = HEAT_STRIDE * 4
        heatVertices.position(0)
        GLES20.glVertexAttribPointer(center, 3, GLES20.GL_FLOAT, false, stride, heatVertices)
        heatVertices.position(3)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, stride, heatVertices)
        heatVertices.position(5)
        GLES20.glVertexAttribPointer(color, 4, GLES20.GL_FLOAT, false, stride, heatVertices)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, blobs.size * 6)
        for (attribute in intArrayOf(center, corner, color)) GLES20.glDisableVertexAttribArray(attribute)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawMarkers(tracked: List<TrackedMarker>, options: VisualizationOptions, mode: ScanMode, unit: String) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        val alpha = if (options.mode == VisualizationMode.HEATMAP) .92f else options.safeOpacity
        val transparent = alpha < .99f
        if (transparent) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
        }
        GLES20.glUseProgram(sphereProgram)
        val position = attrib(sphereProgram, "a_Position")
        val matrixLoc = uniform(sphereProgram, "u_Mvp")
        val colorLoc = uniform(sphereProgram, "u_Color")
        sphere.position(0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, 0, sphere)
        val ordered = if (transparent) tracked.sortedBy { depth(it.sample.position) } else tracked
        for (point in ordered) {
            val p = point.sample.position
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, p.x, p.y, p.z)
            val radius = options.safeRadius * if (options.mode == VisualizationMode.HEATMAP) .60f else 1f
            Matrix.scaleM(model, 0, radius, radius, radius)
            Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
            Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)
            GLES20.glUniformMatrix4fv(matrixLoc, 1, false, mvp, 0)
            val color = HeatmapPalette.color(mode, unit, point.sample.value)
            GLES20.glUniform4f(colorLoc, ((color shr 16) and 255).toFloat() / 255f,
                ((color shr 8) and 255).toFloat() / 255f, (color and 255).toFloat() / 255f, alpha)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, sphere.capacity() / 3)
        }
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun createProgram(vertex: String, fragment: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        var fs = 0
        var program = 0
        try {
            fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] != 0) { GLES20.glGetProgramInfoLog(program) ?: "GL link gagal" }
            return program
        } catch (e: Exception) {
            if (program != 0) GLES20.glDeleteProgram(program)
            throw e
        } finally {
            GLES20.glDeleteShader(vs)
            if (fs != 0) GLES20.glDeleteShader(fs)
        }
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val result = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, result, 0)
        if (result[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error(log ?: "GL shader gagal")
        }
        return shader
    }

    companion object {
        private const val MAX_MARKERS = SpatialHeatmap.MAX_SAMPLES
        private const val HEAT_STRIDE = 9
        private val BILLBOARD_CORNERS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f)
        // Each radial splat is centered on an actual 3D world coordinate,
        // with a metric-scale, camera-facing footprint. No screen-space map illusion.
        private const val HEAT_VERTEX = """
attribute vec3 a_Center;
attribute vec2 a_Corner;
attribute vec4 a_Color;
uniform mat4 u_View;
uniform mat4 u_Projection;
uniform float u_Radius;
varying mediump vec2 v_Corner;
varying mediump vec4 v_Color;
void main() {
    vec4 center = u_View * vec4(a_Center, 1.0);
    center.xy += a_Corner * u_Radius;
    gl_Position = u_Projection * center;
    v_Corner = a_Corner;
    v_Color = a_Color;
}"""
        private const val HEAT_FRAGMENT = """
precision mediump float;
varying mediump vec2 v_Corner;
varying mediump vec4 v_Color;
void main() {
    float distanceFromCenter = length(v_Corner);
    if (distanceFromCenter >= 1.0) discard;
    float falloff = 1.0 - smoothstep(0.0, 1.0, distanceFromCenter);
    gl_FragColor = vec4(v_Color.rgb, v_Color.a * falloff);
}"""
        private const val BACKGROUND_VERTEX = """
attribute vec4 a_Position;
attribute vec2 a_TexCoord;
varying mediump vec2 v_TexCoord;
void main() {
    gl_Position = a_Position;
    v_TexCoord = a_TexCoord;
}"""
        private const val BACKGROUND_FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision mediump float;
varying mediump vec2 v_TexCoord;
uniform samplerExternalOES sTexture;
void main() {
    gl_FragColor = texture2D(sTexture, v_TexCoord);
}"""
        private const val SPHERE_VERTEX = """
attribute vec3 a_Position;
uniform mat4 u_Mvp;
varying mediump vec3 v_Normal;
void main() {
    v_Normal = a_Position;
    gl_Position = u_Mvp * vec4(a_Position, 1.0);
}"""
        private const val SPHERE_FRAGMENT = """
precision mediump float;
uniform vec4 u_Color;
varying mediump vec3 v_Normal;
void main() {
    float light = 0.45 + 0.55 * max(dot(normalize(v_Normal), normalize(vec3(-0.3, 0.8, 0.6))), 0.0);
    gl_FragColor = vec4(u_Color.rgb * light, u_Color.a);
}"""

        private fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(values); position(0) }

        private fun createSphere(stacks: Int, slices: Int): FloatBuffer {
            val result = ArrayList<Float>(stacks * slices * 18)
            fun point(i: Int, j: Int) {
                val phi = PI * i / stacks
                val theta = 2.0 * PI * j / slices
                result.add((sin(phi) * cos(theta)).toFloat())
                result.add(cos(phi).toFloat())
                result.add((sin(phi) * sin(theta)).toFloat())
            }
            for (i in 0 until stacks) for (j in 0 until slices) {
                point(i, j); point(i + 1, j); point(i + 1, j + 1)
                point(i, j); point(i + 1, j + 1); point(i, j + 1)
            }
            return floatBuffer(result.toFloatArray())
        }
    }
}
