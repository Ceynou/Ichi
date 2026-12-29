package com.ichi.game.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ichi.core.*
import com.ichi.core.Card
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sin

// ---- A contest or guess is decided ----

/** Only the hidden cards turn over; the visible one of a stack is known. */
private fun hidden(cards: Int) = (cards - 1).coerceAtLeast(1)
private const val FLIP = 230f
/** When card [i] starts to turn, in ms. The last one keeps everybody waiting. */
private fun flipAt(i: Int, cards: Int): Float {
  val n = hidden(cards)
  val gap = if (n > 1) minOf(170f, 340f / (n - 1)) else 0f
  return 160f + gap * i + if (i == n - 1) 230f else 0f
}
/** When the verdict lands. At most 1.1 s, however long the stack. */
internal fun verdictAt(cards: Int): Long = (flipAt(hidden(cards) - 1, cards) + FLIP + 60f).toLong()

@Composable
internal fun RevealCard(reveal: Reveal?, stage: Stage, fx: Fx, hide: Boolean, over: Boolean, stay: Boolean) {
  var seen by remember { mutableIntStateOf(reveal?.seq ?: 0) }
  var shown by remember { mutableStateOf<Reveal?>(null) }
  val hidden by rememberUpdatedState(hide)
  val decided by rememberUpdatedState(over)
  val feel by rememberUpdatedState(rememberFeel())
  // The result may have to wait until what happened before it has played out.
  var cues by remember { mutableIntStateOf(0) }
  var used by remember { mutableIntStateOf(0) }
  var plays by remember { mutableIntStateOf(0) }
  LaunchedEffect(stage) {
    stage.cues.collect {
      if (it is What.Revealed || it is What.Guessed && it.card != null) cues++
      // Everybody wants to see the winning card land.
      if (it is What.Played) { plays++; if (decided) shown = null }
      // Its stroke goes right across the table.
      if (it is What.IchiCalled) shown = null
    }
  }
  LaunchedEffect(reveal?.seq) {
    // A new game starts with a clear table.
    if (reveal == null) { seen = 0; shown = null; return@LaunchedEffect }
    if (reveal.seq != seen) {
      if (stage.busy) withTimeoutOrNull(2_500) { snapshotFlow { cues }.first { it != used } }
      used = cues; seen = reveal.seq
      if (!hidden) shown = reveal
      if (!stay) {
        val before = plays
        delay(2_200 + verdictAt(reveal.cards.size))
        // It covers the pile, so it makes room as soon as the game goes on.
        withTimeoutOrNull(2_800) { snapshotFlow { plays }.first { it != before } }
        shown = null
      }
    }
  }
  // A new stack that needs a decision matters more than the last result, which stays in the log.
  LaunchedEffect(hide) { if (hide) shown = null }
  var last by remember { mutableStateOf<Reveal?>(null) }
  LaunchedEffect(shown) { shown?.let { last = it }; fx.covered = shown != null }
  AnimatedVisibility(shown != null, Modifier.wrapContentHeight(unbounded = true), enter = fadeIn(tween(140)) + scaleIn(tween(220), .85f), exit = fadeOut(tween(120))) {
    (shown ?: last)?.let { r ->
      Box(Modifier.spot(stage, Result)) {
        RevealContent(r, onVerdict = {
          val at = stage.bounds(Result)?.let { Offset(it.right - fx.px(38f), it.top + fx.px(27f)) } ?: return@RevealContent
          if (r.cards.size > 1 && !r.good) {
            fx.splash(Rect(at, fx.px(30f)), Vermilion, 26, 380f, 7f)
            fx.shake(9f)
            feel.done()
          } else {
            if (r.cards.size > 1) fx.splash(Rect(at, fx.px(28f)), Good, 8, 170f, 3f)
            feel.tick()
          }
        }) { shown = null }
      }
    }
  }
}

