package com.ichi.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ichi.core.*
import com.ichi.core.CardColor.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

class Outcome(val title: String, val text: String, val view: GameView)

/** One hands-on step. The player makes the move on the real game screen with a prepared table. */
class Lesson(
  val title: String,
  val text: String,
  val view: GameView,
  /** Cards to tap, in order. */
  val order: List<Int> = emptyList(),
  val nudge: String,
  /** The result of a move, or null if it isn't the one asked for. A null action means a field effect was read. */
  val result: (Action?) -> Outcome?,
)

object Lessons {
  private const val YOU = 0
  private const val KUMA = 1
  private const val NEKO = 2
  private val everyone = listOf(YOU, KUMA, NEKO)
  private fun card(id: Int, color: CardColor?, rank: Rank) = Card(id, color, rank)

  private fun table(phase: Phase, top: Card, hand: List<Card>, kuma: Int = 6, neko: Int = 5, pending: Int = 0, effects: List<ActiveEffect> = emptyList(), reveal: Reveal? = null) = GameView(
    YOU, listOf(PlayerView(YOU, "You", false, hand.size), PlayerView(KUMA, "Kuma", true, kuma), PlayerView(NEKO, "Neko", true, neko)), 1, hand,
    Table(top, top.color ?: RED, pending, effects.map { it.effect.overrides }), 60, phase, 0, null, null, 1, effects, emptyList(), reveal)

  private fun GameView.after(phase: Phase, top: Card = table.pileTop, hand: List<Card> = this.hand, pending: Int = 0, kuma: Int = players[KUMA].handCount, neko: Int = players[NEKO].handCount, reveal: Reveal? = null) =
    table(phase, top, hand, kuma, neko, pending, effects, reveal).copy(phaseId = 1)

  /** What the table should show happening on the way here. */
  private fun GameView.showing(vararg whats: What) = copy(happenings = whats.mapIndexed { n, what -> Happening(n + 1, what) })

