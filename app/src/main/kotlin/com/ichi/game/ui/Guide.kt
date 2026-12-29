package com.ichi.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi.core.*
import com.ichi.core.CardColor.*
import kotlin.math.PI
import kotlin.math.sin

/** The rules in pictures. Sections and numbers follow [config], so it always describes the game being played. */
@Composable
fun GuideScreen(config: GameConfig, onBack: () -> Unit, onWalkthrough: (() -> Unit)? = null) =
  CompositionLocalProvider(LocalPalette provides config.deck.palette) { Guide(config, onBack, onWalkthrough) }

@Composable
private fun Guide(config: GameConfig, onBack: () -> Unit, onWalkthrough: (() -> Unit)?) {
  BackHandler(onBack = onBack)
  val m = config.modules
  val b = config.baseRules
  Page {
    Header("How to play", onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (onWalkthrough != null) BigButton("Try it step by step", onWalkthrough)
      Topic("Your turn") {
        Body("Get rid of all your cards. " + (if (b.playOn) "Whoever is first wins, and the others play on for the next places. " else "Whoever is first wins. ") + "Match the pile by color or by number or symbol. This deck has ${config.deck.colors} colors. If you can't or don't want to, draw ${if (b.drawCount == 1) "a card" else "${b.drawCount} cards"}.")
        Example("Blue 5 is on the pile. These all fit:", Card(0, BLUE, Rank.N9), Card(1, RED, Rank.N5), Card(2, null, Rank.WILD))
        Body(when (b.playAfterDraw) {
          PlayAfterDraw.ANY_CARD -> "After drawing you may still play any card, or pass."
          PlayAfterDraw.DRAWN_CARD -> "After drawing you may play only the card you drew, or pass."
          PlayAfterDraw.NONE -> "Drawing ends your turn."
        })
      }
      Topic("Special cards") {
        Meaning(Card(0, RED, Rank.SKIP), "Skip", "The next player loses a turn.")
        Meaning(Card(1, GREEN, Rank.REVERSE), "Reverse", "Play goes the other way.")
        Meaning(Card(2, BLUE, Rank.DRAW2), "+2", "The next player draws 2" + if (b.drawStacking) ", or answers with a draw card of their own." else ".")
        val d = config.deck
        if (d.again > 0) Meaning(Card(5, YELLOW, Rank.AGAIN), "Again", "You take another turn.")
        if (d.shield > 0) Meaning(Card(6, BLUE, Rank.SHIELD), "Shield", "Cancels a draw stack aimed at you. Any color of Shield will do.")
        if (d.drop > 0) Meaning(Card(7, RED, Rank.DROP), "Drop", "You may discard one more card.")
        if (d.rain > 0) Meaning(Card(8, GREEN, Rank.RAIN), "Rain", "Everyone else draws 1.")
        if (d.swap > 0) Meaning(Card(9, YELLOW, Rank.SWAP), "Swap", "You may swap hands with someone" + if (b.swapMaxGap > 0) ", if yours is at most ${b.swapMaxGap} cards bigger." else ".")
        Meaning(Card(3, null, Rank.WILD), "Wild", "Goes on anything. You pick the color.")
        Meaning(Card(4, null, Rank.WILD4), "+4", "A wild that also makes the next player draw 4.")
        if (b.drawStacking) Body("Answered draw cards add up, and whoever can't answer takes them all." + (if (b.draw2OnDraw4) "" else " A +2 can't answer a +4.") + if (b.drawSkipsTurn) " Taking them ends your turn." else " You still play after taking them.")
      }
      val q = m.square
      val k = m.combos
      val p = m.pokerHands
      val s = m.stackBluffing
      Topic("Stacks") {
        Body("Tap several cards to play them together, up to ${s.maxStackSize}. The last card you tap is face up and the rest are hidden. You say what the stack is:")
        if (k.sameDigit) if (s.enabled && s.maxStackSize >= 3) StackDemo() else Example("Same digit", Card(0, GREEN, Rank.N5), Card(1, BLUE, Rank.N5), Card(2, RED, Rank.N5))
        if (k.sameColor) Example("Same color", Card(0, RED, Rank.N1), Card(1, RED, Rank.N8), Card(2, RED, Rank.N4))
        if (k.sameAction) Example(if (k.sameActionMultiplies) "Same action. Each one counts, so two +2 make +4" else "Same action. Only the visible one counts", Card(0, BLUE, Rank.DRAW2), Card(1, YELLOW, Rank.DRAW2))
        if (p.enabled) {
          Example("Straight of ${p.minCards} or more, highest on top", *Array(p.minCards) { i -> Card(i, CardColor.entries[i % 4], Rank.ofDigit(3 + i)) })
          if (p.fourOfAKind) Example("Four of a kind", *Array(4) { Card(it, CardColor.entries[it], Rank.N8) })
          Example("Full house: three and two", Card(0, RED, Rank.N2), Card(1, GREEN, Rank.N2), Card(2, RED, Rank.N9), Card(3, BLUE, Rank.N9), Card(4, YELLOW, Rank.N9))
          when (p.reward) {
            PokerReward.NONE -> null
            PokerReward.DISCARD_ONE -> "you may discard one more card"
            PokerReward.TAKE_CARD -> "you may take any card from the deck"
            PokerReward.SKIP_NEXT -> "the next player loses a turn"
            PokerReward.EXTRA_TURN -> "you go again"
          }?.let { Body("These are poker hands. If yours stands, $it.") }
          if (p.wildsAsJokers) Body("Wilds stand in for any card in these.")
          if (p.allowTopPileCard) Body("The card on the pile can be part of them too, if you say so.")
        }
        if (m.jackpot.enabled) Example("Jackpot: exactly three 7s" + when (m.jackpot.reward) {
          JackpotReward.SWAP_HANDS -> ". You may swap hands with someone"
          JackpotReward.DISCARD_EXTRA -> ". You may discard one more card"
          JackpotReward.NONE -> ""
        }, Card(0, RED, Rank.N7), Card(1, BLUE, Rank.N7), Card(2, YELLOW, Rank.N7))
        if (q.enabled) {
          val n = q.smallest
          // The deck has two of each number per color.
          val most = minOf(q.largest, 2 * config.deck.colors).coerceAtLeast(n)
          Example((if (q.anyNumber) "Shapes: $n to $most of the same number" else "Shapes: ${(n..most).joinToString { "$it × $it" }}") + when (q.reward) {
            JackpotReward.SWAP_HANDS -> ". You may swap hands with someone"
            JackpotReward.DISCARD_EXTRA -> ". You may discard as many cards again"
            JackpotReward.NONE -> ""
          }, *Array(n) { Card(it, CardColor.entries[it % 4], Rank.ofDigit(n)) })
          if (s.enabled) Body("A caught bluffer draws the size times itself, so ${q.cheaterDraws(n)} for $n cards and ${q.cheaterDraws(most)} for $most. " +
            if (q.lightContest) "A wrong contest costs only the size." else "A wrong contest costs the same.")
        }
        Body(when (s.connect) {
          StackConnect.ANY_CARD -> if (s.mismatchIsBluff) "Any stack also claims that at least one of its cards matches the pile. You can lie about that too: four greens on a blue 6 claim a green 6." else "At least one card in the stack must match the pile. Only a bluff may hide that nothing matches."
          StackConnect.VISIBLE_CARD -> "The face-up card must match the pile."
          StackConnect.BOTTOM_CARD -> if (s.mismatchIsBluff) "The first card you tap must match the pile, or the stack counts as a bluff." else "The first card you tap must match the pile. Bluffs are free of that: you can also lie about matching."
        })
        if (s.enabled && s.anythingGoes) Body("Anything goes: you can play any card on anything, even if everyone can see that it's wrong. It stays unless someone contests it. That's why single cards can be contested too.")
        if (k.bigComboReward) Body("Stacks of ${k.rewardMinCards} or more also make the next player lose a turn, unless a wild is on top.")
      }
      val own = m.customCombos.filter { it.enabled }
      if (own.isNotEmpty()) Topic("Your own combos") { own.forEach { ComboSummary(it, m.fieldEffects, config.deck) } }
      if (s.enabled) Topic("Bluffs and contests") {
        Body("Your claim doesn't have to be true. After a stack is played, the others have a moment to contest it.")
        ContestDemo()
        Body(when (s.returnMode) {
          ReturnMode.ALL_TO_HAND -> "A caught bluffer takes the whole stack back and draws as many cards again${if (s.capMode == CapMode.CAPPED) ", up to ${s.drawCap}" else ""}."
          ReturnMode.ACTION_STAYS -> "A caught bluffer takes the number cards back and draws extra cards. Special cards stay on the pile."
          ReturnMode.ACTION_STAYS_BUT_DRAW -> "A caught bluffer takes the number cards back and draws extra cards. Special cards stay on the pile but cost a draw each."
          ReturnMode.TOP_STAYS_REST_RETURN -> "A caught bluffer takes back all but the face-up card and draws extra cards."
        })
        if (s.catchReward != CatchReward.NONE) Body("Whoever catches a bluff " + listOfNotNull("takes the next turn".takeIf { s.catchReward.turn }, "may discard a card".takeIf { s.catchReward.discard }).joinToString(" and ") + ".")
        Body(if (s.contestPenaltyMode == ContestPenalty.STACK_SIZE) "If the claim was true, whoever contested draws as many cards as the stack holds" + (if (s.capMode == CapMode.UNCAPPED) "." else ", up to ${s.drawCap}.")
          else "If the claim was true, whoever contested draws ${s.fixedContestDraw}.")
        Body("Some claims are riskier for both sides. The contest buttons always show what's at stake.")
      }
      val e = config.elimination
      if (e.enabled) Topic("Too many cards") {
        Body("Nobody may hold more than ${e.maxHand} cards. " + when (e.tooMany) {
          TooMany.OUT -> "One more and you're out of the game."
          TooMany.GIVE_ACTIONS -> "One more and you're out of the game, and the others get your action cards at random."
          TooMany.RETURN_ACTIONS -> "With one more, your action cards go back into the deck and you lose a turn. If you still hold too many, you're out."
        })
        if (config.deck.totem) Meaning(Card(10, null, Rank.TOTEM), "Totem", "There is one. If you'd be out, it saves you and leaves you ${e.totemKeeps} cards. But if anyone sees it, you're out: in a contested stack, as your last card, or if you show it yourself. Get rid of it in a stack that nobody contests.")
      }
      if (m.ichi.enabled) Topic("Ichi") {
        Body("When someone gets down to one card, everyone races to tap Ichi. If the player is first, all others draw ${m.ichi.opponentDraw}.")
        if (m.ichi.guessChallenge) Body("If an opponent is first, " + (if (m.ichi.guessMode == GuessMode.MAJORITY) "the others guess" else "they guess") +
          " the last card. Color and number right: draw ${m.ichi.bothRightDraw} and lose a turn. One right: draw ${m.ichi.oneRightDraw}. Neither: the player goes again.")
      }
      if (m.fieldEffects.enabled) Topic("Field effects") {
        Body("Special rules that apply to everyone while they last. Active ones are shown at the top of the table. Tap one to read it.")
        m.fieldEffects.catalogue.filter { it.id in m.fieldEffects.active || it.id in m.fieldEffects.pool }.forEach {
          Column { Text(it.name, fontWeight = FontWeight.Bold); Body(it.description) }
        }
        if (m.fieldEffects.comboBringsEffect && (p.enabled && p.fourOfAKind || q.enabled || m.jackpot.enabled)) Body("A ${listOfNotNull("jackpot".takeIf { m.jackpot.enabled }, "shape".takeIf { q.enabled }, "four of a kind".takeIf { p.enabled && p.fourOfAKind }).joinToString(" or ")} brings in a new one.")
      }
    }
  }
}

