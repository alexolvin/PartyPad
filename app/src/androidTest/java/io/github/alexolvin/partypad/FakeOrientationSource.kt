package io.github.alexolvin.partypad

import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.ui.main.OrientationSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deterministic [OrientationSource] for the instrumented P2 tests (T-P2-1/2): the
 * test drives [angle] to 0/90/180/270 and asserts on the resulting grid.
 */
class FakeOrientationSource(initialAngle: Int = 0) : OrientationSource {

    private val _angle = MutableStateFlow(initialAngle)
    override val angle: StateFlow<Int> = _angle.asStateFlow()

    /** Set the content angle; values outside the legal set are rejected (3.1, D3). */
    fun set(angle: Int) {
        require(angle in Tunables.legalContentAngles) { "illegal content angle: $angle" }
        _angle.value = angle
    }
}