  val all: List<Lesson> = listOf(
    run {
      val hand = listOf(card(1, RED, Rank.N7), card(2, BLUE, Rank.N9), card(3, GREEN, Rank.N1), card(4, YELLOW, Rank.N5))
      val v = table(Phase.Turn(YOU), card(90, RED, Rank.N3), hand)
      Lesson("Match the pile", "The first player with no cards left wins. Play a card with the same color or number as the pile. Tap Red 7, then Play.", v, listOf(1), "Red 7 is the only one that fits. Tap it, then Play.") { a ->
        if (a is Action.Play) Outcome("Red goes on red", "A 3 of any color would have worked too. Black wild cards go on anything.", v.after(Phase.Turn(KUMA), hand[0], hand.drop(1)).showing(What.Played(YOU, hand[0], 1, false))) else null
      }
    },
    run {
      val hand = listOf(card(2, RED, Rank.N9), card(3, GREEN, Rank.N1), card(4, YELLOW, Rank.N5))
      val v = table(Phase.Turn(YOU), card(90, BLUE, Rank.N4), hand)
      Lesson("Nothing fits?", "None of your cards is blue or a 4, so they're dimmed. Tap Draw.", v, nudge = "Try Draw this time.") { a ->
        if (a == Action.Draw) Outcome("You drew Blue 8", "It fits, and you may still play after drawing. If you'd rather not, you pass.", v.after(Phase.Turn(YOU, true), hand = hand + card(5, BLUE, Rank.N8)).showing(What.Drew(YOU, 1, false))) else null
      }
    },
    run {
      val hand = listOf(card(1, RED, Rank.DRAW2), card(3, GREEN, Rank.N1), card(4, YELLOW, Rank.N5))
      val v = table(Phase.Turn(YOU), card(90, YELLOW, Rank.DRAW2), hand, pending = 2)
      Lesson("Pass on a +2", "Someone played a +2 on you. Take the cards, or add your own draw card to pass it on. Play Red +2.", v, listOf(1), "You can avoid those cards: tap Red +2, then Play.") { a ->
        if (a is Action.Play) Outcome("Now it's +4", "Kuma has to answer it or draw all 4. It keeps growing until someone takes it.", v.after(Phase.Turn(KUMA), hand[0], hand.drop(1), pending = 4)
          .showing(What.Played(YOU, hand[0], 1, false), What.PoolGrew(2, 4))) else null
      }
    },
    run {
      val hand = listOf(card(1, BLUE, Rank.N5), card(2, GREEN, Rank.N5), card(3, RED, Rank.N5), card(4, YELLOW, Rank.N8))
      val v = table(Phase.Turn(YOU), card(90, RED, Rank.N3), hand)
      Lesson("Play a stack", "You can play several cards at once. Tap all three 5s. Only the last one you tap is face up.", v, listOf(1, 2, 3), "Tap all three 5s before you play.") { a ->
        if (a is Action.Play && a.cards.size == 3) Outcome("Three cards gone", "You claimed 3 × 5, and it's true. Only one card had to match the pile.",
          v.after(Phase.Turn(KUMA), hand[2], hand.drop(3)).showing(What.Played(YOU, hand[2], 3, true), What.Settled(YOU, hand[2], 3))) else null
      }
    },
    run {
      val hand = listOf(card(1, BLUE, Rank.N2), card(2, GREEN, Rank.N8), card(3, RED, Rank.N9), card(4, YELLOW, Rank.N1), card(5, YELLOW, Rank.N6))
      val v = table(Phase.Turn(YOU), card(90, RED, Rank.N3), hand)
      Lesson("Now lie", "Nobody sees the hidden cards, so they can be anything. Tap Blue 2, Green 8, then Red 9. Pick what to claim and play the bluff.", v, listOf(1, 2, 3), "Tap all three marked cards first. Red 9 goes on top.") { a ->
        if (a is Action.Play && a.cards.size == 3) Outcome("They believed you", "Nobody contested, so three unrelated cards are gone. If you're caught, you take them back and draw just as many.",
          v.hand.first { it.id == a.cards.last() }.let { top ->
            v.after(Phase.Turn(KUMA), top, hand.filter { it.id !in a.cards }).showing(What.Played(YOU, top, 3, true), What.Settled(YOU, top, 3))
          }) else null
      }
    },
    run {
      val hand = listOf(card(1, RED, Rank.N0), card(2, BLUE, Rank.N0), card(3, YELLOW, Rank.N6))
      val top = card(80, GREEN, Rank.N0)
      val v = table(Phase.Contest(KUMA, top, 3, PlayType.SAME_DIGIT, "3 × 0", listOf(YOU)), card(90, GREEN, Rank.N4), hand, kuma = 3)
      Lesson("Catch a liar", "The deck has only four 0s and you hold two, so Kuma can't have three. Contest it!", v, nudge = "Kuma is lying for sure. Tap Contest.") { a ->
        if (a == Action.Contest) Outcome("Caught!", "Kuma takes the stack back and draws 3, one for each card, and you get the turn. Be careful: if a stack is true, contesting it costs you cards.",
          listOf(card(81, YELLOW, Rank.N2), card(82, RED, Rank.N8), top).let { cards ->
            v.after(Phase.Turn(YOU), kuma = 9, reveal = Reveal(1, "Caught bluffing", "You caught Kuma's 3 × 0. Kuma draws 3", cards, false))
              .showing(What.Revealed(YOU, KUMA, true, cards), What.TookBack(KUMA, 3, 0), What.Drew(KUMA, 3, true), What.TookTurn(YOU))
          }) else null
      }
    },
    run {
      val hand = listOf(card(1, BLUE, Rank.N6))
      val v = table(Phase.Ichi(YOU, everyone), card(90, BLUE, Rank.N4), hand)
      Lesson("Call Ichi", "Down to one card, it's a race. Tap Ichi before anyone else does.", v, nudge = "Tap Ichi!") { a ->
        if (a == Action.CallIchi) Outcome("You were first", "Everyone else draws 2. Had an opponent been faster, they would have tried to guess your card.", v.after(Phase.Turn(KUMA), kuma = 8, neko = 7)
          .showing(What.IchiCalled(YOU, YOU), What.Drew(KUMA, 2, true), What.Drew(NEKO, 2, true))) else null
      }
    },
    run {
      val held = card(70, BLUE, Rank.N6)
      val hand = listOf(card(1, RED, Rank.N2), card(2, YELLOW, Rank.N7), card(3, GREEN, Rank.SKIP))
      val v = table(Phase.Guess(NEKO, YOU, listOf(YOU)), card(90, BLUE, Rank.N4), hand, neko = 1)
      Lesson("Guess the last card", "You called Ichi before Neko did, so guess Neko's card. Neko has been playing blue: pick Blue and any number.", v, nudge = "Pick a color and a number.") { a ->
        if (a !is Action.Guess) null else {
          val right = listOf(a.color == held.color, a.rank == held.rank).count { it }
          fun shown(title: String, draws: Int) = Reveal(1, title, "Neko draws $draws", listOf(held), false)
          val rest = "Get both right and it's 2 cards and a lost turn. Get neither and Neko goes again."
          when (right) {
            2 -> Outcome("Exactly right!", "Neko draws 2 and loses a turn. One right would cost 1 card. Neither, and Neko goes again.", v.after(Phase.Turn(KUMA), neko = 3, reveal = shown("Nailed it", 2))
              .showing(What.Guessed(NEKO, 2, held), What.Drew(NEKO, 2, true), What.Skipped(NEKO)))
            1 -> Outcome("One out of two", "Neko shows the card and draws 1. $rest", v.after(Phase.Turn(KUMA), neko = 2, reveal = shown("Half right", 1))
              .showing(What.Guessed(NEKO, 1, held), What.Drew(NEKO, 1, true)))
            else -> Outcome("Neko is safe", "Neither was right, so the card stays hidden and Neko goes again. One right would cost Neko 1 card, both 2 cards and a turn.", v.after(Phase.Turn(NEKO)).showing(What.Guessed(NEKO, 0), What.GoesAgain(NEKO)))
          }
        }
      }
    },
    run {
      val hand = listOf(card(1, RED, Rank.N2), card(2, YELLOW, Rank.N7), card(3, GREEN, Rank.SKIP))
      val v = table(Phase.Turn(KUMA), card(90, BLUE, Rank.N4), hand, effects = listOf(ActiveEffect(Presets.all.first { it.id == "red_inferno" }, 3)))
      Lesson("Watch the field", "A field effect changes the rules for everyone for a few turns. Tap Red Inferno above the players to read it.", v, nudge = "Tap Red Inferno.") { a ->
        if (a == null) Outcome("Rules can change", "While Red Inferno is there, every red card makes the next player draw 1. Tap any effect during a game to read it.", v) else null
      }
    },
  )
}