@Composable
private fun Topic(title: String, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = InkRaised, contentColor = Paper) {
  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
    content()
  }
}

@Composable
private fun Body(text: String) = Text(text, color = Muted)

@Composable
private fun Example(label: String, vararg cards: Card) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
  Text(label, fontWeight = FontWeight.Bold)
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { cards.forEach { CardFace(it, 40.dp) } }
}

@Composable
private fun Meaning(card: Card, name: String, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
  Row(Modifier.width(56.dp)) { CardFace(card, 40.dp) }
  Column { Text(name, fontWeight = FontWeight.Bold); Body(text) }
}

/** A short scene that plays once it is on screen, pauses while it isn't, and plays again when tapped. */
@Composable
private fun Demo(label: String, says: String, millis: Int, scene: @Composable BoxScope.(time: () -> Float) -> Unit) {
  val time = remember { Animatable(if (Stage.motionOn) 0f else 1f) }
  var visible by remember { mutableStateOf(false) }
  var asked by remember { mutableIntStateOf(0) }
  val played = remember { intArrayOf(0) }
  LaunchedEffect(visible, asked) {
    if (played[0] != asked) { played[0] = asked; time.snapTo(0f) }
    if (visible) time.animateTo(1f, tween((millis * (1 - time.value)).toInt(), easing = LinearEasing))
  }
  Column(Modifier.fillMaxWidth().onVisibilityChanged(minDurationMs = 300, minFractionVisible = .8f) { visible = it }.clip(RoundedCornerShape(12.dp))
    .clickable(onClickLabel = "Play again") { if (Stage.motionOn && time.value == 1f) asked++ }.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold)
      Canvas(Modifier.padding(horizontal = 6.dp).size(15.dp)) { if (Stage.motionOn) again(Muted, part(time.value, .92f, 1f)) }
    }
    Box(Modifier.fillMaxWidth().height(80.dp).clearAndSetSemantics { contentDescription = says }) { scene { time.value } }
  }
}

