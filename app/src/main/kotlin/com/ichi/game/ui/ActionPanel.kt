package com.ichi.game.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ichi.core.*
import com.ichi.core.Card
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

internal val PANEL = 146.dp
internal val ShrinkToFit = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 15.sp, stepSize = .5.sp)
private val Amber = Color(0xFFF2B631)

/** The time left for the current phase, and a beat that quickens as it runs out. Both are for drawing only. */
@Stable
internal class Clock {
  /** From 1 down to 0. */
  var left by mutableFloatStateOf(1f)
  /** Swings between 0 and 1. */
  var beat by mutableFloatStateOf(0f)
  var ticking by mutableStateOf(false)
  internal var phase = 0f
}

@Composable
internal fun rememberClock(v: GameView): Clock {
  val clock = remember { Clock() }
  // A new view of the same phase refreshes the remaining time, so clocks never need to agree.
  LaunchedEffect(v) {
    val total = v.totalMs?.takeIf { it > 0 }?.toFloat()
    val rest = v.remainingMs
    clock.ticking = total != null && rest != null
    if (total == null || rest == null) return@LaunchedEffect
    val start = withFrameMillis { it }
    var at = start
    do {
      // Nobody sees the difference on a bar this slow, and the phone can rest in between.
      if (at - start > 500) rest(if (clock.left > URGENT + .02f) SLOW else SLOW / 2)
      // All of it inside the frame: a change made after it would need a second one.
      val goal = withFrameMillis { now ->
        val goal = ((rest - (now - start)) / total).coerceIn(0f, 1f)
        // Glides to a new time instead of jumping.
        clock.left += (goal - clock.left) * if (Stage.motionOn) 1 - exp(-(now - at) / 70f) else 1f
        // 0.8 beats a second at first, 2.4 at the end.
        clock.phase = (clock.phase + (now - at) / 1000f * mix(2.4f, .8f, ramp(clock.left, 0f, .6f))) % 1f
        clock.beat = if (Stage.motionOn) .5f - .5f * cos(2 * PI.toFloat() * clock.phase) else 0f
        at = now
        goal
      }
    } while (goal > 0f || clock.left > .002f)
    clock.left = 0f; clock.beat = 0f
  }
  return clock
}

private const val URGENT = .3f

/** Runs out from right to left. In the last stretch it also swells with the beat. */
@Composable
internal fun TimerBar(clock: Clock) = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(5.dp).drawBehind {
  val round = CornerRadius(size.height)
  drawRoundRect(InkRaised, cornerRadius = round)
  if (!clock.ticking || clock.left <= 0f) return@drawBehind
  val urgent = 1 - ramp(clock.left, URGENT - .03f, .03f)
  val grow = urgent * (1.5f + 3f * clock.beat) * density
  drawRoundRect(lerp(Amber, Vermilion, urgent), Offset(0f, -grow / 2), Size((size.width * clock.left).coerceAtLeast(size.height), size.height + grow), CornerRadius(size.height + grow))
})

/** The last things that happened, or [problem] in place of the newest. New lines push the others up.
 *  If [short], there is only room for the newest. If [covered] by the cards on the table, it is only read out. */
