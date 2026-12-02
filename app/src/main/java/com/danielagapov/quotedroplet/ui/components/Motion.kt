package com.danielagapov.quotedroplet.ui.components

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * True when the system asks for no animations (Settings > Accessibility > Remove animations, or an
 * animator duration scale of 0 in Developer options). Matches iOS Reduce Motion.
 */
@Composable
fun rememberReduceMotion(): Boolean = remember { !ValueAnimator.areAnimatorsEnabled() }

/**
 * Timing for cards that fade and rise in one after another when a screen (or pager page) opens or its
 * list first fills, like the iOS app. Cards composed later (scrolling, loading more) just appear.
 * Screens are recomposed from scratch when their tab or page opens, so a fresh state replays it.
 */
class EntranceState internal constructor() {
    private var startMillis = SystemClock.uptimeMillis()
    /** List index of the first card that entered, so the topmost visible card goes first */
    private var firstIndex: Int? = null
    internal var hadContent = false

    internal fun restart() {
        startMillis = SystemClock.uptimeMillis()
        firstIndex = null
    }

    /** Delay before the card at [index] enters (top to bottom), or null once the entrance is over. */
    internal fun delayMillis(index: Int): Int? {
        if (SystemClock.uptimeMillis() - startMillis > WINDOW_MILLIS) return null
        // Lazy lists compose visible cards top-down, so the first one asking is the topmost
        val first = firstIndex ?: index.also { firstIndex = it }
        return (index - first).coerceIn(0, MAX_STEPS) * STEP_MILLIS
    }

    companion object {
        const val WINDOW_MILLIS = 800L
        const val STEP_MILLIS = 55
        const val MAX_STEPS = 7
    }
}

/**
 * Remembers a screen's [EntranceState]. Pass [hasContent] = false while its list is still loading, so
 * the entrance starts when the quotes arrive instead of when the empty screen opened.
 */
@Composable
fun rememberEntrance(hasContent: Boolean = true): EntranceState {
    val state = remember { EntranceState() }
    // Plain fields, not snapshot state: cards composed after this in the same pass see the restart
    if (hasContent && !state.hadContent) state.restart()
    state.hadContent = hasContent
    return state
}

/**
 * One card's part of the staggered entrance; [index] is its position in the list. It fades in while
 * rising 18dp. With animations off it just shows.
 */
fun Modifier.staggeredEntrance(entrance: EntranceState, index: Int): Modifier = composed {
    val reduceMotion = rememberReduceMotion()
    val delayMillis = remember { if (reduceMotion) null else entrance.delayMillis(index) }
    val progress = remember { Animatable(if (delayMillis == null) 1f else 0f) }
    if (delayMillis != null) {
        LaunchedEffect(Unit) {
            progress.animateTo(1f, tween(durationMillis = 420, delayMillis = delayMillis, easing = FastOutSlowInEasing))
        }
    }
    graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 18.dp.toPx()
    }
}
