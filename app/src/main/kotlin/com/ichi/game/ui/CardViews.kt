package com.ichi.game.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import com.ichi.core.Card
import com.ichi.core.CardColor
import com.ichi.core.DeckRules
import com.ichi.core.Rank
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The colors in the game being shown, for the face of the wild cards. */
val LocalPalette = staticCompositionLocalOf { DeckRules().palette }

/** Each color also has a shape, so cards can be told apart without seeing color. */
fun DrawScope.suit(color: CardColor, tint: Color, center: Offset = this.center, r: Float = size.minDimension / 2) {
  fun poly(p: List<Offset>) = Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close() }
  fun at(x: Float, y: Float) = center + Offset(x * r, y * r)
  when (color) {
    CardColor.RED -> drawCircle(tint, r * .9f, center)
    CardColor.BLUE -> drawRect(tint, at(-.8f, -.8f), Size(1.6f * r, 1.6f * r))
    CardColor.GREEN -> drawPath(poly(listOf(at(0f, -.95f), at(.95f, .8f), at(-.95f, .8f))), tint)
    CardColor.YELLOW -> drawPath(poly(listOf(at(0f, -1f), at(1f, 0f), at(0f, 1f), at(-1f, 0f))), tint)
    CardColor.ORANGE -> drawPath(poly(List(10) { i -> val a = PI.toFloat() * (i / 5f - .5f); val d = if (i % 2 == 0) 1.08f else .48f; at(cos(a) * d, sin(a) * d + .06f) }), tint)
    CardColor.VIOLET -> { drawRect(tint, at(-.95f, -.32f), Size(1.9f * r, .64f * r)); drawRect(tint, at(-.32f, -.95f), Size(.64f * r, 1.9f * r)) }
    CardColor.INDIGO -> drawPath(Path.combine(PathOperation.Difference, Path().apply { addOval(Rect(at(-.1f, 0f), r * .95f)) }, Path().apply { addOval(Rect(at(.4f, -.2f), r * .75f)) }), tint)
  }
}

@Composable
fun SuitIcon(color: CardColor, size: Dp, tint: Color = color.onPaint) = Canvas(Modifier.size(size)) { suit(color, tint) }

/** Card text follows the card's size, not the system font scale, so it always fits. */
@Composable
private fun fixedText(size: Dp) = with(LocalDensity.current) {
  TextStyle(fontSize = size.toSp(), lineHeight = size.toSp(), fontWeight = FontWeight.Black,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both))
}

/** The color picked for a wild card runs around its edge from the top as [spread] goes from 0 to 1, then its shape appears in the corner. */
private fun Modifier.wildRim(color: CardColor, spread: () -> Float) = drawWithCache {
  val line = size.width * .075f
  val half = Path().apply {
    val r = size.width * .14f - line / 2
    val (l, t, e, b) = listOf(line / 2, line / 2, size.width - line / 2, size.height - line / 2)
    moveTo((l + e) / 2, t); lineTo(e - r, t); arcTo(Rect(e - 2 * r, t, e, t + 2 * r), -90f, 90f, false)
    lineTo(e, b - r); arcTo(Rect(e - 2 * r, b - 2 * r, e, b), 0f, 90f, false); lineTo((l + e) / 2, b)
  }
  val measure = PathMeasure().apply { setPath(half, false) }
  val part = Path()
  onDrawWithContent {
    drawContent()
    val f = spread()
    if (f > 0f) {
      part.reset()
      measure.getSegment(0f, measure.length * (f / .8f).coerceAtMost(1f), part, true)
      drawPath(part, color.paint, style = Stroke(line))
      scale(-1f, 1f) { drawPath(part, color.paint, style = Stroke(line)) }
      val pop = ((f - .7f) / .3f).coerceIn(0f, 1f)
      if (pop > 0f) suit(color, color.paint, Offset(size.width * .815f, size.height - size.width * .185f), size.width * .095f * pop)
    }
  }
}

/** [wildColor] is the color picked for a wild card; [spread] animates its arrival. */
@Composable
fun CardFace(card: Card, width: Dp, modifier: Modifier = Modifier, wildColor: CardColor? = null, spread: () -> Float = { 1f }) {
  val shape = RoundedCornerShape(width * .14f)
  val ink = card.color.onPaint
  val palette = LocalPalette.current
  Box(
    modifier.size(width, width * 1.45f).clip(shape).background(card.color.paint)
      .border(width * .035f, if (card.rank.isWild) Muted else if (card.rank == Rank.TOTEM) Color(0xFFF2B631) else Paper.copy(alpha = .85f), shape)
      .then(if (card.rank.isWild && wildColor != null) Modifier.wildRim(wildColor, spread) else Modifier)
      .clearAndSetSemantics { contentDescription = card.toString() },
  ) {
    Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
      when (card.rank) {
        Rank.SKIP -> Canvas(Modifier.size(width * .56f)) {
          val s = Stroke(size.width * .15f)
          drawCircle(ink, size.width / 2 - s.width / 2, style = s)
          rotate(45f) { drawLine(ink, Offset(center.x, s.width), Offset(center.x, size.height - s.width), s.width) }
        }
        Rank.REVERSE -> Canvas(Modifier.size(width * .6f)) { arrow(ink, true); arrow(ink, false) }
        Rank.WILD, Rank.WILD4 -> Canvas(Modifier.size(width * .62f)) {
          val c = size.width / 4
          if (palette.size <= 4) palette.forEachIndexed { i, color -> suit(color, color.paint, Offset(c + (i % 2) * 2 * c, c + (i / 2) * 2 * c), c * .82f) }
          else palette.forEachIndexed { i, color ->
            val a = 2 * PI.toFloat() * i / palette.size - PI.toFloat() / 2
            suit(color, color.paint, center + Offset(cos(a), sin(a)) * (c * 1.6f), c * .56f)
          }
        }
        Rank.TOTEM -> Canvas(Modifier.size(width * .62f)) { totem() }
        Rank.AGAIN, Rank.SHIELD, Rank.DROP, Rank.RAIN, Rank.SWAP -> Canvas(Modifier.size(width * .58f)) { symbol(card.rank, ink) }
        else -> Text(card.rank.label, color = ink, style = fixedText(width * if (card.rank == Rank.DRAW2) .5f else .74f))
      }
    }
    Box(Modifier.align(Alignment.TopStart).padding(width * .1f)) {
      when {
        card.rank == Rank.WILD4 -> Text("+4", color = Paper, style = fixedText(width * .24f))
        card.color != null -> SuitIcon(card.color!!, width * .17f)
      }
    }
    if (card.color != null) Box(Modifier.align(Alignment.BottomEnd).padding(width * .1f)) { SuitIcon(card.color!!, width * .17f) }
  }
}