@Composable
internal fun LogLines(log: List<LogEntry>, players: List<PlayerView>, reveal: Reveal?, problem: String?, refusals: Int, short: Boolean, covered: Boolean) {
  // The log must not give away a contest before its cards are turned over.
  var told by remember { mutableStateOf(log) }
  /** How many lines came in together; they all move that far, so none passes another. */
  var added by remember { mutableIntStateOf(0) }
  val known = remember { reveal?.seq }
  val until = remember(reveal?.seq) { if (reveal == null || reveal.seq == known || !Stage.motionOn) 0 else SystemClock.uptimeMillis() + verdictAt(reveal.cards.size) }
  LaunchedEffect(log) {
    delay(until - SystemClock.uptimeMillis())
    added = ((log.lastOrNull()?.seq ?: 0) - (told.lastOrNull()?.seq ?: 0)).coerceIn(0, 4)
    told = log
  }
  val line = with(LocalDensity.current) { maxOf(MaterialTheme.typography.bodyMedium.lineHeight.toDp(), 18.dp) }
  val room = if (short) line else 66.dp
  Box(Modifier.fillMaxWidth().height(room).padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }.clipToBounds()
    .drawWithContent { if (!covered || problem != null) drawContent() }, Alignment.BottomCenter) {
    val recent = told.takeLast(4)
    recent.forEachIndexed { i, entry ->
      val slot = recent.lastIndex - i
      key(entry.seq) {
        val y = remember { Animatable((slot - if (slot < added) added else 0).toFloat()) }
        LaunchedEffect(slot) { y.animateTo(slot.toFloat(), tween(260, easing = FastOutSlowInEasing)) }
        val failed = slot == 0 && problem != null
        val color by animateColorAsState(if (failed) MaterialTheme.colorScheme.error else if (slot == 0) Paper else Muted, tween(260), label = "log")
        // The fourth line is only there to leave.
        val gone = slot == 3 || line * (slot + 1) > room + 4.dp
        Text(if (failed) AnnotatedString(problem) else named(entry.text, players), (if (gone) Modifier.clearAndSetSemantics {} else if (slot == 0) Modifier.refuses(refusals) else Modifier).graphicsLayer {
          translationY = -y.value * line.toPx()
          alpha = (if (gone) 3 - y.value else 1 + y.value).coerceIn(0f, 1f)
        }, color = color, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
      }
    }
    if (told.isEmpty() && problem != null) Text(problem, Modifier.refuses(refusals), color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
  }
}

/** Names in the color of their player's box, which shows no name itself. */
private fun named(text: String, players: List<PlayerView>) = buildAnnotatedString {
  append(text)
  players.forEach { p ->
    if (p.name.isNotBlank()) Regex("(?<![\\p{L}\\d])" + Regex.escape(p.name) + "(?![\\p{L}\\d])").findAll(text).forEach { addStyle(SpanStyle(banner(p.id).bright, fontWeight = FontWeight.Bold), it.range.first, it.range.last + 1) }
  }
}

/** For someone who is done or out while the others play on. */
@Composable
internal fun Watching(v: GameView, seen: Int, canRestart: Boolean, onAgain: () -> Unit, onLeave: () -> Unit) = Column(Modifier.fillMaxWidth().heightIn(min = PANEL).padding(12.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
  val phase = when (val p = v.phase) {
    is Phase.Turn -> "${v.player(p.player).name}'s turn"
    is Phase.Contest -> "${v.player(p.owner).name} ${if (p.count == 1) "plays" else "claims"}: ${p.claim}"
    is Phase.Ichi -> "${v.player(p.player).name} has one card left"
    is Phase.Guess -> "The table guesses ${v.player(p.target).name}'s card"
    is Phase.Choice -> "${v.player(p.player).name} is choosing a reward"
    is Phase.Over -> ""
  }
  Say(if (v.me.out) "You're out" else "You came in ${ordinal(v.me.place ?: 1)}", if (v.hands.isEmpty()) phase else "$phase\nTap a player to see their hand")
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    if (canRestart) MainButton("New game", onAgain, Modifier.weight(1.4f))
    OtherButton("Leave", onLeave, Modifier.weight(1f))
  }
}

/** Something is waiting for you: a brush stroke runs across the panel once, and a short one stays above it and breathes. */
@Composable
internal fun Modifier.summons(on: Boolean, key: Any?): Modifier {
  val time = remember { Animatable(if (on) 1f else 0f) }
  LaunchedEffect(on, key) { if (on) { time.snapTo(0f); time.animateTo(1f, tween(700, easing = LinearEasing)) } else time.snapTo(0f) }
  if (!on) return this
  val breath = if (Stage.motionOn) rememberBreath(2_600) else null
  return drawBehind {
    val t = time.value * 700
    val h = size.height
    // Its end follows its tip, so no button is hidden for more than a moment.
    val tail = inOut(ramp(t, 150f, 330f))
    if (tail < 1f) brush(Vermilion, Offset(mix(-h * .1f, size.width * 1.1f, tail), mix(h * .54f, h * .46f, tail)), Offset(size.width * 1.12f, h * .455f), h * 1.05f, out(ramp(t, 0f, 300f)), .75f * tail, 12)
    val half = size.width * (.13f + .05f * (breath?.value ?: 1f)) * out(ramp(t, 380f, 300f))
    brush(Vermilion, Offset(size.width / 2 - half, 5 * density), Offset(size.width / 2 + half, 4.4f * density), 5 * density, 1f, seed = 12)
  }
}

/** What the panel is about. While this stays the same, only its details change. */
internal fun topic(v: GameView): String = when (val p = v.phase) {
  is Phase.Turn -> if (p.player == v.you) "turn" else "wait ${p.player}"
  is Phase.Contest -> "contest ${p.owner} ${p.claim} ${v.you in p.waitingFor}"
  is Phase.Ichi -> "ichi ${p.player} ${v.you in p.waitingFor}"
  is Phase.Guess -> "guess ${p.target} ${v.you in p.waitingFor}"
  is Phase.Choice -> "choice ${p.player} ${p.kind}"
  is Phase.Over -> "over"
}

/** Everything the panel shows. The one that slides out keeps its own copy, so it doesn't change on the way. */
private data class PanelState(val v: GameView, val cards: List<Card>, val next: String?)

/** What you can do now. In a finished lesson that is only [next]. */
@Composable
internal fun ActionPanel(v: GameView, rules: Rules, picked: MutableList<Int>, clock: Clock, next: String?, onNext: () -> Unit, act: (Action) -> Unit) =
  Swap(PanelState(v, picked.mapNotNull { id -> v.hand.firstOrNull { it.id == id } }, next), Modifier.fillMaxWidth(), { s -> s.next ?: topic(s.v) }) { s ->
    if (s.next != null) Box(Modifier.fillMaxWidth().heightIn(min = PANEL).padding(12.dp), contentAlignment = Alignment.Center) { BigButton(s.next, onNext) }
    else PanelContent(s.v, rules, s.cards, { picked.clear() }, clock, act)
  }

@Composable
private fun PanelContent(v: GameView, rules: Rules, cards: List<Card>, unpick: () -> Unit, clock: Clock, act: (Action) -> Unit) =
  Column(Modifier.fillMaxWidth().heightIn(min = PANEL).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally) {
    when (val p = v.phase) {
      is Phase.Turn -> if (p.player == v.you) MyTurn(v, p, rules, cards, unpick, act)
      else Say("${v.player(p.player).name}'s turn", if (v.nextAfter(p.player) == v.you) "You're next" else null)
      is Phase.Contest -> {
        val mine = p.owner == v.you
        val waiting = waitingText(v, p.waitingFor)
        Say("${if (mine) "You" else v.player(p.owner).name} ${if (p.count == 1) "play" else "claim"}${if (mine) "" else "s"}: ${p.claim}", when {
          v.you in p.waitingFor -> stakes(v, p, rules)
          mine && p.count == 1 -> waiting
          mine -> "Keep a straight face. $waiting"
          v.table.onlyNextContests -> "Only the next player may contest"
          else -> waiting
        })
        if (v.you in p.waitingFor) TwoButtons("Contest", { act(Action.Contest) }, "Let it go", clock) { act(Action.LetGo) }
      }
      is Phase.Ichi -> {
        val mine = p.player == v.you
        val k = rules.config.modules.ichi
        Say(if (mine) "You have one card left!" else "${v.player(p.player).name} has one card left!", when {
          v.you !in p.waitingFor -> waitingText(v, p.waitingFor)
          mine -> "Tap first and everyone else draws ${k.opponentDraw}"
          k.guessChallenge -> "Tap before they do to guess the card"
          else -> "Tap before they do, or you draw ${k.opponentDraw}"
        })
        if (v.you in p.waitingFor) TwoButtons("Ichi!", { act(Action.CallIchi) }, if (mine) null else "Let it go", clock) { act(Action.LetGo) }
      }
      is Phase.Guess -> when {
        p.target == v.you -> Say("They're guessing your last card", "If they get nothing right, you go again")
        v.you in p.waitingFor -> GuessForm(v.player(p.target).name, rules.config.deck, rules.config.modules.ichi.coloredActionsAreAction, act)
        else -> Say("Your guess is in", waitingText(v, p.waitingFor))
      }
      is Phase.Choice -> if (p.player == v.you) MyChoice(v, p, rules.config.baseRules.swapMaxGap, act) else Say("${v.player(p.player).name} is choosing a reward")
      is Phase.Over -> {}
    }
  }

private fun waitingText(v: GameView, ids: List<Int>): String {
  val names = ids.filter { it != v.you }.map { v.player(it).name }
  return if (names.size in 1..2) "Waiting for ${names.joinToString(" and ")}" else "Waiting for ${names.size} players"
}

/** What contesting can cost either side, going only by what the player can see. */
private fun stakes(v: GameView, p: Phase.Contest, rules: Rules): String {
  val c = p.asClaim
  val they = rules.cheaterDrawsAtLeast(c, v.table)
  val you = rules.contestorPenalty(c, rules.poolOf(c, v.table.pendingDraw), v.table)
  val reward = rules.config.modules.stackBluffing.catchReward
  val prize = (if (reward.turn) " and it's your turn" else "") + if (reward.discard) " and you discard 1" else ""
  if (c.count == 1) return "If it isn't allowed, they draw $they$prize\nIf it is, you draw $you"
  return (rules.hiddenMatchText(c, v.table)?.let { "$it\n" } ?: "") + "If it's a bluff, they ${if (they > 0) "draw $they${if (rules.cheaterDrawIsKnown(c)) "" else "+"}" else "take it back"}$prize\nIf it's true, you draw $you"
}

@Composable
private fun Say(text: String, detail: String? = null) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
  Swap(text) { Text(it, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
  if (detail != null) Swap(detail) { Text(it, Modifier.padding(top = 2.dp), color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium) }
}

/** The button for what you most likely want. An [urgent] one beats faster as time runs out. */
@Composable
private fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, urgent: Clock? = null) {
  val touch = remember { MutableInteractionSource() }
  val scheme = MaterialTheme.colorScheme
  val back by animateColorAsState(if (enabled) scheme.primary else scheme.onSurface.copy(alpha = .12f), tween(180), label = "button")
  val front by animateColorAsState(if (enabled) scheme.onPrimary else scheme.onSurface.copy(alpha = .38f), tween(180), label = "button")
  // Without a clock it only sways.
  val sway = if (urgent != null && !urgent.ticking && Stage.motionOn) rememberBreath(1_400) else null
  val beat = { if (urgent == null) 0f else sway?.value ?: urgent.beat }
  Button(onClick, modifier.fillMaxWidth().height(56.dp).drawBehind {
    val b = beat()
    if (b > 0f) ring(Vermilion, Rect(Offset.Zero, size), .25f + .6f * b, 7 * density, 4 * density, 16 * density)
  }.gives(touch).graphicsLayer { val s = 1 + .025f * beat(); scaleX = s; scaleY = s }, enabled = enabled, shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 16.dp),
    colors = ButtonDefaults.buttonColors(back, front, back, front), interactionSource = touch) {
    Swap(text) { Text(it, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
}

@Composable
private fun OtherButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val touch = remember { MutableInteractionSource() }
  FilledTonalButton(onClick, modifier.height(56.dp).gives(touch), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 8.dp), interactionSource = touch) {
    Swap(text) { Text(it, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
}

@Composable
private fun TwoButtons(main: String, onMain: () -> Unit, other: String?, clock: Clock, onOther: () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
  MainButton(main, onMain, Modifier.weight(1.4f), urgent = clock)
  if (other != null) OtherButton(other, onOther, Modifier.weight(1f))
}

@Composable
private fun MyTurn(v: GameView, p: Phase.Turn, rules: Rules, cards: List<Card>, unpick: () -> Unit, act: (Action) -> Unit) {
  val t = v.table
  val options = rules.claimsFor(cards, t)
  var chosen by remember { mutableStateOf<Any?>(null) }
  var color by remember { mutableStateOf<CardColor?>(null) }
  val option = options.firstOrNull { it.claim.id == chosen } ?: options.firstOrNull()
  val wild = cards.lastOrNull()?.rank?.isWild == true
  // Nobody should do this by accident.
  val totem = cards.singleOrNull()?.takeIf { it.rank == Rank.TOTEM && t.pendingDraw == 0 }
  if (totem != null) {
    Say("The Totem", "Keep it hidden: it saves you once if you hold too many cards. If it's seen, you're out")
    OtherButton("Show it and go out", { act(Action.Play(listOf(totem.id))) }, Modifier.fillMaxWidth())
    return
  }

  when {
    cards.isEmpty() -> when {
      t.pendingDraw > 0 -> Say("Answer the +${t.pendingDraw}, or take ${t.victimDraws}", if (v.hand.any { rules.connects(it, t) }) if (rules.config.deck.shield > 0) "Pass it on with a draw card, or block it with a Shield" else "Pass it on with a draw card" else "You have no card that answers it")
      p.mustUse != null -> Say("Play ${v.hand.firstOrNull { it.id == p.mustUse }} or pass")
      else -> Say(if (p.hasDrawn) "Play a card or pass" else "Your turn", when {
        v.hand.any { rules.connects(it, t) } -> "Match ${matchText(t)}, or stack several cards"
        rules.config.modules.stackBluffing.enabled -> "Nothing matches ${matchText(t)}. ${if (p.hasDrawn) "Pass" else "Draw"}, or bluff with a stack"
        rules.combos.any { it.onAnything } -> "Nothing matches ${matchText(t)}, but some of your own combos go on anything"
        else -> "Nothing matches ${matchText(t)}"
      })
    }
    options.isEmpty() -> {
      val single = Claim(PlayType.SINGLE, cards.last(), 1, false)
      if (cards.size == 1) Say(rules.claimProblem(single, t) ?: "", if (t.pendingDraw == 0) "Tap more cards to hide it in a stack" else null)
      else if (t.pendingDraw > 0) Say(if (rules.config.deck.shield > 0) "Only draw cards or a Shield can answer a draw stack" else "Only draw cards can answer a draw stack")
      else if (!rules.config.modules.stackBluffing.mismatchIsBluff && cards.none { rules.connects(it, t) }) Say("This stack doesn't match the pile", "One of the cards must match ${matchText(t)}")
      else Say("Nothing to claim with ${cards.last()} on top", "The last card you tap is the one others see")
    }
    cards.size > 1 -> {
      Text("Say it's…", color = Muted, style = MaterialTheme.typography.labelLarge)
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Otherwise they would look for the claim in vain.
        rules.trueButUnfit(cards, t).forEach { c ->
          Column(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(InkRaised).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(c.describe(), color = Muted, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            Text("Doesn't match ${matchText(t)}", color = Muted, style = MaterialTheme.typography.labelMedium)
          }
        }
        options.forEachIndexed { i, o -> key(o.claim.id) { ClaimChip(o, matchText(t).takeIf { rules.visibleLie(o.claim, t) == null }, o === option, Modifier.arrives(i)) { chosen = o.claim.id } } }
      }
    }
    option?.genuine == false -> Say(cards.single().toString(), if (t.pendingDraw > 0) "It doesn't answer the +${t.pendingDraw}. It stays unless someone contests" else "It doesn't match ${matchText(t)}. It stays unless someone contests")
    else -> Say(cards.single().toString(), playEffect(cards.single(), v, rules.config.baseRules.drawStacking))
  }
  if (wild && option != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    t.colors.forEachIndexed { i, c -> ColorButton(c, c == color, Modifier.weight(1f).arrives(i), small = t.colors.size > 4) { color = c } }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val label = when {
      wild && option != null && color == null -> "Pick a color"
      option != null && !option.genuine && cards.size == 1 -> "Play it anyway"
      option != null && !option.genuine -> "Bluff with ${cards.size}"
      cards.size > 1 -> "Play ${cards.size} cards"
      else -> "Play"
    }
    MainButton(label, {
      act(Action.Play(cards.map { it.id }, option!!.claim.type, option.claim.usePile, color.takeIf { wild }, option.claim.rule?.id))
      chosen = null; color = null
    }, Modifier.weight(1.4f), enabled = option != null && (!wild || color != null))
    val passing = p.hasDrawn && t.pendingDraw == 0
    OtherButton(if (t.pendingDraw > 0) "Take ${t.victimDraws}" else if (passing) "Pass" else "Draw", { unpick(); act(if (passing) Action.Pass else Action.Draw) }, Modifier.weight(1f))
  }
}

/** Tells the claims about one stack apart. */
private val Claim.id get() = Triple(type, usePile, rule?.id)

/** What a single card will do, or null if it only changes the pile. */
private fun playEffect(card: Card, v: GameView, stacking: Boolean): String? = when (card.rank) {
  Rank.SKIP -> if (v.table.skipGrantsBonusTurn) "You take another turn" else "The next player loses a turn"
  Rank.REVERSE -> if (v.players.count { it.playing } == 2) "The next player loses a turn" else "Play changes direction"
  Rank.DRAW2, Rank.WILD4 -> "The next player ${if (stacking) "answers it or " else ""}draws ${v.table.pendingDraw + card.rank.drawValue}"
  Rank.AGAIN -> "You take another turn"
  Rank.SHIELD -> if (v.table.pendingDraw > 0) "Cancels the draw stack" else "Keep it to block a draw stack later"
  Rank.DROP -> "You may discard one more card"
  Rank.RAIN -> "Everyone else draws 1"
  Rank.SWAP -> "You may swap hands with someone"
  Rank.WILD -> "Goes on anything. You pick the color"
  else -> null
}

/** Something to select: gives way when pressed, hops when chosen. */
@Composable
private fun Modifier.choice(selected: Boolean, onClick: () -> Unit): Modifier {
  val touch = remember { MutableInteractionSource() }
  val feel = rememberFeel()
  return gives(touch).hops(selected).clip(RoundedCornerShape(14.dp)).toggleable(selected, touch, LocalIndication.current, role = Role.RadioButton) { feel.tick(); onClick() }
}

/** The frame of the chosen one, which closes in on it. */
@Composable
private fun Modifier.chosen(selected: Boolean): Modifier {
  val x by animateFloatAsState(if (selected) 1f else 0f, tween(160), label = "chosen")
  return drawBehind {
    val w = 3 * density * x
    if (w > 0f) drawRoundRect(Paper, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(14 * density - w / 2), style = Stroke(w))
  }
}

@Composable
private fun ClaimChip(o: ClaimOption, match: String?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) =
  Column(modifier.heightIn(min = 48.dp).choice(selected, onClick).background(InkHigh).chosen(selected).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Text(o.claim.describe(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    Text(if (o.genuine) "True" else if (match == null) "Bluff: not allowed" else if (o.holds) "Bluff: no $match" else "Bluff", color = if (o.genuine) Good else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
  }

@Composable
private fun ColorButton(color: CardColor?, selected: Boolean, modifier: Modifier = Modifier, text: String = color?.label ?: "Wild", small: Boolean = false, onClick: () -> Unit) =
  Row(modifier.height(48.dp).choice(selected, onClick).background(color.paint).chosen(selected), Arrangement.Center, Alignment.CenterVertically) {
    if (small && color != null) Box(Modifier.semantics { contentDescription = text }) { SuitIcon(color, 20.dp) }
    else Text(text, Modifier.padding(horizontal = 4.dp), color = color.onPaint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, autoSize = ShrinkToFit)
  }

@Composable
private fun GuessForm(target: String, deck: DeckRules, anyAction: Boolean, act: (Action) -> Unit) {
  var color by remember { mutableStateOf<CardColor?>(null) }
  var wild by remember { mutableStateOf(false) }
  var rank by remember { mutableStateOf<Rank?>(null) }
  Say("What is $target holding?")
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    deck.palette.forEach { c -> ColorButton(c, !wild && color == c, Modifier.weight(1f), small = deck.colors > 4) { color = c; wild = false } }
    ColorButton(null, wild, Modifier.weight(1f), if (anyAction) "Action" else "Wild") { wild = true; color = null }
  }
  if (!wild) FlowRow(maxItemsInEachRow = 7, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val ranks = deck.ranks.filter { if (anyAction) it.isNumber else !it.isWild }
    ranks.forEach { r ->
      val back by animateColorAsState(if (rank == r) Paper else InkHigh, tween(120), label = "rank")
      Box(Modifier.weight(1f).height(44.dp).choice(rank == r) { rank = r }.background(back), Alignment.Center) {
        Text(if (r == Rank.REVERSE) "Rev" else r.label, Modifier.padding(horizontal = 3.dp), maxLines = 1, softWrap = false, autoSize = ShrinkToFit, color = if (rank == r) Ink else Paper, fontWeight = FontWeight.Bold)
      }
    }
    Spacer(Modifier.weight(1f))
  }
  MainButton("Lock in guess", { act(Action.Guess(color, if (wild) null else rank)) }, enabled = wild || color != null && rank != null)
}

@Composable
private fun MyChoice(v: GameView, p: Phase.Choice, gap: Int, act: (Action) -> Unit) {
  when (p.kind) {
    ChoiceKind.SWAP_HANDS -> {
      Say("Swap hands with someone?")
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        v.players.filter { it.id != v.you && it.playing && (gap == 0 || v.hand.size - it.handCount <= gap) }.forEach { o -> Button({ act(Action.Choose(player = o.id)) }) { Text("${o.name} (${o.handCount})") } }
      }
    }
    ChoiceKind.DISCARD -> Say("Tap a card to discard it")
    ChoiceKind.TAKE_CARD -> {
      Say("Take any card from the deck")
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        p.cards.forEach { c -> Box(Modifier.clickable { act(Action.Choose(card = c.id)) }) { CardFace(c, 46.dp) } }
      }
    }
  }
  TextButton({ act(Action.Choose()) }) { Text("No thanks") }
}