/** A circular arrow: this can be played again. */
private fun DrawScope.again(color: Color, alpha: Float) {
  val pen = Stroke(size.width * .13f, cap = StrokeCap.Round)
  drawArc(color, -40f, 290f, false, style = pen, alpha = alpha)
  val tip = Offset(size.width * .9f, size.height * .2f)
  drawLine(color, tip, tip + Offset(0f, -size.height * .32f), pen.width, StrokeCap.Round, alpha = alpha)
  drawLine(color, tip, tip + Offset(-size.width * .32f, 0f), pen.width, StrokeCap.Round, alpha = alpha)
}

/** Three cards go from a hand onto a stack; only the last one stays face up. */
@Composable
private fun StackDemo() = Demo("Same digit", "Three 5s, and only the last one is face up. You say: 3 × 5", 2_600) { time ->
  listOf(GREEN, BLUE, RED).forEachIndexed { i, color ->
    fun go() = part(time(), .14f + .2f * i, .36f + .2f * i)
    TurningCard(Card(i, color, Rank.N5), 44.dp, Modifier.graphicsLayer {
      val go = Landing.transform(go())
      translationX = (46 * i + (172 + 10 * i - 46 * i) * go).dp.toPx()
      translationY = (12 - 14 * sin(PI.toFloat() * go)).dp.toPx()
    }) { if (i == 2) 1f else 1 - part(go(), 0f, .6f) }
  }
  Text("You say: 3 × 5", Modifier.align(Alignment.CenterStart).graphicsLayer {
    val go = part(time(), .8f, .92f)
    alpha = go; translationX = (1 - Landing.transform(go)) * 30.dp.toPx()
  }, color = Muted)
}

