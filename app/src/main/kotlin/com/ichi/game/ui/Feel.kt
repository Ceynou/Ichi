package com.ichi.game.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The whole vocabulary of vibration, so that each kind always means the same. */
@JvmInline
internal value class Feel(private val h: HapticFeedback) {
  /** Selecting, and small news. */
  fun tick() = h.performHapticFeedback(HapticFeedbackType.SegmentTick)
  /** Your move went through. */
  fun done() = h.performHapticFeedback(HapticFeedbackType.Confirm)
  /** Look here: it's your move. */
  fun call() = h.performHapticFeedback(HapticFeedbackType.LongPress)
  /** That isn't possible. */
  fun no() = h.performHapticFeedback(HapticFeedbackType.Reject)
  /** Something happened to you: two thumps. */
  fun hit(scope: CoroutineScope) { call(); scope.launch { delay(110); call() } }
}

@Composable
internal fun rememberFeel(): Feel = Feel(LocalHapticFeedback.current)

/** Gives way under the finger. */
@Composable
internal fun Modifier.gives(source: InteractionSource): Modifier {
  val pressed by source.collectIsPressedAsState()
  val s by animateFloatAsState(if (pressed) .94f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
  return graphicsLayer { scaleX = s; scaleY = s }
}

/** Hops once when it becomes [selected]. */
@Composable
internal fun Modifier.hops(selected: Boolean): Modifier {
  val s = remember { Animatable(1f) }
  var before by remember { mutableStateOf(selected) }
  LaunchedEffect(selected) {
    if (selected && !before) { before = true; s.snapTo(1.1f); s.animateTo(1f, spring(.45f, Spring.StiffnessMedium)) } else before = selected
  }
  return graphicsLayer { scaleX = s.value; scaleY = s.value }
}

/** Shakes its head each time [refusals] grows. */
@Composable
internal fun Modifier.refuses(refusals: Int): Modifier {
  val x = remember { Animatable(0f) }
  LaunchedEffect(refusals) {
    if (refusals > 0) x.animateTo(0f, keyframes { durationMillis = 340; -9f at 45; 8f at 105; -6f at 165; 4f at 225; -2f at 285 })
  }
  return graphicsLayer { translationX = x.value * density }
}

/** Rises into place when it first appears. */
@Composable
internal fun Modifier.arrives(order: Int = 0): Modifier {
  val still = LocalInspectionMode.current
  val x = remember { Animatable(if (still) 1f else 0f) }
  LaunchedEffect(Unit) { x.animateTo(1f, tween(200, 28 * order)) }
  return graphicsLayer { alpha = x.value; translationY = (1 - x.value) * 10 * density }
}

/**
 * Trades one piece of content for the next with a short slide when [key] changes. The new one works at once; the old one
 * is only a picture from then on, without touches or semantics.
 */
@Composable
internal fun <T> Swap(state: T, modifier: Modifier = Modifier, key: (T) -> Any? = { it }, align: Alignment = Alignment.Center, content: @Composable (T) -> Unit) =
  AnimatedContent(state, modifier, transitionSpec = {
    (fadeIn(tween(170, 30)) + slideInVertically(tween(230)) { minOf(it / 3, 60) }) togetherWith fadeOut(tween(90)) using SizeTransform(clip = false) { _, _ -> snap() }
  }, contentAlignment = align, contentKey = key, label = "swap") { s ->
    val gone by rememberUpdatedState(transition.targetState != EnterExitState.Visible)
    Box((if (gone) Modifier.clearAndSetSemantics {} else Modifier).pointerInput(Unit) {
      awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (gone) e.changes.forEach { it.consume() } } }
    }, contentAlignment = align) { content(s) }
  }
