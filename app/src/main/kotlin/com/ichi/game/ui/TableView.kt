package com.ichi.game.ui

import androidx.compose.animation.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.ichi.core.*
import com.ichi.core.Card
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A frame that travels from box to box: a solid one around whoever's turn it is, a [dotted] one around whoever is next. It fades while that is you. */
@Stable
private class TurnMarker(private val dotted: Boolean) {
  val tiles = mutableStateMapOf<Int, Rect>()
  private var from: Rect? = null
  private var at by mutableStateOf<Int?>(null)
  private val way = Animatable(1f)
  private val shown = Animatable(0f)

  private fun place(): Rect? {
    val to = tiles[at ?: return null] ?: return null
    return lerp(from ?: return to, to, way.value)
  }

  suspend fun go(player: Int?) = coroutineScope {
    if (player == null) { shown.animateTo(0f, tween(220)); return@coroutineScope }
    val visible = shown.value > .1f
    if (player != at) {
      from = if (visible) place() else null
      at = player
      way.snapTo(if (visible) 0f else 1f)
    }
    launch { shown.animateTo(1f, tween(220)) }
    way.animateTo(1f, spring(.78f, 330f))
  }

  fun DrawScope.paint() {
    val r = place() ?: return
    if (shown.value <= 0f) return
    val alpha = shown.value.coerceAtMost(1f)
    if (dotted) drawRoundRect(Paper, r.topLeft, r.size, CornerRadius(14.dp.toPx()), Stroke(3.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.1f, 7.dp.toPx()))), alpha)
    else drawRoundRect(Vermilion, r.topLeft, r.size, CornerRadius(14.dp.toPx()), Stroke(3.5.dp.toPx()), alpha)
  }
}

internal fun ordinal(n: Int) = "$n" + when (n) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }

/** The others, as boxes in their own colors with a crest and the number of cards. [seen] is the player whose hand is shown below. */
@Composable
internal fun Opponents(v: GameView, stage: Stage, names: Boolean, seen: Int?, onTap: ((Int) -> Unit)?) {
  val me = v.players.indexOfFirst { it.id == v.you }
  val others = (1 until v.players.size).map { v.players[(me + it) % v.players.size] }
  val current = actor(v.phase)
  val next = when (val p = v.phase) { is Phase.Turn -> v.nextAfter(p.player); is Phase.Contest -> v.nextAfter(p.owner); else -> null }?.takeIf { it != current }
  val now = remember { TurnMarker(false) }
  val then = remember { TurnMarker(true) }
  LaunchedEffect(current) { now.go(current.takeIf { it != v.you }) }
  LaunchedEffect(next) { then.go(next.takeIf { it != v.you }) }
  var area by remember { mutableStateOf<LayoutCoordinates?>(null) }
  /** Who was tapped to learn their name. */
  var asked by remember { mutableStateOf<Int?>(null) }
  LaunchedEffect(asked) { if (asked != null) { delay(2_500); asked = null } }
  Column(Modifier.padding(horizontal = 12.dp).onPlaced { area = it }.drawWithContent { drawContent(); with(then) { paint() }; with(now) { paint() } }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
    others.chunked(if (others.size > 4) ceil(others.size / 2f).toInt() else 4).forEach { row ->
      Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        row.forEach { p ->
          key(p.id) {
            val b = banner(p.id)
            val lit = animateFloatAsState(if (p.id == current) 1f else 0f, tween(260), label = "tile")
            val here = animateFloatAsState(if (p.playing) 1f else .42f, tween(400), label = "in play")
            val state = when { p.out -> "Out"; p.place != null -> "Finished ${ordinal(p.place!!)}"; p.willSkip -> "Skipped"; p.id == current && v.phase is Phase.Turn -> "Playing"; p.id == next -> "Up next"; else -> null }
            Box(
              Modifier.weight(1f).fillMaxHeight().spot(stage, Spot.Seat(p.id)).onGloballyPositioned { c -> area?.takeIf { it.isAttached }?.let { val r = it.localBoundingBoxOf(c); now.tiles[p.id] = r; then.tiles[p.id] = r } }
                .graphicsLayer { alpha = here.value }.clip(RoundedCornerShape(14.dp))
                .drawBehind {
                  drawRect(Brush.linearGradient(listOf(lerp(b.deep, b.bright, .16f * lit.value), b.dark)))
                  // The crest again, large and faint, like on a banner.
                  withTransform({ translate(size.width * .3f, size.height * .12f); scale(1.5f, 1.5f) }) { crest(p.id, Paper.copy(alpha = .08f)) }
                }
                .clickable(onClickLabel = if (onTap != null) "Show hand" else "Show name") { if (onTap != null) onTap(p.id); asked = p.id }
                .semantics { contentDescription = p.name; if (state != null) stateDescription = state }
                .padding(horizontal = 6.dp, vertical = 7.dp),
              contentAlignment = Alignment.Center,
            ) {
              val named = names || asked == p.id
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (names) Text(p.name, Modifier.clearAndSetSemantics {}, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.graphicsLayer { alpha = if (named && !names) 0f else 1f }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Crest(p.id, 24.dp)
                  if (p.playing) HandCount(p, stage)
                  else Text(if (p.out) "Out" else ordinal(p.place!!), Modifier.clearAndSetSemantics {}.heightIn(min = 30.dp).wrapContentHeight(), fontWeight = FontWeight.Black, maxLines = 1)
                }
              }
              if (named && !names) Text(p.name, Modifier.clearAndSetSemantics {}, maxLines = 1, softWrap = false, fontWeight = FontWeight.Bold, autoSize = ShrinkToFit)
              if (p.id == seen) Canvas(Modifier.align(Alignment.TopStart).size(14.dp, 9.dp)) { eye(Paper) }
              if (p.willSkip && p.playing) Canvas(Modifier.align(Alignment.TopEnd).size(13.dp)) {
                val s = Stroke(size.width * .17f)
                drawCircle(Paper, size.width / 2 - s.width / 2, style = s)
                drawLine(Paper, Offset(size.width * .2f, size.height * .2f), Offset(size.width * .8f, size.height * .8f), s.width)
              }
            }
          }
        }
      }
    }
  }
}

