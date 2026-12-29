package com.ichi.game.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ichi.core.*
import com.ichi.game.FoundTable
import kotlinx.coroutines.flow.emptyFlow

private const val PHONE = "spec:width=360dp,height=740dp,dpi=320"
private const val SMALL = "spec:width=320dp,height=568dp,dpi=320"

private fun cards(vararg c: Pair<CardColor?, Rank>) = c.mapIndexed { i, (color, rank) -> Card(i, color, rank) }
private val hand = cards(CardColor.RED to Rank.N7, CardColor.RED to Rank.SKIP, CardColor.BLUE to Rank.N4, CardColor.BLUE to Rank.N7, CardColor.GREEN to Rank.REVERSE,
  CardColor.GREEN to Rank.N0, CardColor.YELLOW to Rank.N9, CardColor.YELLOW to Rank.DRAW2, null to Rank.WILD, null to Rank.WILD4)
private val names = listOf("You", "Kuma", "Tanuki", "Kitsune", "Neko", "Usagi", "Tora", "Hebi")

private fun state(phase: Phase, hand: List<Card> = com.ichi.game.ui.hand, players: Int = 4, pending: Int = 0, log: String = "Kuma plays Red 7", reveal: Reveal? = null) = SessionState(
  0, true, names.take(players).mapIndexed { i, n -> LobbyPlayer(i, n, i > 0) }, GameConfig(),
  GameView(0, names.take(players).mapIndexed { i, n -> PlayerView(i, n, i > 0, if (i == 0) hand.size else if (i == 2) 1 else 5 + i, i == 3) }, 1, hand,
    Table(Card(90, CardColor.RED, Rank.N3), CardColor.RED, pending, emptyList()), 61, phase, 5, 9_000, 15_000, 9,
    listOf(ActiveEffect(Presets.all[0], 3), ActiveEffect(Presets.side[0], null)), listOf(LogEntry(1, log, LogKind.PLAY)), reveal))

@Composable private fun Game(s: SessionState) = IchiTheme { GameScreen(s, emptyFlow(), {}, {}, {}, {}) }

@Preview(device = PHONE) @Composable fun PreviewHome() = IchiTheme { HomeScreen("Mika", {}, false, {}, {}, {}, {}, {}, {}) }
@Preview(device = PHONE) @Composable fun PreviewJoin() = IchiTheme { JoinScreen(listOf(FoundTable("Mika's table", listOf("192.168.1.20"), 47474)), {}, {}, { true }) }
@Preview(device = PHONE) @Composable fun PreviewLobby() = IchiTheme { LobbyScreen(state(Phase.Turn(0)).copy(view = null), "192.168.1.20:47474", {}, {}, {}, {}, {}, {}, {}, (0..7).toMutableSet()) }
@Preview(device = PHONE) @Composable fun PreviewRules() = IchiTheme { RulesScreen(GameConfig(), {}, {}) }
@Preview(device = PHONE) @Composable fun PreviewEditor() = EffectEditorPreview()
@Composable private fun EffectEditorPreview() = IchiTheme { EffectEditor(Presets.all[0], onClose = {}) {} }
@Preview(device = PHONE) @Composable fun PreviewMyTurn() = Game(state(Phase.Turn(0)))
@Preview(device = PHONE) @Composable fun PreviewContest() = Game(state(Phase.Contest(1, Card(80, CardColor.BLUE, Rank.N7), 3, PlayType.JACKPOT, "Jackpot 7-7-7", listOf(0, 2, 3)), hand.take(6), log = "Kuma stacks 3 cards: Jackpot 7-7-7"))
@Preview(device = PHONE) @Composable fun PreviewIchi() = Game(state(Phase.Ichi(2, listOf(0, 1, 2, 3)), hand.take(4)))
@Preview(device = PHONE) @Composable fun PreviewGuess() = Game(state(Phase.Guess(2, 0, listOf(0, 1, 3)), hand.take(4), players = 8))
@Preview(device = PHONE) @Composable fun PreviewBigHand() = Game(state(Phase.Turn(0), List(27) { hand[it % 10].copy(id = it) }, players = 8, pending = 6))
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewSmallPhone() = Game(state(Phase.Turn(0), pending = 4))
@Preview @Composable fun PreviewReveal() = IchiTheme { RevealContent(Reveal(1, "Caught bluffing", "Neko caught Kuma's Straight 3-4-5-6. Kuma draws 7", hand.take(5), false)) {} }

