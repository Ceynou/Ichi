package com.ichi.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface Action {
  /** [cards] runs from the bottom of the stack to the visible card. [color] is needed when that card is wild,
   *  [rule] is the ID of a [PlayType.CUSTOM] combo. */
  @Serializable @SerialName("play")
  data class Play(val cards: List<Int>, val type: PlayType = PlayType.SINGLE, val usePile: Boolean = false, val color: CardColor? = null, val rule: String? = null) : Action
  @Serializable @SerialName("draw") data object Draw : Action
  @Serializable @SerialName("pass") data object Pass : Action
  @Serializable @SerialName("contest") data object Contest : Action
  /** Gives up the right to act in the current contest or Ichi window. */
  @Serializable @SerialName("let_go") data object LetGo : Action
  @Serializable @SerialName("ichi") data object CallIchi : Action
  /** A null [color] guesses a colorless wild, which needs no [rank]. */
  @Serializable @SerialName("guess") data class Guess(val color: CardColor?, val rank: Rank? = null) : Action
  /** Answers a [Phase.Choice]; both null declines. */
  @Serializable @SerialName("choose") data class Choose(val card: Int? = null, val player: Int? = null) : Action
}

@Serializable
enum class ChoiceKind { SWAP_HANDS, DISCARD, TAKE_CARD }

@Serializable
sealed interface Phase {
  /** After drawing, [mustUse] is the only card that may be played, if the rules say so. */
  @Serializable @SerialName("turn")
  data class Turn(val player: Int, val hasDrawn: Boolean = false, val mustUse: Int? = null) : Phase
  @Serializable @SerialName("contest")
  data class Contest(val owner: Int, val top: Card, val count: Int, val type: PlayType, val claim: String, val waitingFor: List<Int>, val usePile: Boolean = false, val rule: ComboRule? = null) : Phase {
    val asClaim get() = Claim(type, top, count, usePile, rule)
  }
  @Serializable @SerialName("ichi") data class Ichi(val player: Int, val waitingFor: List<Int>) : Phase
  @Serializable @SerialName("guess") data class Guess(val target: Int, val caller: Int, val waitingFor: List<Int>) : Phase
  /** [cards] is only filled in for the player who is choosing. */
  @Serializable @SerialName("choice") data class Choice(val player: Int, val kind: ChoiceKind, val cards: List<Card> = emptyList()) : Phase
  @Serializable @SerialName("over") data class Over(val winner: Int, /** Everyone, best first. */ val ranking: List<Int> = listOf(winner)) : Phase
}

@Serializable
data class PlayerView(
  val id: Int,
  val name: String,
  val isBot: Boolean,
  val handCount: Int,
  val willSkip: Boolean = false,
  /** Shown by the Open Hand effect. */
  val revealed: Card? = null,
  /** 1 for whoever got rid of their cards first, and so on. Null while playing or out. */
  val place: Int? = null,
  /** Had too many cards, or was seen with the Totem. */
  val out: Boolean = false,
) {
  val playing get() = place == null && !out
}

@Serializable
enum class LogKind { INFO, PLAY, PENALTY, CONTEST, ICHI, FIELD, WIN }

@Serializable
data class LogEntry(val seq: Int, val text: String, val kind: LogKind)

/** Cards turned face up by a contest or a guess. */
@Serializable
data class Reveal(val seq: Int, val title: String, val detail: String, val cards: List<Card>, val good: Boolean)

/**
 * One thing that just happened, in order, for the app to animate. Everyone at the table gets the same list, so it only
 * holds what everyone may see: how many cards someone drew, never which.
 */
@Serializable
data class Happening(val seq: Int, val what: What)

