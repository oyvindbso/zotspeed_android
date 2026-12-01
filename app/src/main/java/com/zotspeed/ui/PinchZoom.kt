package com.zotspeed.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

const val MIN_TEXT_SP = 12
const val MAX_TEXT_SP = 72

/**
 * Pinch-to-zoom for text size. Only two-finger gestures are intercepted (on the Initial pass,
 * before scrolling/taps see them), so one-finger scrolling, taps and swipes work as before.
 * [onSize] receives whole sp steps only, which keeps re-layout cheap.
 */
fun Modifier.pinchTextSize(currentSp: () -> Int, onSize: (Int) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var start = currentSp().toFloat()
        var scale = 1f
        var pinching = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                if (!pinching) {
                    pinching = true
                    start = currentSp().toFloat()
                    scale = 1f
                }
                scale *= event.calculateZoom()
                val target = (start * scale).roundToInt().coerceIn(MIN_TEXT_SP, MAX_TEXT_SP)
                if (target != currentSp()) onSize(target)
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Briefly shows the text size while it changes. */
@Composable
fun TextSizeBadge(sizeSp: Int, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    var initialised by remember { mutableStateOf(false) }
    LaunchedEffect(sizeSp) {
        if (!initialised) { // not on first display, only on changes
            initialised = true
            return@LaunchedEffect
        }
        visible = true
        delay(900)
        visible = false
    }
    Box(modifier) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text("Text size $sizeSp", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }
    }
}
