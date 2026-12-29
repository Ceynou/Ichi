package com.ichi.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class CardColor {
  @SerialName("red") RED,
  @SerialName("blue") BLUE,
  @SerialName("green") GREEN,
  @SerialName("yellow") YELLOW,
  // Only in bigger decks, in this order.
  @SerialName("orange") ORANGE,
  @SerialName("violet") VIOLET,
  @SerialName("indigo") INDIGO,
}

@Serializable
enum class Rank(val digit: Int?, val label: String) {
  @SerialName("0") N0(0, "0"),
  @SerialName("1") N1(1, "1"),
  @SerialName("2") N2(2, "2"),
  @SerialName("3") N3(3, "3"),
  @SerialName("4") N4(4, "4"),
  @SerialName("5") N5(5, "5"),
  @SerialName("6") N6(6, "6"),
  @SerialName("7") N7(7, "7"),
  @SerialName("8") N8(8, "8"),
  @SerialName("9") N9(9, "9"),
  @SerialName("skip") SKIP(null, "Skip"),
  @SerialName("reverse") REVERSE(null, "Reverse"),
  @SerialName("draw2") DRAW2(null, "+2"),
  /** Take another turn. */
  @SerialName("again") AGAIN(null, "Again"),
  /** Cancels a draw stack. Does nothing otherwise. */
  @SerialName("shield") SHIELD(null, "Shield"),
  /** Discard one more card. */
  @SerialName("drop") DROP(null, "Drop"),
  /** Everyone else draws 1. */
  @SerialName("rain") RAIN(null, "Rain"),
  /** Swap hands with someone. */
  @SerialName("swap") SWAP(null, "Swap"),
  /** Saves whoever holds too many cards, but whoever is seen with it is out. One per game, and it matches nothing. */
  @SerialName("totem") TOTEM(null, "Totem"),
  @SerialName("wild") WILD(null, "Wild"),
  @SerialName("wild4") WILD4(null, "+4");

  val isNumber get() = digit != null
  val isWild get() = this == WILD || this == WILD4
  val isAction get() = !isNumber && this != TOTEM
  val drawValue get() = when (this) { DRAW2 -> 2; WILD4 -> 4; else -> 0 }

  companion object {
    fun ofDigit(d: Int): Rank = entries.first { it.digit == d }
  }
}

/** [color] is null only for Wild, +4 and the Totem. The Ichi guess treats Wild and +4 as "action". */
@Serializable
data class Card(val id: Int, val color: CardColor?, val rank: Rank) {
  override fun toString() = listOfNotNull(color?.name?.lowercase()?.replaceFirstChar(Char::uppercase), rank.label).joinToString(" ")
}

/** Which cards the game is played with. The extra action cards count copies per color. */
@Serializable
data class DeckRules(val colors: Int = 4, val again: Int = 0, val shield: Int = 0, val drop: Int = 0, val rain: Int = 0, val swap: Int = 0,
  /** Only in games where too many cards put you out. */
  val totem: Boolean = false,
) {
  val palette: List<CardColor> get() = CardColor.entries.take(colors)
  val ranks: List<Rank> get() = Rank.entries.filter { copiesOf(it) > 0 && it != Rank.TOTEM }
  val size get() = Rank.entries.sumOf { copiesOf(it) }

  fun perColor(r: Rank) = when (r) {
    Rank.WILD, Rank.WILD4, Rank.TOTEM -> 0
    Rank.N0 -> 1
    Rank.AGAIN -> again
    Rank.SHIELD -> shield
    Rank.DROP -> drop
    Rank.RAIN -> rain
    Rank.SWAP -> swap
    else -> 2
  }
  fun copiesOf(r: Rank) = if (r == Rank.TOTEM) (if (totem) 1 else 0) else if (r.isWild) 4 else colors * perColor(r)

  fun sanitized() = DeckRules(colors.coerceIn(4, 7), again.coerceIn(0, 2), shield.coerceIn(0, 2), drop.coerceIn(0, 2), rain.coerceIn(0, 2), swap.coerceIn(0, 2), totem)
}

object Deck {
  /** The standard 108 cards, or more. IDs are shuffled so that an ID says nothing about its card. */
  fun build(rng: Random, rules: DeckRules = DeckRules()): List<Card> {
    val faces = buildList {
      for (c in rules.palette) for (r in Rank.entries) repeat(rules.perColor(r)) { add(c to r) }
      repeat(4) { add(null to Rank.WILD); add(null to Rank.WILD4) }
      if (rules.totem) add(null to Rank.TOTEM)
    }
    return faces.shuffled(rng).mapIndexed { i, (c, r) -> Card(i, c, r) }
  }
}