private fun DrawScope.eye(ink: Color) {
  val p = Path().apply { moveTo(0f, center.y); quadraticTo(center.x, -size.height * .6f, size.width, center.y); quadraticTo(center.x, size.height * 1.6f, 0f, center.y); close() }
  drawPath(p, ink)
  drawCircle(Ink, size.height * .3f, center)
}

/** The number hops when cards come or go. A single last card won't sit still. */
@Composable
private fun HandCount(p: PlayerView, stage: Stage) {
  val shown = stage.cards.count(p)
  val hop = remember { Animatable(0f) }
  var before by remember { mutableIntStateOf(shown) }
  LaunchedEffect(shown) {
    if (shown != before) { hop.snapTo(if (shown > before) 1f else -1f); before = shown; hop.animateTo(0f, spring(.45f, 500f)) }
  }
  val sway = if (shown == 1) rememberNudge(1_800, keyframes { durationMillis = 700; 0f at 0; -13f at 120; 11f at 260; -8f at 400; 5f at 540; 0f at 700 }) else null
  Row(Modifier.clearAndSetSemantics { contentDescription = if (p.handCount == 1) "1 card" else "${p.handCount} cards"; p.revealed?.let { stateDescription = "$it" } },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.spot(stage, Spot.TileCard(p.id)).graphicsLayer { rotationZ = sway?.value ?: 0f; val s = 1f + .22f * abs(hop.value); scaleX = s; scaleY = s }) {
      if (p.revealed != null) CardFace(p.revealed!!, 21.dp) else CardBack(17.dp)
    }
    Text("$shown", Modifier.graphicsLayer { val s = 1f + .3f * abs(hop.value); scaleX = s; scaleY = s; translationY = -5.dp.toPx() * hop.value },
      fontSize = 20.sp, fontWeight = FontWeight.Black, color = if (shown == 1) Color(0xFFFFB3A6) else Paper)
  }
}

