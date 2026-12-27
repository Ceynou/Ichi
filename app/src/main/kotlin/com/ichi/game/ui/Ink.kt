package com.ichi.game.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ichi.core.CardColor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * One brush stroke from left to right. It is made of bristles that start together, press down at both ends and run dry one by one,
 * so it can be painted bit by bit and looks brushed at any size. [press] is how much the ends swell.
 */
class InkStroke(seed: Int, private val bristles: Int = 13, private val press: Float = .27f) {
  private val from = FloatArray(bristles)
  private val to = FloatArray(bristles)
  private val lag = FloatArray(bristles)
  private val dry = FloatArray(bristles)
  private val path = Path()

  init {
    val r = Random(seed)
    repeat(bristles) {
      val y = across(it)
      // The brush is set down at an angle and lifts off unevenly.
      from[it] = .022f * (y + 1) + .02f * y * y * y * y
      to[it] = 1 - .05f * y * y - .3f * r.nextFloat() * r.nextFloat()
      lag[it] = .5f * abs(y) + .5f * r.nextFloat()
      dry[it] = r.nextFloat()
    }
  }

  /** Where bristle [i] sits across the brush, from -1 to 1. */
  private fun across(i: Int) = -1 + 2f * i / (bristles - 1)

  /** Paints the first [progress] of the stroke into the box at [at]. */
  fun DrawScope.paint(color: Color, at: Offset, size: Size, progress: Float = 1f) {
    if (progress <= 0f) return
    path.rewind()
    val front = progress * (1 + SPREAD)
    val half = size.height / 2
    fun middle(x: Float) = at.y + half * (1.12f - .22f * x - .3f * sin(PI.toFloat() * x) * (1 - x))
    // Presses down, travels lightly, presses again.
    fun spread(x: Float) = .85f - press + press * cos(2 * PI.toFloat() * x) - .1f * x
    for (i in 0 until bristles) {
      val end = minOf(to[i], front - lag[i] * SPREAD)
      val length = end - from[i]
      if (length <= 0f) continue
      val y = across(i)
      fun thick(x: Float) = half * 1.3f / bristles * (1 - dry[i] * .8f * part(x, .5f, .95f)) * part(end - x, -.004f, .03f)
      for (n in 0..STEPS) {
        val x = from[i] + length * n / STEPS
        val py = middle(x) + (y * spread(x) - thick(x) / half) * half
        if (n == 0) path.moveTo(at.x + x * size.width, py) else path.lineTo(at.x + x * size.width, py)
      }
      for (n in STEPS downTo 0) {
        val x = from[i] + length * n / STEPS
        path.lineTo(at.x + x * size.width, middle(x) + (y * spread(x) + thick(x) / half) * half)
      }
      path.close()
    }
    drawPath(path, color)
  }

  private companion object {
    const val STEPS = 14
    /** How far the slowest bristle trails behind the quickest. */
    const val SPREAD = .12f
  }
}

/** A check mark in ink: a short press down, then a quick flick up. */
fun DrawScope.inkCheck(color: Color, progress: Float) {
  val a = Offset(size.width * .1f, size.height * .55f)
  val b = Offset(size.width * .38f, size.height * .84f)
  val c = Offset(size.width * .95f, size.height * .1f)
  fun leg(from: Offset, to: Offset, done: Float, thin: Float, thick: Float) {
    val steps = (12 * done).toInt()
    for (n in 0..steps) {
      val s = n / 12f
      val e = minOf((n + 1) / 12f, done)
      if (e > s) drawLine(color, from + (to - from) * s, from + (to - from) * e, size.width * (thin + (thick - thin) * s), StrokeCap.Round)
    }
  }
  leg(a, b, part(progress, 0f, .35f), .11f, .2f)
  if (progress > .35f) leg(b, c, part(progress, .35f, 1f), .2f, .05f)
}

