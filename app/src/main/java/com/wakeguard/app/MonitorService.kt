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
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Size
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
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.wakeguard.app.engine.DrowsinessEngine
import com.wakeguard.app.engine.DrowsinessState
import com.wakeguard.app.engine.LandmarkMath
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground service (type=camera) that keeps CameraX + MediaPipe running while the
 * app is in the background. Must be started while the app is visible (Android 11+ rule).
 */
class MonitorService : LifecycleService() {

    private lateinit var executor: ExecutorService
    private lateinit var alarm: AlarmPlayer
    private val engine = DrowsinessEngine()
    private var landmarker: FaceLandmarker? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var frameW = 480
    private var frameH = 640
    private var lastFrameMs = 0L

    override fun onCreate() {
        super.onCreate()
        executor = Executors.newSingleThreadExecutor()
        alarm = AlarmPlayer(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        acquireWakeLock()
        engine.reset()
        setupLandmarker()
        startCamera()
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
            .setResultListener(::onResult)
            .setErrorListener { e -> publish(DrowsinessState(running = true, message = "Model error: ${e.message}")) }
            .build()
        landmarker = FaceLandmarker.createFromOptions(this, options)
    }

    private fun onResult(result: FaceLandmarkerResult, @Suppress("UNUSED_PARAMETER") input: com.google.mediapipe.framework.image.MPImage) {
        val face = result.faceLandmarks().firstOrNull()
        val metrics = face?.let { LandmarkMath.compute(it, frameW, frameH) }
        publish(engine.onFrame(result.timestampMs(), metrics))
    }

    private fun publish(s: DrowsinessState) {
        MonitorBus.state.value = s
        alarm.setLevel(s.level)
    }

    // ---------------------------------------------------------------- CameraX

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also { it.setAnalyzer(executor, ::analyze) }

            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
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
        val upright = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(rotation) }, true
        )
        frameW = upright.width; frameH = upright.height
        landmarker?.detectAsync(BitmapImageBuilder(upright).build(), now)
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
        private const val CHANNEL_ID = "wakeguard_monitor"
        private const val NOTIF_ID = 1001
        private const val MODEL_ASSET = "face_landmarker.task"
        private const val FRAME_INTERVAL_MS = 100L

        fun start(ctx: Context) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java))

        fun stop(ctx: Context) =
            ctx.startService(Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP))
    }
}
