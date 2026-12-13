package io.github.alexolvin.partypad.ui.editor

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.alexolvin.partypad.R
import io.github.alexolvin.partypad.config.ThemeTokens
import io.github.alexolvin.partypad.config.Tunables
import io.github.alexolvin.partypad.domain.WaveformGeometry
import io.github.alexolvin.partypad.domain.WaveformPeaks
import io.github.alexolvin.partypad.ui.theme.LocalPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Which vertical line of the waveform a gesture targets (U2). */
enum class WaveformHandle { START, END }

/**
 * Everything the waveform block needs beyond the draft (U2 + UX2 §3.6).
 * [startMs]/[endMs] mirror the draft's clip bounds, [playheadMs] is editor-local
 * UI state; [previewPlaying] reflects whether the engine previews the clip.
 * UX4 §2.4: the «selected handle» concept is gone — each boundary owns its own
 * «◀ ▶» pair and the handles are drawn identically.
 */
data class WaveformUi(
    val peaks: WaveformPeaks.Peaks?,
    val loading: Boolean,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val playheadMs: Long,
    val previewPlaying: Boolean,
)

/** What the waveform block asks the activity to do (U2 + UX2 §3.6 + UX4 §2.4). */
sealed interface WaveformAction {
    data class DragHandle(val handle: WaveformHandle, val ms: Long) : WaveformAction
    data class DragPlayhead(val ms: Long) : WaveformAction
    data class Nudge(val handle: WaveformHandle, val steps: Int) : WaveformAction
    object PlayFromStart : WaveformAction
    /** DS1 §2.8: play from the playhead to the end of the clip. */
    object PlayFromPointer : WaveformAction
    /** DS2 §3.8: last 4 s of the clip, played with the tile fade. */
    object PlayLast4s : WaveformAction
    /** DS2 §3.8: stop the editor preview unconditionally. */
    object StopPreview : WaveformAction
    /** DS2 §3.8: Start = 0, End = end of track; the activity asks for
     *  confirmation («Сбросить границы отрезка?») before applying. */
    object ResetClip : WaveformAction
    /** UX12 §1: the left «^» — the Start boundary jumps to the current
     *  playback position (the activity quantizes it to the tenths). */
    object SetStartToPosition : WaveformAction
    /** UX12 §1: the right «^» — the End boundary jumps to the current
     *  playback position. */
    object SetEndToPosition : WaveformAction
}

/** Bookkeeping of one handle drag that entered the edge band (§3a.3): the scroll
 *  at drag start plus the moment the finger entered the band (−1 = not yet). */
private class EdgeDrag(val handle: WaveformHandle, var baseScroll: Double) {
    var entryT0: Long = -1L
}

/**
 * The DS2 §3.6 waveform block: the [WaveformCanvas] with the overview strip
 * above it (WP4 §3a.2). The boundary nudge groups moved out to the editor's
 * boundary row (DS2 §3.7); playback lives in the editor's playback row
 * (§3.8). Everything routes through [onAction] — the activity owns the draft,
 * the playhead and the engine. No section heading (§3.4).
 */
@Composable
fun WaveformBlock(waveform: WaveformUi, onAction: (WaveformAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ThemeTokens.editorSectionGapDp)) {
        WaveformCanvas(waveform = waveform, onAction = onAction)
    }
}

/**
 * The track waveform with the clip handles (U2 + UX2 §3.6 + UX4 §2.4 + WP4 §3a):
 * the min/max envelope drawn over the visible window, the selected [start, end]
 * highlighted and the outside dimmed, the Start/End handles and the playhead as
 * draggable targets, pinch zoom + horizontal pan. Above the canvas the overview
 * strip (§3a.2) shows the whole track with the segment filled and the window
 * outlined; below it one fixed row holds the «Начало»/«Конец» groups (§3a.4 —
 * the on-wave time labels of §3.6.3 are gone). After a handle release the window
 * auto-scales to twice the segment (§3a.1); a handle dragged inside the edge
 * band shifts the window (§3a.3). The boundary times and nudge buttons live in
 * the editor's boundary row (DS2 §3.7). Scale state lives here (fit = whole
 * track); every mapping goes through [WaveformGeometry] so the JVM U2-3 test
 * covers it.
 */
