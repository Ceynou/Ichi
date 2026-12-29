package com.ichi.game.ui

import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.delay
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.animation.core.KeyframesSpec
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.State
import android.animation.ValueAnimator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.ichi.core.Card
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Whether things move. Follows the phone's settings, but where animations are off there, the player can still have them in Ichi. */
object Motion {
  /** The answer to that offer; null if it hasn't been given yet. */
  var wanted by mutableStateOf<Boolean?>(null)
  val offOnPhone get() = !ValueAnimator.areAnimatorsEnabled()
  val on get() = !offOnPhone || wanted == true
}

/** Like [setContent], but Compose, which obeys the phone's animation scale, also listens to [Motion]. */
@OptIn(ExperimentalComposeUiApi::class)
fun ComponentActivity.setMovingContent(content: @Composable () -> Unit) {
  if (Motion.offOnPhone) window.decorView.compositionContext = window.decorView.createLifecycleAwareWindowRecomposer(object : MotionDurationScale {
    override val scaleFactor get() = if (Motion.on) 1f else 0f
  }, lifecycle)
  setContent(content = content)
}

/** Fast start, long soft landing: for things that arrive. */
internal val Landing = CubicBezierEasing(.16f, .84f, .3f, 1f)
/** Lets the eye follow something large before it settles. */
private val Glide = CubicBezierEasing(.3f, .4f, .1f, 1f)
/** Shoots a little past the goal and comes back. */
internal val Snap = CubicBezierEasing(.3f, 1.5f, .55f, 1f)