@Composable
internal fun TableCenter(v: GameView, stage: Stage, onDraw: (() -> Unit)?) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
  // With little height, captions go beside the cards instead of below.
  val tight = maxHeight < 170.dp
  val w = minOf(maxWidth * .27f, (maxHeight - if (tight) 16.dp else 72.dp) / 1.45f, 120.dp).coerceAtLeast(32.dp)
  val gap = if (tight) 12.dp else 24.dp
  SideEffect { stage.cards.cardWidth = w }
  val table = stage.cards.table ?: v.table
  val waiting = stage.cards.waiting
  // The size of the last stack still counts while the table moves back.
  var stack by remember { mutableIntStateOf(1) }
  if (waiting != null) stack = waiting.count
  val step = if (stack < 2) 0.dp else minOf(w * STACK_STEP, (maxWidth - w * 2 - gap - 40.dp).coerceAtLeast(0.dp) / (stack - 1))
  // The draw pile makes room for the stack in question.
  val aside = animateFloatAsState(if (waiting != null) 1f else 0f, spring(.9f, 320f), label = "aside")
  Layout(content = {
    DrawPile(v, stage, w, onDraw)
    Box(Modifier.graphicsLayer { alpha = 1f - aside.value }) {
      if (!tight) DeckLabel(v, stage, onDraw != null)
    }
    Box {
      Pile(v, stage, w)
      if (!tight) PendingDraw(table, stage, Modifier.align(Alignment.TopEnd).offset(12.dp, (-10).dp))
    }
    Box { if (!tight) MatchPills(table) }
    Box { if (waiting != null) WaitingStack(waiting, v.stack.takeIf { it.size == waiting.count }, stage, w, step) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      if (tight) { PendingDraw(table, stage); MatchPills(table) }
    }
  }, Modifier.fillMaxSize()) { parts, room ->
    // Cards may stick out a little where there's hardly any height, rather than being squashed.
    val (deck, deckText, pile, pileText, stackBox, side) = parts.map { it.measure(Constraints(maxWidth = room.maxWidth)) }
    val card = w.roundToPx()
    val space = gap.roundToPx()
    val full = room.maxWidth
    val beside = if (tight) space + side.width else 0
    val apart = maxOf(card + space, (deckText.width + pileText.width) / 2 + 8.dp.roundToPx())
    val top = ((room.maxHeight - pile.height - if (tight) 0 else 8.dp.roundToPx() + maxOf(deckText.height, pileText.height)) / 2).coerceAtLeast(0)
    val deckHome = (full - card - apart - beside) / 2
    val pileAway = ((full - card - space - card - step.roundToPx() * (stack - 1) - beside) / 2).coerceAtLeast(8.dp.roundToPx())
    val deckAway = (pileAway - space / 2 - card).coerceIn(minOf(-card * 5 / 8, deckHome), deckHome)
    layout(full, room.maxHeight) {
      val a = aside.value
      val deckX = lerp(deckHome, deckAway, a)
      val pileX = lerp(deckHome + apart, pileAway, a)
      fun caption(c: Placeable, x: Int) = c.place((x + card / 2 - c.width / 2).coerceIn(0, (full - c.width).coerceAtLeast(0)), top + pile.height + 8.dp.roundToPx())
      deck.place(deckX, top)
      caption(deckText, deckX)
      stackBox.place(pileX + card + space, top)
      pile.place(pileX, top)
      caption(pileText, pileX)
      side.place(lerp(pileX + card + space, pileAway + card + space + stackBox.width + space, a), top + (pile.height - side.height) / 2)
    }
  }
}

private operator fun <T> List<T>.component6() = this[5]

/** As thick as the cards that are left in it. While you may draw, its top card stirs now and then. */
@Composable
private fun DrawPile(v: GameView, stage: Stage, w: Dp, onDraw: (() -> Unit)?) {
  val left = stage.cards.deckCount(v)
  val shape = RoundedCornerShape(w * .14f)
  val touch = remember { MutableInteractionSource() }
  val pressed by touch.collectIsPressedAsState()
  val push = animateFloatAsState(if (pressed) 1f else 0f, spring(.6f, 900f), label = "push")
  val stir = if (onDraw != null) rememberNudge(5_200, keyframes { durationMillis = 1_150; 0f at 0; 1f at 420 using FastOutSlowInEasing; 1f at 700; 0f at 1_150 using FastOutSlowInEasing }) else null
  Box(Modifier.size(w, w * 1.45f).spot(stage, Spot.Deck).graphicsLayer { val s = 1f - .04f * push.value; scaleX = s; scaleY = s }
    .drawBehind {
      val round = CornerRadius(size.width * .14f)
      val line = size.width * .035f
      if (left == 0) drawRoundRect(Muted, Offset(line, line), Size(size.width - 2 * line, size.height - 2 * line), round, Stroke(line / 2), alpha = .4f)
      // One edge for about every fifteen cards.
      for (i in ((left + 13) / 15).coerceAtMost(5) downTo 1) {
        val down = Offset(0f, i * 1.6.dp.toPx())
        drawRoundRect(InkHigh, down, size, round)
        drawRoundRect(Paper, down + Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round, Stroke(line), alpha = if (i % 2 == 0) .75f else .4f)
      }
    }) {
    if (left > 0) CardBack(w, Modifier.graphicsLayer {
      val s = stir?.value ?: 0f
      translationY = -5.dp.toPx() * s; rotationZ = -2.5f * s
    })
    if (onDraw != null) Box(Modifier.matchParentSize().clip(shape).clickable(touch, ripple(), onClickLabel = "Draw", role = Role.Button, onClick = onDraw).semantics { contentDescription = "Draw pile" })
  }
}

