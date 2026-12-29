package com.ichi.game.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import com.ichi.core.ActiveEffect
import com.ichi.core.CardColor
import com.ichi.core.FieldEffect
import com.ichi.core.FieldType
import com.ichi.core.Hook
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal enum class Weather { FLAMES, COINS, ARROWS, STREAKS, WAVES, SPARKS, MIST, RAYS, LINES, BEAM, RINGS, SNOW, SHAPES, HALVES }

/** The light and the weather that a field effect brings to the table. [low] glows from below, [high] from above. */
internal class Mood(val low: Color, val high: Color, val weather: Weather, val ink: Color, val color: CardColor? = null)

internal fun moodOf(e: FieldEffect): Mood = when (e.id) {
  "red_inferno" -> Mood(Color(0xFF8E1F17), Color(0xFF2E1020), Weather.FLAMES, Color(0xFFFF7A2E))
  "tax_zone" -> Mood(Color(0xFF5B4312), Color(0xFF231B22), Weather.COINS, Color(0xFFF2B631))
  "skip_ahead" -> Mood(Color(0xFF17514C), Color(0xFF1B2033), Weather.ARROWS, Color(0xFF5FD0B8))
  "double_speed" -> Mood(Color(0xFF5A1E4A), Color(0xFF241433), Weather.STREAKS, Color(0xFFFF8FC0))
  "half_speed" -> Mood(Color(0xFF173C66), Color(0xFF181B33), Weather.WAVES, Color(0xFF6FA8E8))
  "combo_surge" -> Mood(Color(0xFF3B2A80), Color(0xFF1D1836), Weather.SPARKS, Color(0xFFB9A2FF))
  "inverted_colors", "swapped_colors" -> Mood(Color(0xFF3A2446), Color(0xFF16323C), Weather.HALVES, Paper)
  "shadow_realm" -> Mood(Color(0xFF1C0B2B), Color(0xFF07040C), Weather.MIST, Color(0xFF9A5CD6))
  "realm_of_truth" -> Mood(Color(0xFF3B3524), Color(0xFF6B5E36), Weather.RAYS, Color(0xFFFFEDB0))
  "flat_caps" -> Mood(Color(0xFF1E3F42), Color(0xFF1B2230), Weather.LINES, Color(0xFF7CC7C2))
  "open_hand" -> Mood(Color(0xFF3A3348), Color(0xFF17131F), Weather.BEAM, Color(0xFFFFF6E6))
  "silence_zone" -> Mood(Color(0xFF22324B), Color(0xFF14182A), Weather.RINGS, Color(0xFF9FB4D8))
  "quiet_ending" -> Mood(Color(0xFF2E3B52), Color(0xFF1A1E30), Weather.SNOW, Color(0xFFE4ECF8))
  else -> own(e)
}

/** Effects that players made up look like what they do. */
private fun own(e: FieldEffect): Mood {
  val o = e.overrides
  val c = e.condition.cardColor
  return when {
    o.contestsDisabled -> Mood(Color(0xFF1C0B2B), Color(0xFF07040C), Weather.MIST, Color(0xFF9A5CD6))
    o.bluffMultiplier > 1 -> Mood(Color(0xFF3B3524), Color(0xFF6B5E36), Weather.RAYS, Color(0xFFFFEDB0))
    o.turnTimePercent < 100 -> Mood(Color(0xFF5A1E4A), Color(0xFF241433), Weather.STREAKS, Color(0xFFFF8FC0))
    o.turnTimePercent > 100 -> Mood(Color(0xFF173C66), Color(0xFF181B33), Weather.WAVES, Color(0xFF6FA8E8))
    e.triggerHook != Hook.NONE && c != null -> Mood(androidx.compose.ui.graphics.lerp(c.paint, Ink, .55f), Ink, Weather.SHAPES, c.paint, c)
    o.matching != null -> Mood(Color(0xFF3A2446), Color(0xFF16323C), Weather.HALVES, Paper)
    o.revealHighestDigit -> Mood(Color(0xFF3A3348), Color(0xFF17131F), Weather.BEAM, Paper)
    o.onlyNextPlayerContests || o.ichiDisabled -> Mood(Color(0xFF22324B), Color(0xFF14182A), Weather.RINGS, Color(0xFF9FB4D8))
    else -> CardColor.entries[Math.floorMod(e.id.hashCode(), 4)].let { Mood(androidx.compose.ui.graphics.lerp(it.paint, Ink, .7f), Ink, Weather.SHAPES, it.paint, it) }
  }
}

