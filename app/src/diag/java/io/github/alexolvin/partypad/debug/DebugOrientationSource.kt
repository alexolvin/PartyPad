package io.github.alexolvin.partypad.debug

import android.content.Context
import io.github.alexolvin.partypad.Diagnostics
import io.github.alexolvin.partypad.ui.main.OrientationSnap
import io.github.alexolvin.partypad.ui.main.OrientationSource
import io.github.alexolvin.partypad.ui.main.SensorOrientationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Debug-only [OrientationSource] (WP4 §1.2). The real device sensor drives the
 * content angle exactly as in production ([SensorOrientationSource]); on top of
 * that, [injectRawAzimuth] pins a RAW azimuth the way a physically rotated
 * phone would report it and runs the PRODUCTION mapping ([OrientationSnap]), so
 * the four-position table (raw → computed → content) can still be produced
 * on-device through the same code the sensor path uses — without turning the
 * phone. The sensor stays the source of truth: any real orientation change
 * supersedes the pin (S20+ owner finding 2026-12-10: a manual-only source left
 * the tiles un-rotated on physical rotation). Installed via
 * [io.github.alexolvin.partypad.ui.main.OrientationSourceProvider] by
 * [DebugInitProvider] and (UX8 §1, so the owner-preview build can reproduce a
 * rotation defect) by [io.github.alexolvin.partypad.preview.PreviewInitProvider];
 * the shared diag source dir never merges into release (gate G6).
 */
class DebugOrientationSource(context: Context) : OrientationSource {

    private val sensor = SensorOrientationSource(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mirrorJob: Job? = null

    private val _angle = MutableStateFlow(0)
    override val angle: StateFlow<Int> = _angle.asStateFlow()

    /** Feed a raw azimuth as the sensor would report it for a physical position. */
    fun injectRawAzimuth(raw: Int) {
        val snap = OrientationSnap.snapRaw(raw)
        val content = OrientationSnap.contentFromRaw(snap)
        _angle.value = content
        Diagnostics.log("orient debug raw=$raw snap=$snap content=$content")
    }

    override fun enable() {
        sensor.enable()
        if (mirrorJob == null) {
            // Mirror the sensor into the exposed angle; a real orientation change
            // overwrites whatever [injectRawAzimuth] pinned (sensor wins).
            mirrorJob = scope.launch {
                sensor.angle.collect { sensorAngle -> _angle.value = sensorAngle }
            }
        }
    }

    override fun disable() {
        sensor.disable()
        mirrorJob?.cancel()
        mirrorJob = null
    }
}