@Composable
private fun DeckLabel(v: GameView, stage: Stage, canDraw: Boolean) =
  Text(if (canDraw) "Tap to draw" else "${stage.cards.deckCount(v)} left", color = Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1)

@Composable
private fun Pile(v: GameView, stage: Stage, w: Dp) = Box(Modifier.size(w, w * 1.45f).spot(stage, Spot.Pile).clearAndSetSemantics { contentDescription = "${v.table.pileTop}" }) {
  stage.cards.pile.forEach { p ->
    key(p) {
      LaunchedEffect(p) { p.drop.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
      LaunchedEffect(p, p.color) { if (p.color != null) p.paint.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }
      val pose = Modifier.graphicsLayer {
        val high = 1f - p.drop.value
        rotationZ = p.angle
        translationX = (p.dx + TUCK * (1f - p.tuck.value)) * size.width
        translationY = p.dy * size.width - high * size.height * .3f
        val s = 1f + .2f * high
        scaleX = s; scaleY = s; alpha = 1f - high
      }
      if (p.card != null) CardFace(p.card, w, pose, p.color) { p.paint.value } else CardBack(w, pose)
    }
  }
}

/** Face-down cards fanned behind the visible one, each shown once it has landed. Whoever only watches sees them [open]. */
@Composable
private fun WaitingStack(s: Waiting, open: List<Card>?, stage: Stage, w: Dp, step: Dp) = Box(Modifier.size(w + step * (s.count - 1), w * 1.45f).spot(stage, Spot.Waiting)) {
  repeat(s.count) { i ->
    Box(Modifier.offset(x = step * i).size(w, w * 1.45f).spot(stage, Spot.WaitingCard(i))) {
      if (i < s.landed) if (i == s.count - 1) CardFace(s.top, w) else if (open != null) CardFace(open[i], w) else CardBack(w)
    }
  }
}

private const val BADGE_WAITS = 860L

@Composable
private fun PendingDraw(t: Table, stage: Stage, modifier: Modifier = Modifier) {
  var last by remember { mutableIntStateOf(t.pendingDraw) }
  var shown by remember { mutableStateOf(t.pendingDraw > 0) }
  LaunchedEffect(t.pendingDraw) {
    // A growing number first splashes onto the pile (see EffectsLayer) and then shrinks into this badge.
    if (t.pendingDraw > (if (shown) last else 0) && stage.moving) delay(BADGE_WAITS)
    if (t.pendingDraw > 0) last = t.pendingDraw
    shown = t.pendingDraw > 0
  }
  val hop = remember { Animatable(0f) }
  var before by remember { mutableIntStateOf(last) }
  LaunchedEffect(last) { if (last != before) { before = last; hop.snapTo(1f); hop.animateTo(0f, spring(.4f, 380f)) } }
  AnimatedVisibility(shown, modifier, enter = scaleIn(spring(.5f, 420f)) + fadeIn(tween(90)), exit = scaleOut(tween(180)) + fadeOut(tween(180))) {
    Text("+$last", Modifier.graphicsLayer { val s = 1f + .45f * hop.value; scaleX = s; scaleY = s }.clip(CircleShape).background(Vermilion).padding(horizontal = 10.dp, vertical = 4.dp),
      color = Ink, fontWeight = FontWeight.Black)
  }
}

/** What a card needs to go on the pile. */
@Composable
private fun MatchPills(t: Table) = AnimatedContent(Triple(t.pendingDraw > 0, t.playableColors, listOfNotNull("with".takeIf { t.needsBoth }, t.numberText)), label = "match", transitionSpec = {
  (fadeIn(tween(220, 60)) + scaleIn(tween(260, 60), .8f)) togetherWith (fadeOut(tween(120)) + scaleOut(tween(120), .8f)) using SizeTransform(clip = false) { _, _ -> tween(220) }
}) { (pending, colors, numbers) ->
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (!pending) {
      colors.forEach { ColorPill(it) }
      if (numbers.size == 2) Text("with", Modifier.align(Alignment.CenterVertically), color = Muted, style = MaterialTheme.typography.labelMedium)
      numbers.lastOrNull()?.let { if (it != "with") Text(it, Modifier.clip(CircleShape).background(InkHigh).padding(horizontal = 10.dp, vertical = 3.dp), color = Paper,
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
    }
  }
}

/** "red, blue or 7" */
internal fun matchText(t: Table) = t.matchText

@Composable
private fun ColorPill(color: CardColor, modifier: Modifier = Modifier) =
  Row(modifier.clip(CircleShape).background(color.paint).padding(horizontal = 10.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    SuitIcon(color, 10.dp)
    Text(color.label, color = color.onPaint, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
  }

/** How far the hand is spread, from 1 (all of it fits) to [MAX], and which part is in view. */
@Stable
internal class HandZoom {
  var z by mutableFloatStateOf(1f)
    private set
  val scroll = ScrollState(0)
  /** The point between the fingers: how far along the hand, and how far across the screen. */
  internal var focus: Pair<Float, Float>? = null
  internal var width = 1f

  fun by(k: Float, x: Float) {
    focus = (scroll.value + x) / width to x
    z = (z * k).coerceIn(1f, MAX)
  }
  fun toggle() { focus = 0f to 0f; z = if (z > 1.05f) 1f else 1.8f }
  companion object { const val MAX = 2.5f }
}

/** Shows the whole hand without scrolling, overlapping cards more as it grows. Two fingers spread it out. */
@Composable
internal fun HandArea(v: GameView, stage: Stage, cards: List<Card>, picked: List<Int>, faded: Set<Int>, fresh: Set<Int>, next: Int?, zoom: HandZoom, onTap: ((Card) -> Unit)?) {
  val hand = sorted(cards.filterNot { stage.cards.awaits(it.id) })
  val many = hand.size > 12
  // A small hand has nothing to zoom.
  val z = if (hand.size > 5) zoom.z else 1f
  if (many || z > 1.05f) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(if (z > 1.05f) "${hand.size} cards. Swipe to see them all" else "${hand.size} cards. Spread two fingers to zoom", Modifier.weight(1f), color = Muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(if (z > 1.05f) "Fit all" else "Zoom in", Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { zoom.toggle() }.heightIn(min = 36.dp).wrapContentHeight().padding(horizontal = 10.dp),
      color = Paper, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
  }
  BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp).pointerInput(Unit) {
    awaitEachGesture {
      awaitFirstDown(false, PointerEventPass.Initial)
      do {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        if (e.changes.count { it.pressed } > 1) {
          zoom.by(e.calculateZoom(), e.calculateCentroid().x)
          // Neither a tap on a card nor a swipe.
          e.changes.forEach { it.consume() }
        }
      } while (e.changes.any { it.pressed })
    }
  }) {
    val near = ((z - 1) / (HandZoom.MAX - 1)).coerceIn(0f, 1f)
    val open = z > 1.05f
    val rows = if (open) (if (hand.size > 24) 2 else 1) else when { hand.size <= 8 -> 1; hand.size <= 24 -> 2; else -> 3 }
    val perRow = ceil(hand.size / rows.toFloat()).toInt().coerceAtLeast(1)
    val w: Dp = (maxWidth / 5.6f).coerceAtMost(76.dp) * if (rows == 3) .8f else 1f + .35f * near
    val step = if (perRow == 1) w else if (open) maxOf(w * .42f + (w * .58f + 6.dp) * near, minOf(w + 6.dp, (maxWidth - w) / (perRow - 1))) else minOf(w + 6.dp, (maxWidth - w) / (perRow - 1))
    // Later rows cover the bottom of earlier ones; the rank stays visible.
    val rowStep = w * .95f
    val full = maxOf(maxWidth, w + step * (perRow - 1))
    val density = LocalDensity.current
    LaunchedEffect(full) {
      zoom.width = with(density) { full.toPx() }
      // Once there is room to scroll, bring what was between the fingers back there.
      zoom.focus?.let { (part, x) -> withFrameNanos {}; zoom.scroll.scrollTo((part * zoom.width - x).roundToInt()) }
      zoom.focus = null
    }
    // A new row pushes the rest of the screen up gently.
    val tall = animateDpAsState(LIFT + w * 1.45f + rowStep * (rows - 1), spring(1f, 500f), label = "rows")
    Box(Modifier.fillMaxWidth().spot(stage, Spot.Hand).horizontalScroll(zoom.scroll, enabled = open)) {
      Box(Modifier.width(full).layout { m, c ->
        val h = tall.value.roundToPx()
        val p = m.measure(c.copy(minHeight = h, maxHeight = h))
        layout(p.width, h) { p.place(0, 0) }
      }) {
        hand.chunked(perRow).forEachIndexed { r, line ->
          val indent = (full - (w + step * (line.size - 1))) / 2
          line.forEachIndexed { i, card ->
            key(card.id) {
              val order = picked.indexOf(card.id)
              val tag = when {
                order >= 0 && picked.size > 1 -> if (order == picked.lastIndex) "Top" else "${order + 1}"
                card.id == next -> "Tap"
                card.id in fresh -> "New"
                else -> null
              }
              HandCard(card, w, indent + step * i, rowStep * r, stage, order >= 0, card.id in faded, card.id == next, tag, onTap?.let { { it(card) } })
            }
          }
        }
      }
    }
  }
}

/** How far a picked card rises. */
private val LIFT = 16.dp

@Composable
private fun HandCard(card: Card, w: Dp, x: Dp, y: Dp, stage: Stage, picked: Boolean, faded: Boolean, asked: Boolean, tag: String?, onTap: (() -> Unit)?) {
  val slot = with(LocalDensity.current) { IntOffset(x.roundToPx(), y.roundToPx()) }
  val at = remember { Animatable(slot, IntOffset.VectorConverter) }
  LaunchedEffect(slot) { if (at.targetValue != slot) at.animateTo(slot, spring(.8f, 380f, IntOffset.VisibilityThreshold)) }
  val touch = remember { MutableInteractionSource() }
  val pressed by touch.collectIsPressedAsState()
  val up = animateFloatAsState(if (picked) 1f else 0f, spring(.5f, 650f), label = "lift")
  val push = animateFloatAsState(if (pressed) 1f else 0f, spring(.7f, 1_500f), label = "push")
  val back = animateFloatAsState(if (faded) 1f else 0f, tween(240), label = "back")
  // Shows which card the lesson asks for.
  val beckon = if (asked) rememberInfiniteTransition(label = "asked").animateFloat(0f, 1f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "beckon") else null
  val round = RoundedCornerShape(w * .14f)
  // Rising is part of the layout, not of the layer, so that a played card leaves from where it is seen.
  Box(Modifier.offset { IntOffset(at.value.x, at.value.y + (LIFT.toPx() * (1f - up.value - .3f * (beckon?.value ?: 0f))).roundToInt()) }.spot(stage, Spot.HandCard(card.id))
    .graphicsLayer {
      val s = 1f + .05f * up.value - .06f * push.value - .04f * back.value
      scaleX = s; scaleY = s
      translationY = 3.dp.toPx() * back.value
      alpha = if (stage.cards.hides(card.id) && !picked) 0f else 1f
    }
    .then(if (onTap != null) Modifier.toggleable(picked, touch, null, role = Role.Checkbox) { onTap() } else Modifier)) {
    CardFace(card, w)
    Box(Modifier.matchParentSize().drawBehind { if (back.value > 0f) drawRoundRect(Ink, cornerRadius = CornerRadius(size.width * .14f), alpha = .5f * back.value) })
    if (asked) Box(Modifier.matchParentSize().border(4.dp, Vermilion, round))
    if (tag != null) {
      val pop = remember { Animatable(.3f) }
      LaunchedEffect(Unit) { pop.animateTo(1f, spring(.5f, 600f)) }
      Text(tag, Modifier.align(Alignment.TopStart).graphicsLayer { scaleX = pop.value; scaleY = pop.value; transformOrigin = TransformOrigin(0f, 0f) }.clip(RoundedCornerShape(8.dp))
        .background(if (tag == "Top" || tag == "Tap") Vermilion else Paper).padding(horizontal = 6.dp, vertical = 1.dp),
        color = Ink, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black)
    }
  }
}