@Composable
fun WalkthroughScreen(onPlay: () -> Unit, onGuide: () -> Unit, onExit: () -> Unit) {
  var i by rememberSaveable { mutableIntStateOf(0) }
  Changing(i, { _, _ -> Slide(1) }) { step ->
    val lesson = Lessons.all.getOrNull(step)
    if (lesson == null) Ready(onPlay, onGuide, onExit) else LessonPage(lesson, step + 1, onNext = { i = step + 1 }, onExit)
  }
}

@Composable
private fun LessonPage(lesson: Lesson, step: Int, onNext: () -> Unit, onExit: () -> Unit) {
  var outcome by remember { mutableStateOf<Outcome?>(null) }
  var misses by remember { mutableIntStateOf(0) }
  fun attempt(a: Action?) {
    if (outcome != null) return
    val o = lesson.result(a)
    if (o != null) outcome = o else if (a != null) misses++
  }
  val done = outcome
  GameScreen(SessionState(0, true, emptyList(), GameConfig(), done?.view ?: lesson.view), remember { emptyFlow() }, ::attempt, onExit, {}, {},
    Coach(step, Lessons.all.size, done?.title ?: lesson.title, done?.text ?: lesson.text, lesson.nudge.takeIf { misses > 0 && done == null }, lesson.order, done != null,
      onNext, onExit = onExit, onEffectRead = { attempt(null) }, misses))
}

/** The walkthrough is done: a jackpot, turned over card by card. */
@Composable
internal fun Ready(onPlay: () -> Unit, onGuide: () -> Unit, onExit: () -> Unit) {
  BackHandler(onBack = onExit)
  val time = remember { Animatable(if (Stage.motionOn) 0f else 1f) }
  val haptics = LocalHapticFeedback.current
  LaunchedEffect(Unit) {
    launch { delay(850); haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    time.animateTo(1f, tween(3_200, easing = LinearEasing))
  }
  val shower = remember { PaperShower(7) }
  val stroke = remember { InkStroke(9) }
  Page(over = { Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) { with(shower) { paint(Offset(center.x, size.height * .36f), part(time.value, .25f, 1f)) } } }) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
      Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(RED, BLUE, GREEN).forEachIndexed { n, color ->
          TurningCard(Card(0, color, Rank.N7), 72.dp, Modifier.graphicsLayer {
            val hop = sin(PI.toFloat() * part(time.value, .1f + .055f * n, .21f + .055f * n))
            translationY = -22.dp.toPx() * hop; scaleX = 1 + .1f * hop; scaleY = scaleX
          }) { part(time.value, .1f + .055f * n, .21f + .055f * n) }
        }
      }
      Text("You're ready", Modifier.padding(top = 12.dp).graphicsLayer {
        val pop = part(time.value, .24f, .38f)
        alpha = part(pop, 0f, .4f); scaleX = .7f + .3f * Snap.transform(pop); scaleY = scaleX
      }.drawBehind {
        with(stroke) { paint(Vermilion, Offset(-size.width * .04f, size.height * .92f), Size(size.width * 1.08f, 12.dp.toPx()), Landing.transform(part(time.value, .32f, .5f))) }
      }, fontSize = 32.sp, fontWeight = FontWeight.Black)
      Text("There are more claims to try, like straights and the 7-7-7 jackpot, and you can make up your own under Edit rules. The game offers them when your cards allow it, and Help is there during every game.",
        Modifier.padding(top = 8.dp), color = Muted, textAlign = TextAlign.Center)
      BigButton("Play with bots", onPlay, Modifier.padding(top = 12.dp))
      SecondButton("Read all the rules", onGuide)
      TextButton(onExit) { Text("Home") }
    }
  }
}