@Composable
fun WaveformCanvas(
    waveform: WaveformUi,
    onAction: (WaveformAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current.density
    var zoomPxPerMs by remember(waveform.durationMs) { mutableStateOf<Double?>(null) }
    var scrollMs by remember(waveform.durationMs) { mutableStateOf(0.0) }
    val scope = rememberCoroutineScope()
    var windowAnim: Job? = null
    var edgeDrag by remember { mutableStateOf<EdgeDrag?>(null) }
    var autoScaledOnce by remember(waveform.durationMs) { mutableStateOf(false) }
    // The outer BoxWithConstraints publishes the canvas width to the viewport
    // below AND to the nudge-pair row under the canvas (one shared scope).
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val canvasWidthDp = maxWidth.value.toDouble()

        // Scale state: null pxPerMs = fit the whole track (the U2 minimum zoom).
        val fitVp = WaveformGeometry.Viewport(
            widthDp = canvasWidthDp,
            durationMs = waveform.durationMs,
            pxPerMs = 0.0,
            scrollMs = scrollMs,
        )
        val rawPx = zoomPxPerMs ?: WaveformGeometry.minPxPerMs(fitVp)
        val clampedPx = WaveformGeometry.clampScale(rawPx, fitVp.copy(pxPerMs = rawPx))
        val vp = fitVp.copy(
            pxPerMs = clampedPx,
            scrollMs = WaveformGeometry.clampScroll(fitVp.copy(pxPerMs = clampedPx)),
        )
        val vpState = rememberUpdatedState(vp)
        val waveformState = rememberUpdatedState(waveform)

        // Debug readback of the live window (WP4 §3a; null sink in preview/release).
        SideEffect { WaveformWindowProbe.sink?.invoke(vp.scrollMs, vp.pxPerMs) }

        /** §3a.1 target window for [w]: 2× the segment (min [Tunables.waveformMinWindowMs],
         *  whole track when it covers the track), segment centred, clamped. */
        fun windowFor(segmentMs: Long, durationMs: Long): Pair<Double, Double> {
            val base = vpState.value
            val window = WaveformGeometry.autoWindowMs(segmentMs, durationMs)
            return WaveformGeometry.autoPxPerMs(base, window) to
                WaveformGeometry.autoScrollMs(base, waveformState.value.startMs, segmentMs)
        }

        fun snapWindowToTarget(targetPx: Double, targetScroll: Double) {
            zoomPxPerMs = targetPx
            scrollMs = targetScroll
        }

        /** §3a.1: 200 ms smoothstep reframe of the window after a handle release. */
        fun animateWindowTo(targetPx: Double, targetScroll: Double) {
            val fromPx = vpState.value.pxPerMs
            val fromScroll = vpState.value.scrollMs
            windowAnim?.cancel()
            windowAnim = scope.launch {
                val start = withFrameNanos { it }
                while (isActive) {
                    val now = withFrameNanos { it }
                    val t = ((now - start).toDouble() /
                        (Tunables.waveformWindowAnimMs * Tunables.nanosPerMs)
                        ).coerceIn(0.0, 1.0)
                    val eased = t * t * (Tunables.waveformEaseA - Tunables.waveformEaseB * t)
                    zoomPxPerMs = fromPx + (targetPx - fromPx) * eased
                    scrollMs = fromScroll + (targetScroll - fromScroll) * eased
                    if (t >= 1.0) break
                }
            }
        }

        // §3a.1: editor opened with a preset segment — the auto-scale applies
        // immediately (no animation on the first frame with data).
        LaunchedEffect(waveform.durationMs) {
            if (!autoScaledOnce && waveform.durationMs > 0) {
                autoScaledOnce = true
                val segment = (waveform.endMs - waveform.startMs)
                    .coerceAtLeast(Tunables.minClipMs.toLong())
                val (px, scroll) = windowFor(segment, waveform.durationMs)
                snapWindowToTarget(px, scroll)
            }
        }

        /** §3a.1: handle released — reframe the window to the current segment. */
        fun autoScaleAfterRelease() {
            val w = waveformState.value
            if (w.durationMs <= 0) return
            val segment = (w.endMs - w.startMs).coerceAtLeast(Tunables.minClipMs.toLong())
            val (px, scroll) = windowFor(segment, w.durationMs)
            animateWindowTo(px, scroll)
        }

        val bandPx = ThemeTokens.waveformEdgeBandDp.value

        /** §3a.3: handle drag — inside the edge band the window shifts in the
         *  drag direction (1 s per 100 ms) while the boundary follows the finger,
         *  so the segment can grow past the visible part; elsewhere the finger
         *  simply moves the boundary. */
        fun dragHandle(handle: WaveformHandle, trackX: Double) {
            val cur = vpState.value
            val side = when {
                trackX <= bandPx -> -1
                trackX >= canvasWidthDp - bandPx -> 1
                else -> 0
            }
            val drag = edgeDrag
            val ms: Long = if (side != 0 && drag != null && drag.handle == handle) {
                if (drag.entryT0 < 0) drag.entryT0 = SystemClock.uptimeMillis()
                val held = SystemClock.uptimeMillis() - drag.entryT0
                val newScroll =
                    WaveformGeometry.edgeShiftScroll(cur, drag.baseScroll, side, held)
                scrollMs = newScroll
                WaveformGeometry.pxToMs(cur.copy(scrollMs = newScroll), trackX).toLong()
            } else {
                // Outside the band the shift accumulator resets, so re-entering
                // the band later pans from the current scroll, not the old base.
                if (drag != null && drag.handle == handle && drag.entryT0 >= 0) {
                    drag.baseScroll = cur.scrollMs
                    drag.entryT0 = -1L
                }
                WaveformGeometry.pxToMs(cur, trackX).toLong()
            }
            val w = waveformState.value
            onAction(
                when (handle) {
                    WaveformHandle.START -> WaveformAction.DragHandle(
                        WaveformHandle.START,
                        WaveformGeometry.clampStart(ms, w.endMs, w.durationMs),
                    )
                    WaveformHandle.END -> WaveformAction.DragHandle(
                        WaveformHandle.END,
                        WaveformGeometry.clampEnd(ms, w.startMs, w.durationMs),
                    )
                },
            )
        }

        Column {
            // WP4 §3a.2: overview strip of the whole track above the wave.
            WaveformOverviewStrip(
                vp = vp,
                waveform = waveform,
                onMoveWindow = { targetScroll ->
                    scrollMs = WaveformGeometry.clampScroll(vp.copy(scrollMs = targetScroll))
                },
                modifier = Modifier.padding(bottom = ThemeTokens.waveformOverviewGapDp),
            )
            Box(
                // ICON1b §5a: the wave area is a plain rectangle — no corner
                // rounding on the container, and its own square fill so the
                // container reads as a rectangle on both themes (mockup).
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ThemeTokens.waveformHeightDp)
                    .background(palette.background)
                    .testTag("waveform_canvas"),
            ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(density) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val cur = vpState.value
                            val newPx = WaveformGeometry.clampScale(cur.pxPerMs * zoom.toDouble(), cur)
                            val panned = cur.copy(
                                scrollMs = cur.scrollMs - pan.x / (density * cur.pxPerMs),
                            )
                            zoomPxPerMs = newPx
                            scrollMs = WaveformGeometry.clampScroll(panned.copy(pxPerMs = newPx))
                        }
                    }
                    .pointerInput(Unit) {
                        // DS3 §1.3: a tap on the wave (single finger, no slop-sized
                        // movement) puts the playhead at the tapped point (WP1 S4.04).
                        // Pan, pinch and multi-touch abort the tap and leave the
                        // transform gesture above alone; the detector consumes nothing,
                        // so the handles' drag targets keep receiving their drags.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val origin = down.position
                            var aborted = false
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.size > 1) {
                                    aborted = true
                                    break
                                }
                                val change = event.changes.firstOrNull() ?: break
                                if ((change.position - origin).getDistance() >
                                    viewConfiguration.touchSlop
                                ) {
                                    aborted = true
                                    break
                                }
                                if (!change.pressed) break
                            }
                            if (!aborted) {
                                val w = waveformState.value
                                val ms =
                                    WaveformGeometry.pxToMs(
                                        vpState.value, (origin.x / density).toDouble(),
                                    ).toLong()
                                onAction(
                                    WaveformAction.DragPlayhead(
                                        WaveformGeometry.clampPlayhead(
                                            ms, w.startMs, w.endMs,
                                        ),
                                    ),
                                )
                            }
                        }
                    },
            ) {
                val h = size.height
                val half = h / ThemeTokens.waveformHalfDivisor
                fun yFor(amp: Int): Float =
                    half - amp.toFloat() * half / ThemeTokens.waveformFullScale

                val peaks = waveform.peaks
                if (peaks != null && waveform.durationMs > 0) {
                    val fromMs = vp.scrollMs
                    val toMs = vp.scrollMs + vp.widthDp / vp.pxPerMs
                    val firstBin =
                        (fromMs * peaks.binCount / waveform.durationMs).toInt().coerceAtLeast(0)
                    val lastBin = ((toMs * peaks.binCount / waveform.durationMs).toInt() + 1)
                        .coerceAtMost(peaks.binCount)
                    val path = Path()
                    var bin = firstBin
                    while (bin < lastBin) {
                        val ms = bin.toLong() * waveform.durationMs / peaks.binCount
                        val x = WaveformGeometry.msToPx(vp, ms).toFloat() * density
                        path.moveTo(x, yFor(peaks.mins[bin].toInt()))
                        path.lineTo(x, yFor(peaks.maxs[bin].toInt()))
                        bin++
                    }
                    drawPath(
                        path = path,
                        color = palette.accent,
                        style = Stroke(width = ThemeTokens.waveformEnvelopeStrokeDp.toPx()),
                    )
                } else {
                    // No envelope yet (loading / decode failed / zero duration): the
                    // flat centre line keeps the handles and the geometry usable.
                    drawLine(
                        color = palette.accent,
                        start = Offset(0f, half.toFloat()),
                        end = Offset(size.width, half.toFloat()),
                        strokeWidth = ThemeTokens.waveformEnvelopeStrokeDp.toPx(),
                    )
                }

                // Dim everything outside the selected clip (U2).
                val startX = WaveformGeometry.msToPx(vp, waveform.startMs).toFloat() * density
                    .coerceIn(0f, size.width)
                val endX = WaveformGeometry.msToPx(vp, waveform.endMs).toFloat() * density
                    .coerceIn(0f, size.width)
                // ICON1b §5a: the container now carries palette.background as
                // its fill, so the wash keys off the screen-bottom tone — a
                // same-colour wash would vanish over the container.
                val dim = palette.screenBgBottom.copy(alpha = ThemeTokens.waveformDimAlpha)
                drawRect(dim, Offset(0f, 0f), Size(startX, h))
                drawRect(dim, Offset(endX, 0f), Size(size.width - endX, h))

                // The Start/End handles (UX4 §2.4: drawn identically — the
                // «selected handle» concept is gone) and the playhead with its
                // background-coloured halo (U1-2).
                // ICON1b §5a: the bounds are solid vertical strips over the
                // full wave height — no serifs, no brackets, straight ends.
                val handleColor = palette.accent
                val handleW = ThemeTokens.waveformHandleWidthDp.toPx()
                // ICON1b §5a: keep the visible strip at the full handle width
                // when a boundary sits at the canvas edge (an unclamped stroke
                // loses half its width there).
                val handleHalf = handleW * ThemeTokens.waveformHalfDivisor
                for (x in floatArrayOf(startX, endX)) {
                    val hx = x.coerceIn(handleHalf, size.width - handleHalf)
                    drawLine(
                        color = handleColor,
                        start = Offset(hx, 0f),
                        end = Offset(hx, h),
                        strokeWidth = handleW,
                    )
                }
                val playheadX =
                    WaveformGeometry.msToPx(vp, waveform.playheadMs).toFloat() * density
                drawLine(
                    color = palette.background,
                    start = Offset(playheadX, 0f),
                    end = Offset(playheadX, h),
                    strokeWidth = ThemeTokens.waveformPlayheadWidthDp.toPx() +
                        ThemeTokens.waveformPlayheadHaloDp.toPx() * ThemeTokens.waveformHalfDivisor,
                )
                drawLine(
                    color = palette.accent,
                    start = Offset(playheadX, 0f),
                    end = Offset(playheadX, h),
                    strokeWidth = ThemeTokens.waveformPlayheadWidthDp.toPx(),
                )
            }

            // DS3 §3.5: the boundary grab zones are 48 dp wide, centred on
            // each marker; when the two markers sit closer than the zone, the
            // zones split at the midpoint between them. The playhead keeps its
            // own narrower centred band — its node centre must stay on the
            // playhead line (U2 position read-back).
            val grabHalf = ThemeTokens.waveformHandleGrabHalfDp.value.toDouble()
            val xStart = WaveformGeometry.msToPx(vp, waveform.startMs)
            val xEnd = WaveformGeometry.msToPx(vp, waveform.endMs)
            val xSplit = (xStart + xEnd) / ThemeTokens.waveformHalfDivisor
            val startZoneLeft = xStart - grabHalf
            val startZoneWidth =
                (xStart + grabHalf).coerceAtMost(xSplit) - startZoneLeft
            val endZoneLeft = (xEnd - grabHalf).coerceAtLeast(xSplit)
            val endZoneWidth = (xEnd + grabHalf) - endZoneLeft

            // Z-order constraint (UX2 §3.6): the playhead is composed FIRST so the
            // Start/End handles sit above it. At t = 0 the playhead coincides with
            // the Start handle (same x, same grab band); the a11y framework culls a
            // node fully covered by a higher one, so a handle *below* the playhead
            // disappears from the uiautomator dump exactly when the clip is at its
            // default (start = 0) and the §3.6 clip-placement flow cannot find it.
            // Instrumented tests reach the playhead through the semantics tree
            // (onNodeWithTag), which that culling does not touch.
            WaveformDragTarget(
                zoneLeftDp = WaveformGeometry.msToPx(vp, waveform.playheadMs) -
                    ThemeTokens.waveformPlayheadGrabHalfDp.value.toDouble(),
                zoneWidthDp = ThemeTokens.waveformPlayheadGrabDp.value.toDouble(),
                tag = "waveform_playhead",
                description = stringResource(R.string.editor_waveform_playhead),
                onDragToTrackX = { trackX ->
                    val ms = WaveformGeometry.pxToMs(vp, trackX).toLong()
                    onAction(
                        WaveformAction.DragPlayhead(
                            WaveformGeometry.clampPlayhead(ms, waveform.startMs, waveform.endMs),
                        ),
                    )
                },
            )
            WaveformDragTarget(
                zoneLeftDp = startZoneLeft,
                zoneWidthDp = startZoneWidth,
                tag = "handle_start",
                description = stringResource(R.string.editor_waveform_handle_start),
                onDragStart = {
                    edgeDrag = EdgeDrag(WaveformHandle.START, vpState.value.scrollMs)
                },
                onDragToTrackX = { trackX -> dragHandle(WaveformHandle.START, trackX) },
                onDragEnd = {
                    edgeDrag = null
                    autoScaleAfterRelease()
                },
            )
            WaveformDragTarget(
                zoneLeftDp = endZoneLeft,
                zoneWidthDp = endZoneWidth,
                tag = "handle_end",
                description = stringResource(R.string.editor_waveform_handle_end),
                onDragStart = {
                    edgeDrag = EdgeDrag(WaveformHandle.END, vpState.value.scrollMs)
                },
                onDragToTrackX = { trackX -> dragHandle(WaveformHandle.END, trackX) },
                onDragEnd = {
                    edgeDrag = null
                    autoScaleAfterRelease()
                },
            )

            // Loading indicator in the wave's place (U2): the handles keep working
            // while the peaks are computed.
            if (waveform.loading && waveform.peaks == null) {
                Box(
                    modifier = Modifier.fillMaxSize().testTag("waveform_loading"),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (waveform.peaks == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.editor_waveform_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            }
        }
    }
}