/** How far [t] has come on the stretch from [from] to [to], as 0..1. */
internal fun part(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** How one thing takes the place of another. Time runs evenly from 0 to 1; each change does its own easing. */
abstract class Change(val millis: Int) {
  abstract fun DrawScope.draw(old: GraphicsLayer, new: GraphicsLayer, t: Float)

  protected fun GraphicsLayer.put(x: Float = 0f, y: Float = 0f, alpha: Float = 1f) { translationX = x; translationY = y; this.alpha = alpha }
}

/** Pages lie on top of each other like sheets of paper: a deeper one ([side] 1) slides over the last, going back (-1) pulls it off again. */
class Slide(private val side: Int) : Change(360) {
  override fun DrawScope.draw(old: GraphicsLayer, new: GraphicsLayer, t: Float) {
    val go = Glide.transform(t)
    // How far the upper sheet is still off the table.
    val off = if (side > 0) 1 - go else go
    val upper = if (side > 0) new else old
    val lower = if (side > 0) old else new
    lower.put(x = -.22f * size.width * (1 - off), alpha = .35f + .65f * off)
    upper.put(x = size.width * off)
    drawRect(Ink)
    drawLayer(lower)
    drawLayer(upper)
    inkEdge(size.width * off, part(off, 0f, .2f))
  }
}

/** A line of text or a number that rolls up ([side] 1) or down (-1). */
class Roll(private val side: Int = 1) : Change(260) {
  override fun DrawScope.draw(old: GraphicsLayer, new: GraphicsLayer, t: Float) {
    val go = Landing.transform(t)
    val way = side * minOf(size.height * .7f, 22.dp.toPx())
    old.put(y = -way * go, alpha = 1 - part(t, 0f, .3f))
    new.put(y = way * (1 - go), alpha = part(t, .15f, .6f))
    if (t < .3f) drawLayer(old)
    drawLayer(new)
  }
}

object Fade : Change(240) {
  override fun DrawScope.draw(old: GraphicsLayer, new: GraphicsLayer, t: Float) {
    // One after the other: two texts on top of each other are a mess.
    old.put(alpha = 1 - part(t, 0f, .35f))
    new.put(alpha = part(t, .3f, 1f))
    drawLayer(if (t < .32f) old else new)
  }
}

/** Keeps a picture of what is shown, so that it can still be drawn once it is gone. */
private class Film(private val context: GraphicsContext) : RememberObserver {
  private var now: GraphicsLayer? = null
  private var old: GraphicsLayer? = null
  private var change: Change? = null

  fun cut(how: Change?) {
    done()
    if (how != null && now != null) { change = how; old = now; now = null }
  }

  fun done() { old?.let(context::releaseGraphicsLayer); old = null; change = null }

  fun ContentDrawScope.draw(t: Float, align: Alignment) {
    val new = now ?: context.createGraphicsLayer().also { now = it }
    new.record(size.toIntSize()) { this@draw.drawContent() }
    val before = old
    val how = change
    if (before != null && how != null && t < 1f) {
      before.topLeft = align.align(before.size, new.size, layoutDirection)
      with(how) { draw(before, new, t) }
    } else {
      new.alpha = 1f; new.translationX = 0f; new.translationY = 0f
      drawLayer(new)
    }
  }

  override fun onRemembered() {}
  override fun onForgotten() { done(); now?.let(context::releaseGraphicsLayer); now = null }
  override fun onAbandoned() = onForgotten()
}

/**
 * Shows [target] at once and lets what was there before leave as a mere picture. Nothing of the old content lives on: it can't be
 * tapped, read aloud, catch the back button or trip over state that is gone. [how] may return null to change without motion.
 */
@Composable
fun <T> Changing(target: T, how: (from: T, to: T) -> Change?, modifier: Modifier = Modifier, align: Alignment = Alignment.Center, content: @Composable (T) -> Unit) {
  val context = LocalGraphicsContext.current
  val film = remember(context) { Film(context) }
  val last = remember { arrayOfNulls<Any?>(1).also { it[0] = target } }
  // Before the new content is drawn for the first time.
  val time = remember(target) {
    @Suppress("UNCHECKED_CAST") val from = last[0] as T
    val change = if (from != target && Stage.motionOn) how(from, target) else null
    last[0] = target
    film.cut(change)
    change?.millis to Animatable(if (change == null) 1f else 0f)
  }
  LaunchedEffect(time) {
    val millis = time.first ?: return@LaunchedEffect
    time.second.animateTo(1f, tween(millis, easing = LinearEasing))
    film.done()
  }
  Box(modifier.drawWithContent { with(film) { draw(time.second.value, align) } }, contentAlignment = align, propagateMinConstraints = true) {
    key(target) { content(target) }
  }
}

/** Rows that unfold and fold away again. What is leaving no longer counts for screen readers. */
/** The rest between two pictures, in milliseconds, for what moves slowly but for long. */
internal const val SLOW = 40L

/** Waits for the next beat of [every] milliseconds. All slow things share the beat, so one picture shows them all and the screen rests in between. */
internal suspend fun rest(every: Long = SLOW) = delay(every - SystemClock.uptimeMillis() % every)

/** Goes from 0 to 1 every [period] milliseconds, for slow things that never end. About 20 pictures a second. */
@Composable
internal fun rememberSlowTime(period: Int): State<Float> {
  val time = remember { mutableFloatStateOf(0f) }
  LaunchedEffect(period) {
    val start = withInfiniteAnimationFrameMillis { it }
    while (true) { rest(); withInfiniteAnimationFrameMillis { time.floatValue = (it - start) % period / period.toFloat() } }
  }
  return time
}

/** Swings between 0 and 1 and back, once every [period] milliseconds. */
@Composable
internal fun rememberBreath(period: Int): State<Float> {
  val time = rememberSlowTime(period)
  return remember(time) { derivedStateOf { .5f - .5f * cos(2 * PI.toFloat() * time.value) } }
}

/** Makes the same small [move] every [period] milliseconds. In between nothing is drawn, so the phone can rest. */
@Composable
internal fun rememberNudge(period: Int, move: KeyframesSpec<Float>): State<Float> {
  val at = remember { Animatable(0f) }
  LaunchedEffect(period) {
    while (true) {
      val start = withInfiniteAnimationFrameMillis { it }
      at.animateTo(0f, move)
      delay(period - (withInfiniteAnimationFrameMillis { it } - start).coerceIn(0, period - 100L))
    }
  }
  return at.asState()
}

@Composable
fun Unfolding(visible: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = AnimatedVisibility(
  visible, modifier,
  enter = expandVertically(tween(280, easing = Landing), Alignment.Top) + fadeIn(tween(200, 60)),
  exit = shrinkVertically(tween(220, easing = Landing), Alignment.Top) + fadeOut(tween(120)),
) { Column(if (visible) Modifier else Modifier.clearAndSetSemantics {}, content = content) }

/** The one press response: the button gives a little under the finger and springs back. */
@Composable
fun Modifier.squash(source: InteractionSource): Modifier {
  val down = remember { Animatable(0f) }
  LaunchedEffect(source) {
    var press: Job? = null
    source.interactions.collect {
      when (it) {
        is PressInteraction.Press -> press = launch { down.animateTo(1f, tween(70)) }
        // A quick tap still goes all the way down first.
        is PressInteraction.Release, is PressInteraction.Cancel -> press.let { p -> launch { p?.join(); down.animateTo(0f, spring(.38f, 600f)) } }
      }
    }
  }
  return graphicsLayer { scaleX = 1 - .025f * down.value; scaleY = 1 - .08f * down.value }
}

/** One of several things that come up shortly after each other; [t] runs from 0 to 1 for all of them together. */
fun Modifier.arriving(from: Float, to: Float, t: () -> Float) = graphicsLayer {
  val go = part(t(), from, to)
  alpha = part(go, 0f, .6f)
  translationY = 28.dp.toPx() * (1 - Landing.transform(go))
}

/** Grows with its content but doesn't shrink again, so that what is below stays put. */
fun Modifier.neverShorter() = composed {
  val tallest = remember { intArrayOf(0) }
  layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    tallest[0] = maxOf(tallest[0], p.height).coerceAtMost(constraints.maxHeight)
    layout(p.width, tallest[0]) { p.place(0, 0) }
  }
}

/** A card that is turned over from its back (0) to its face (1). */
@Composable
fun TurningCard(card: Card, width: Dp, modifier: Modifier = Modifier, turned: () -> Float) {
  val open by remember { derivedStateOf { turned() >= .5f } }
  Box(modifier.graphicsLayer { rotationY = turned().let { if (it < .5f) 180 * it else 180 * (it - 1) }; cameraDistance = 14f }) {
    if (open) CardFace(card, width) else CardBack(width)
  }
}
