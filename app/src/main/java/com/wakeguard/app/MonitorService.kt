package com.wakeguard.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Range
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.wakeguard.app.engine.AlertLevel
import com.wakeguard.app.engine.DrowsinessEngine
import com.wakeguard.app.engine.DrowsinessState
import com.wakeguard.app.engine.LandmarkMath
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.pow

/**
 * Foreground service (type=camera) that keeps CameraX + MediaPipe running while the
 * app is in the background. Must be started while the app is visible (Android 11+ rule).
 */
class MonitorService : LifecycleService() {

    private lateinit var executor: ExecutorService
    private lateinit var alarm: AlarmPlayer
    @Volatile private var engine = DrowsinessEngine()
    private var started = false
    private var landmarker: FaceLandmarker? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var frameW = 480
    private var frameH = 640
    private var lastFrameMs = 0L
    @Volatile private var lastLuma = 128

    override fun onCreate() {
        super.onCreate()
        executor = Executors.newSingleThreadExecutor()
        alarm = AlarmPlayer(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_RECALIBRATE -> {
                if (started) engine = DrowsinessEngine(Settings.engineConfig(this)) else stopSelf()
                return START_NOT_STICKY
            }
        }
        if (started) return START_NOT_STICKY
        startInForeground()
        acquireWakeLock()
        engine = DrowsinessEngine(Settings.engineConfig(this))
        setupLandmarker()
        startCamera()
        started = true
        return START_NOT_STICKY // never auto-restart: camera start must come from a visible UI
    }

    // ---------------------------------------------------------------- foreground / notification

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Monitoring", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WakeGuard:monitor")
            .apply { acquire(6 * 60 * 60 * 1000L) } // safety timeout: 6 h
    }

    // ---------------------------------------------------------------- MediaPipe

    private fun setupLandmarker() {
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL_ASSET).build())
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            // Lower confidence gates so the face is kept in dim light.
            .setMinFaceDetectionConfidence(0.3f)
            .setMinFacePresenceConfidence(0.3f)
            .setMinTrackingConfidence(0.3f)
            // Blink score from the model: more robust than eyelid geometry with dark circles / low contrast.
            .setOutputFaceBlendshapes(true)
            .setResultListener(::onResult)
            .setErrorListener { e -> publish(DrowsinessState(running = true, message = "Model error: ${e.message}")) }
            .build()
        landmarker = FaceLandmarker.createFromOptions(this, options)
    }

    private fun onResult(result: FaceLandmarkerResult, @Suppress("UNUSED_PARAMETER") input: MPImage) {
        val face = result.faceLandmarks().firstOrNull()
        val shapes = result.faceBlendshapes()
        val blink = LandmarkMath.blinkScore(shapes)
        val jaw = LandmarkMath.jawOpenScore(shapes)
        val metrics = face?.let { LandmarkMath.compute(it, frameW, frameH, blink, jaw) }
        publish(engine.onFrame(result.timestampMs(), metrics))
    }

    private fun publish(s: DrowsinessState) {
        val luma = lastLuma
        val out = if (!s.faceDetected && luma < VERY_DARK_LUMA)
            s.copy(luma = luma, message = "Too dark to see your face")
        else s.copy(luma = luma)
        MonitorBus.state.value = out
        alarm.setLevel(out.level)
    }

    // ---------------------------------------------------------------- CameraX

    @Suppress("UnsafeOptInUsageError")
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()

            // Low-light tuning: let auto-exposure use longer exposures (down to ~7-15 fps),
            // and ask for high-quality noise reduction.
            val fpsRange: Range<Int>? = try {
                CameraSelector.DEFAULT_FRONT_CAMERA.filter(provider.availableCameraInfos).firstOrNull()
                    ?.let { Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) }
                    ?.filter { it.lower in 7..15 }
                    ?.minWithOrNull(compareBy({ it.lower }, { -it.upper }))
            } catch (_: Exception) { null }

            val builder = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)

            val ext = Camera2Interop.Extender(builder)
            ext.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
            fpsRange?.let { ext.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }

            val analysis = builder.build().also { it.setAnalyzer(executor, ::analyze) }

            provider.unbindAll()
            val camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)

            // Brighten the exposure (about +60% of the available range).
            val exp = camera.cameraInfo.exposureState
            if (exp.isExposureCompensationSupported) {
                camera.cameraControl.setExposureCompensationIndex((exp.exposureCompensationRange.upper * 0.6f).toInt())
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(proxy: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        // Throttle to ~10 fps to keep heat and battery drain down.
        if (now - lastFrameMs < FRAME_INTERVAL_MS) { proxy.close(); return }
        lastFrameMs = now

        val bitmap = Bitmap.createBitmap(proxy.width, proxy.height, Bitmap.Config.ARGB_8888)
        proxy.use { bitmap.copyPixelsFromBuffer(it.planes[0].buffer) }
        val rotation = proxy.imageInfo.rotationDegrees.toFloat()
        var upright = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(rotation) }, true
        )
        if (!upright.isMutable) upright = upright.copy(Bitmap.Config.ARGB_8888, true)
        brightenIfDark(upright)
        frameW = upright.width; frameH = upright.height
        landmarker?.detectAsync(BitmapImageBuilder(upright).build(), now)
    }

    /** Measures average brightness and, in dim light, lifts shadows with a gamma curve. */
    private fun brightenIfDark(bmp: Bitmap) {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        var sum = 0L; var n = 0; var i = 0
        while (i < px.size) {
            val p = px[i]
            sum += (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
            n++; i += 16
        }
        val luma = (sum / n).toInt()
        lastLuma = luma
        if (luma >= DARK_LUMA) return

        val gamma = (ln(TARGET_LUMA / 255.0) / ln(maxOf(luma, 8) / 255.0)).coerceIn(0.5, 1.0)
        val lut = IntArray(256) { (255.0 * (it / 255.0).pow(gamma)).toInt().coerceIn(0, 255) }
        for (k in px.indices) {
            val p = px[k]
            px[k] = (p and 0xFF000000.toInt()) or
                (lut[(p shr 16) and 255] shl 16) or (lut[(p shr 8) and 255] shl 8) or lut[p and 255]
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    // ---------------------------------------------------------------- teardown

    override fun onDestroy() {
        ProcessCameraProvider.getInstance(this).get().unbindAll()
        landmarker?.close(); landmarker = null
        alarm.release()
        executor.shutdown()
        wakeLock?.takeIf { it.isHeld }?.release()
        MonitorBus.state.value = DrowsinessState()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.wakeguard.app.STOP"
        const val ACTION_RECALIBRATE = "com.wakeguard.app.RECALIBRATE"
        private const val CHANNEL_ID = "wakeguard_monitor"
        private const val NOTIF_ID = 1001
        private const val MODEL_ASSET = "face_landmarker.task"
        private const val FRAME_INTERVAL_MS = 100L
        private const val DARK_LUMA = 80         // below this, brighten frames
        private const val TARGET_LUMA = 100.0
        private const val VERY_DARK_LUMA = 25

        fun start(ctx: Context) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java))

        fun stop(ctx: Context) =
            ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP))

        fun recalibrate(ctx: Context) =
            ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_RECALIBRATE))
    }
}
