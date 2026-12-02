package com.zotspeed.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.zotspeed.epub.Chapter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Where the reader is in a chapter shown by [ScrollReader] (item 0 = header, 1..n = paragraphs). */
private data class ScrollMetrics(val progress: Float, val thumbFraction: Float)

private fun metrics(state: LazyListState, chapter: Chapter): ScrollMetrics {
    val info = state.layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty() || chapter.length == 0) return ScrollMetrics(0f, 1f)
    val n = chapter.paragraphs.size
    fun paraLen(p: Int) = chapter.paragraphs[p].text.length + 1

    // Thumb length: the share of the chapter's text that fits on screen, estimated from the
    // pixels-per-character of the paragraphs currently laid out.
    val paraItems = visible.filter { it.index in 1..n }
    val chars = paraItems.sumOf { paraLen(it.index - 1) }
    val px = paraItems.sumOf { it.size }
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
    val thumb = if (chars == 0 || px == 0) 1f else (viewport / (px.toFloat() / chars * chapter.length)).coerceIn(0.05f, 1f)

    // Progress: characters above the top of the screen (partially scrolled paragraph included).
    val progress = when {
        !state.canScrollForward -> 1f
        !state.canScrollBackward -> 0f
        else -> {
            val first = visible.firstOrNull { it.index >= 1 && it.offset + it.size > info.viewportStartOffset }
            if (first == null || first.index > n) 1f else {
                val p = first.index - 1
                val frac = ((info.viewportStartOffset - first.offset).toFloat() / first.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                ((chapter.paragraphStarts[p] + frac * paraLen(p)) / chapter.length).coerceIn(0f, 1f)
            }
        }
    }
    return ScrollMetrics(progress, thumb)
}

/** Jumps to [fraction] (0..1) of the chapter's text. */
private suspend fun seek(state: LazyListState, chapter: Chapter, fraction: Float) {
    if (chapter.paragraphs.isEmpty()) return
    val target = (fraction.coerceIn(0f, 1f) * chapter.length).toInt()
    val p = chapter.paragraphAt(target)
    state.scrollToItem(p + 1)
    // Within a long paragraph, scroll part of the way in.
    val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == p + 1 } ?: return
    val len = chapter.paragraphs[p].text.length.coerceAtLeast(1)
    val within = ((target - chapter.paragraphStarts[p]).toFloat() / len).coerceIn(0f, 1f)
    if (within > 0f) state.scrollBy(within * item.size)
}

/**
 * Scrollbar for the current chapter on the right edge of scroll mode: the thumb shows the
 * position in the chapter and how much of it is on screen. Drag the thumb or tap the track to
 * jump; the chapter percentage shows next to the thumb while scrolling.
 */
@Composable
fun ChapterScrollbar(state: LazyListState, chapter: Chapter, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val m by remember(state, chapter) { derivedStateOf { metrics(state, chapter) } }
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var showLabel by remember { mutableStateOf(false) }
    val active = dragging || state.isScrollInProgress
    LaunchedEffect(active) {
        if (active) showLabel = true else {
            delay(1200)
            showLabel = false
        }
    }
    val percent = (m.progress * 100).roundToInt()

    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .width(80.dp)
            .padding(vertical = 6.dp),
    ) {
        val trackH = constraints.maxHeight.toFloat()
        val minThumb = with(LocalDensity.current) { 28.dp.toPx() }
        val thumbH = (m.thumbFraction * trackH).coerceAtLeast(minThumb).coerceAtMost(trackH)
        val thumbTop = m.progress * (trackH - thumbH)
        fun fractionAt(y: Float) = ((y - thumbH / 2) / (trackH - thumbH).coerceAtLeast(1f)).coerceIn(0f, 1f)

        // Percentage label to the left of the thumb.
        AnimatedVisibility(
            showLabel,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { androidx.compose.ui.unit.IntOffset(-18.dp.roundToPx(), (thumbTop + thumbH / 2 - 12.dp.toPx()).roundToInt()) },
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = colors.inverseSurface.copy(alpha = 0.9f),
                contentColor = colors.inverseOnSurface,
            ) {
                Text("$percent%", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
        }

        // The track itself: a narrow touch area on the very right.
        Canvas(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(18.dp)
                .testTag("chapterScrollbar")
                .semantics {
                    contentDescription = "Position in chapter"
                    progressBarRangeInfo = ProgressBarRangeInfo(m.progress, 0f..1f)
                }
                .pointerInput(state, chapter) {
                    detectTapGestures { o -> scope.launch { seek(state, chapter, fractionAt(o.y)) } }
                }
                .pointerInput(state, chapter) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            scope.launch { seek(state, chapter, fractionAt(change.position.y)) }
                        },
                    )
                },
        ) {
            val x = size.width - 6.dp.toPx()
            val trackW = 2.dp.toPx()
            val thumbW = if (active) 6.dp.toPx() else 4.dp.toPx()
            drawRoundRect(
                color = colors.onBackground.copy(alpha = 0.10f),
                topLeft = Offset(x - trackW / 2, 0f),
                size = Size(trackW, size.height),
                cornerRadius = CornerRadius(trackW / 2),
            )
            drawRoundRect(
                color = colors.primary.copy(alpha = if (active) 0.9f else 0.6f),
                topLeft = Offset(x - thumbW / 2, thumbTop),
                size = Size(thumbW, thumbH),
                cornerRadius = CornerRadius(thumbW / 2),
            )
        }
    }
}