/** Fills the whole area with ink, swept in from the left. */
fun DrawScope.inkFill(color: Color, progress: Float) {
  if (progress >= 1f) return drawRect(color)
  if (progress <= 0f) return
  val rows = 9
  val h = size.height / rows
  repeat(rows) { i ->
    val reach = size.width * (progress * 1.3f - .3f * ragged(i))
    if (reach > 0) drawLine(color, Offset(-h, h * (i + .5f)), Offset(reach, h * (i + .5f)), h * 1.35f, StrokeCap.Round)
  }
}

/** Uneven, but the same each time. */
private fun ragged(i: Int) = (sin(i * 12.9898f) * 43758.547f).let { it - floor(it) }

/** The inked edge of a sheet of paper at [x], uneven like the rest. */
fun DrawScope.inkEdge(x: Float, alpha: Float) {
  val h = 6.dp.toPx()
  val w = 2.5.dp.toPx()
  repeat((size.height / h).toInt() + 1) { i ->
    val thick = w * (.8f + .3f * sin(i * .21f) + .25f * sin(i * .57f) + .3f * ragged(i))
    drawRect(Vermilion, Offset(x - thick, i * h), Size(thick, h + 1), alpha)
  }
}

/** The start of a game: the one brush stroke of "ichi" is painted across the page, then opens up and shows the table. */
object InkOpening : Change(560) {
  private const val BRISTLES = 18
  private val table = Path()

  override fun DrawScope.draw(old: GraphicsLayer, new: GraphicsLayer, t: Float) {
    old.put(); new.put()
    drawLayer(old)
    val half = size.height * .15f
    val paint = part(t, 0f, .42f).let { 1 - (1 - it) * (1 - it) }
    val open = part(t, .34f, 1f).let { it * (.35f + it * (1.95f - 1.3f * it)) }
    // Far enough to clear the corners, as the stroke is slanted.
    val gap = open * (size.height * .5f + size.width * .12f)
    val left = -size.width * .15f
    val far = size.width * 1.3f
    if (open > 0) {
      table.rewind()
      table.addRect(Rect(left, center.y - gap, far, center.y + gap))
      withTransform({ rotate(SLANT); clipPath(table); rotate(-SLANT) }) { drawLayer(new) }
    }
    withTransform({ rotate(SLANT) }) {
      for (side in -1..1 step 2) for (i in 0 until BRISTLES) {
        val rough = ragged(i + side * 31)
        val thick = half / BRISTLES * (1.5f - open * (.5f + .9f * rough))
        val y = center.y + side * (gap + half * (i + .5f) / BRISTLES * (1 + .35f * open))
        val head = left + (far - left) * (paint * 1.3f - .3f * rough - .1f * i / BRISTLES)
        if (head > left) drawLine(Vermilion, Offset(left, y), Offset(head, y), thick, StrokeCap.Round)
      }
    }
  }

  private const val SLANT = -6f
}

