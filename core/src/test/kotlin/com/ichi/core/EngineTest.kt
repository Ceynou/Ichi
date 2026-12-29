package com.ichi.core

import com.ichi.core.CardColor.*
import com.ichi.core.Rank.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class EngineTest {
  private var nextId = 1000
  private fun c(color: CardColor?, rank: Rank) = Card(nextId++, color, rank)

  /** No starting effects or rotation unless a test asks for them. */
  private val quiet = GameConfig(BaseRules(playOn = false), modules = Modules(fieldEffects = FieldEffects(active = emptyList(), rotateEveryTurns = 0, comboBringsEffect = false),
    // The penalties of the original spec, which the examples below come from.
    stackBluffing = StackBluffing(returnMode = ReturnMode.ACTION_STAYS_BUT_DRAW, capMode = CapMode.CAPPED), combos = Combos(bigComboReward = true)))
  private fun quiet(f: Modules.() -> Modules) = quiet.copy(modules = quiet.modules.f())
  private fun with(vararg ids: String) = quiet { copy(fieldEffects = fieldEffects.copy(active = ids.toList())) }

  private inner class Fixture(config: GameConfig = quiet, n: Int = 3, pile: Card = c(RED, N2)) {
    val e = GameEngine(config, (0 until n).map { Seat(it, "P$it", false) }, Random(1), 0)
    var now = 0L
    val p0 = (e.phase as Phase.Turn).player
    val p1 = (p0 + 1) % n
    val p2 = (p0 + 2) % n
    init { e.pile.clear(); e.pile += pile; e.activeColor = pile.color!! }
    fun hand(p: Int) = e.players[p].hand
    fun give(p: Int, vararg cards: Card) = apply { hand(p).clear(); hand(p) += cards }
    fun play(p: Int, vararg cards: Card, type: PlayType = PlayType.SINGLE, pile: Boolean = false, color: CardColor? = null) =
      e.submit(p, Action.Play(cards.map { it.id }, type, pile, color), now)
    fun ok(r: String?) = assertNull(r)
    fun act(p: Int, a: Action) = assertNull(e.submit(p, a, now))
    fun timeout() { now = e.deadline!!; assertTrue(e.tick(now)) }
    fun turnOf() = (e.phase as Phase.Turn).player
  }

  private val junk get() = arrayOf(c(GREEN, N1), c(YELLOW, N3), c(BLUE, N8))

  @Test fun `singles must match color, rank or be wild`() {
    val f = Fixture()
    val bad = c(BLUE, N5); val good = c(BLUE, N2)
    f.give(f.p0, bad, good, *junk)
    assertNotNull(f.play(f.p0, bad))
    assertNotNull(f.play(f.p1, f.hand(f.p1)[0]))
    f.ok(f.play(f.p0, good))
    assertEquals(BLUE, f.e.activeColor)
    assertEquals(f.p1, f.turnOf())
  }

  @Test fun `spec example - two actions stay, two numbers return, cheater draws two`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N4), c(BLUE, N9), c(GREEN, SKIP), c(RED, DRAW2))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    f.act(f.p1, Action.Contest)
    assertEquals(3 + 2 + 2, f.hand(f.p0).size)
    assertTrue(f.hand(f.p0).containsAll(listOf(s[0], s[1])))
    assertEquals(listOf(s[2], s[3]), f.e.pile.takeLast(2))
    assertEquals(0, f.e.pendingDraw)
    assertEquals(f.p1, f.turnOf())
  }

  @Test fun `wrong contest costs the contestor the fixed draw and the stack stands`() {
    val f = Fixture(quiet { copy(combos = combos.copy(bigComboReward = false)) })
    val s = arrayOf(c(RED, N5), c(BLUE, N5))
    f.give(f.p0, *s, *junk); f.give(f.p2, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_DIGIT))
    f.act(f.p2, Action.Contest)
    assertEquals(5, f.hand(f.p2).size)
    assertEquals(3, f.hand(f.p0).size)
    assertEquals(BLUE, f.e.activeColor)
    assertEquals(f.p1, f.turnOf())
  }

  @Test fun `one color may pretend to hide the matching card`() {
    val deck = DeckRules(shield = 1)
    val lies = quiet { copy(stackBluffing = stackBluffing.copy(mismatchIsBluff = true)) }
    val f = Fixture(lies.copy(deck = deck), pile = c(BLUE, SHIELD))
    val s = arrayOf(c(GREEN, N5), c(GREEN, N8), c(GREEN, N1))
    f.give(f.p0, *s, *junk)
    f.e.rules.claimsFor(s.toList(), f.e.table).first().let { assertEquals("3 × green", it.claim.describe()); assertFalse(it.genuine); assertTrue(it.holds) }
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    assertEquals("One hidden card must be a green Shield", f.e.rules.hiddenMatchText((f.e.phase as Phase.Contest).asClaim, f.e.table))
    f.act(f.p1, Action.Contest)
    f.e.viewFor(0, 0).reveal!!.let { assertEquals("Doesn't match the pile", it.title); assertTrue(it.toString(), "nothing that matches blue or Shield" in it.toString()) }
    // With the Shield it is true.
    val real = arrayOf(c(GREEN, SHIELD), *s)
    val g = Fixture(lies.copy(deck = deck), pile = c(BLUE, SHIELD)); g.give(g.p0, *real, *junk)
    g.ok(g.play(g.p0, *real, type = PlayType.SAME_COLOR)); g.act(g.p1, Action.Contest)
    assertTrue(g.e.viewFor(0, 0).reveal!!.good)
    // Nothing to hide if the visible card matches.
    assertNull(g.e.rules.hiddenMatchText(Claim(PlayType.SAME_COLOR, c(BLUE, N1), 3, false), Table(c(BLUE, SHIELD), BLUE, 0, emptyList())))
  }

  @Test fun `any card of a stack may be the match`() {
    val cards = listOf(c(RED, N5), c(RED, N4), c(RED, N6), c(RED, DRAW2))
    for (mismatch in listOf(true, false)) for (top in cards) {
      val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(mismatchIsBluff = mismatch)) }, pile = c(VIOLET, N5))
      val s = (cards - top + top).toTypedArray()
      f.give(f.p0, *s, *junk)
      assertTrue(f.e.rules.claimsFor(s.toList(), f.e.table).any { it.claim.type == PlayType.SAME_COLOR && it.genuine })
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    }
  }

  @Test fun `three +2 on an Again are a bluff about the match`() {
    val s = arrayOf(c(BLUE, DRAW2), c(GREEN, DRAW2), c(ORANGE, DRAW2))
    val f = Fixture(quiet.copy(deck = DeckRules(6, again = 1)), pile = c(VIOLET, AGAIN))
    f.give(f.p0, *s, *junk)
    f.e.rules.claimsFor(s.toList(), f.e.table).first().let { assertEquals("3 × +2", it.claim.describe()); assertFalse(it.genuine); assertTrue(it.holds) }
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_ACTION))
    assertEquals("One hidden card must be a violet +2", f.e.rules.hiddenMatchText((f.e.phase as Phase.Contest).asClaim, f.e.table))
  }

  @Test fun `with the pile rule on a true claim that does not match is refused`() {
    val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(mismatchIsBluff = false)) }, pile = c(GREEN, N3))
    val s = arrayOf(c(RED, N5), c(RED, N8), c(RED, N1))
    f.give(f.p0, *s, *junk)
    // Only its owner is told.
    assertNotNull(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    assertEquals(6, f.hand(f.p0).size)
    assertEquals(listOf("3 × red"), f.e.rules.trueButUnfit(s.toList(), f.e.table).map { it.describe() })
    assertTrue(f.e.rules.claimsFor(s.toList(), f.e.table).none { it.claim.type == PlayType.SAME_COLOR || it.genuine })
  }

  private val anything get() = quiet { copy(stackBluffing = stackBluffing.copy(anythingGoes = true)) }

  @Test fun `anything goes until someone contests`() {
    val bad = c(BLUE, N5)
    assertNotNull(Fixture().let { f -> f.give(f.p0, bad, *junk); f.play(f.p0, bad) })
    // Nobody looks: it stays.
    Fixture(anything).let { f ->
      f.give(f.p0, bad, *junk); f.ok(f.play(f.p0, bad))
      assertTrue(f.e.phase is Phase.Contest)
      f.timeout()
      assertEquals(bad, f.e.pile.last()); assertEquals(BLUE, f.e.activeColor); assertEquals(f.p1, f.turnOf())
    }
    // Someone does: it comes back with a penalty, and they take the turn.
    Fixture(anything).let { f ->
      f.give(f.p0, bad, *junk); f.ok(f.play(f.p0, bad)); f.act(f.p2, Action.Contest)
      assertEquals("Not allowed", f.e.viewFor(0, 0).reveal!!.title)
      assertEquals(3 + 1 + 2, f.hand(f.p0).size); assertEquals(f.p2, f.turnOf())
    }
    // A right card opens the same window, or the window would tell. It costs whoever contests it.
    Fixture(anything).let { f ->
      val good = c(RED, N5); f.give(f.p0, good, *junk); f.give(f.p1, *junk); f.ok(f.play(f.p0, good)); f.act(f.p1, Action.Contest)
      assertEquals("It was allowed", f.e.viewFor(0, 0).reveal!!.title)
      assertEquals(3 + 2, f.hand(f.p1).size); assertEquals(3, f.hand(f.p0).size)
    }
    // A wild always goes.
    Fixture(anything).let { f -> val w = Card(900, null, Rank.WILD); f.give(f.p0, w, *junk); f.ok(f.play(f.p0, w, color = BLUE)); assertEquals(f.p1, f.turnOf()) }
  }

  @Test fun `ducking a draw stack when anything goes`() {
    fun game() = Fixture(anything, pile = c(RED, DRAW2)).also { it.e.pendingDraw = 4 }
    val dodge = c(RED, N5)
    // The next one has to deal with it.
    game().let { f -> f.give(f.p0, dodge, *junk); f.ok(f.play(f.p0, dodge)); f.timeout(); assertEquals(4, f.e.pendingDraw); assertEquals(f.p1, f.turnOf()) }
    // Caught: the stack, twice as usual, and the penalty for the card.
    game().let { f -> f.give(f.p0, dodge, *junk); f.ok(f.play(f.p0, dodge)); f.act(f.p1, Action.Contest); assertEquals(3 + 1 + 8 + 2, f.hand(f.p0).size); assertEquals(0, f.e.pendingDraw) }
    // A true claim doesn't help, even with a +2 hidden in it.
    game().let { f ->
      val s = arrayOf(c(RED, DRAW2), c(RED, N3), c(RED, N5)); f.give(f.p0, *s, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR)); f.act(f.p1, Action.Contest)
      assertFalse(f.e.viewFor(0, 0).reveal!!.good)
    }
    // A real answer stands, and whoever doubted it takes the lot.
    game().let { f -> val two = c(BLUE, DRAW2); f.give(f.p0, two, *junk); f.give(f.p2, *junk); f.ok(f.play(f.p0, two)); f.act(f.p2, Action.Contest); assertEquals(3 + 6, f.hand(f.p2).size); assertEquals(0, f.e.pendingDraw) }
  }

  @Test fun `another deck comes in when the cards run out`() {
    fun game(on: Boolean) = Fixture(quiet.copy(baseRules = BaseRules(newDeckWhenEmpty = on))).also { f ->
      val s = Array(6) { i -> c(CardColor.entries[i % 4], N6) }
      f.e.pile.clear(); f.e.pile += c(RED, N6); f.e.drawPile.apply { while (size > 26) removeLast() }
      f.give(f.p0, *s, *junk); f.give(f.p1, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SQUARE)); f.act(f.p1, Action.Contest)
    }
    assertEquals(3 + 26, game(false).let { it.hand(it.p1).size })
    game(true).let { f ->
      assertEquals(3 + 36, f.hand(f.p1).size); assertEquals(2, f.e.table.decks)
      val all = f.e.players.flatMap { it.hand } + f.e.drawPile
      assertEquals(all.size, all.distinctBy { it.id }.size)
      // Nine 6s may be real now, which one deck of four colors rules out.
      val nine = Claim(PlayType.SAME_DIGIT, c(RED, N6), 9, false)
      val rules = Rules(quiet { copy(stackBluffing = stackBluffing.copy(maxStackSize = 10)) })
      assertNull(rules.claimProblem(nine, f.e.table)); assertNotNull(rules.claimProblem(nine, f.e.table.copy(decks = 1)))
    }
  }

  @Test fun `bots judge a big claim by the hand it came from`() {
    fun doubts(hand: Int): Int {
      val f = Fixture(quiet.copy(deck = DeckRules(6))); val s = Array(6) { i -> c(CardColor.entries[i], N6) }
      f.e.pile.clear(); f.e.pile += c(RED, N6)
      f.give(f.p0, *s, *Array(hand - 6) { c(GREEN, N1) }); f.give(f.p1, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SQUARE))
      val v = f.e.viewFor(f.p1, 0)
      return (0 until 400).count { Bot(f.e.rules, Random(it)).decide(v) == Action.Contest }
    }
    val few = doubts(12); val many = doubts(80)
    assertTrue("$few of 400 with 12 cards, $many with 80", few > 160 && many < 80)
  }

  @Test fun `bots find a full house that starts on the pile`() {
    val f = Fixture(pile = c(RED, N6))
    val hand = listOf(c(BLUE, N6), c(GREEN, N9), c(BLUE, N9), c(YELLOW, N9), c(GREEN, N1))
    assertTrue(f.e.rules.genuinePlays(hand, f.e.table).any { it.type == PlayType.FULL_HOUSE && it.usePile && it.cards.size == 4 })
  }

  @Test fun `a bluff may pretend to match the pile`() {
    val f = Fixture(pile = c(GREEN, N6))
    val s = arrayOf(c(RED, N4), c(YELLOW, N2), c(BLUE, N1))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_DIGIT))
    assertEquals("3 × 1", (f.e.phase as Phase.Contest).claim)
    f.act(f.p1, Action.Contest)
    assertEquals("Caught bluffing", f.e.viewFor(0, 0).reveal!!.title)
  }

  @Test fun `more colors and action cards`() {
    val deck = DeckRules(colors = 7, again = 1, shield = 1, drop = 2, rain = 1, swap = 1)
    assertEquals(108, DeckRules().size); assertEquals(108, Deck.build(Random(1)).size)
    assertEquals(7 * (25 + 6) + 8, Deck.build(Random(1), deck).size)
    // A color whose partner isn't in the game takes itself.
    val swapped = listOf(Overrides(matching = Matching.pairs(false)))
    assertEquals(listOf(ORANGE), Table(c(ORANGE, N1), ORANGE, 0, swapped, DeckRules(5).palette).playableColors)
    assertEquals(listOf(VIOLET), Table(c(ORANGE, N1), ORANGE, 0, swapped, DeckRules(6).palette).playableColors)
    fun game(card: Card, pending: Int = 0) = Fixture(quiet.copy(deck = deck), n = 4, pile = if (pending > 0) c(RED, DRAW2) else c(RED, N2)).also { f ->
      f.e.players.forEach { f.give(it.id, *junk) }; f.give(f.p0, card, *junk); f.e.pendingDraw = pending; f.ok(f.play(f.p0, card))
    }
    game(c(RED, AGAIN)).let { assertEquals(it.p0, it.turnOf()) }
    game(c(RED, RAIN)).let { f -> assertEquals(listOf(3, 4, 4, 4), f.e.players.map { it.hand.size }.sorted()); assertEquals(f.p1, f.turnOf()) }
    game(c(RED, DROP)).let { it.act(it.p0, Action.Choose(card = it.hand(it.p0)[0].id)); assertEquals(2, it.hand(it.p0).size) }
    game(c(RED, SWAP)).let { assertEquals(ChoiceKind.SWAP_HANDS, (it.e.phase as Phase.Choice).kind) }
    game(c(ORANGE, SHIELD), pending = 6).let { assertEquals(0, it.e.pendingDraw); assertEquals(it.p1, it.turnOf()); assertEquals(3, it.hand(it.p1).size) }
    // A false Shield doesn't make the draw stack go away for free.
    val f = Fixture(quiet.copy(deck = deck), pile = c(RED, DRAW2)); f.e.pendingDraw = 4
    val lie = arrayOf(c(RED, N1), c(RED, SHIELD)); f.give(f.p0, *lie, *junk)
    f.ok(f.play(f.p0, *lie, type = PlayType.SAME_ACTION)); f.act(f.p1, Action.Contest)
    assertEquals(3 + 1 + 8, f.hand(f.p0).size)
  }

  @Test fun `a stack that does not match the pile can be a bluff`() {
    val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(mismatchIsBluff = true)) })
    val s = arrayOf(c(BLUE, N5), c(GREEN, N5))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_DIGIT))
    f.act(f.p1, Action.Contest)
    f.e.viewFor(0, 0).reveal!!.let { assertFalse(it.good); assertEquals("Doesn't match the pile", it.title) }
  }

  @Test fun `catching a bluff gives you the turn`() {
    fun run(reward: CatchReward, by: Int): Fixture = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(catchReward = reward)) }, n = 4).also { f ->
      val s = arrayOf(c(BLUE, N9), c(RED, N4))
      f.give(f.p0, *s, *junk); f.give((f.p0 + by) % 4, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR)); f.act((f.p0 + by) % 4, Action.Contest)
    }
    run(GameConfig().modules.stackBluffing.catchReward, 3).let {
      assertEquals((it.p0 + 3) % 4, it.turnOf())
      assertEquals(What.TookTurn((it.p0 + 3) % 4), it.e.viewFor(0, 0).happenings.last().what)
    }
    run(CatchReward.NONE, 3).let { assertEquals(it.p1, it.turnOf()) }
    run(CatchReward.DISCARD, 2).let {
      it.act(it.p2, Action.Choose(card = it.hand(it.p2)[0].id))
      assertEquals(2, it.hand(it.p2).size); assertEquals(it.p1, it.turnOf())
    }
  }

  @Test fun `a square gets rid of four more cards, or costs sixteen`() {
    fun four(real: Boolean) = arrayOf(c(if (real) RED else GREEN, if (real) N4 else N9), c(BLUE, N4), c(GREEN, N4), c(RED, N4))
    val f = Fixture()
    val s = four(true)
    f.give(f.p0, *s, *junk, *junk); f.give(f.p1, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SQUARE)); f.act(f.p1, Action.Contest)
    assertEquals(3 + 16, f.hand(f.p1).size)
    repeat(4) { f.act(f.p0, Action.Choose(card = f.hand(f.p0)[0].id)) }
    assertEquals(2, f.hand(f.p0).size)
    assertTrue(f.e.phase is Phase.Turn)

    val g = Fixture()
    val x = four(false)
    g.give(g.p0, *x, *junk)
    g.ok(g.play(g.p0, *x, type = PlayType.SQUARE)); g.act(g.p1, Action.Contest)
    assertEquals(7 + 16, g.hand(g.p0).size)

    val t = Table(c(RED, N6), RED, 0, emptyList())
    val sixes = listOf(RED, BLUE, GREEN, YELLOW).map { c(it, N6) }
    fun claims(rules: GameConfig) = Rules(rules).claimsFor(sixes, t).filter { it.genuine }.map { it.claim.describe() }
    assertEquals(listOf("4 × 6"), claims(quiet))
    assertEquals(listOf("Square 4 × 6", "4 × 6"), claims(quiet { copy(square = square.copy(anyNumber = true)) }))
  }

  @Test fun `shapes cost their size squared`() {
    fun shape(n: Int) = Array(n) { c(CardColor.entries[it % 4], Rank.ofDigit(n)) }
    for (n in 4..8) {
      val f = Fixture(pile = c(RED, N1))
      val s = shape(n)
      f.give(f.p0, *s, *junk); f.give(f.p1, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SQUARE)); f.act(f.p1, Action.Contest)
      assertEquals(3 + n * n, f.hand(f.p1).size)
      assertEquals(ChoiceKind.DISCARD, (f.e.phase as Phase.Choice).kind)
    }
    val t = Table(c(RED, N1), RED, 0, emptyList())
    assertEquals(listOf("Hexagon 6 × 6", "6 × 6"), Rules(quiet).claimsFor(shape(6).toList(), t).filter { it.genuine }.map { it.claim.describe() })
    assertNotNull(Rules(quiet).claimProblem(Claim(PlayType.SQUARE, c(RED, N9), 9, false), t))
    assertNull(Rules(quiet.copy(deck = DeckRules(5))).claimProblem(Claim(PlayType.SQUARE, c(RED, N9), 9, false), t))
    assertEquals(listOf(20, 6), Square(maxDraw = 20, lightContest = true).run { listOf(cheaterDraws(6), contestorDraws(6)) })
  }

  @Test fun `by default a caught bluffer takes everything back and draws as many`() {
    val f = Fixture(GameConfig(modules = Modules(fieldEffects = quiet.modules.fieldEffects)))
    val s = arrayOf(c(GREEN, N4), c(RED, SKIP), c(BLUE, N9), c(GREEN, N1), c(GREEN, N2))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    val claim = (f.e.phase as Phase.Contest).asClaim
    assertEquals(5, f.e.rules.cheaterDrawsAtLeast(claim, f.e.table)); assertTrue(f.e.rules.cheaterDrawIsKnown(claim))
    f.act(f.p1, Action.Contest)
    assertEquals(3 + 5 + 5, f.hand(f.p0).size)
    assertTrue(f.hand(f.p0).containsAll(s.toList()))
  }

  @Test fun `poker hands earn a discard, and nobody is skipped for someone else's contest`() {
    fun run(type: PlayType, vararg s: Card) = Fixture(GameConfig(modules = Modules(fieldEffects = quiet.modules.fieldEffects)), n = 4).also { f ->
      f.give(f.p0, *s, *junk); f.give(f.p2, *junk)
      f.ok(f.play(f.p0, *s, type = type)); f.act(f.p2, Action.Contest)
    }
    run(PlayType.SAME_COLOR, c(RED, N1), c(RED, N5), c(RED, N8), c(RED, N9)).let { assertEquals(it.p1, it.turnOf()) }
    run(PlayType.STRAIGHT, c(RED, N3), c(BLUE, N4), c(RED, N5), c(RED, N6)).let {
      assertEquals(ChoiceKind.DISCARD, (it.e.phase as Phase.Choice).kind)
      it.act(it.p0, Action.Choose(card = it.hand(it.p0)[0].id))
      assertEquals(2, it.hand(it.p0).size); assertEquals(it.p1, it.turnOf())
    }
  }

  @Test fun `rules saved by an older app follow the new defaults`() {
    val old = quiet.copy(baseRules = BaseRules(startingHand = 8))
    val now = old.fromOlderApp(1).modules
    assertEquals(StackBluffing(), now.stackBluffing); assertEquals(Combos(), now.combos)
    assertEquals(8, old.fromOlderApp(1).baseRules.startingHand)
    // Version 5 had switched this off for everyone. Before that it was a choice.
    val strict = quiet { copy(stackBluffing = stackBluffing.copy(mismatchIsBluff = false)) }
    assertEquals(listOf(false, true, false), listOf(4, 5, 6).map { strict.fromOlderApp(it).modules.stackBluffing.mismatchIsBluff })
    val named = quiet { copy(fieldEffects = fieldEffects.copy(custom = listOf(Presets.byId("inverted_colors").copy(name = "Inverted Colors"), Presets.byId("swapped_colors").copy(name = "Mine")))) }
    assertEquals(listOf("Soulmates", "Mine"), named.fromOlderApp(5).modules.fieldEffects.custom.map { it.name })
    assertEquals(ReturnMode.TOP_STAYS_REST_RETURN, quiet { copy(stackBluffing = stackBluffing.copy(returnMode = ReturnMode.TOP_STAYS_REST_RETURN)) }.fromOlderApp(1).modules.stackBluffing.returnMode)
  }

  @Test fun `declining the first card of a square ends the reward`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N4), c(BLUE, N4), c(GREEN, N4), c(RED, N4))
    f.give(f.p0, *s, *junk, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SQUARE)); f.timeout()
    f.act(f.p0, Action.Choose())
    assertTrue(f.e.phase is Phase.Turn)
  }

  // ---- Combos of your own ----

  private val checkered = ComboRule("ck", "Checkered straight", minCards = 5, maxCards = 5, numbers = NumberPattern.RUN, colors = ColorPattern.ALTERNATING,
    results = listOf(EffectSpec(EffectTarget.ALL_OPPONENTS, EffectAction.DRAW, 2)), bluffDraw = 8, contestDraw = 5)
  private fun ComboRule.takes(vararg cards: Pair<CardColor?, Rank>) = matches(cards.map { c(it.first, it.second) })

  @Test fun `a checkered straight`() {
    assertTrue(checkered.takes(RED to N1, GREEN to N2, RED to N3, GREEN to N4, RED to N5))
    assertTrue("tapped in any order", checkered.takes(GREEN to N4, RED to N1, RED to N5, GREEN to N2, RED to N3))
    assertFalse("colors don't alternate", checkered.takes(RED to N1, RED to N2, GREEN to N3, GREEN to N4, RED to N5))
    assertFalse("three colors", checkered.takes(RED to N1, GREEN to N2, BLUE to N3, GREEN to N4, RED to N5))
    assertFalse("a gap", checkered.takes(RED to N1, GREEN to N2, RED to N3, GREEN to N4, RED to N6))
    assertFalse("too short", checkered.takes(RED to N1, GREEN to N2, RED to N3, GREEN to N4))
    val fixed = checkered.copy(colors = ColorPattern.SEQUENCE, colorSequence = listOf(RED, GREEN))
    assertTrue(fixed.takes(RED to N1, GREEN to N2, RED to N3, GREEN to N4, RED to N5))
    assertFalse(fixed.takes(GREEN to N1, RED to N2, GREEN to N3, RED to N4, GREEN to N5))
    assertFalse(checkered.takes(RED to N1, null to WILD, RED to N3, GREEN to N4, RED to N5))
    assertTrue(checkered.copy(wildsFit = true).takes(RED to N1, null to WILD, RED to N3, GREEN to N4, RED to N5))
  }

  @Test fun `other patterns`() {
    val three = ComboRule("x", "X")
    assertTrue(three.copy(sum = SumRule.EXACTLY, sumValue = 21).takes(RED to N9, BLUE to N9, RED to N3))
    assertFalse(three.copy(sum = SumRule.EXACTLY, sumValue = 21).takes(RED to N9, BLUE to N9, RED to N2))
    assertTrue(three.copy(numbers = NumberPattern.RUN, step = 2).takes(RED to N7, BLUE to N3, RED to N5))
    assertFalse(three.copy(numbers = NumberPattern.EVEN).takes(RED to N2, BLUE to N4, RED to SKIP))
    assertTrue(three.copy(colors = ColorPattern.DIFFERENT).takes(RED to N2, BLUE to N4, GREEN to SKIP))
    assertFalse(three.copy(colors = ColorPattern.DIFFERENT).takes(RED to N2, BLUE to N4, RED to SKIP))
    val pairs = three.copy(minCards = 4, maxCards = 4, numbers = NumberPattern.PAIRS)
    assertTrue(pairs.takes(RED to N2, BLUE to N2, RED to SKIP, BLUE to SKIP))
    assertFalse(pairs.takes(RED to N2, BLUE to N2, RED to N2, BLUE to SKIP))
    val code = three.copy(exact = listOf(CardSlot(rank = N4), CardSlot(RED), CardSlot(RED, N0)))
    assertTrue(code.takes(RED to N0, RED to N4, GREEN to N4))
    assertFalse(code.takes(RED to N0, BLUE to N1, GREEN to N4))
    assertTrue(ComboIdeas.all.all { rule -> rule.example()?.let(rule::matches) == true && rule == rule.sanitized() })
    assertNull(three.copy(kind = CardKind.ACTION, numbers = NumberPattern.RUN).example())
  }

  @Test fun `a combo of your own is played, bluffed and contested by its own rules`() {
    fun game() = Fixture(quiet { copy(customCombos = listOf(checkered)) })
    fun Fixture.stack(p: Int, vararg cards: Card) = e.submit(p, Action.Play(cards.map { it.id }, PlayType.CUSTOM, rule = "ck"), now)
    val f = game()
    val s = arrayOf(c(RED, N1), c(GREEN, N2), c(RED, N3), c(GREEN, N4), c(RED, N5))
    f.give(f.p0, *s, *junk); f.give(f.p1, *junk); f.give(f.p2, *junk)
    assertEquals("Checkered straight", f.e.rules.claimsFor(s.toList(), f.e.table).first { it.genuine }.claim.describe())
    assertTrue(f.e.rules.genuinePlays(f.hand(f.p0), f.e.table).any { it.rule == "ck" })
    f.ok(f.stack(f.p0, *s)); f.act(f.p1, Action.Contest)
    assertEquals(3 + 5 + 2, f.hand(f.p1).size); assertEquals(3 + 2, f.hand(f.p2).size)
    // The skip for big stacks is for the built-in combos.
    assertEquals(f.p1, f.turnOf())

    val g = game()
    val x = arrayOf(c(RED, N1), c(GREEN, N2), c(RED, N3), c(BLUE, N4), c(RED, N5))
    g.give(g.p0, *x, *junk)
    g.ok(g.stack(g.p0, *x)); g.act(g.p2, Action.Contest)
    assertEquals(8 + 8, g.hand(g.p0).size); assertEquals(g.p2, g.turnOf())
    assertNotNull(g.e.submit(g.p2, Action.Play(g.hand(g.p2).take(5).map { it.id }, PlayType.CUSTOM, rule = "nope"), 0))
    val rules = quiet { copy(customCombos = listOf(checkered)) }
    assertEquals(rules, ConfigJson.decode(ConfigJson.encode(rules)))
  }

  @Test fun `unchallenged bluff stands and stays secret`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N9), c(BLUE, N5))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_DIGIT))
    val seen = f.e.viewFor(f.p1, 0)
    assertEquals(2, (seen.phase as Phase.Contest).count)
    assertFalse(seen.toString().contains("id=${s[0].id},"))
    f.act(f.p1, Action.LetGo); f.act(f.p2, Action.LetGo)
    assertEquals(f.p1, f.turnOf())
    assertEquals(3, f.hand(f.p0).size)
    assertNull(f.e.viewFor(f.p1, 0).reveal)
  }

  @Test fun `return modes`() {
    fun run(mode: ReturnMode): Pair<Int, List<Card>> {
      val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(returnMode = mode, minCheaterDraw = 0)) })
      val s = arrayOf(c(GREEN, N9), c(BLUE, SKIP), c(RED, N5))
      f.give(f.p0, *s, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
      f.act(f.p1, Action.Contest)
      return f.hand(f.p0).size to f.e.pile.drop(1)
    }
    assertEquals(3 + 3 + 3, run(ReturnMode.ALL_TO_HAND).first)
    run(ReturnMode.ACTION_STAYS).let { assertEquals(3 + 2 + 3, it.first); assertEquals(SKIP, it.second.single().rank) }
    run(ReturnMode.ACTION_STAYS_BUT_DRAW).let { assertEquals(3 + 2 + 1, it.first); assertEquals(SKIP, it.second.single().rank) }
    run(ReturnMode.TOP_STAYS_REST_RETURN).let { assertEquals(3 + 2 + 3, it.first); assertEquals(N5, it.second.single().rank) }
  }

  @Test fun `cap modes`() {
    val top = c(RED, N5)
    val cards = List(5) { c(BLUE, N1) } + top
    val claim = Claim(PlayType.SAME_DIGIT, top, 6, false)
    fun rules(mode: CapMode) = Rules(quiet { copy(stackBluffing = stackBluffing.copy(capMode = mode, returnMode = ReturnMode.ALL_TO_HAND, contestPenaltyMode = ContestPenalty.STACK_SIZE)) })
    val t = Table(c(RED, N2), RED, 0, emptyList())
    fun both(mode: CapMode) = rules(mode).run { cheaterPenalty(claim, cards, 0, t) to contestorPenalty(claim, 0, t) }
    assertEquals(6 to 6, both(CapMode.UNCAPPED))
    assertEquals(4 to 4, both(CapMode.CAPPED))
    assertEquals(6 to 4, both(CapMode.GAMBLER_EXEMPT_CAP))
  }

  @Test fun `straight punishment formulas match the spec examples`() {
    val cards = listOf(c(RED, N9), c(RED, N1), c(BLUE, N3), c(RED, N6))
    val claim = Claim(PlayType.STRAIGHT, cards.last(), 4, false)
    val t = Table(c(RED, N2), RED, 0, emptyList())
    fun draws(mode: StraightPunishment) = Rules(quiet { copy(pokerHands = pokerHands.copy(straightPunishmentMode = mode)) }).cheaterPenalty(claim, cards, 0, t)
    assertEquals("Straight 3-4-5-6", claim.describe())
    assertEquals(7, draws(StraightPunishment.CLAIMED_NEXT_RANK))
    assertEquals(10, draws(StraightPunishment.NEXT_RANK_PLUS_LEN))
    assertEquals(10, draws(StraightPunishment.MAX_CARD_IN_STACK))
    assertEquals(2 * 2, draws(StraightPunishment.MISMATCH_COUNT_X_K))
    assertEquals(2, draws(StraightPunishment.HAND_DUMP_TAX))
  }

  @Test fun `poker hands with pile card and jokers`() {
    val r = Rules(quiet { copy(pokerHands = pokerHands.copy(fourOfAKind = true)) })
    val t = Table(c(RED, N3), RED, 0, emptyList())
    fun real(type: PlayType, pile: Boolean, vararg cards: Card): Boolean? {
      val claim = Claim(type, cards.last(), cards.size, pile)
      return if (r.claimProblem(claim, t) != null) null else r.isGenuine(claim, cards.toList(), t)
    }
    assertEquals(true, real(PlayType.STRAIGHT, true, c(BLUE, N4), c(GREEN, N5), c(BLUE, N6)))
    assertEquals(null, real(PlayType.STRAIGHT, true, c(BLUE, N5), c(GREEN, N6), c(BLUE, N7)))
    assertEquals(null, real(PlayType.STRAIGHT, false, c(BLUE, N4), c(GREEN, N5), c(BLUE, N6)))
    assertEquals(true, real(PlayType.STRAIGHT, true, c(null, WILD), c(GREEN, N5), c(BLUE, N6)))
    assertEquals(false, real(PlayType.STRAIGHT, true, c(BLUE, N5), c(GREEN, N5), c(BLUE, N6)))
    assertEquals(true, real(PlayType.FOUR_OF_A_KIND, true, c(BLUE, N3), c(GREEN, N3), c(BLUE, N3)))
    assertEquals(true, real(PlayType.FULL_HOUSE, false, c(BLUE, N8), c(GREEN, N8), c(RED, N1), c(BLUE, N1), c(GREEN, N1)))
    assertEquals(false, real(PlayType.FULL_HOUSE, false, c(BLUE, N8), c(GREEN, N9), c(RED, N1), c(BLUE, N1), c(GREEN, N1)))
    assertEquals(false, real(PlayType.FULL_HOUSE, true, c(BLUE, N1), c(RED, N1), c(BLUE, N1), c(GREEN, N1)))
  }

  @Test fun `jackpot is symmetric by default and swaps hands`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N7), c(BLUE, N7), c(GREEN, N7))
    val rest = junk
    f.give(f.p0, *s, *rest); f.give(f.p1, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.JACKPOT))
    f.act(f.p1, Action.Contest)
    assertEquals(3 + 7, f.hand(f.p1).size)
    assertEquals(ChoiceKind.SWAP_HANDS, (f.e.phase as Phase.Choice).kind)
    f.act(f.p0, Action.Choose(player = f.p1))
    assertEquals(rest.toList(), f.hand(f.p1).toList())
    assertEquals(10, f.hand(f.p0).size)

    val g = Fixture(quiet { copy(jackpot = jackpot.copy(symmetricOnContest = false)) })
    val r = arrayOf(c(RED, N7), c(BLUE, N7), c(GREEN, N7))
    g.give(g.p0, *r, *junk); g.give(g.p1, *junk)
    g.ok(g.play(g.p0, *r, type = PlayType.JACKPOT)); g.act(g.p1, Action.Contest)
    assertEquals(6, g.hand(g.p1).size)
  }

  @Test fun `bluffed jackpot costs seven`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N1), c(BLUE, N7), c(GREEN, N7))
    f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.JACKPOT)); f.act(f.p1, Action.Contest)
    assertEquals(6 + 7, f.hand(f.p0).size)
  }

  @Test fun `draw cards chain and the victim keeps the turn unless the toggle is on`() {
    for (skips in listOf(false, true)) {
      val f = Fixture(quiet.copy(baseRules = BaseRules(drawSkipsTurn = skips)))
      val a = c(RED, DRAW2); val b = c(BLUE, DRAW2)
      f.give(f.p0, a, *junk); f.give(f.p1, b, *junk); f.give(f.p2, *junk)
      f.ok(f.play(f.p0, a)); f.ok(f.play(f.p1, b))
      assertEquals(4, f.e.pendingDraw)
      f.act(f.p2, Action.Draw)
      assertEquals(7, f.hand(f.p2).size)
      assertEquals(0, f.e.pendingDraw)
      assertEquals(if (skips) f.p0 else f.p2, f.turnOf())
    }
  }

  @Test fun `plus two cannot answer plus four by default`() {
    val f = Fixture()
    val a = c(null, WILD4); val b = c(GREEN, DRAW2)
    f.give(f.p0, a, *junk); f.give(f.p1, b, *junk)
    f.ok(f.play(f.p0, a, color = GREEN))
    assertNotNull(f.play(f.p1, b))
  }

  @Test fun `contested draw stacks`() {
    fun run(real: Boolean): Fixture {
      val f = Fixture()
      val s = arrayOf(c(BLUE, if (real) DRAW2 else N9), c(RED, DRAW2))
      f.give(f.p0, *s, *junk); f.give(f.p1, *junk)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_ACTION))
      f.act(f.p1, Action.Contest)
      assertEquals(0, f.e.pendingDraw)
      return f
    }
    run(true).let { assertEquals(3 + 4, it.hand(it.p1).size) }
    // Two claimed +2 cards make a pool of 4, doubled. The real +2 stays on the pile, the 9 returns.
    run(false).let { assertEquals(3 + 1 + 8, it.hand(it.p0).size) }
  }

  @Test fun `cannot win on a caught bluff, but can on a real or unchallenged stack`() {
    fun run(real: Boolean, contest: Boolean): Fixture {
      val f = Fixture()
      val s = arrayOf(c(if (real) RED else GREEN, N9), c(RED, N5))
      f.give(f.p0, *s)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
      assertTrue(f.e.phase is Phase.Contest)
      if (contest) f.act(f.p1, Action.Contest) else f.timeout()
      return f
    }
    assertEquals(run(true, true).p0, (run(true, true).e.phase as Phase.Over).winner)
    assertTrue(run(false, false).e.phase is Phase.Over)
    run(false, true).let { assertTrue(it.e.phase is Phase.Turn); assertEquals(4, it.hand(it.p0).size) }
  }

  @Test fun `caught final all-action bluff still cannot win when no draw is owed`() {
    val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(returnMode = ReturnMode.ACTION_STAYS, minCheaterDraw = 0),
      fieldEffects = fieldEffects.copy(custom = listOf(FieldEffect("z", "Z", overrides = Overrides(penaltyCap = 0))), active = listOf("z"))) })
    val s = arrayOf(c(GREEN, REVERSE), c(RED, SKIP))
    f.give(f.p0, *s)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR)); f.act(f.p1, Action.Contest)
    assertEquals(s.toList(), f.hand(f.p0).toList())
    assertEquals(N2, f.e.pile.last().rank)
    assertTrue(f.e.phase is Phase.Turn)
  }

  private fun toIchi(config: GameConfig = quiet, last: Card = c(BLUE, N9)): Fixture {
    val f = Fixture(config)
    val a = c(RED, N8)
    f.give(f.p0, a, last); f.give(f.p1, *junk); f.give(f.p2, *junk)
    f.ok(f.play(f.p0, a))
    assertEquals(f.p0, (f.e.phase as Phase.Ichi).player)
    return f
  }

  @Test fun `calling Ichi first makes everyone else draw, once`() {
    val f = toIchi()
    f.act(f.p0, Action.CallIchi)
    assertEquals(5, f.hand(f.p1).size); assertEquals(5, f.hand(f.p2).size); assertEquals(1, f.hand(f.p0).size)
    assertEquals(f.p1, f.turnOf())
    assertNotNull(f.e.submit(f.p0, Action.CallIchi, 0))
  }

  @Test fun `nobody calling Ichi has no effect`() {
    val f = toIchi(); f.timeout()
    assertEquals(3, f.hand(f.p1).size); assertEquals(f.p1, f.turnOf())
  }

  @Test fun `guess challenge outcomes`() {
    fun run(card: Card, vararg g: Action.Guess): Fixture {
      val f = toIchi(last = card)
      f.act(f.p1, Action.CallIchi)
      f.act(f.p1, g[0]); f.act(f.p2, g.last())
      return f
    }
    run(c(BLUE, N9), Action.Guess(BLUE, N9)).let {
      assertEquals(3, it.hand(it.p0).size); assertEquals(f1(it), it.turnOf()); assertTrue(it.e.viewFor(0, 0).player(it.p0).willSkip) }
    run(c(BLUE, N9), Action.Guess(BLUE, N1)).let { assertEquals(2, it.hand(it.p0).size); assertFalse(it.e.viewFor(0, 0).player(it.p0).willSkip) }
    run(c(BLUE, N9), Action.Guess(RED, N1)).let { assertEquals(1, it.hand(it.p0).size); assertEquals(it.p0, it.turnOf()); assertNull(it.e.viewFor(0, 0).reveal) }
    run(c(null, WILD), Action.Guess(null)).let { assertEquals(3, it.hand(it.p0).size) }
    run(c(BLUE, SKIP), Action.Guess(null)).let { assertEquals(1, it.hand(it.p0).size) }
    // A tie goes to the caller.
    run(c(BLUE, N9), Action.Guess(BLUE, N9), Action.Guess(RED, N1)).let { assertEquals(3, it.hand(it.p0).size) }
    toIchi().let { it.act(it.p1, Action.CallIchi); it.timeout(); assertEquals(it.p0, it.turnOf()) }
  }
  private fun f1(f: Fixture) = f.p1

  @Test fun `skip, reverse and same-action stacks`() {
    val f = Fixture(n = 4)
    val a = c(RED, SKIP); f.give(f.p0, a, *junk)
    f.ok(f.play(f.p0, a)); assertEquals(f.p2, f.turnOf())
    val g = Fixture(n = 4)
    val b = c(RED, REVERSE); g.give(g.p0, b, *junk)
    g.ok(g.play(g.p0, b)); assertEquals((g.p0 + 3) % 4, g.turnOf())
    val h = Fixture(n = 4)
    val s = arrayOf(c(BLUE, SKIP), c(RED, SKIP)); h.give(h.p0, *s, *junk)
    h.ok(h.play(h.p0, *s, type = PlayType.SAME_ACTION)); h.timeout(); assertEquals((h.p0 + 3) % 4, h.turnOf())
    val d = Fixture(n = 2)
    val r = c(RED, REVERSE); d.give(d.p0, r, *junk)
    d.ok(d.play(d.p0, r)); assertEquals(d.p0, d.turnOf())
  }

  @Test fun `field effects`() {
    Fixture(with("red_inferno")).let { f -> val a = c(RED, N8); f.give(f.p0, a, *junk); f.give(f.p1, *junk); f.ok(f.play(f.p0, a)); assertEquals(4, f.hand(f.p1).size) }
    Fixture(with("tax_zone")).let { f -> val a = c(RED, SKIP); f.give(f.p0, a, *junk); f.ok(f.play(f.p0, a)); assertEquals(4, f.hand(f.p0).size) }
    Fixture(with("skip_ahead")).let { f -> val a = c(RED, SKIP); f.give(f.p0, a, *junk); f.ok(f.play(f.p0, a)); assertEquals(f.p0, f.turnOf()) }
    Fixture(with("inverted_colors")).let { f -> val a = c(BLUE, N8); f.give(f.p0, a, *junk); f.ok(f.play(f.p0, a)) }
    Fixture(with("shadow_realm")).let { f -> val s = arrayOf(c(GREEN, N8), c(RED, N3)); f.give(f.p0, *s, *junk); f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR)); assertEquals(f.p1, f.turnOf()) }
    Fixture(with("flat_caps")).let { f -> val s = arrayOf(c(GREEN, N8), c(RED, N7), c(BLUE, N7)); f.give(f.p0, *s, *junk); f.ok(f.play(f.p0, *s, type = PlayType.JACKPOT)); f.act(f.p1, Action.Contest); assertEquals(8, f.hand(f.p0).size) }
    Fixture(with("open_hand")).let { f -> f.give(f.p1, *junk); assertEquals(N8, f.e.viewFor(f.p0, 0).player(f.p1).revealed!!.rank) }
    Fixture(with("silence_zone")).let { f -> val s = arrayOf(c(GREEN, N8), c(RED, N3)); f.give(f.p0, *s, *junk); f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR)); assertNotNull(f.e.submit(f.p2, Action.Contest, 0)); f.act(f.p1, Action.Contest) }
    Fixture(with("combo_surge")).let { f ->
      val s = arrayOf(c(BLUE, N8), c(RED, N8), c(GREEN, N8)); val k = junk; f.give(f.p0, *s, *k)
      f.ok(f.play(f.p0, *s, type = PlayType.SAME_DIGIT)); f.timeout()
      f.act(f.p0, Action.Choose(card = k[0].id)); assertEquals(2, f.hand(f.p0).size)
    }
  }

  @Test fun `an effect fades after its turns`() {
    val f = Fixture(quiet { copy(fieldEffects = fieldEffects.copy(active = listOf("open_hand"), custom = listOf(Presets.byId("open_hand").copy(duration = EffectDuration(DurationMode.TURNS, 3))))) })
    repeat(3) {
      assertEquals(1, f.e.viewFor(0, 0).effects.size)
      f.act(f.turnOf(), Action.Draw); f.act(f.turnOf(), Action.Pass)
    }
    assertEquals(0, f.e.viewFor(0, 0).effects.size)
  }

  @Test fun `timeouts, sudden death and blitz`() {
    val f = Fixture(quiet.copy(timers = Timers(suddenDeath = true, speedBlitz = true)), n = 2)
    val before = f.hand(f.p0).size
    repeat(4) { f.timeout() }
    assertEquals(before + 2 + 2, f.hand(f.p0).size)
    repeat(6) { f.timeout() }
    assertEquals(7_000L, f.e.viewFor(0, f.now).totalMs)
    repeat(20) { f.timeout() }
    assertEquals(4_000L, f.e.viewFor(0, f.now).totalMs)
  }

  @Test fun `random valid play on timeout`() {
    val f = Fixture(quiet.copy(timers = Timers(timeoutAction = TimeoutAction.AUTO_PLAY_RANDOM_VALID)))
    f.give(f.p0, c(RED, N8), *junk); f.timeout()
    assertEquals(3, f.hand(f.p0).size)
  }

  @Test fun `empty deck reshuffles all but the top card, then draws run short`() {
    val f = Fixture()
    f.e.drawPile.clear(); f.e.pile.clear(); val top = c(RED, N1)
    f.e.pile += listOf(c(BLUE, N1), top)
    val n = f.hand(f.p0).size
    f.act(f.p0, Action.Draw)
    assertEquals(n + 1, f.hand(f.p0).size); assertEquals(listOf(top), f.e.pile.toList())
    f.act(f.p0, Action.Pass)
    f.act(f.p1, Action.Draw)
    f.act(f.p1, Action.Pass)
  }

  @Test fun `bluffing off makes stacks open and honest`() {
    val f = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(enabled = false)) })
    val s = arrayOf(c(GREEN, N9), c(RED, N5))
    f.give(f.p0, *s, *junk)
    assertNotNull(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
  }

  @Test fun `play after draw modes`() {
    fun run(mode: PlayAfterDraw) = Fixture(quiet.copy(baseRules = BaseRules(playAfterDraw = mode))).also { f ->
      f.give(f.p0, c(RED, N4), *junk); f.e.drawPile += c(RED, N6); f.act(f.p0, Action.Draw) }
    run(PlayAfterDraw.NONE).let { assertEquals(it.p1, it.turnOf()) }
    run(PlayAfterDraw.ANY_CARD).let { it.ok(it.play(it.p0, it.hand(it.p0)[0])) }
    run(PlayAfterDraw.DRAWN_CARD).let {
      assertNotNull(it.play(it.p0, it.hand(it.p0)[0]))
      assertNull((it.e.viewFor(it.p1, 0).phase as Phase.Turn).mustUse)
      it.ok(it.play(it.p0, it.hand(it.p0).last())) }
  }

  @Test fun `which card must connect`() {
    val t = Table(c(RED, N2), RED, 0, emptyList())
    fun real(mode: StackConnect, vararg cards: Card): Boolean? = Rules(quiet { copy(stackBluffing = stackBluffing.copy(connect = mode)) }).run {
      val claim = Claim(PlayType.SAME_DIGIT, cards.last(), cards.size, false)
      if (claimProblem(claim, t) != null) null else isGenuine(claim, cards.toList(), t) }
    val r = c(RED, N5); val b = c(BLUE, N5)
    assertEquals(listOf(true, true), listOf(real(StackConnect.ANY_CARD, r, b), real(StackConnect.ANY_CARD, b, r)))
    assertEquals(listOf(null, true), listOf(real(StackConnect.VISIBLE_CARD, r, b), real(StackConnect.VISIBLE_CARD, b, r)))
    assertEquals(listOf(true, false), listOf(real(StackConnect.BOTTOM_CARD, r, b), real(StackConnect.BOTTOM_CARD, b, r)))
  }

  @Test fun `same action can count once, and actions left behind can bite`() {
    val f = Fixture(quiet { copy(combos = combos.copy(sameActionMultiplies = false, bigComboReward = false)) })
    val s = arrayOf(c(BLUE, DRAW2), c(RED, DRAW2)); f.give(f.p0, *s, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_ACTION)); f.timeout()
    assertEquals(2, f.e.pendingDraw)
    val g = Fixture(quiet { copy(stackBluffing = stackBluffing.copy(caughtActionsTakeEffect = true, catchReward = CatchReward.NONE)) })
    val x = arrayOf(c(GREEN, SKIP), c(RED, N5)); g.give(g.p0, *x, *junk)
    g.ok(g.play(g.p0, *x, type = PlayType.SAME_COLOR)); g.act(g.p1, Action.Contest)
    assertEquals(g.p2, g.turnOf())
  }

  @Test fun `optional penalties`() {
    fun jackpot(real: Boolean, f: Modules.() -> Modules) = Fixture(quiet(f)).also {
      val s = arrayOf(c(if (real) RED else GREEN, if (real) N7 else N1), c(BLUE, N7), c(RED, N7)); it.give(it.p0, *s, *junk); it.give(it.p1, *junk)
      it.ok(it.play(it.p0, *s, type = PlayType.JACKPOT)); it.act(it.p1, Action.Contest) }
    for (real in listOf(true, false)) jackpot(real) { copy(jackpot = jackpot.copy(bothDrawOnContest = true)) }.let {
      assertEquals(10, it.hand(it.p1).size); assertEquals(if (real) 10 else 13, it.hand(it.p0).size) }
    jackpot(false) { copy(stackBluffing = stackBluffing.copy(capComboPenalties = true)) }.let { assertEquals(6 + 4, it.hand(it.p0).size) }
    val f = Fixture(quiet.copy(baseRules = BaseRules(contestorPoolBonus = 1)))
    val s = arrayOf(c(BLUE, DRAW2), c(RED, DRAW2)); f.give(f.p0, *s, *junk); f.give(f.p1, *junk)
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_ACTION)); f.act(f.p1, Action.Contest)
    assertEquals(3 + 5, f.hand(f.p1).size)
  }

  @Test fun `guess variants`() {
    toIchi(quiet { copy(ichi = ichi.copy(guessMode = GuessMode.CALLER_ONLY)) }).let {
      it.act(it.p1, Action.CallIchi); assertNotNull(it.e.submit(it.p2, Action.Guess(null), 0))
      it.act(it.p1, Action.Guess(BLUE, N9)); assertEquals(3, it.hand(it.p0).size) }
    for ((guess, size) in listOf(Action.Guess(null) to 3, Action.Guess(BLUE, N1) to 1)) toIchi(quiet { copy(ichi = ichi.copy(coloredActionsAreAction = true, guessMode = GuessMode.CALLER_ONLY)) }, c(BLUE, SKIP)).let {
      it.act(it.p1, Action.CallIchi); it.act(it.p1, guess); assertEquals(size, it.hand(it.p0).size) }
  }

  @Test fun `swapped colors, quiet ending, capped draws, and edited built-ins`() {
    Fixture(with("swapped_colors")).let { f -> val r = c(RED, N8); val b = c(BLUE, N8); f.give(f.p0, r, b, *junk); assertNotNull(f.play(f.p0, r)); f.ok(f.play(f.p0, b)) }
    Fixture(with("quiet_ending")).let { f -> val a = c(RED, N8); f.give(f.p0, a, c(BLUE, N9)); f.ok(f.play(f.p0, a)); assertEquals(f.p1, f.turnOf()) }
    val edited = Presets.all.first { it.id == "flat_caps" }.copy(name = "Mine", overrides = Overrides(penaltyCap = 2, capLimitsDrawStacks = true))
    val config = quiet { copy(fieldEffects = fieldEffects.copy(active = listOf("flat_caps"), custom = listOf(edited))) }
    assertEquals(Presets.all.size, config.modules.fieldEffects.catalogue.size)
    Fixture(config).let { f -> val a = c(null, WILD4); f.give(f.p0, a, *junk); f.give(f.p1, *junk); f.ok(f.play(f.p0, a, color = RED)); f.act(f.p1, Action.Draw); assertEquals(5, f.hand(f.p1).size) }
  }

  @Test fun `late taps are refused`() {
    val f = Fixture()
    assertEquals("Too late", f.e.submit(f.p0, Action.Draw, 0, forPhase = f.e.phaseId - 1))
  }

  @Test fun `spec sample config loads as written and round-trips`() {
    val sample = """{"game_config":{"base_rules":{"draw_stacking":true,"draw_skips_turn":false,"punishment_multiplier_on_stack":2},
      "timers":{"enabled":true,"turn_seconds":15,"contest_window_seconds":5,"ichi_window_seconds":3,"timeout_action":"auto_draw_and_pass"},
      "modules":{"stack_bluffing":{"enabled":true,"return_mode":"action_stays_but_draw","draw_cap":4,"contest_penalty_mode":"same_as_draw_or_fixed","fixed_contest_draw":2},
      "passive_effects":{"enabled":true,"max_active_terrains":1,"allow_stacking_passives":true,"active_passives":["red_inferno","silence_zone"]}}}}"""
    assertEquals(GameConfig(modules = Modules(stackBluffing = StackBluffing(returnMode = ReturnMode.ACTION_STAYS_BUT_DRAW), fieldEffects = FieldEffects(active = listOf("red_inferno", "silence_zone")))), ConfigJson.decode(sample))
    val custom = GameConfig(modules = Modules(fieldEffects = FieldEffects(custom = Presets.all)))
    assertEquals(custom, ConfigJson.decode(ConfigJson.encode(custom)))
    val inferno = """{"game_config":{"modules":{"passive_effects":{"custom_passives":[{"id":"red_inferno","name":"Red Inferno","type":"terrain",
      "duration":{"mode":"turns","value":5},"trigger_hook":"onCardPlayed","condition":{"card_color":"red"},"effect":{"target":"next_player","action":"draw","value":1},"overrides":{}}]}}}}"""
    assertEquals(Presets.all.first().copy(description = ""), ConfigJson.decode(inferno).modules.fieldEffects.custom.single())
    assertThrows(IllegalArgumentException::class.java) { ConfigJson.decode("{oops") }
  }

  // ---- Happenings, which drive the animations ----

  private fun Fixture.lastSeq() = e.viewFor(0, now).happenings.lastOrNull()?.seq ?: 0
  private fun Fixture.told(since: Int) = e.viewFor(0, now).happenings.filter { it.seq > since }.map { it.what }

  @Test fun `a caught bluff is told in the order it should be shown`() {
    val f = Fixture()
    val s = arrayOf(c(RED, N4), c(BLUE, N9), c(RED, N6))
    f.give(f.p0, *s, *junk)
    val from = f.lastSeq()
    f.ok(f.play(f.p0, *s, type = PlayType.SAME_COLOR))
    f.act(f.p1, Action.Contest)
    val told = f.told(from)
    assertEquals(listOf(What.Played(f.p0, s[2], 3, true), What.Revealed(f.p1, f.p0, true, s.toList()), What.TookBack(f.p0, 3, 0)), told.take(3))
    assertTrue(told[3].let { it is What.Drew && it.player == f.p0 && it.penalty })
  }

  @Test fun `skips, reverses and draw stacks are told`() {
    val f = Fixture()
    val skip = c(RED, SKIP); val reverse = c(RED, REVERSE); val two = c(RED, DRAW2)
    f.give(f.p0, skip, *junk); f.give(f.p2, reverse, *junk); f.give(f.p1, two, *junk)
    var from = f.lastSeq()
    f.ok(f.play(f.p0, skip)); assertEquals(listOf(What.Played(f.p0, skip, 1, false), What.Skipped(f.p1)), f.told(from))
    from = f.lastSeq()
    f.ok(f.play(f.p2, reverse)); assertEquals(listOf(What.Played(f.p2, reverse, 1, false), What.Reversed(-1)), f.told(from))
    from = f.lastSeq()
    f.ok(f.play(f.p1, two)); assertEquals(listOf(What.Played(f.p1, two, 1, false), What.PoolGrew(2, 2)), f.told(from))
    from = f.lastSeq()
    f.act(f.p0, Action.Draw); assertEquals(listOf(What.Drew(f.p0, 2, true)), f.told(from))
  }

  @Test fun `happenings never tell who drew which card`() {
    val f = Fixture()
    f.act(f.p0, Action.Draw)
    val views = f.e.players.map { f.e.viewFor(it.id, 0).happenings }
    assertEquals(1, views.distinct().size)
    assertEquals(What.Drew(f.p0, 1, false), views[0].last().what)
  }
}