/**
 * WP4 §3a.2: the thin overview strip of the whole track above the wave — the
 * segment filled, the visible window outlined. Tap or drag moves the window
 * (scale unchanged); the strip never touches the wave's own gestures.
 */
@Composable
private fun WaveformOverviewStrip(
    vp: WaveformGeometry.Viewport,
    waveform: WaveformUi,
    onMoveWindow: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val vpState = rememberUpdatedState(vp)
    val waveformState = rememberUpdatedState(waveform)
    val density = LocalDensity.current

    /** Finger at [xPx] on the strip → window centred on that track time. */
    fun moveWindowTo(xPx: Float) {
        val cur = vpState.value
        val w = waveformState.value
        if (w.durationMs <= 0 || cur.pxPerMs <= 0.0) return
        val windowMs = cur.widthDp / cur.pxPerMs
        // The pointer position is in px while the viewport stores dp, so the
        // tap fraction must divide by the strip width in px (T-UX5-3a).
        val target =
            xPx / (cur.widthDp * density.density) * w.durationMs - windowMs / Tunables.halfDivisor
        onMoveWindow(target)
    }

    Box(
        // ICON1b §5a: the overview strip is a plain rectangle too.
        modifier = modifier
            .fillMaxWidth()
            .height(ThemeTokens.waveformOverviewHeightDp)
            .background(palette.background)
            .testTag("waveform_overview")
            .pointerInput(vp.widthDp, waveform.durationMs) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    moveWindowTo(down.position.x)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.pressed } ?: break
                        moveWindowTo(change.position.x)
                        change.consume()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val duration = waveform.durationMs
            fun xFor(ms: Double): Float =
                if (duration <= 0) 0f else (ms / duration * w).toFloat()
            val segX0 = xFor(waveform.startMs.toDouble())
            val segX1 = xFor(waveform.endMs.toDouble())
            drawRect(
                color = palette.accent.copy(alpha = ThemeTokens.waveformOverviewSegmentAlpha),
                topLeft = Offset(segX0, 0f),
                size = Size(segX1 - segX0, h),
            )
            val cur = vpState.value
            val winX0 = xFor(cur.scrollMs)
            val winX1 = xFor(cur.scrollMs + cur.widthDp / cur.pxPerMs)
            drawRect(
                color = palette.accent,
                topLeft = Offset(winX0, 0f),
                size = Size(winX1 - winX0, h),
                style = Stroke(width = ThemeTokens.waveformOverviewWindowStrokeDp.toPx()),
            )
        }
    }
}

