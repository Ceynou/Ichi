package com.ichi.game.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ichi.core.CardColor
import kotlinx.coroutines.channels.Channel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** One drawing that plays out by itself. [draw] gets the time since it began and the time it has left, in ms. */
internal class Mark(val slot: Any?, internal var ms: Float, val draw: DrawScope.(t: Float, left: Float) -> Unit) {
  internal var began = -1L
}

/**
 * Ink on top of the table: marks, drops and the table's shake. They share one clock, which stops when nothing is left,
 * and one draw pass. Coordinates are those of the [Stage].
 */
@Stable
internal class Fx(val density: Density, private val measurer: TextMeasurer) {
  private val marks = ArrayList<Mark>()
  private val drops = Drops()
  private var queued: Mark? = null
  private val wake = Channel<Unit>(Channel.CONFLATED)
  private var now = 0L
  /** Only read while drawing, so a frame never recomposes anything. */
  private var frame by mutableLongStateOf(0L)
  private var force = 0f
  private var struck = -1L
  var dx by mutableFloatStateOf(0f)
    private set
  var dy by mutableFloatStateOf(0f)
    private set
  /** A result card covers the middle of the table. */
  var covered = false

  fun px(dp: Float) = dp * density.density
  /** Sized in dp, because these words have to fit a place on the table; the log says the same in the reader's size. */
  fun word(text: String, dp: Float): TextLayoutResult = measurer.measure(text,
    TextStyle(fontSize = with(density) { dp.dp.toSp() }, fontWeight = FontWeight.Black, letterSpacing = with(density) { (dp * .02f).dp.toSp() }), softWrap = false, maxLines = 1)

  /** Shows [mark]. An older one in the same slot dries up. */
  fun add(mark: Mark) {
    if (mark.slot != null) marks.forEach { if (it.slot == mark.slot) end(it) }
    if (marks.size >= 24) marks.removeAt(0)
    marks += mark
    wake.trySend(Unit)
  }

  /** Like [add], but lets the one before it be read first. Only the newest waits. */
  fun queue(mark: Mark) {
    if (marks.any { it.slot == mark.slot && !readable(it) }) queued = mark else add(mark)
  }

  private fun readable(m: Mark) = m.began >= 0 && now - m.began > 600
  private fun end(m: Mark) { m.ms = if (m.began < 0) 0f else minOf(m.ms, now - m.began + 160f) }

  /** Moves the table by about [dp], dying down quickly. */
  fun shake(dp: Float) {
    if (!Stage.motionOn) return
    force = maxOf(px(dp), if (struck >= 0) force * decay(now - struck) else 0f); struck = -1
    wake.trySend(Unit)
  }
  private fun decay(ms: Long) = exp(-ms / 95f)

  /** Drops thrown from the edge of [from]. */
  fun splash(from: Rect, color: Color, count: Int, speed: Float = 260f, size: Float = 5f) = throwing {
    repeat(count) {
      val a = Random.nextFloat() * 2 * PI.toFloat()
      val p = Offset(from.center.x + cos(a) * from.width * .46f, from.center.y + sin(a) * from.height * .46f)
      val v = px(speed) * (.35f + Random.nextFloat())
      drops.add(DROP, p.x, p.y, cos(a) * v, sin(a) * v - px(40f), px(size) * (.3f + Random.nextFloat().pow(2)), color, 260f + 320f * Random.nextFloat())
    }
  }

  /** Cut paper in the four colors, each in its own shape: thrown up from both sides of [area], and drifting down on it. */
  fun confetti(area: Size, count: Int = 120) = throwing {
    repeat(count) { i ->
      val color = CardColor.entries[i % 4]
      val r = px(3.5f + 3.5f * Random.nextFloat())
      if (i % 3 != 0) {
        val left = i % 2 == 0
        val a = Math.toRadians(-52.0 - 32 * Random.nextFloat()).toFloat()
        // Speed follows the screen's height, so the paper reaches the top on any phone.
        val v = area.height * (.9f + 1.15f * Random.nextFloat())
        drops.add(color.ordinal, if (left) 0f else area.width, area.height * .78f, cos(a) * v * if (left) .62f else -.62f, sin(a) * v, r, color.paint, 2_300f + 1_300f * Random.nextFloat())
      } else drops.add(color.ordinal, area.width * Random.nextFloat(), -area.height * .5f * Random.nextFloat(), px(30f) * (Random.nextFloat() - .5f), px(120f), r, color.paint, 3_600f)
    }
  }

