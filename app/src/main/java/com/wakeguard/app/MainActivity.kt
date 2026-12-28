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

        toggle.setOnClickListener {
            if (MonitorBus.state.value.running) MonitorService.stop(this) else startWithPermissions()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MonitorBus.state.collect { s ->
                    levelText.text = if (!s.running) "IDLE" else s.level.name
                    levelText.setTextColor(colorFor(s.level, s.running))
                    messageText.text = s.message
                    metricsText.text = if (s.running) String.format(
                        "EAR %.2f   PERCLOS %.0f%%\nclosed %d ms   yawns %d   light %d",
                        s.ear, s.perclos * 100, s.closedMs, s.yawns, s.luma
                    ) else ""
                    toggle.setText(if (s.running) R.string.stop else R.string.start)
                }
            }
        }
    }

    private fun startWithPermissions() {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isEmpty()) MonitorService.start(this) else permissions.launch(needed.toTypedArray())
    }

    private fun colorFor(l: AlertLevel, running: Boolean) = when {
        !running -> Color.GRAY
        l == AlertLevel.NONE -> Color.parseColor("#3FB950")
        l == AlertLevel.WARNING -> Color.parseColor("#D29922")
        l == AlertLevel.ALARM -> Color.parseColor("#F0883E")
        else -> Color.parseColor("#F85149")
    }
}