/**
 * An invisible full-height drag target over a waveform zone (U2, DS3 §3.5).
 * The zone spans [zoneLeftDp, zoneLeftDp + zoneWidthDp) — the caller computes
 * it (48 dp centred on a boundary marker, split at the midpoint when the two
 * markers sit closer than the zone; the playhead keeps its own narrower
 * centred band). A drag maps the finger position back to track time through
 * the same viewport the canvas draws with. UX4 §2.4: the tap-to-select
 * behaviour is gone (no «selected handle»), only drags remain. WP4 §3a: the
 * release hook drives the auto-scale window (§3a.1).
 */
@Composable
private fun WaveformDragTarget(
    zoneLeftDp: Double,
    zoneWidthDp: Double,
    tag: String,
    description: String,
    onDragToTrackX: (Double) -> Unit,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val density = LocalDensity.current.density
    val zoneLeftState = rememberUpdatedState(zoneLeftDp)
    val dragState = rememberUpdatedState(onDragToTrackX)
    val dragStartState = rememberUpdatedState(onDragStart)
    val dragEndState = rememberUpdatedState(onDragEnd)
    Box(
        modifier = Modifier
            .offset(x = zoneLeftDp.dp)
            .width(zoneWidthDp.dp)
            .fillMaxHeight()
            .testTag(tag)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { dragStartState.value() },
                    onDragEnd = { dragEndState.value() },
                ) { change, _ ->
                    val trackX = zoneLeftState.value + change.position.x / density
                    dragState.value(trackX)
                }
            },
    )
}