  fun clear() { marks.clear(); queued = null; drops.alive = 0; force = 0f; struck = -1; dx = 0f; dy = 0f }

  private inline fun throwing(block: () -> Unit) { if (Stage.motionOn) { block(); wake.trySend(Unit) } }

  /** Runs for as long as the game screen is shown, asleep most of the time. */
  suspend fun run() {
    while (true) {
      // First, because something may be left over from before the screen was last covered.
      while (marks.isNotEmpty() || queued != null || drops.alive > 0 || force > 0f) withFrameMillis(::step)
      frame++
      wake.receive()
    }
  }

  private fun step(t: Long) {
    val dt = (t - now).coerceIn(0, 34) / 1000f
    now = t
    marks.forEach { if (it.began < 0) it.began = t }
    marks.removeAll { t - it.began >= it.ms }
    queued?.let { q -> if (marks.none { it.slot == q.slot && !readable(it) }) { queued = null; add(q); q.began = t } }
    drops.move(dt, px(1f))
    if (force > 0f) {
      if (struck < 0) struck = t
      val s = t - struck
      val a = force * decay(s)
      if (a < 1f) { force = 0f; struck = -1; dx = 0f; dy = 0f } else { dx = a * sin(s * .085f); dy = a * .6f * cos(s * .067f) }
    }
    frame = t
  }

  fun draw(scope: DrawScope) = with(scope) {
    frame
    drops.draw(this)
    for (i in marks.indices) {
      val m = marks[i]
      if (m.began < 0) continue
      // Without motion a mark simply stands there, fully drawn.
      if (Stage.motionOn) m.draw(this, (now - m.began).toFloat(), m.ms - (now - m.began)) else m.draw(this, m.ms * .55f, m.ms * .45f)
    }
  }
}

@Composable
internal fun rememberFx(): Fx {
  val density = LocalDensity.current
  val measurer = rememberTextMeasurer()
  return remember(density, measurer) { Fx(density, measurer) }
}

private const val DROP = 9

/** A fixed pool; when it is full, new ones are dropped. Kinds 0–3 are paper in the shape of that card color. */
private class Drops(private val max: Int = 240) {
  private val x = FloatArray(max); private val y = FloatArray(max)
  private val vx = FloatArray(max); private val vy = FloatArray(max)
  private val r = FloatArray(max); private val turn = FloatArray(max)
  private val age = FloatArray(max); private val ttl = FloatArray(max)
  private val kind = IntArray(max); private val color = LongArray(max)
  var alive = 0

  fun add(k: Int, px: Float, py: Float, sx: Float, sy: Float, radius: Float, c: Color, ms: Float) {
    if (alive == max) return
    val i = alive++
    kind[i] = k; x[i] = px; y[i] = py; vx[i] = sx; vy[i] = sy; r[i] = radius; color[i] = c.value.toLong(); ttl[i] = ms; age[i] = 0f
    turn[i] = Random.nextFloat() * 6f
  }

  fun move(dt: Float, dp: Float) {
    var i = 0
    while (i < alive) {
      age[i] += dt * 1000
      if (age[i] >= ttl[i]) { alive--; copy(alive, i); continue }
      val paper = kind[i] != DROP
      val drag = exp(-dt * if (paper) 1.9f else 4.5f)
      vx[i] *= drag; vy[i] = vy[i] * drag + dt * dp * if (paper) 330f else 620f
      x[i] += vx[i] * dt + if (paper) sin(age[i] * .004f + turn[i]) * dp * 26f * dt else 0f
      y[i] += vy[i] * dt
      i++
    }
  }

  private fun copy(from: Int, to: Int) {
    kind[to] = kind[from]; x[to] = x[from]; y[to] = y[from]; vx[to] = vx[from]; vy[to] = vy[from]; r[to] = r[from]
    color[to] = color[from]; ttl[to] = ttl[from]; age[to] = age[from]; turn[to] = turn[from]
  }

  fun draw(d: DrawScope) = with(d) {
    for (i in 0 until alive) {
      val c = Color(color[i].toULong())
      val left = 1f - age[i] / ttl[i]
      if (kind[i] == DROP) {
        // Stretched along its path, and drying up rather than fading.
        drawLine(c, Offset(x[i], y[i]), Offset(x[i] - vx[i] * .028f, y[i] - vy[i] * .028f), r[i] * 2 * left.pow(.6f), StrokeCap.Round)
      } else withTransform({
        translate(x[i], y[i])
        rotate(turn[i] * 60 + age[i] * (.12f + .05f * (turn[i] - 3)), Offset.Zero)
        val s = r[i] * minOf(1f, left * 5)
        // Tumbling: seen from the edge it is only a sliver.
        val tumble = cos(age[i] * .008f + turn[i])
        scale(s, s * if (abs(tumble) < .12f) .12f else tumble, Offset.Zero)
      }) {
        when (kind[i]) {
          0 -> drawCircle(c, 1f, Offset.Zero)
          1 -> drawRect(c, Offset(-.85f, -.85f), Size(1.7f, 1.7f))
          2 -> drawPath(TRIANGLE, c)
          else -> drawPath(DIAMOND, c)
        }
      }
    }
  }
}

