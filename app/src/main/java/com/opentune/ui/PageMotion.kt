package com.opentune.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.unit.IntOffset
import com.opentune.data.settings.PageTransition

/**
 * How pages come and go for each [PageTransition]: the page opened, the one
 * it covers, and the same two on the way back. [still] (reduced animation)
 * is a short cross-fade whatever the choice. Grow from cover pushes like
 * Push, except for an album or playlist opened from its cover (the grow* ones).
 */
internal object PageMotion {
    // Each style is its own idea, not a variation on a fade:
    // Push slides whole pages across (the one underneath edging away),
    // Fade through swaps in two beats, Depth moves along the Z axis, and
    // Rise stacks pages like cards.
    private val glide = spring(dampingRatio = 1f, stiffness = 620f, visibilityThreshold = IntOffset.VisibilityThreshold)
    private val settle = spring(dampingRatio = 0.95f, stiffness = 520f, visibilityThreshold = IntOffset.VisibilityThreshold)
    private val ease = FastOutSlowInEasing

    fun enter(t: PageTransition, still: Boolean): EnterTransition = when {
        still -> fadeIn(tween(120))
        t == PageTransition.SLIDE || t == PageTransition.GROW -> slideInHorizontally(glide) { it } + fadeIn(tween(110))
        t == PageTransition.FADE -> fadeIn(tween(170, delayMillis = 50)) + scaleIn(tween(210, delayMillis = 50, easing = ease), initialScale = 0.95f)
        t == PageTransition.ZOOM -> fadeIn(tween(170)) + scaleIn(spring(dampingRatio = 1f, stiffness = 540f), initialScale = 0.88f)
        else -> slideInVertically(settle) { it / 4 } + fadeIn(tween(150))
    }

    fun exit(t: PageTransition, still: Boolean): ExitTransition = when {
        still -> fadeOut(tween(100))
        t == PageTransition.SLIDE || t == PageTransition.GROW -> slideOutHorizontally(glide) { -it / 4 } + fadeOut(tween(190))
        t == PageTransition.FADE -> fadeOut(tween(80))
        t == PageTransition.ZOOM -> fadeOut(tween(160)) + scaleOut(tween(240, easing = ease), targetScale = 1.06f)
        else -> fadeOut(tween(180)) + scaleOut(tween(230, easing = ease), targetScale = 0.95f)
    }

    fun popEnter(t: PageTransition, still: Boolean): EnterTransition = when {
        still -> fadeIn(tween(120))
        t == PageTransition.SLIDE || t == PageTransition.GROW -> slideInHorizontally(glide) { -it / 4 } + fadeIn(tween(170))
        t == PageTransition.FADE -> fadeIn(tween(170, delayMillis = 50)) + scaleIn(tween(210, delayMillis = 50, easing = ease), initialScale = 0.95f)
        t == PageTransition.ZOOM -> fadeIn(tween(180)) + scaleIn(tween(240, easing = ease), initialScale = 1.06f)
        else -> fadeIn(tween(180)) + scaleIn(tween(240, easing = ease), initialScale = 0.95f)
    }

    fun popExit(t: PageTransition, still: Boolean): ExitTransition = when {
        still -> fadeOut(tween(100))
        t == PageTransition.SLIDE || t == PageTransition.GROW -> slideOutHorizontally(glide) { it } + fadeOut(tween(180, delayMillis = 40))
        t == PageTransition.FADE -> fadeOut(tween(80))
        t == PageTransition.ZOOM -> fadeOut(tween(160)) + scaleOut(tween(220, easing = ease), targetScale = 0.88f)
        else -> fadeOut(tween(170)) + slideOutVertically(tween(220, easing = ease)) { it / 4 }
    }

    // Grow from cover: the page itself grows out of the cover (CoverMorph), so
    // here it only has to stay put while it does. The page behind sinks back a
    // little and dims, on the cover's clocks, and comes forward again on the way back.
    val growIn: EnterTransition = EnterTransition.None
    // Held, unfaded, for the length of the shrink: the page draws itself as it shrinks.
    val growOut: ExitTransition = fadeOut(tween(CoverClocks.CLOSE_MS), targetAlpha = 1f)
    val recede: ExitTransition = scaleOut(CoverClocks.open(0.001f), targetScale = 0.93f) + fadeOut(CoverClocks.open(0.001f), targetAlpha = 0.55f)
    val comeForward: EnterTransition = scaleIn(CoverClocks.close(), initialScale = 0.93f) + fadeIn(CoverClocks.close(), initialAlpha = 0.55f)

    /**
     * The full player coming in and going, with motion reduced. Otherwise it grows out of the
     * mini player as one card (PlayerSheet), which has its own spring; the phone's choice of
     * how the player opens (PlayerMotion, still the desktop's) was only ever read here, where
     * reduced motion made it a fade whatever it said, so it's no longer offered.
     */
    val playerIn: EnterTransition = fadeIn(tween(140))
    val playerOut: ExitTransition = fadeOut(tween(120))
}

/**
 * The clocks a page grows out of its cover on and shrinks back into it on
 * (see CoverMorph); the page behind keeps time with them.
 */
internal object CoverClocks {
    /** Opening: a crisp spring that a quick back can turn round. */
    fun <T> open(threshold: T? = null): FiniteAnimationSpec<T> = spring(dampingRatio = 0.92f, stiffness = 340f, visibilityThreshold = threshold)

    /**
     * Closing: a fixed ease rather than a spring. The page behind is composed
     * afresh on the way back, so its first frame can be slow; a spring covers
     * much of its distance early and would jump there, where this starts
     * gently. A back swipe scrubs it by time, which this follows evenly.
     */
    fun <T> close(): FiniteAnimationSpec<T> = tween(CLOSE_MS, easing = closeEasing)

    const val CLOSE_MS = 340
    private val closeEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
}