/** A carved mask that keeps an eye on you. */
private fun DrawScope.totem() {
  val w = size.width
  fun at(x: Float, y: Float) = Offset(x * w, y * w)
  val gold = Color(0xFFF2B631)
  drawPath(Path().apply { moveTo(w * .14f, 0f); lineTo(w * .86f, 0f); lineTo(w * .94f, w * .5f); lineTo(w * .7f, w); lineTo(w * .3f, w); lineTo(w * .06f, w * .5f); close() }, gold)
  for (s in -1..1 step 2) {
    drawCircle(WildInk, w * .12f, at(.5f + s * .2f, .38f)); drawCircle(gold, w * .045f, at(.5f + s * .2f, .38f))
    drawLine(WildInk, at(.5f + s * .08f, .24f), at(.5f + s * .34f, .14f), w * .07f, StrokeCap.Round)
  }
  drawLine(WildInk, at(.5f, .42f), at(.5f, .58f), w * .07f, StrokeCap.Round)
  drawRect(WildInk, at(.32f, .7f), Size(w * .36f, w * .13f))
  for (i in 0..2) drawRect(gold, at(.37f + i * .1f, .7f), Size(w * .05f, w * .13f))
}

private fun DrawScope.symbol(rank: Rank, ink: Color) {
  val w = size.width
  val line = w * .13f
  fun at(x: Float, y: Float) = Offset(x * w, y * w)
  fun stroke(a: Offset, b: Offset) = drawLine(ink, a, b, line, StrokeCap.Round)
  when (rank) {
    Rank.AGAIN -> {
      drawArc(ink, 20f, 265f, false, at(.14f, .14f), Size(w * .72f, w * .72f), style = Stroke(line, cap = StrokeCap.Round))
      stroke(at(.68f, .18f), at(.54f, -.06f)); stroke(at(.68f, .18f), at(.44f, .32f))
    }
    Rank.SHIELD -> drawPath(Path().apply {
      moveTo(w * .5f, 0f); lineTo(w * .92f, w * .16f); lineTo(w * .92f, w * .5f)
      quadraticTo(w * .9f, w * .84f, w * .5f, w); quadraticTo(w * .1f, w * .84f, w * .08f, w * .5f); lineTo(w * .08f, w * .16f); close()
    }, ink)
    Rank.DROP -> { stroke(at(.5f, .06f), at(.5f, .62f)); stroke(at(.5f, .62f), at(.26f, .4f)); stroke(at(.5f, .62f), at(.74f, .4f)); stroke(at(.1f, .92f), at(.9f, .92f)) }
    Rank.RAIN -> listOf(.22f to .1f, .56f to 0f, .9f to .1f, .3f to .6f, .7f to .55f).forEach { (x, y) -> stroke(at(x, y + .04f), at(x - .1f, y + .32f)) }
    Rank.SWAP -> {
      stroke(at(.08f, .28f), at(.9f, .28f)); stroke(at(.9f, .28f), at(.68f, .08f)); stroke(at(.9f, .28f), at(.68f, .48f))
      stroke(at(.92f, .74f), at(.1f, .74f)); stroke(at(.1f, .74f), at(.32f, .54f)); stroke(at(.1f, .74f), at(.32f, .94f))
    }
    else -> {}
  }
}

private fun DrawScope.arrow(ink: Color, up: Boolean) {
  val w = size.width
  val x = if (up) w * .3f else w * .7f
  val (tip, tail) = if (up) w * .1f to w * .85f else w * .9f to w * .15f
  val back = if (up) w * .22f else -w * .22f
  val stroke = w * .13f
  drawLine(ink, Offset(x, tail), Offset(x, tip), stroke, StrokeCap.Round)
  drawLine(ink, Offset(x, tip), Offset(x - w * .2f, tip + back), stroke, StrokeCap.Round)
  drawLine(ink, Offset(x, tip), Offset(x + w * .2f, tip + back), stroke, StrokeCap.Round)
}

@Composable
fun CardBack(width: Dp, modifier: Modifier = Modifier) {
  val shape = RoundedCornerShape(width * .14f)
  Box(modifier.size(width, width * 1.45f).clip(shape).background(InkHigh).border(width * .035f, Paper.copy(alpha = .85f), shape)) {
    // One brush stroke: the character for "ichi".
    Canvas(Modifier.fillMaxSize()) {
      drawRoundRect(Vermilion, Offset(size.width * .22f, size.height * .46f), Size(size.width * .56f, size.height * .08f), CornerRadius(size.width * .04f))
    }
  }
}

/** How far the cards of a stack are apart, in card widths. */
internal const val STACK_STEP = .22f