/** A stack that claims to be 3 × 9 is contested: it spreads out, and the hidden cards turn over. */
@Composable
private fun ContestDemo() = Demo("Claimed as 3 × 9. Contest it and this turns up:", "Blue 2, Green 8, Red 9", 2_600) { time ->
  listOf(Card(0, BLUE, Rank.N2), Card(1, GREEN, Rank.N8), Card(2, RED, Rank.N9)).forEachIndexed { i, card ->
    val real = i == 2
    Box(Modifier.graphicsLayer {
      val spread = Landing.transform(part(time(), .26f, .44f))
      val jolt = part(time(), .14f, .26f).let { if (it < 1) sin(it * 19) * (1 - it) else 0f }
      translationX = ((10 + 48 * spread) * i + 4 * jolt).dp.toPx()
      translationY = 8.dp.toPx()
    }) {
      TurningCard(card, 44.dp) { if (real) 1f else part(time(), .44f + .16f * i, .6f + .16f * i) }
      Canvas(Modifier.align(Alignment.BottomEnd).size(20.dp).graphicsLayer {
        val go = part(time(), if (real) .8f else .56f + .16f * i, if (real) .9f else .66f + .16f * i)
        alpha = part(go, 0f, .3f); scaleX = Snap.transform(go); scaleY = scaleX; translationX = 6.dp.toPx(); translationY = 6.dp.toPx()
      }) {
        drawCircle(Ink)
        inset(5.dp.toPx()) {
          if (real) inkCheck(Good, 1f) else {
            drawLine(Vermilion, Offset.Zero, Offset(size.width, size.height), 2.5.dp.toPx(), StrokeCap.Round)
            drawLine(Vermilion, Offset(size.width, 0f), Offset(0f, size.height), 2.5.dp.toPx(), StrokeCap.Round)
          }
        }
      }
    }
  }
}
