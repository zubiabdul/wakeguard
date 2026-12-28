package com.wakeguard.app

import com.wakeguard.app.engine.DrowsinessState
import kotlinx.coroutines.flow.MutableStateFlow

/** Tiny in-process channel from the service to the UI. */
object MonitorBus {
    val state = MutableStateFlow(DrowsinessState())
}