/** Ripples of ink spreading from a card, as on water: this phone is calling out to others nearby. */
@Composable
fun Calling(width: Dp, card: Dp, modifier: Modifier = Modifier) = Box(modifier.size(width, width * FLAT + 8.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
  val rings = remember { List(3) { InkRing(it) } }
  val time by rememberInfiniteTransition(label = "calling").animateFloat(0f, 1f, infiniteRepeatable(tween(4_200, easing = LinearEasing)), label = "rings")
  Canvas(Modifier.fillMaxSize()) {
    val reach = size.width * .49f
    rings.forEachIndexed { i, ring ->
      val age = (time + i / 3f) % 1f
      val go = 1 - (1 - age) * (1 - age)
      with(ring) { paint(Muted.copy(alpha = .75f * (1 - age) * part(age, 0f, .08f)), reach * (.14f + .86f * go), reach * .07f * (1 - .8f * age)) }
    }
  }
  CardBack(card)
}

/** Ripples are seen from the side, so they are wider than high. */
private const val FLAT = .5f

/** A hand-drawn ring: neither its radius nor its thickness is quite even. */
private class InkRing(seed: Int) {
  private val wobble = FloatArray(POINTS)
  private val width = FloatArray(POINTS)
  private val path = Path()

  init {
    val r = Random(seed + 5)
    val a = seed * 2.1f
    val b = seed * 2.4f + r.nextFloat()
    repeat(POINTS) {
      val turn = 2 * PI.toFloat() * it / POINTS
      wobble[it] = 1 + .02f * sin(2 * turn + a) + .012f * sin(5 * turn + b)
      width[it] = .55f + .45f * sin(turn + b) + .2f * sin(3 * turn + a)
    }
  }

  fun DrawScope.paint(color: Color, radius: Float, thick: Float) {
    path.rewind()
    for (side in 0..1) {
      for (n in 0..POINTS) {
        val i = n % POINTS
        val turn = 2 * PI.toFloat() * i / POINTS
        val r = radius * wobble[i] + (if (side == 0) 1 else -1) * thick * width[i].coerceAtLeast(.12f) / 2
        val x = center.x + r * cos(turn)
        val y = center.y + r * sin(turn) * FLAT
        if (n == 0) path.moveTo(x, y) else path.lineTo(x, y)
      }
      path.close()
    }
    path.fillType = PathFillType.EvenOdd
    drawPath(path, color)
  }

  private companion object { const val POINTS = 56 }
}

/** Strips of cut paper in the four card colors, thrown up once and fluttering down. [t] runs from 0 to 1. */
class PaperShower(seed: Int, private val count: Int = 70) {
  private val r = Random(seed)
  private val x = FloatArray(count) { r.nextFloat() }
  private val lift = FloatArray(count) { .35f + .75f * r.nextFloat() }
  private val fall = FloatArray(count) { .55f + .8f * r.nextFloat() }
  private val drift = FloatArray(count) { r.nextFloat() - .5f }
  private val spin = FloatArray(count) { (r.nextFloat() - .5f) * 1_400 }
  private val flutter = FloatArray(count) { 10 + 16 * r.nextFloat() }
  private val length = FloatArray(count) { 8 + 9 * r.nextFloat() }
  private val colors = CardColor.entries.take(4).map { it.paint }

  fun DrawScope.paint(from: Offset, t: Float) {
    if (t <= 0f || t >= 1f) return
    val out = 1 - (1 - t) * (1 - t) * (1 - t)
    repeat(count) { i ->
      val px = from.x + (x[i] - .5f) * size.width * 1.15f * out + drift[i] * 60.dp.toPx() * sin(t * flutter[i] * .5f)
      val py = from.y - size.height * .42f * lift[i] * out + size.height * 1.15f * fall[i] * t * t
      val w = length[i].dp.toPx()
      val h = w * .55f * abs(cos(t * flutter[i])).coerceAtLeast(.08f)
      withTransform({ rotate(spin[i] * t, Offset(px, py)) }) {
        drawRect(colors[i % colors.size], Offset(px - w / 2, py - h / 2), Size(w, h), alpha = 1 - part(t, .8f, 1f))
      }
    }
  }
}

/** A lesson per brush stroke: finished ones are inked in, the current one is being drawn up and [solved] inks it. */
@Composable
fun StepStrokes(step: Int, steps: Int, modifier: Modifier = Modifier, solved: () -> Float) {
  val strokes = remember { List(steps) { InkStroke(it + 20, 6, .06f) } }
  val next = remember { Animatable(if (Stage.motionOn) 0f else 1f) }
  LaunchedEffect(Unit) { next.animateTo(1f, tween(420, 220, Landing)) }
  Canvas(modifier.height(9.dp).clearAndSetSemantics {}) {
    val gap = 3.dp.toPx()
    val one = Size((size.width - gap * (steps - 1)) / steps, size.height)
    strokes.forEachIndexed { i, stroke ->
      val at = Offset(i * (one.width + gap), 0f)
      with(stroke) {
        if (i >= step - 1) paint(InkHigh, at, one)
        if (i == step - 1) paint(Muted, at, one, next.value)
        if (i < step) paint(Vermilion, at, one, if (i == step - 1) Landing.transform(solved()) else 1f)
      }
    }
  }
}