@Serializable
sealed interface What {
  /** Cards left [player]'s hand. A stack that can be contested waits beside the pile until [Settled] or [Revealed]. */
  @Serializable @SerialName("played") data class Played(val player: Int, val top: Card, val count: Int, val waits: Boolean) : What
  /** A waiting stack goes on the pile. */
  @Serializable @SerialName("settled") data class Settled(val owner: Int, val top: Card, val count: Int) : What
  /** Someone contested, and the stack is turned over. */
  @Serializable @SerialName("revealed") data class Revealed(val by: Int, val owner: Int, val caught: Boolean, val cards: List<Card>) : What
  /** A caught bluffer takes [count] cards back; [stayed] of the stack remain on the pile. */
  @Serializable @SerialName("took_back") data class TookBack(val player: Int, val count: Int, val stayed: Int) : What
  /** [penalty] is false for the ordinary draw on someone's own turn. */
  @Serializable @SerialName("drew") data class Drew(val player: Int, val count: Int, val penalty: Boolean) : What
  /** The draw stack grew by [added] to [total]. */
  @Serializable @SerialName("pool") data class PoolGrew(val added: Int, val total: Int) : What
  /** [player] cancelled the draw stack. */
  @Serializable @SerialName("shielded") data class Shielded(val player: Int) : What
  @Serializable @SerialName("skipped") data class Skipped(val player: Int) : What
  @Serializable @SerialName("reversed") data class Reversed(val direction: Int) : What
  /** [player] caught a bluff, and play goes on from there. */
  @Serializable @SerialName("took_turn") data class TookTurn(val player: Int) : What
  @Serializable @SerialName("again") data class GoesAgain(val player: Int) : What
  /** [by] called Ichi on [target], or on themself. */
  @Serializable @SerialName("ichi") data class IchiCalled(val by: Int, val target: Int) : What
  /** The guess about [target]'s last card is in: [right] of color and rank were right. [card] is null if it stays hidden. */
  @Serializable @SerialName("guessed") data class Guessed(val target: Int, val right: Int, val card: Card? = null) : What
  @Serializable @SerialName("field_on") data class FieldStarted(val effectId: String, val name: String) : What
  @Serializable @SerialName("field_hit") data class FieldTriggered(val effectId: String) : What
  @Serializable @SerialName("field_off") data class FieldFaded(val effectId: String, val name: String) : What
  @Serializable @SerialName("swapped") data class Swapped(val a: Int, val b: Int) : What
  /** An extra card tucked under the pile. */
  @Serializable @SerialName("discarded") data class Discarded(val player: Int) : What
  /** A card of choice, taken from the deck. */
  @Serializable @SerialName("took") data class Took(val player: Int) : What
  @Serializable @SerialName("timed_out") data class TimedOut(val player: Int) : What
  @Serializable @SerialName("reshuffled") data object Reshuffled : What
  /** [player] got rid of their cards and the others play on. */
  @Serializable @SerialName("finished") data class Finished(val player: Int, val place: Int) : What
  /** [player] is out, by too many cards or by the [totem]. */
  @Serializable @SerialName("out") data class Out(val player: Int, val totem: Boolean, val cards: Int = 0) : What
  /** [player] had too many cards but stays in, thanks to the [totem] or by losing [lost] cards. */
  @Serializable @SerialName("saved") data class Saved(val player: Int, val totem: Boolean, val lost: Int) : What
  /** [player] got [count] action cards from someone who went out. */
  @Serializable @SerialName("inherited") data class Inherited(val from: Int, val player: Int, val count: Int) : What
  @Serializable @SerialName("won") data class Won(val player: Int) : What
}

@Serializable
data class ActiveEffect(val effect: FieldEffect, val turnsLeft: Int?)

/** All that one player may know. Nothing else ever leaves the host. */
@Serializable
data class GameView(
  val you: Int,
  val players: List<PlayerView>,
  val direction: Int,
  val hand: List<Card>,
  val table: Table,
  val deckCount: Int,
  val phase: Phase,
  val phaseId: Int,
  val remainingMs: Long?,
  val totalMs: Long?,
  val turn: Int,
  val effects: List<ActiveEffect>,
  val log: List<LogEntry>,
  val reveal: Reveal?,
  /** The latest things that happened, oldest first. */
  val happenings: List<Happening> = emptyList(),
  /** Every hand, for those who are done or out, and once the game is over. */
  val hands: Map<Int, List<Card>> = emptyMap(),
  /** The hidden stack that waits for a contest, for the same people. */
  val stack: List<Card> = emptyList(),
) {
  val watching get() = !me.playing
  fun player(id: Int) = players.first { it.id == id }
  val me get() = player(you)

  /** Who plays after [id] if nothing else happens. */
  fun nextAfter(id: Int): Int {
    val start = players.indexOfFirst { it.id == id }
    val order = (1..players.size).map { players[Math.floorMod(start + it * direction, players.size)] }.filter { it.playing }.ifEmpty { return id }
    return (order.firstOrNull { !it.willSkip } ?: order.first()).id
  }
}
