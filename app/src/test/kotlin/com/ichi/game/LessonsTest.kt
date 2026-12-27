package com.ichi.game

import com.ichi.core.*
import com.ichi.game.ui.Lessons
import org.junit.Assert.*
import org.junit.Test

/** The walkthrough's tables are written by hand, so check them against the real rules. */
class LessonsTest {
  private val rules = Rules(GameConfig())
  private fun lesson(title: String) = Lessons.all.first { it.title == title }

  @Test fun `every move the walkthrough asks for is legal, and true or false as it says`() {
    val truth = mapOf("Match the pile" to true, "Pass on a +2" to true, "Play a stack" to true, "Now lie" to false)
    assertEquals(truth.keys, Lessons.all.filter { it.order.isNotEmpty() }.map { it.title }.toSet())
    for ((title, genuine) in truth) {
      val l = lesson(title)
      val options = rules.claimsFor(l.order.map { id -> l.view.hand.first { it.id == id } }, l.view.table)
      assertTrue(title, options.isNotEmpty())
      assertEquals(title, genuine, options.first().genuine)
    }
    assertTrue(lesson("Nothing fits?").view.run { hand.none { rules.connects(it, table) } })
  }

  @Test fun `what it says about penalties matches the standard rules`() {
    val v = lesson("Catch a liar").view
    val claim = (v.phase as Phase.Contest).asClaim
    assertNull(rules.claimProblem(claim, v.table))
    val outcome = lesson("Catch a liar").result(Action.Contest)!!
    val shown = outcome.view.reveal!!.cards
    assertFalse(rules.isGenuine(claim, shown, v.table))
    assertEquals(3, rules.cheaterPenalty(claim, shown, 0, v.table))
    assertEquals(v.players[1].handCount + 3 + 3, outcome.view.players[1].handCount)
    val ichi = GameConfig().modules.ichi
    assertEquals(listOf(2, 2, 1), listOf(ichi.opponentDraw, ichi.bothRightDraw, ichi.oneRightDraw))
  }

  @Test fun `guessing covers every outcome`() {
    val l = lesson("Guess the last card")
    fun title(c: CardColor?, r: Rank?) = l.result(Action.Guess(c, r))!!.title
    assertEquals("Exactly right!", title(CardColor.BLUE, Rank.N6))
    assertEquals("One out of two", title(CardColor.RED, Rank.N6))
    assertEquals("Neko is safe", title(null, null))
  }
}