private fun poly(vararg p: Float) = Path().apply { moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1]); close() }
private val TRIANGLE = poly(0f, -1f, 1f, .85f, -1f, .85f)
private val DIAMOND = poly(0f, -1.1f, 1.1f, 0f, 0f, 1.1f, -1.1f, 0f)

// ---- Timing ----

/** How far [t] is through the [len] ms after [from], from 0 to 1. */
internal fun ramp(t: Float, from: Float, len: Float) = ((t - from) / len).coerceIn(0f, 1f)
/** Fast at first, then settling. */
internal fun out(x: Float) = 1 - (1 - x).pow(3)
internal fun inOut(x: Float) = x * x * (3 - 2 * x)
/** Lands a little too far and comes back. */
internal fun back(x: Float) = 1 + 2.2f * (x - 1).pow(3) + 1.2f * (x - 1).pow(2)
internal fun mix(a: Float, b: Float, x: Float) = a + (b - a) * x

// ---- Ink ----

/** Fixed unevenness, so a stroke keeps its shape from frame to frame. */
private val ROUGH = Random(7).let { r -> FloatArray(97) { r.nextFloat() } }
private const val BRISTLES = 17

/** A brush stroke. [grow] sweeps it in and [dry] lets it run out, both from 0 to 1. */
internal fun DrawScope.brush(color: Color, from: Offset, to: Offset, thick: Float, grow: Float, dry: Float = 0f, seed: Int = 0) {
  val dist = hypot(to.x - from.x, to.y - from.y)
  if (grow <= 0f || dry >= 1f || dist < 1f) return
  val each = thick / BRISTLES
  val rag = minOf(thick * .8f, dist * .16f)
  rotate(Math.toDegrees(atan2(to.y - from.y, to.x - from.x).toDouble()).toFloat(), from) {
    for (i in 0 until BRISTLES) {
      val u = (i + .5f) / BRISTLES - .5f
      val a = ROUGH[(i + seed) % 97]; val b = ROUGH[(i * 3 + seed + 31) % 97]
      // The outer bristles touch down later and lift off sooner.
      val edge = (2 * u).pow(4) * thick * .5f
      val x0 = from.x + a * thick * .28f + edge
      val x1 = from.x + (dist + thick * .2f) * grow - b * rag - edge
      val w = each * 1.7f * (1 - dry * (.7f + b)).coerceAtLeast(0f)
      if (x1 > x0 && w > 0f) drawLine(color, Offset(x0, from.y + u * thick), Offset(x1, from.y + u * thick), w, StrokeCap.Round)
    }
  }
}

/** A circle painted in one go, ending in an arrow. [sweep] in degrees; negative runs against the clock. */
internal fun DrawScope.enso(color: Color, box: Rect, start: Float, sweep: Float, thick: Float, grow: Float, dry: Float = 0f) {
  if (grow <= 0f || dry >= 1f) return
  val n = 7
  val stroke = Stroke(thick / n * 1.7f * (1 - dry), cap = StrokeCap.Round)
  for (i in 0 until n) {
    val inset = ((i + .5f) / n - .5f) * thick
    val a = ROUGH[i + 11]; val b = ROUGH[i + 40]
    val from = a * 9; val full = (abs(sweep) * grow - b * 7 - from).coerceAtLeast(0f)
    if (full > 0f) drawArc(color, start + if (sweep > 0) from else -from, if (sweep > 0) full else -full, false, Offset(box.left + inset, box.top + inset), Size(box.width - 2 * inset, box.height - 2 * inset), style = stroke)
  }
  val end = Math.toRadians((start + sweep * grow).toDouble())
  val tip = Offset(box.center.x + box.width / 2 * cos(end).toFloat(), box.center.y + box.height / 2 * sin(end).toFloat())
  val way = atan2(box.height * cos(end).toFloat(), -box.width * sin(end).toFloat()) + if (sweep > 0) 0f else PI.toFloat()
  val head = thick * 2.3f * out(ramp(grow, 0f, .4f)) * (1 - dry)
  for (side in ARROW) drawLine(color, tip, Offset(tip.x - cos(way + side) * head, tip.y - sin(way + side) * head), thick * .7f * (1 - dry), StrokeCap.Round)
}
private val ARROW = floatArrayOf(-.7f, .7f)