@Preview(device = PHONE) @Composable fun PreviewWaiting() = Game(state(Phase.Turn(1)))
@Preview(device = "spec:width=360dp,height=3700dp,dpi=320") @Composable fun PreviewGuide() = IchiTheme { GuideScreen(GameConfig(), {}, {}) }
@Preview(device = PHONE) @Composable fun PreviewLesson() = IchiTheme { WalkthroughScreen({}, {}, {}) }
@Composable private fun Step(n: Int, act: Action?) = IchiTheme {
  val l = Lessons.all[n - 1]
  val o = act?.let { l.result(it) }
  GameScreen(SessionState(0, true, emptyList(), GameConfig(), o?.view ?: l.view), emptyFlow(), {}, {}, {}, {},
    Coach(n, Lessons.all.size, o?.title ?: l.title, o?.text ?: l.text, null, l.order, o != null, {}, {}, {}))
}
@Preview(device = PHONE) @Composable fun PreviewStepBluff() = Step(5, null)
@Preview(device = PHONE) @Composable fun PreviewStepContest() = Step(6, null)
@Preview(device = PHONE) @Composable fun PreviewStepGuess() = Step(8, null)
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewStepSmall() = Step(8, null)
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewHomeSmall() = PreviewHome()
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewJoinSmall() = PreviewJoin()
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewLobbySmall() = IchiTheme { LobbyScreen(state(Phase.Turn(0), players = 8).copy(view = null), "192.168.1.20:47474", {}, {}, {}, {}, {}, {}, {}, (0..7).toMutableSet()) }
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewRulesSmall() = PreviewRules()
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewEditorSmall() = EffectEditorPreview()
@Preview(device = SMALL, fontScale = 1.3f) @Composable fun PreviewStepSmallDone() = Step(6, Action.Contest)
@Preview(device = "spec:width=360dp,height=2300dp,dpi=320") @Composable fun PreviewCombo() = IchiTheme { ComboEditor(ComboIdeas.all[0].copy(colors = ColorPattern.SEQUENCE, colorSequence = listOf(CardColor.RED, CardColor.GREEN)), FieldEffects(), {}, {}) }
@Preview(device = "spec:width=360dp,height=2000dp,dpi=320") @Composable fun PreviewComboExact() = IchiTheme { ComboEditor(ComboIdeas.all[3], FieldEffects(), {}, {}) }

private val allCards = DeckRules(7, 1, 1, 1, 1, 1)
@Preview(device = "spec:width=420dp,height=620dp,dpi=320") @Composable fun PreviewDeck() = IchiTheme {
  Column {
    listOf(Rank.N7, Rank.DRAW2).forEach { r -> Row { allCards.palette.forEach { CardFace(Card(0, it, r), 58.dp) } } }
    listOf(CardColor.INDIGO, CardColor.ORANGE).forEach { c -> Row { listOf(Rank.AGAIN, Rank.SHIELD, Rank.DROP, Rank.RAIN, Rank.SWAP).forEach { CardFace(Card(0, c, it), 80.dp) } } }
    Row { (4..7).forEach { n -> CompositionLocalProvider(LocalPalette provides DeckRules(n).palette) { CardFace(Card(0, null, Rank.WILD), 96.dp) } } }
  }
}

private fun rainbow(phase: Phase) = state(phase, cards(CardColor.ORANGE to Rank.AGAIN, CardColor.INDIGO to Rank.SHIELD, CardColor.VIOLET to Rank.N3, null to Rank.WILD)).let {
  it.copy(config = it.config.copy(deck = allCards), view = it.view!!.copy(table = it.view!!.table.copy(colors = allCards.palette)))
}
@Preview(device = SMALL) @Composable fun PreviewRainbowTurn() = Game(rainbow(Phase.Turn(0)))
@Preview(device = SMALL) @Composable fun PreviewRainbowGuess() = Game(rainbow(Phase.Guess(2, 0, listOf(0))))
@Preview(device = SMALL) @Composable fun PreviewHiddenMatch() = Game(rainbow(Phase.Contest(1, Card(80, CardColor.GREEN, Rank.N5), 4, PlayType.SAME_COLOR, "4 × green", listOf(0, 2, 3))).let {
  it.copy(view = it.view!!.copy(table = it.view!!.table.copy(pileTop = Card(90, CardColor.BLUE, Rank.SHIELD), activeColor = CardColor.BLUE)))
})
