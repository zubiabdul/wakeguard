package com.wakeguard.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.wakeguard.app.engine.AlertLevel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var levelText: TextView
    private lateinit var messageText: TextView
    private lateinit var metricsText: TextView
    private lateinit var toggle: MaterialButton
    private lateinit var recal: MaterialButton
    private lateinit var sens: MaterialButton

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.CAMERA] == true) MonitorService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        levelText = findViewById(R.id.levelText)
        messageText = findViewById(R.id.messageText)
        metricsText = findViewById(R.id.metricsText)
        toggle = findViewById(R.id.toggleButton)
        recal = findViewById(R.id.recalButton)
        sens = findViewById(R.id.sensButton)

        updateSensLabel()

        toggle.setOnClickListener {
            if (MonitorBus.state.value.running) MonitorService.stop(this) else startWithPermissions()
        }
        recal.setOnClickListener {
            if (MonitorBus.state.value.running) MonitorService.recalibrate(this)
        }
        sens.setOnClickListener {
            Settings.set(this, (Settings.get(this) + 1) % Settings.LABELS.size)
            updateSensLabel()
            // Re-run calibration so the new sensitivity takes effect immediately.
            if (MonitorBus.state.value.running) MonitorService.recalibrate(this)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MonitorBus.state.collect { s ->
                    levelText.text = when {
                        !s.running -> "IDLE"
                        s.calibrating -> "CALIBRATING"
                        else -> s.level.name
                    }
                    levelText.setTextColor(colorFor(s.level, s.running, s.calibrating))
                    messageText.text = s.message
                    metricsText.text = if (s.running) String.format(
                        "EAR %.2f  (closed below %.2f)\nPERCLOS %.0f%%   closed %d ms\nmouth %.2f  jaw %.2f   yawns %d\nlight %d",
                        s.ear, s.closedBelow, s.perclos * 100, s.closedMs, s.mar, s.jaw, s.yawns, s.luma
                    ) else ""
                    toggle.setText(if (s.running) R.string.stop else R.string.start)
                    recal.isEnabled = s.running
                }
            }
        }
    }

    private fun updateSensLabel() {
        sens.text = "Sensitivity: ${Settings.LABELS[Settings.get(this)]}"
    }

    private fun startWithPermissions() {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isEmpty()) MonitorService.start(this) else permissions.launch(needed.toTypedArray())
    }

    private fun colorFor(l: AlertLevel, running: Boolean, calibrating: Boolean) = when {
        !running -> Color.GRAY
        calibrating -> Color.parseColor("#58A6FF")
        l == AlertLevel.NONE -> Color.parseColor("#3FB950")
        l == AlertLevel.WARNING -> Color.parseColor("#D29922")
        l == AlertLevel.ALARM -> Color.parseColor("#F0883E")
        else -> Color.parseColor("#F85149")
    }
}