private val SPLATS = Array(3) { n ->
  val r = Random(n * 13 + 5)
  Path().apply {
    val spikes = 11 + n
    val p = ArrayList<Offset>()
    fun at(a: Double, d: Float) { p += Offset(cos(a).toFloat() * d, sin(a).toFloat() * d) }
    repeat(spikes) { i ->
      val a = 2 * PI * (i + .5 * r.nextFloat()) / spikes
      val far = .82f + .34f * r.nextFloat()
      at(a - PI / spikes, .64f + .07f * r.nextFloat()); at(a - .09, far * .93f); at(a, far); at(a + .09, far * .93f)
    }
    fun mid(i: Int) = (p[i % p.size] + p[(i + 1) % p.size]) / 2f
    moveTo(mid(0).x, mid(0).y)
    for (i in 1..p.size) { val c = p[i % p.size]; val m = mid(i); quadraticTo(c.x, c.y, m.x, m.y) }
    close()
  }
}

/** A blot of ink. Its dark rim keeps it apart from a card of the same color. */
internal fun DrawScope.splat(color: Color, at: Offset, r: Float, seed: Int = 0) {
  if (r > 0f) withTransform({ translate(at.x, at.y); rotate(seed * 47f, Offset.Zero); scale(r, r, Offset.Zero) }) {
    drawPath(SPLATS[seed.mod(3)], Ink, style = RIM)
    drawPath(SPLATS[seed.mod(3)], color)
  }
}
private val RIM = Stroke(.17f, join = StrokeJoin.Round)

/** An outline that leaves [r] outward and thins out as [x] goes from 0 to 1. */
internal fun DrawScope.ring(color: Color, r: Rect, x: Float, reach: Float, thick: Float, corner: Float) {
  if (x <= 0f || x >= 1f) return
  val d = reach * out(x)
  drawRoundRect(color, Offset(r.left - d, r.top - d), Size(r.width + 2 * d, r.height + 2 * d), CornerRadius(corner + d), style = Stroke(thick * (1 - x)))
}

/** Centered on [at], and never wider than [fit]. */
internal fun DrawScope.word(t: TextLayoutResult, color: Color, at: Offset, fit: Float = Float.MAX_VALUE, scale: Float = 1f, alpha: Float = 1f) {
  if (alpha <= 0f || scale <= 0f) return
  val s = minOf(1f, fit / t.size.width) * scale
  withTransform({ translate(at.x, at.y); scale(s, s, Offset.Zero) }) { drawText(t, color, Offset(-t.size.width / 2f, -t.size.height / 2f), alpha) }
}

/** A name seal, pressed onto paper. It comes down as [x] goes from 0 to 1. Round for a calm one. */
internal fun DrawScope.seal(t: TextLayoutResult, color: Color, at: Offset, side: Float, x: Float, tilt: Float, round: Boolean) {
  if (x <= 0f) return
  val s = mix(2.4f, 1f, x * x)
  val a = minOf(1f, x * 2)
  withTransform({ translate(at.x, at.y); rotate(tilt, Offset.Zero); scale(s, s, Offset.Zero) }) {
    val h = side / 2
    val inner = h * .82f
    val line = Stroke(side * .035f)
    if (round) { drawCircle(color, h, Offset.Zero, a); drawCircle(Ink, inner, Offset.Zero, a * .8f, line) }
    else {
      drawRoundRect(color, Offset(-h, -h), Size(side, side), CornerRadius(side * .13f), alpha = a)
      drawRoundRect(Ink, Offset(-inner, -inner), Size(inner * 2, inner * 2), CornerRadius(side * .07f), alpha = a * .8f, style = line)
    }
    // Where the ink didn't take.
    for (i in 0 until 9) drawCircle(Ink, side * (.006f + .014f * ROUGH[i + 60]), Offset((ROUGH[i + 70] - .5f) * side * .84f, (ROUGH[i + 80] - .5f) * side * .84f), a * .55f)
    // The character on the card backs, over the word.
    drawLine(Ink, Offset(-h * .34f, -h * .4f), Offset(h * .34f, -h * .44f), side * .075f, StrokeCap.Round, alpha = a)
    word(t, Ink, Offset(0f, h * .12f), side * .7f, alpha = a)
  }
}