/** Lies behind the whole table. Of several effects, the newest that takes a slot sets the scene. */
@Composable
internal fun Ambience(effects: List<ActiveEffect>) {
  val leader = (effects.lastOrNull { it.effect.type == FieldType.MAIN } ?: effects.lastOrNull())?.effect?.takeIf { Look.ambience }
  // The old weather stays until the new one has set in.
  val shown = remember { mutableStateListOf<FieldEffect>() }
  if (leader != null && shown.lastOrNull()?.id != leader.id) { shown.removeAll { it.id == leader.id }; shown += leader }
  shown.toList().forEach { e -> key(e.id) { Scenery(e, e.id == leader?.id) { shown.remove(e) } } }
}

@Composable
private fun Scenery(e: FieldEffect, on: Boolean, onGone: () -> Unit) {
  val still = LocalInspectionMode.current
  val moving = Stage.motionOn && !still
  val mood = remember(e) { moodOf(e) }
  val grains = remember(e) { Grains(e.id.hashCode()) }
  val light = remember { Animatable(if (moving) 0f else 1f) }
  LaunchedEffect(on) {
    light.animateTo(if (on) 1f else 0f, tween(if (on) 1_100 else 800))
    if (!on) onGone()
  }
  var time by remember { mutableFloatStateOf(3.7f) }
  LaunchedEffect(moving) {
    if (!moving) return@LaunchedEffect
    var last = withInfiniteAnimationFrameMillis { it }
    // About 20 pictures a second are plenty for a background, and let the phone rest in between. Only fast things need more.
    while (true) {
      rest(if (mood.weather == Weather.STREAKS) SLOW / 2 else SLOW)
      withInfiniteAnimationFrameMillis { time += (it - last).coerceAtMost(100) / 1000f; last = it }
    }
  }
  Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = light.value }) {
    drawRect(Brush.verticalGradient(0f to mood.high, .55f to androidx.compose.ui.graphics.lerp(mood.high, mood.low, .45f), 1f to mood.low))
    with(grains) { weather(mood, time) }
  }
}

/** Fixed random numbers, so that things keep their place from frame to frame. */
private class Grains(seed: Int) {
  private val n = 34
  private val r = Random(seed)
  private val a = FloatArray(n) { r.nextFloat() }
  private val b = FloatArray(n) { r.nextFloat() }
  private val c = FloatArray(n) { r.nextFloat() }
  private val path = Path()
  private fun wrap(x: Float) = x - kotlin.math.floor(x)