/** Turns the cards over one by one, then stamps the verdict on them. */
@Composable
fun RevealContent(r: Reveal, onVerdict: () -> Unit = {}, onClick: () -> Unit) {
  val verdict = verdictAt(r.cards.size)
  val total = verdict + 500f
  val done = LocalInspectionMode.current || !Stage.motionOn
  val time = remember(r) { Animatable(if (done) total else 0f) }
  LaunchedEffect(r) { time.animateTo(total, tween((total - time.value).toInt(), easing = LinearEasing)) }
  LaunchedEffect(r) { snapshotFlow { time.value >= verdict }.first { it }; onVerdict() }
  val seal = rememberFx().let { fx -> remember(fx, r) { fx.word(if (r.good) "TRUE" else "BLUFF", 24f) } }
  val told = Modifier.graphicsLayer { val x = out(ramp(time.value, verdict - 40f, 200f)); alpha = x; translationY = (1 - x) * 8 * density }

  val contested = r.cards.size > 1
  val width = if (contested || LocalConfiguration.current.screenHeightDp < 640) 46.dp else 64.dp

  Box(Modifier.padding(12.dp)) {
    Surface(onClick, shape = RoundedCornerShape(24.dp), color = InkHigh, shadowElevation = 12.dp) {
      Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // A guess has no seal, so its title needs no room for one.
        Text(r.title, told.padding(horizontal = if (contested) 50.dp else 0.dp), fontWeight = FontWeight.Black, color = if (r.good) Good else MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
          maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(14.sp, 24.sp, 1.sp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          r.cards.forEachIndexed { i, card -> TurningCard(card, width, if (i < hidden(r.cards.size)) flipAt(i, r.cards.size) else null, last = i == hidden(r.cards.size) - 1) { time.value } }
        }
        Text(r.detail, told, textAlign = TextAlign.Center, style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading))
      }
    }
    if (contested) Canvas(Modifier.align(Alignment.TopEnd).offset(9.dp, (-20).dp).size(70.dp)) {
      seal(seal, if (r.good) Good else Vermilion, center, size.width, ramp(time.value, verdict - 110f, 110f), if (r.good) -6f else 11f, round = r.good)
    }
  }
}

/** Face down until [at], or face up from the start if null. */
@Composable
private fun TurningCard(card: Card, width: Dp, at: Float?, last: Boolean, time: () -> Float) = Box {
  if (at == null) { CardFace(card, width); return@Box }
  val turn = { ramp(time(), at, FLIP).let(::inOut) }
  CardFace(card, width, Modifier.graphicsLayer {
    val x = turn()
    alpha = if (x < .5f) 0f else 1f
    rotationY = (x - 1) * 180
    cameraDistance = 14 * density
    val hop = 1 + .16f * sin(x * Math.PI.toFloat())
    scaleX = hop; scaleY = hop
  })
  CardBack(width, Modifier.graphicsLayer {
    val x = turn()
    alpha = if (x < .5f) 1f else 0f
    rotationY = x * 180
    cameraDistance = 14 * density
    // The punch line trembles before it turns.
    if (last) rotationZ = 3.5f * sin(time() * .055f) * ramp(time(), at - 230f, 200f) * (1 - x)
    val hop = 1 + .16f * sin(x * Math.PI.toFloat())
    scaleX = hop; scaleY = hop
  })
}

// ---- Someone has won ----

