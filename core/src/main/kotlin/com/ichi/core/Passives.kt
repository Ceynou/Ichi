package com.ichi.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PassiveType {
  /** Takes one of the limited field slots. */
  @SerialName("terrain") TERRAIN,
  @SerialName("passive") PASSIVE,
}

@Serializable
enum class DurationMode { @SerialName("turns") TURNS, @SerialName("permanent") PERMANENT }

@Serializable
data class EffectDuration(val mode: DurationMode = DurationMode.PERMANENT, val value: Int = 0)

@Serializable
enum class Hook {
  /** Overrides only. */
  @SerialName("none") NONE,
  @SerialName("onCardPlayed") ON_CARD_PLAYED,
  @SerialName("onStackPlayed") ON_STACK_PLAYED,
  @SerialName("onCheaterCaught") ON_CHEATER_CAUGHT,
  /** The player is the one who contested. */
  @SerialName("onWrongContest") ON_WRONG_CONTEST,
  @SerialName("onTurnStart") ON_TURN_START,
}

@Serializable
enum class CardKind { @SerialName("any") ANY, @SerialName("number") NUMBER, @SerialName("action") ACTION }

/** Tested against the visible card and the public stack size only, so that a trigger never leaks a hidden card. */
@Serializable
data class EffectCondition(
  val cardColor: CardColor? = null,
  val cardKind: CardKind = CardKind.ANY,
  val cardRank: Rank? = null,
  val minCards: Int = 1,
  /** Skips the effect when the play survived a contest. */
  val unlessContestedAndWon: Boolean = false,
)

@Serializable
enum class EffectTarget {
  @SerialName("self") SELF,
  @SerialName("next_player") NEXT_PLAYER,
  @SerialName("all_opponents") ALL_OPPONENTS,
  @SerialName("previous_player") PREVIOUS_PLAYER,
  @SerialName("random_opponent") RANDOM_OPPONENT,
  @SerialName("everyone") EVERYONE,
}

@Serializable
enum class EffectAction {
  @SerialName("draw") DRAW,
  @SerialName("skip") SKIP,
  @SerialName("discard") DISCARD,
  @SerialName("extra_turn") EXTRA_TURN,
  @SerialName("reverse") REVERSE,
  /** The player may swap hands with someone. */
  @SerialName("swap_hands") SWAP_HANDS,
  /** Any card from the deck. */
  @SerialName("take_card") TAKE_CARD;

  val hasTarget get() = this == DRAW || this == SKIP || this == DISCARD || this == TAKE_CARD
}

@Serializable
data class EffectSpec(
  val target: EffectTarget = EffectTarget.NEXT_PLAYER,
  val action: EffectAction = EffectAction.DRAW,
  val value: Int = 1,
) {
  fun sanitized() = copy(value = value.coerceIn(1, 10))
}

/** Rule changes that outrank every module while the effect is active. */
@Serializable
data class Overrides(
  val contestsDisabled: Boolean = false,
  val onlyNextPlayerContests: Boolean = false,
  /** Red also matches Blue, Green also matches Yellow. */
  val pairedColors: Boolean = false,
  /** Red goes only on Blue and Blue only on Red; the same for Green and Yellow. */
  val swappedColors: Boolean = false,
  val penaltyCap: Int? = null,
  /** The cap also limits what a +2/+4 victim draws. */
  val capLimitsDrawStacks: Boolean = false,
  val skipGrantsBonusTurn: Boolean = false,
  val revealHighestDigit: Boolean = false,
  val ichiDisabled: Boolean = false,
)

@Serializable
data class PassiveEffect(
  val id: String,
  val name: String,
  val description: String = "",
  val type: PassiveType = PassiveType.TERRAIN,
  val duration: EffectDuration = EffectDuration(),
  val triggerHook: Hook = Hook.NONE,
  val condition: EffectCondition = EffectCondition(),
  val effect: EffectSpec? = null,
  val overrides: Overrides = Overrides(),
) {
  fun sanitized() = copy(
    id = id.take(40), name = name.take(30), description = description.take(160),
    duration = duration.copy(value = duration.value.coerceIn(if (duration.mode == DurationMode.TURNS) 1 else 0, 99)),
    condition = condition.copy(minCards = condition.minCards.coerceIn(1, 10)),
    effect = effect?.sanitized(),
    overrides = overrides.copy(penaltyCap = overrides.penaltyCap?.coerceIn(0, 20)),
  )
}

object Presets {
  private fun turns(n: Int) = EffectDuration(DurationMode.TURNS, n)

  val terrains = listOf(
    PassiveEffect("red_inferno", "Red Inferno", "Every red card played makes the next player draw 1.",
      duration = turns(5), triggerHook = Hook.ON_CARD_PLAYED,
      condition = EffectCondition(cardColor = CardColor.RED), effect = EffectSpec(EffectTarget.NEXT_PLAYER, EffectAction.DRAW, 1)),
    PassiveEffect("tax_zone", "Tax Zone", "Playing an action card costs you 1 draw, unless it survives a contest.",
      duration = turns(8), triggerHook = Hook.ON_CARD_PLAYED,
      condition = EffectCondition(cardKind = CardKind.ACTION, unlessContestedAndWon = true),
      effect = EffectSpec(EffectTarget.SELF, EffectAction.DRAW, 1)),
    PassiveEffect("double_speed", "Double Speed", "A Skip gives you a bonus turn instead of skipping someone.",
      duration = turns(8), overrides = Overrides(skipGrantsBonusTurn = true)),
    PassiveEffect("combo_surge", "Combo Surge", "A stack of 3 or more lets you discard 1 extra card.",
      duration = turns(8), triggerHook = Hook.ON_STACK_PLAYED,
      condition = EffectCondition(minCards = 3), effect = EffectSpec(EffectTarget.SELF, EffectAction.DISCARD, 1)),
    PassiveEffect("inverted_colors", "Inverted Colors", "Red and Blue match each other. So do Green and Yellow.",
      duration = turns(8), overrides = Overrides(pairedColors = true)),
    PassiveEffect("swapped_colors", "Swapped Colors", "Red goes only on Blue, Green only on Yellow, and the other way round.",
      duration = turns(6), overrides = Overrides(swappedColors = true)),
    PassiveEffect("shadow_realm", "Shadow Realm", "No contests. Every bluff goes unchallenged.",
      duration = turns(3), overrides = Overrides(contestsDisabled = true)),
    PassiveEffect("flat_caps", "Flat Caps", "No contest penalty can exceed 2 cards.",
      duration = turns(8), overrides = Overrides(penaltyCap = 2)),
    PassiveEffect("open_hand", "Open Hand", "Everyone shows their highest number card.",
      duration = turns(6), overrides = Overrides(revealHighestDigit = true)),
  )

  val passives = listOf(
    PassiveEffect("silence_zone", "Silence Zone", "Only the next player may contest a stack.",
      type = PassiveType.PASSIVE, overrides = Overrides(onlyNextPlayerContests = true)),
    PassiveEffect("quiet_ending", "Quiet Ending", "Nobody can call Ichi.",
      type = PassiveType.PASSIVE, overrides = Overrides(ichiDisabled = true)),
  )

  val all = terrains + passives
}