  fun DrawScope.weather(m: Mood, t: Float) {
    val w = size.width; val h = size.height; val dp = density
    when (m.weather) {
      Weather.FLAMES -> {
        for (layer in 0..2) {
          val tall = h * (.30f - .08f * layer)
          path.rewind(); path.moveTo(0f, h)
          val steps = 72
          for (i in 0..steps) {
            val x = i / steps.toFloat()
            val lick = .5f + .5f * sin(x * (9 + 4 * layer) + t * (1.7f + .5f * layer) + layer * 2)
            val flick = .5f + .5f * sin(x * (23 + 5 * layer) - t * (3.1f + layer) + layer)
            path.lineTo(x * w, h - tall * (.25f + .5f * lick + .25f * flick) * (.75f + .25f * sin(t * .9f + layer)))
          }
          path.lineTo(w, h); path.close()
          drawPath(path, listOf(Color(0xFFB02418), m.ink, Color(0xFFFFC04A))[layer], alpha = .30f + .04f * layer)
        }
        repeat(22) { i ->
          val go = wrap(b[i] + t * (.07f + .1f * c[i]))
          drawCircle(m.ink, dp * (1.2f + 2 * c[i]), Offset(w * a[i] + sin(t * 1.4f + i) * 14 * dp, h * (1 - go)), alpha = .8f * (1 - go))
        }
      }
      Weather.COINS -> repeat(18) { i ->
        val go = wrap(b[i] + t * (.03f + .035f * c[i]))
        val r = dp * (6 + 7 * c[i])
        val thin = abs(cos(t * (1 + c[i]) + i * 2)).coerceAtLeast(.12f)
        val at = Offset(w * a[i], -r + (h + 2 * r) * go)
        drawOval(m.ink, Offset(at.x - r * thin, at.y - r), Size(2 * r * thin, 2 * r), .22f)
        drawOval(m.low, Offset(at.x - r * .62f * thin, at.y - r * .62f), Size(1.24f * r * thin, 1.24f * r), .5f)
      }
      Weather.ARROWS -> repeat(16) { i ->
        val s = dp * (12 + 22 * c[i])
        val x = -s + (w + 2 * s) * wrap(b[i] + t * (.05f + .08f * c[i])); val y = h * a[i]
        repeat(2) { k -> val o = k * s * .6f
          drawLine(m.ink, Offset(x + o, y - s * .5f), Offset(x + o + s * .45f, y), dp * 3, StrokeCap.Round, alpha = .13f)
          drawLine(m.ink, Offset(x + o + s * .45f, y), Offset(x + o, y + s * .5f), dp * 3, StrokeCap.Round, alpha = .13f) }
      }
      Weather.STREAKS -> repeat(26) { i ->
        val long = w * (.18f + .4f * c[i])
        val x = -long + (w + 2 * long) * wrap(b[i] + t * (.55f + .7f * c[i])); val y = h * a[i]
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, m.ink), x - long, x), Offset(x - long, y), Offset(x, y), dp * (1 + 2 * c[i]), StrokeCap.Round, alpha = .28f)
      }
      Weather.WAVES -> for (k in 0..5) {
        path.rewind()
        val y0 = h * (.42f + .11f * k)
        path.moveTo(0f, h)
        for (i in 0..16) { val x = i / 16f; path.lineTo(x * w, y0 + h * .022f * sin(x * 6 + t * (.35f + .07f * k) * (if (k % 2 == 0) 1 else -1) + k * 1.7f)) }
        path.lineTo(w, h); path.close()
        drawPath(path, m.ink, alpha = .055f)
      }
      Weather.SPARKS -> repeat(9) { i ->
        val beat = wrap(b[i] + t * (.16f + .16f * c[i]))
        if (beat < .3f) {
          val glow = 1 - beat / .3f
          var p = Offset(w * a[i], h * (.15f + .8f * c[i]))
          repeat(5) { k -> val q = Offset(p.x + (a[(i + k * 5) % n] - .5f) * 60 * dp, p.y - (14 + 22 * b[(i + k * 3) % n]) * dp); drawLine(m.ink, p, q, dp * 2.5f, StrokeCap.Round, alpha = .5f * glow); p = q }
        }
      }
      Weather.MIST -> {
        repeat(9) { i ->
          val r = w * (.28f + .22f * c[i])
          val at = Offset(w * a[i] + sin(t * (.12f + .1f * c[i]) + i) * w * .22f, h * (.1f + .9f * b[i]) + cos(t * .15f + i) * h * .04f)
          drawCircle(Brush.radialGradient(listOf(m.ink.copy(alpha = .20f), Color.Transparent), at, r), r, at)
        }
        // Something looks back, now and then.
        repeat(5) { i ->
          val beat = wrap(a[i + 10] + t * .055f)
          if (beat < .2f) {
            val open = sin(beat / .2f * PI.toFloat()).let { minOf(1f, it * 2.2f) }
            val at = Offset(w * (.1f + .8f * b[i + 10]), h * (.12f + .5f * c[i + 10])); val r = dp * (4 + 3 * a[i])
            for (side in -1..1 step 2) { val x = at.x + side * r * 1.9f
              drawOval(Color(0xFFE9D2FF), Offset(x - r, at.y - r * .55f * open), Size(2 * r, 1.1f * r * open), .75f)
              drawOval(Color(0xFF12061C), Offset(x - r * .22f, at.y - r * .55f * open), Size(r * .44f, 1.1f * r * open)) }
          }
        }
      }
      Weather.RAYS -> {
        repeat(7) { i ->
          val lean = (i - 3) * .24f + .05f * sin(t * .25f + i)
          val wide = .05f + .05f * c[i]
          path.rewind(); path.moveTo(w * .5f, -h * .12f)
          path.lineTo(w * .5f + h * 1.2f * (lean - wide), h * 1.08f); path.lineTo(w * .5f + h * 1.2f * (lean + wide), h * 1.08f); path.close()
          drawPath(path, Brush.verticalGradient(listOf(m.ink.copy(alpha = .20f), Color.Transparent), 0f, h * .85f), alpha = .6f + .4f * sin(t * .6f + i * 1.9f))
        }
        repeat(20) { i -> drawCircle(m.ink, dp * (1 + 1.6f * c[i]), Offset(w * a[i] + sin(t * .4f + i) * 10 * dp, h * wrap(b[i] - t * .02f)), alpha = .3f + .25f * sin(t + i)) }
      }
      Weather.LINES -> repeat(9) { i ->
        val y = h * (i + .5f) / 9
        val press = .5f + .5f * sin(t * .7f - i * .5f)
        drawLine(m.ink, Offset(w * (.04f + .06f * press), y), Offset(w * (.96f - .06f * press), y), dp * (2 + 5 * press), StrokeCap.Round, alpha = .09f)
      }
      Weather.BEAM -> {
        val swing = .34f * sin(t * .45f)
        path.rewind(); path.moveTo(w * .5f, -h * .05f); path.lineTo(w * .5f + h * (swing - .16f), h); path.lineTo(w * .5f + h * (swing + .16f), h); path.close()
        drawPath(path, Brush.verticalGradient(listOf(m.ink.copy(alpha = .22f), m.ink.copy(alpha = .03f))))
        drawOval(m.ink, Offset(w * .5f + h * (swing - .16f), h * .965f), Size(h * .32f, h * .07f), .10f)
      }
      Weather.RINGS -> repeat(4) { i ->
        val go = wrap(i / 4f + t * .06f)
        drawCircle(m.ink, w * .9f * go, Offset(w * .5f, h * .42f), .2f * (1 - go), Stroke(dp * 3 * (1 - go) + 1))
      }
      Weather.SNOW -> repeat(n) { i ->
        drawCircle(m.ink, dp * (1.4f + 2.6f * c[i]), Offset(w * wrap(a[i] + .03f * sin(t * .5f + i)), h * wrap(b[i] + t * (.02f + .03f * c[i]))), .45f)
      }
      Weather.SHAPES -> repeat(14) { i ->
        val s = dp * (9 + 15 * c[i])
        val at = Offset(w * a[i] + sin(t * .3f + i) * 12 * dp, h * (1.05f - 1.1f * wrap(b[i] + t * (.02f + .03f * c[i]))))
        suit(m.color ?: CardColor.RED, m.ink.copy(alpha = .22f), at, s)
      }
      Weather.HALVES -> rotate(t * 5f, Offset(w / 2, h * .4f)) {
        val c0 = Offset(w / 2, h * .4f); val far = h * 1.3f
        CardColor.entries.take(4).let { listOf(it[0], it[2], it[1], it[3]) }.forEachIndexed { i, color ->
          drawArc(color.paint, i * 90f, 90f, true, Offset(c0.x - far, c0.y - far), Size(2 * far, 2 * far), .13f + .03f * sin(t * .8f + i * PI.toFloat() / 2))
        }
      }
    }
  }
}