/** Covers the table once the winning card has landed. */
@Composable
internal fun GameOver(v: GameView, over: Phase.Over, stage: Stage, fx: Fx, isHost: Boolean, onShown: () -> Unit, onAgain: () -> Unit, onLobby: () -> Unit, onLeave: () -> Unit, onReplay: (() -> Unit)? = null) {
  var shown by remember { mutableStateOf(!stage.busy) }
  LaunchedEffect(shown) { if (shown) onShown() }
  // No paper rains on the next game.
  DisposableEffect(fx) { onDispose { fx.clear() } }
  LaunchedEffect(Unit) {
    if (shown) return@LaunchedEffect
    // The win is the last thing to happen, so it is told when the stage has nothing left. Counted in frames, and never for long.
    val from = withFrameMillis { it }
    var quiet = -1L
    while (true) {
      val now = withFrameMillis { it }
      if (stage.busy) quiet = -1 else if (quiet < 0) quiet = now
      if (quiet >= 0 && now - quiet >= (if (Stage.motionOn) 380 else 0) || now - from > 4_000) break
    }
    shown = true
  }
  if (!shown) return

  val won = over.winner == v.you
  val title = if (won) "You win!" else "${v.player(over.winner).name} wins"
  val ranking = if (over.ranking.size == v.players.size) over.ranking.map(v::player) else v.players.sortedBy { it.handCount }
  val done = LocalInspectionMode.current || !Stage.motionOn
  val end = 1_100f + 110 * ranking.size
  val time = remember { Animatable(if (done) end else 0f) }
  val feel = rememberFeel()
  LaunchedEffect(Unit) { time.animateTo(end, tween((end - time.value).toInt(), easing = LinearEasing)) }
  var room by remember { mutableStateOf(Size.Zero) }
  LaunchedEffect(Unit) {
    if (!won) { feel.tick(); return@LaunchedEffect }
    feel.done()
    snapshotFlow { room }.first { it != Size.Zero }.let { fx.confetti(it) }
    delay(620)
    fx.shake(5f)
    delay(700)
    fx.confetti(room, 50)
  }
  val stamp = remember(fx) { fx.word("ICHI", 24f) }

  Box(Modifier.fillMaxSize()
    .drawBehind { room = size; drawRect(Ink, alpha = .93f * ramp(time.value, 0f, 260f)) }
    // Nothing underneath can be touched any more.
    .pointerInput(Unit) { detectTapGestures { } }
    .semantics { paneTitle = title; isTraversalGroup = true }
    .safeDrawingPadding(), contentAlignment = Alignment.Center) {
    val low = LocalConfiguration.current.screenHeightDp < 640
    Column(Modifier.widthIn(max = 440.dp).padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (low) 12.dp else 24.dp)) {
      Box(Modifier.fillMaxWidth().height(if (low) 84.dp else if (won) 132.dp else 96.dp).drawBehind {
        val lean = size.height * if (won) .06f else .03f
        val y = size.height / 2
        brush(if (won) Vermilion else InkHigh, Offset(size.width * .02f, y + lean), Offset(size.width * .98f, y - lean), size.height * if (won) .8f else .72f, out(ramp(time.value, 60f, if (won) 340f else 420f)), seed = 3)
      }, contentAlignment = Alignment.Center) {
        Text(title, Modifier.fillMaxWidth(if (won) .7f else .8f).semantics { heading(); liveRegion = LiveRegionMode.Assertive }.graphicsLayer {
          val x = ramp(time.value, 200f, 200f)
          alpha = x
          val s = if (won) mix(1.3f, 1f, out(x)) else 1f
          scaleX = s; scaleY = s
          rotationZ = if (won) -3f else -1.5f
        }, color = if (won) Ink else Paper, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
          autoSize = TextAutoSize.StepBased(16.sp, if (won) 56.sp else 38.sp, 1.sp))
        if (won) Canvas(Modifier.align(Alignment.BottomEnd).offset(6.dp, if (low) 10.dp else 16.dp).size(if (low) 48.dp else 64.dp)) {
          seal(stamp, Paper, center, size.width, ramp(time.value, 560f, 110f), 9f, round = false)
        }
      }
      Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(if (low) 4.dp else 8.dp)) {
        ranking.forEachIndexed { i, p -> Standing(i, p, p.id == v.you, first = p.id == over.winner) { ramp(time.value, (if (won) 520f else 380f) + 110 * i, 280f) } }
        if (!isHost) Text("The host can start another round.", Modifier.fillMaxWidth().padding(top = 8.dp), color = Muted, textAlign = TextAlign.Center)
      }
      // Ready to be tapped from the start, whatever still moves.
      Column(Modifier.graphicsLayer { alpha = ramp(time.value, 0f, 200f) }, horizontalAlignment = Alignment.CenterHorizontally) {
        if (isHost) { BigButton("Play again", onAgain); TextButton(onLobby, Modifier.padding(top = 4.dp)) { Text("Back to table") } }
        if (onReplay != null) TextButton(onReplay) { Text("Watch the replay") }
        if (!isHost) FilledTonalButton(onLeave, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) { Text("Leave", fontSize = 17.sp) }
      }
    }
  }
}

@Composable
private fun Standing(i: Int, p: PlayerView, you: Boolean, first: Boolean, x: () -> Float) =
  Surface(Modifier.fillMaxWidth().graphicsLayer { val k = out(x()); alpha = k; translationX = (1 - k) * -40 * density }, shape = RoundedCornerShape(14.dp), color = if (first) InkHigh else InkRaised, contentColor = Paper) {
    Row(Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("${i + 1}", color = if (first) Vermilion else Muted, fontSize = 20.sp, fontWeight = FontWeight.Black)
      Text(if (you) "You" else p.name, Modifier.weight(1f), fontWeight = if (you) FontWeight.Black else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Crest(p.id, 22.dp, tint = banner(p.id).bright)
      Text(if (p.out) "Out" else if (p.place != null) "Done" else if (p.handCount == 1) "1 card" else "${p.handCount} cards", color = Muted)
    }
  }
