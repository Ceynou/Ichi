package com.ichi.core

import kotlin.random.Random

data class Seat(val id: Int, val name: String, val isBot: Boolean)

/**
 * Host-side state machine. It holds no clock and no threads: callers pass the current time to [submit] and [tick], and
 * send [viewFor] to each player after every change.
 */
class GameEngine(config: GameConfig, seats: List<Seat>, private val rng: Random, now: Long) {
  val config = config.sanitized()
  val rules = Rules(this.config)
  private val m = this.config.modules

  internal class Player(val id: Int, var name: String, var isBot: Boolean) {
    val hand = mutableListOf<Card>()
    var skipTurns = 0
    var timeouts = 0
    /** One Ichi window per arrival at 1 card. */
    var ichiSpent = false
    /** Set once the hand is empty. */
    var place: Int? = null
    /** Counts up with everyone who goes out. */
    var outAt: Int? = null
    /** Was seen with the Totem. */
    var doomed = false
    val playing get() = place == null && outAt == null
    val totem get() = hand.firstOrNull { it.rank == Rank.TOTEM }
  }

  private class PlayedStack(val owner: Player, val cards: List<Card>, val claim: Claim, val color: CardColor?)
  private class Active(val effect: FieldEffect, val endsAtTurn: Int?)

  /** What happens once every prompt and Ichi window from the current play is done. */
  private class TurnEnd(var skips: Int = 0, var again: Boolean = false, /** Takes the turn, whoever was next. */ var to: Player? = null)

  internal val players = seats.map { Player(it.id, it.name, it.isBot) }
  internal val drawPile = ArrayDeque<Card>()
  internal val pile = mutableListOf<Card>()
  internal var activeColor = CardColor.RED
  internal var pendingDraw = 0
  private var direction = 1
  private var current = 0
  private var turn = 0
  private val effects = mutableListOf<Active>()
  private val inPlay get() = players.filter { it.playing }

  var phase: Phase = Phase.Turn(seats.first().id)
    private set
  var phaseId = 0
    private set
  /** When the current phase times out, or null if it waits forever. */
  var deadline: Long? = null
    private set
  private var phaseMs: Long? = null

  private var stack: PlayedStack? = null
  /** Null while a turn-start effect resolves: the turn then resumes instead of ending. */
  private var turnEnd: TurnEnd? = null
  private var bonusTurn: Player? = null
  private val prompts = ArrayDeque<Pair<Player, ChoiceKind>>()
  private val votes = LinkedHashMap<Int, Action.Guess>()
  private val log = ArrayDeque<LogEntry>()
  private var logSeq = 0
  private val happenings = ArrayDeque<Happening>()
  private var happeningSeq = 0
  private var reveal: Reveal? = null
  val revealSeq get() = reveal?.seq ?: 0
  private var clock = now
  /** Decks shuffled in so far. */
  internal var decks = 1
  private var nextId = this.config.deck.size

  init {
    require(seats.size in 2..MAX_PLAYERS) { "Ichi needs 2 to $MAX_PLAYERS players" }
    require(seats.map { it.id }.distinct().size == seats.size)
    drawPile.addAll(Deck.build(rng, this.config.deck))
    repeat(this.config.baseRules.startingHand) { players.forEach { it.hand += drawPile.removeLast() } }
    val first = drawPile.indexOfLast { it.rank.isNumber }
    pile += drawPile.removeAt(first)
    activeColor = pile.last().color!!
    if (m.fieldEffects.enabled) m.fieldEffects.active.distinct().mapNotNull(m.fieldEffects::find).forEach { e ->
      val slotFree = e.type == FieldType.SIDE || effects.count { it.effect.type == FieldType.MAIN } < m.fieldEffects.maxActive
      if (slotFree && (m.fieldEffects.allowStacking || effects.isEmpty())) activate(e)
    }
    current = rng.nextInt(players.size)
    say("${players[current].name} starts", LogKind.INFO)
    beginTurn()
  }

  val table get() = Table(pile.last(), activeColor, pendingDraw, effects.map { it.effect.overrides }, config.deck.palette, decks)

  // ---- Input ----

  /** Applies [action], or returns why it isn't allowed. [forPhase] guards against taps that arrive after the phase changed. */
  fun submit(playerId: Int, action: Action, now: Long, forPhase: Int? = null): String? {
    clock = now
    if (forPhase != null && forPhase != phaseId) return "Too late"
    val p = players.firstOrNull { it.id == playerId } ?: return "Not in this game"
    if (!p.playing) return "You're only watching now"
    val ph = phase
    return when (action) {
      is Action.Play -> onTurn(p) { play(p, action) }
      Action.Draw -> onTurn(p) { drawForTurn(p, ph as Phase.Turn) }
      Action.Pass -> onTurn(p) { if ((ph as Phase.Turn).hasDrawn) null.also { p.timeouts = 0; finish(TurnEnd()) } else "Draw before you pass" }
      Action.Contest -> when {
        ph !is Phase.Contest -> "Nothing to contest"
        p.id !in ph.waitingFor -> "You can't contest this stack"
        else -> null.also { contest(p) }
      }
      Action.LetGo -> letGo(p, ph)
      Action.CallIchi -> if (ph is Phase.Ichi && p.id in ph.waitingFor) null.also { callIchi(p, ph) } else "No Ichi to call"
      is Action.Guess -> guess(p, ph, action)
      is Action.Choose -> choose(p, ph, action)
    }
  }

  /** Runs the timeout of the current phase if it is due. Returns whether anything changed. */
  fun tick(now: Long): Boolean {
    clock = now
    if (now < (deadline ?: return false)) return false
    when (val ph = phase) {
      is Phase.Turn -> turnTimeout(player(ph.player), ph)
      is Phase.Contest -> settle(null)
      is Phase.Ichi -> resolve()
      is Phase.Guess -> resolveGuess(ph)
      is Phase.Choice -> { endPrompt(all = true); resolve() }
      is Phase.Over -> return false
    }
    return true
  }

  /** Hands a seat to a bot, or back to its player. */
  fun setBot(playerId: Int, isBot: Boolean) {
    val p = player(playerId)
    if (p.isBot == isBot) return
    p.isBot = isBot
    say(if (isBot) "${p.name} left; a bot takes over" else "${p.name} is back", LogKind.INFO)
  }

  // ---- Turns ----

  private fun onTurn(p: Player, block: () -> String?): String? =
    if ((phase as? Phase.Turn)?.player == p.id) block() else "It's not your turn"

  private fun play(p: Player, a: Action.Play): String? {
    if (a.cards.isEmpty() || a.cards.distinct().size != a.cards.size) return "Pick your cards"
    val cards = a.cards.map { id -> p.hand.firstOrNull { it.id == id } ?: return "You don't hold that card" }
    (phase as Phase.Turn).mustUse?.let { if (it !in a.cards) return "Only the card you drew can be played now" }
    if (a.type == PlayType.SINGLE && cards.singleOrNull()?.rank == Rank.TOTEM && pendingDraw == 0) {
      say("${p.name} shows the Totem", LogKind.PLAY)
      p.doomed = true
      finish(TurnEnd())
      return null
    }
    val claim = Claim(a.type, cards.last(), cards.size, a.usePile, rules.combos.firstOrNull { it.id == a.rule }.takeIf { a.type == PlayType.CUSTOM })
    (rules.claimProblem(claim, table) ?: rules.pileProblem(claim, cards, table))?.let { return it }
    val wildTop = claim.top.rank.isWild
    if (wildTop && a.color == null) return "Pick a color"
    if (cards.size > 1 && !m.stackBluffing.enabled && !rules.isGenuine(claim, cards, table)) return "Bluffing is off, and this isn't a ${(claim.rule?.name ?: claim.type.label).lowercase()}"

    p.timeouts = 0
    p.hand.removeAll(cards)
    stack = PlayedStack(p, cards, claim, a.color.takeIf { wildTop })
    if (cards.size == 1) {
      val picked = if (wildTop) ", picks ${a.color!!.name.lowercase()}" else ""
      say("${p.name} plays ${claim.describe()}$picked", LogKind.PLAY)
      // If only wrong cards could be contested, that would give them away. Everyone knows that a wild always goes.
      val open = if (rules.anythingGoes && !(wildTop && pendingDraw == 0)) contestors(p) else emptyList()
      note(What.Played(p.id, claim.top, 1, waits = open.isNotEmpty()))
      if (open.isEmpty()) settle(null) else await(p, claim, open)
      return null
    }
    say("${p.name} stacks ${cards.size} cards: ${claim.describe()}", LogKind.PLAY)
    val open = contestors(p)
    note(What.Played(p.id, claim.top, cards.size, waits = open.isNotEmpty()))
    if (open.isEmpty()) settle(null) else await(p, claim, open)
    return null
  }

  /** Who may contest what [p] plays. */
  private fun contestors(p: Player): List<Int> = when {
    !m.stackBluffing.enabled || table.contestsDisabled -> emptyList()
    table.onlyNextContests -> listOf(nextAfter(p).id)
    else -> inPlay.filter { it !== p }.map { it.id }
  }

  private fun await(p: Player, claim: Claim, open: List<Int>) =
    enter(Phase.Contest(p.id, claim.top, claim.count, claim.type, claim.describe(), open, claim.usePile, claim.rule), config.timers.contestWindowSeconds)

  private fun drawForTurn(p: Player, ph: Phase.Turn): String? {
    if (ph.hasDrawn && pendingDraw == 0) return "You already drew"
    p.timeouts = 0
    if (pendingDraw > 0) {
      takePool(p)
      if (config.baseRules.drawSkipsTurn || !staysAfterDrawing(p)) finish(TurnEnd()) else enter(Phase.Turn(p.id), turnSeconds())
    } else {
      val got = draw(p, config.baseRules.drawCount, "")
      fire(Hook.ON_DRAW, p, null, null, false)
      if (!staysAfterDrawing(p)) {
        finish(TurnEnd())
        return null
      }
      when (config.baseRules.playAfterDraw) {
        PlayAfterDraw.ANY_CARD -> enter(Phase.Turn(p.id, hasDrawn = true), turnSeconds())
        PlayAfterDraw.DRAWN_CARD -> enter(Phase.Turn(p.id, hasDrawn = true, mustUse = got.lastOrNull()?.id), turnSeconds())
        PlayAfterDraw.NONE -> finish(TurnEnd())
      }
    }
    return null
  }

  /** Whether [p] still has a turn after drawing in the middle of it. Too many cards can end it. */
  private fun staysAfterDrawing(p: Player): Boolean {
    val skips = p.skipTurns
    reckon()
    if (p.playing && p.skipTurns > skips) {
      // The turn to lose is this one.
      p.skipTurns = skips
      return false
    }
    return p.playing && inPlay.size > 1
  }

  private fun takePool(p: Player) {
    val n = table.victimDraws
    pendingDraw = 0
    draw(p, n, "from the draw stack")
  }

  private fun turnTimeout(p: Player, ph: Phase.Turn) {
    val strikes = p.timeouts + 1
    say("${p.name} ran out of time", LogKind.INFO)
    note(What.TimedOut(p.id))
    if (config.timers.timeoutAction == TimeoutAction.AUTO_PLAY_RANDOM_VALID) {
      val pick = rules.genuinePlays(p.hand, table).filter { it.type == PlayType.SINGLE && (ph.mustUse == null || ph.mustUse in it.cards) }.randomOrNull(rng)
      if (pick != null) {
        penaliseStrikes(p, strikes)
        val carried = p.timeouts
        play(p, pick)
        p.timeouts = carried
        return
      }
    }
    if (pendingDraw > 0) takePool(p) else if (!ph.hasDrawn) draw(p, config.baseRules.drawCount, "")
    penaliseStrikes(p, strikes)
    finish(TurnEnd())
  }

  private fun penaliseStrikes(p: Player, strikes: Int) {
    p.timeouts = strikes
    if (config.timers.suddenDeath && strikes >= 2) {
      p.timeouts = 0
      draw(p, config.timers.suddenDeathDraw, "for Sudden Death")
    }
  }

  private fun turnSeconds(): Int {
    val t = config.timers
    val halvings = if (t.speedBlitz) (turn - 1).coerceAtLeast(0) / players.size / t.blitzEveryRounds else 0
    val usual = maxOf(minOf(4, t.turnSeconds), t.turnSeconds shr halvings.coerceAtMost(10))
    return (usual * table.turnTimePercent / 100).coerceIn(minOf(3, usual), 300)
  }

  // ---- Stacks and contests ----

  private fun letGo(p: Player, ph: Phase): String? {
    when (ph) {
      is Phase.Contest -> {
        if (p.id !in ph.waitingFor) return "You can't contest this stack"
        phase = ph.copy(waitingFor = ph.waitingFor - p.id)
        if (ph.waitingFor.size == 1) settle(null)
      }
      is Phase.Ichi -> {
        if (p.id !in ph.waitingFor) return "Nothing to let go"
        phase = ph.copy(waitingFor = ph.waitingFor - p.id)
        if (ph.waitingFor.size == 1) resolve()
      }
      else -> return "Nothing to let go"
    }
    return null
  }

  private fun poolOf(s: PlayedStack) = rules.poolOf(s.claim, pendingDraw)

  private fun contest(by: Player) {
    val s = stack!!
    val t = table
    val pool = poolOf(s)
    if (s.cards.any { it.rank == Rank.TOTEM }) s.owner.doomed = true
    if (rules.isGenuine(s.claim, s.cards, t)) {
      val n = rules.contestorPenalty(s.claim, pool, t)
      show(if (s.cards.size == 1) "It was allowed" else "It was real", "${by.name} contested ${s.owner.name}'s ${s.claim.describe()} and draws $n", s.cards, true)
      say("${by.name} contests, but it was ${if (s.cards.size == 1) "allowed" else "real"}", LogKind.CONTEST)
      note(What.Revealed(by.id, s.owner.id, caught = false, s.cards))
      draw(by, n, "for a wrong contest")
      if (bothDraw(s.claim) && s.owner.hand.isNotEmpty()) draw(s.owner, rules.cheaterPenalty(s.claim, s.cards, 0, t), "for the ${if (s.claim.type == PlayType.SQUARE) Square.nameOf(s.cards.size).lowercase() else "jackpot"}")
      fire(Hook.ON_WRONG_CONTEST, by, s, null, survivedContest = false)
      settle(by)
    } else {
      val n = rules.cheaterPenalty(s.claim, s.cards, pool, t)
      if (rules.visibleLie(s.claim, t) != null) {
        show("Not allowed", "${by.name} noticed that ${s.owner.name}'s ${s.claim.describe()} doesn't go on ${if (t.pendingDraw > 0) "a draw stack" else t.pileTop}. ${s.owner.name} draws $n", s.cards, false)
        say("${by.name} contests: ${s.owner.name}'s ${s.claim.describe()} wasn't allowed", LogKind.CONTEST)
      } else if (rules.matchesType(s.claim, s.cards, t)) {
        show("Doesn't match the pile", "${s.claim.describe()} is right, but ${s.owner.name} had nothing that matches ${t.matchText}. ${s.owner.name} draws $n", s.cards, false)
        say("${by.name} contests: ${s.owner.name}'s stack doesn't match the pile", LogKind.CONTEST)
      } else {
        show("Caught bluffing", "${by.name} caught ${s.owner.name}'s ${s.claim.describe()}. ${s.owner.name} draws $n", s.cards, false)
        say("${by.name} contests and catches ${s.owner.name} bluffing", LogKind.CONTEST)
      }
      note(What.Revealed(by.id, s.owner.id, caught = true, s.cards))
      if (bothDraw(s.claim)) draw(by, rules.contestorPenalty(s.claim, 0, t), "for the ${if (s.claim.type == PlayType.SQUARE) Square.nameOf(s.cards.size).lowercase() else "jackpot"}")
      caught(s, n, by)
    }
  }

  private fun bothDraw(c: Claim) = c.type == PlayType.JACKPOT && m.jackpot.bothDrawOnContest || c.type == PlayType.SQUARE && m.square.bothDrawOnContest

  private fun caught(s: PlayedStack, penalty: Int, by: Player) {
    stack = null
    pendingDraw = 0
    val staying = rules.stayingCards(s.cards)
    val colorBefore = activeColor
    s.owner.hand += s.cards - staying.toSet()
    pile += staying
    staying.lastOrNull()?.let { activeColor = it.color ?: s.color.takeIf { _ -> it == s.claim.top } ?: activeColor }
    note(What.TookBack(s.owner.id, s.cards.size - staying.size, staying.size))
    draw(s.owner, penalty, "for bluffing")
    if (s.owner.hand.isEmpty()) {
      // Nobody may win on a caught bluff, even with a zero penalty or no cards left to draw.
      pile.removeAll(staying)
      activeColor = colorBefore
      s.owner.hand += staying
      note(What.TookBack(s.owner.id, staying.size, 0))
    }
    val end = TurnEnd()
    if (m.stackBluffing.caughtActionsTakeEffect && s.cards.none { it in s.owner.hand && it.rank.isAction }) staying.forEach { applyAction(it.rank, 1, end) }
    fire(Hook.ON_CHEATER_CAUGHT, s.owner, s, end, survivedContest = false)
    val reward = m.stackBluffing.catchReward
    // It wouldn't be a reward if there were cards to draw or a turn to miss.
    if (reward.turn && pendingDraw == 0 && by.skipTurns == 0 && !tooMany(by)) end.to = by
    if (reward.discard) prompts += by to ChoiceKind.DISCARD
    finish(end)
  }

  /** The stack stands, either unchallenged or because [contestor] was wrong. */
  private fun settle(contestor: Player?) {
    val s = stack!!
    val waited = phase is Phase.Contest
    stack = null
    val p = s.owner
    val top = s.claim.top
    val times = rules.times(s.claim)
    val pool = poolOf(s)
    val end = TurnEnd()
    pile += s.cards
    activeColor = s.color ?: top.color!!
    if (waited) note(What.Settled(p.id, top, s.cards.size))

    val shielded = top.rank == Rank.SHIELD && pendingDraw > 0
    if (contestor != null && rules.absorbsPool(pool)) pendingDraw = 0 else applyAction(top.rank, times, end)

    if (shielded) {
      say("${p.name}'s Shield cancels the draw stack", LogKind.PLAY)
      note(What.Shielded(p.id))
    }

    if (p.hand.isNotEmpty()) {
      when (top.rank) {
        Rank.DROP -> carryOut(EffectSpec(EffectTarget.SELF, EffectAction.DISCARD, times), p, end, "Drop")
        Rank.RAIN -> carryOut(EffectSpec(EffectTarget.ALL_OPPONENTS, EffectAction.DRAW, times), p, end, "Rain")
        Rank.SWAP -> carryOut(EffectSpec(EffectTarget.SELF, EffectAction.SWAP_HANDS), p, end, "Swap")
        else -> {}
      }
      if (s.cards.size >= m.combos.rewardMinCards && m.combos.bigComboReward && s.claim.type != PlayType.CUSTOM && !top.rank.isWild && pendingDraw == 0) {
        end.skips += 1
        say("A big stack: the next player loses a turn", LogKind.INFO)
      }
      if (s.claim.type.isPoker) when (m.pokerHands.reward) {
        PokerReward.NONE -> {}
        PokerReward.DISCARD_ONE -> prompts += p to ChoiceKind.DISCARD
        PokerReward.TAKE_CARD -> prompts += p to ChoiceKind.TAKE_CARD
        PokerReward.SKIP_NEXT -> end.skips += 1
        PokerReward.EXTRA_TURN -> end.again = true
      }
      if (contestor != null) when (m.stackBluffing.validStackReward) {
        ValidStackReward.NONE -> {}
        ValidStackReward.NEXT_DRAWS_ONE -> draw(nextAfter(p), 1, "as a stack reward")
        ValidStackReward.SKIP_NEXT -> end.skips += 1
        ValidStackReward.CARD_OF_CHOICE -> prompts += p to ChoiceKind.TAKE_CARD
      }
      fire(Hook.ON_CARD_PLAYED, p, s, end, contestor != null)
      if (s.cards.size > 1) fire(Hook.ON_STACK_PLAYED, p, s, end, contestor != null)
      fun reward(kind: JackpotReward, cards: Int) = when (kind) {
        JackpotReward.NONE -> {}
        JackpotReward.SWAP_HANDS -> prompts += p to ChoiceKind.SWAP_HANDS
        JackpotReward.DISCARD_EXTRA -> repeat(cards) { prompts += p to ChoiceKind.DISCARD }
      }
      if (s.claim.type == PlayType.JACKPOT) reward(m.jackpot.reward, 1)
      if (s.claim.type == PlayType.SQUARE) reward(m.square.reward, s.cards.size)
      s.claim.rule?.let { rule ->
        rule.results.forEach { carryOut(it, p, end, rule.name) }
        if (m.fieldEffects.enabled) rule.startsEffect?.let(m.fieldEffects::find)?.let(::activate)
      }
      if ((s.claim.type == PlayType.JACKPOT || s.claim.type == PlayType.SQUARE || s.claim.type == PlayType.FOUR_OF_A_KIND) && m.fieldEffects.comboBringsEffect) randomField()
    }
    finish(end)
  }

  private fun applyAction(rank: Rank, times: Int, end: TurnEnd) {
    when (rank) {
      Rank.SKIP -> if (table.skipGrantsBonusTurn) end.again = true else end.skips += times
      Rank.AGAIN -> end.again = true
      Rank.SHIELD -> pendingDraw = 0
      Rank.REVERSE -> if (inPlay.size == 2) end.skips += 1 else if (times % 2 == 1) {
        direction = -direction
        note(What.Reversed(direction))
      }
      else -> if (rank.drawValue > 0) {
        pendingDraw += times * rank.drawValue
        note(What.PoolGrew(times * rank.drawValue, pendingDraw))
      }
    }
  }

  // ---- Field effects ----

  private fun activate(e: FieldEffect) {
    if (!m.fieldEffects.allowStacking) effects.clear()
    effects.removeAll { it.effect.id == e.id }
    if (e.type == FieldType.MAIN) while (effects.count { it.effect.type == FieldType.MAIN } >= m.fieldEffects.maxActive) {
      effects.remove(effects.first { it.effect.type == FieldType.MAIN })
    }
    // An effect that starts mid-turn lasts its full count of turns from the next one.
    effects += Active(e, if (e.duration.mode == DurationMode.TURNS) turn + e.duration.value + 1 else null)
    say("${e.name}: ${e.description}", LogKind.FIELD)
    note(What.FieldStarted(e.id, e.name))
  }

  private fun randomField() {
    if (!m.fieldEffects.enabled) return
    m.fieldEffects.pool.mapNotNull(m.fieldEffects::find)
      .filter { e -> effects.none { it.effect.id == e.id } && (config.timers.enabled || !e.onlyTime) }.randomOrNull(rng)?.let(::activate)
  }

  private fun fire(hook: Hook, p: Player, s: PlayedStack?, end: TurnEnd?, survivedContest: Boolean) {
    for ((e, x) in effects.flatMap { a -> a.effect.triggers.filter { it.hook == hook }.map { a.effect to it } }) {
      if (s != null) {
        val c = x.condition
        val top = s.claim.top
        val met = (c.cardColor == null || c.cardColor == top.color) && (c.cardRank == null || c.cardRank == top.rank) &&
          (c.cardKind == CardKind.ANY || (c.cardKind == CardKind.ACTION) == top.rank.isAction) &&
          s.cards.size >= c.minCards && !(c.unlessContestedAndWon && survivedContest)
        if (!met) continue
      }
      note(What.FieldTriggered(e.id))
      carryOut(x.effect, p, end, e.name)
    }
  }

  private fun carryOut(spec: EffectSpec, p: Player, end: TurnEnd?, source: String) {
    val targets = when (spec.target) {
      EffectTarget.SELF -> listOf(p)
      EffectTarget.NEXT_PLAYER -> listOf(nextAfter(p))
      EffectTarget.PREVIOUS_PLAYER -> listOf(inPlay.filter { it !== p }.let { others -> if (direction > 0) others.lastOrNull { it.at < p.at } ?: others.last() else others.firstOrNull { it.at > p.at } ?: others.first() })
      EffectTarget.RANDOM_OPPONENT -> listOf(inPlay.filter { it !== p }.random(rng))
      EffectTarget.ALL_OPPONENTS -> inPlay.filter { it !== p }
      EffectTarget.EVERYONE -> inPlay
    }
    when (spec.action) {
      EffectAction.DRAW -> targets.forEach { draw(it, spec.value, "from $source") }
      EffectAction.SKIP -> targets.forEach { it.skipTurns = minOf(it.skipTurns + spec.value, 3) }
      EffectAction.DISCARD -> targets.forEach { t -> repeat(spec.value) { prompts += t to ChoiceKind.DISCARD } }
      EffectAction.TAKE_CARD -> targets.forEach { t -> repeat(spec.value) { prompts += t to ChoiceKind.TAKE_CARD } }
      EffectAction.SWAP_HANDS -> prompts += p to ChoiceKind.SWAP_HANDS
      // At the start of a turn this would hand one player the game, so it only counts for plays.
      EffectAction.EXTRA_TURN -> end?.again = true
      EffectAction.REVERSE -> if (end != null) applyAction(Rank.REVERSE, 1, end) else if (inPlay.size > 2) {
        direction = -direction
        note(What.Reversed(direction))
      }
    }
  }

  // ---- Resolution: prompts, then Ichi, then the next turn ----

  private fun finish(end: TurnEnd) {
    turnEnd = end
    resolve()
  }

  private fun resolve() {
    reckon()
    if (isOver) {
      prompts.clear()
      val ranking = players.filter { it.place != null }.sortedBy { it.place } + inPlay.sortedBy { it.hand.size } + players.filter { it.outAt != null }.sortedByDescending { it.outAt }
      say("${ranking[0].name} wins!", LogKind.WIN)
      note(What.Won(ranking[0].id))
      enter(Phase.Over(ranking[0].id, ranking.map { it.id }), null)
      return
    }
    prompts.removeAll { !it.first.playing }
    // Nobody is asked to swap when no hand is close enough.
    val gap = config.baseRules.swapMaxGap
    prompts.removeAll { (p, kind) -> kind == ChoiceKind.SWAP_HANDS && gap > 0 && inPlay.none { it !== p && p.hand.size - it.hand.size <= gap } }
    prompts.firstOrNull()?.let { (p, kind) ->
      val cards = when (kind) {
        ChoiceKind.SWAP_HANDS -> emptyList()
        ChoiceKind.DISCARD -> p.hand.toList()
        ChoiceKind.TAKE_CARD -> drawPile.distinctBy { it.color to it.rank }.sortedWith(compareBy({ it.color?.ordinal ?: 9 }, { it.rank.ordinal }))
      }
      enter(Phase.Choice(p.id, kind, cards), config.timers.choiceSeconds)
      return
    }
    players.forEach { if (it.hand.size != 1) it.ichiSpent = false }
    if (m.ichi.enabled && !table.ichiDisabled) inPlay.firstOrNull { it.hand.size == 1 && !it.ichiSpent }?.let { p ->
      p.ichiSpent = true
      enter(Phase.Ichi(p.id, inPlay.map { it.id }), config.timers.ichiWindowSeconds)
      return
    }
    advance()
  }

  private val isOver get() = inPlay.size <= 1 || !config.baseRules.playOn && players.any { it.place != null }

  private fun tooMany(p: Player) = config.elimination.enabled && p.hand.size > config.elimination.maxHand

  /** Takes everyone out of play who got rid of their cards, holds too many or was seen with the Totem. */
  private fun reckon() {
    do {
      val p = inPlay.firstOrNull { it.doomed || it.hand.isEmpty() || it.hand.size == 1 && it.totem != null || tooMany(it) } ?: return
      if (inPlay.size <= 1) return
      if (p.doomed || p.hand.isNotEmpty() && !tooMany(p)) goOut(p, byTotem = true)
      else if (p.hand.isEmpty()) {
        p.place = players.count { it.place != null } + 1
        if (!isOver) {
          say("${p.name} is done and comes in ${ordinal(p.place!!)}", LogKind.WIN)
          note(What.Finished(p.id, p.place!!))
        }
      } else burden(p)
    } while (!isOver)
  }

  /** [p] holds too many cards. */
  private fun burden(p: Player) {
    val e = config.elimination
    val totem = p.totem
    val actions = p.hand.filter { it.rank.isAction }
    if (totem != null) {
      val lost = listOf(totem) + (p.hand - totem).shuffled(rng).drop(e.totemKeeps)
      p.hand.removeAll(lost)
      pile.addAll(0, lost)
      say("The Totem saves ${p.name}, who keeps ${p.hand.size} cards", LogKind.FIELD)
      note(What.Saved(p.id, true, lost.size))
    } else if (e.tooMany == TooMany.RETURN_ACTIONS && actions.isNotEmpty() && p.hand.size - actions.size <= e.maxHand) {
      p.hand.removeAll(actions)
      drawPile.addAll(actions)
      drawPile.shuffle(rng)
      p.skipTurns = minOf(p.skipTurns + 1, 3)
      say("${p.name} has too many cards, returns ${actions.size} action cards and loses a turn", LogKind.PENALTY)
      note(What.Saved(p.id, false, actions.size))
    } else goOut(p, byTotem = false)
  }

  private fun goOut(p: Player, byTotem: Boolean) {
    p.outAt = players.count { it.outAt != null } + 1
    say(if (byTotem) "${p.name} is out, seen with the Totem" else "${p.name} is out with ${p.hand.size} cards", LogKind.PENALTY)
    note(What.Out(p.id, byTotem, p.hand.size))
    val heirs = inPlay
    if (config.elimination.tooMany == TooMany.GIVE_ACTIONS && heirs.isNotEmpty()) {
      val given = p.hand.filter { it.rank.isAction }.shuffled(rng).groupBy { heirs.random(rng) }
      given.forEach { (heir, cards) ->
        p.hand.removeAll(cards)
        heir.hand += cards
        say("${heir.name} gets ${cards.size} of ${p.name}'s action cards", LogKind.INFO)
        note(What.Inherited(p.id, heir.id, cards.size))
      }
    }
    pile.addAll(0, p.hand)
    p.hand.clear()
  }

  private fun ordinal(n: Int) = "$n" + when (n) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }

  private fun advance() {
    val from = players[current]
    if (turnEnd == null && from.playing) {
      enter(Phase.Turn(from.id), turnSeconds())
      return
    }
    // Null only if the turn's own opening effect took the player out.
    val end = turnEnd ?: TurnEnd()
    val bonus = bonusTurn?.takeIf { it.playing }
    bonusTurn = null
    if (bonus != null) {
      current = players.indexOf(bonus)
      note(What.GoesAgain(bonus.id))
    } else if (end.again && from.playing) note(What.GoesAgain(from.id))
    else if (end.to?.playing == true) {
      current = players.indexOf(end.to)
      say("${players[current].name} takes the turn", LogKind.CONTEST)
      note(What.TookTurn(players[current].id))
    } else {
      // Skipping everyone brings the turn back to the same player, never past them.
      val order = (1..players.size).map { players[wrap(current + direction * it)] }.filter { it.playing }
      val steps = minOf(1 + end.skips, order.size)
      order.take(steps - 1).forEach { note(What.Skipped(it.id)) }
      current = order[steps - 1].at
    }
    while (players[current].skipTurns > 0) {
      players[current].skipTurns--
      say("${players[current].name} is skipped", LogKind.INFO)
      note(What.Skipped(players[current].id))
      current = nextAfter(players[current]).at
    }
    beginTurn()
  }

  private fun beginTurn() {
    turn++
    effects.filter { it.endsAtTurn != null && it.endsAtTurn <= turn }.forEach {
      effects.remove(it)
      say("${it.effect.name} fades", LogKind.FIELD)
      note(What.FieldFaded(it.effect.id, it.effect.name))
      it.effect.followedBy?.let(m.fieldEffects::find)?.let(::activate)
    }
    val every = m.fieldEffects.rotateEveryTurns
    if (every > 0 && turn % every == 0) randomField()
    turnEnd = null
    fire(Hook.ON_TURN_START, players[current], null, null, false)
    resolve()
  }

  // ---- Choices ----

  private fun choose(p: Player, ph: Phase, a: Action.Choose): String? {
    if (ph !is Phase.Choice || ph.player != p.id) return "Nothing to choose"
    val declined = a.card == null && a.player == null
    if (!declined) when (ph.kind) {
      ChoiceKind.SWAP_HANDS -> {
        val other = inPlay.firstOrNull { it.id == a.player && it !== p } ?: return "Pick another player"
        val gap = config.baseRules.swapMaxGap
        if (gap > 0 && p.hand.size - other.hand.size > gap) return "Your hand is more than $gap cards bigger"
        val mine = p.hand.toList()
        p.hand.clear(); p.hand += other.hand
        other.hand.clear(); other.hand += mine
        p.ichiSpent = false; other.ichiSpent = false
        say("${p.name} swaps hands with ${other.name}", LogKind.PLAY)
        note(What.Swapped(p.id, other.id))
      }
      ChoiceKind.DISCARD -> {
        val card = p.hand.firstOrNull { it.id == a.card } ?: return "You don't hold that card"
        p.hand -= card
        pile.add(0, card)
        say("${p.name} discards an extra card", LogKind.PLAY)
        note(What.Discarded(p.id))
      }
      ChoiceKind.TAKE_CARD -> {
        val card = drawPile.firstOrNull { it.id == a.card } ?: return "That card isn't in the deck"
        drawPile -= card
        p.hand += card
        say("${p.name} takes a card of their choice", LogKind.PLAY)
        note(What.Took(p.id))
      }
    }
    endPrompt(all = declined)
    resolve()
    return null
  }

  /** Someone who declines or doesn't answer isn't asked for the rest of the same reward. */
  private fun endPrompt(all: Boolean) {
    val done = prompts.removeFirst()
    if (all) while (prompts.firstOrNull() == done) prompts.removeFirst()
  }

  // ---- Ichi ----

  private fun callIchi(p: Player, ph: Phase.Ichi) {
    val target = player(ph.player)
    note(What.IchiCalled(p.id, target.id))
    if (p === target) {
      say("${p.name} calls ICHI!", LogKind.ICHI)
      inPlay.filter { it !== p }.forEach { draw(it, m.ichi.opponentDraw, "for Ichi") }
      resolve()
    } else if (!m.ichi.guessChallenge) {
      say("${p.name} calls it before ${target.name}", LogKind.ICHI)
      resolve()
    } else {
      say("${p.name} calls it before ${target.name}. Guess the last card!", LogKind.ICHI)
      votes.clear()
      enter(Phase.Guess(target.id, p.id, if (m.ichi.guessMode == GuessMode.CALLER_ONLY) listOf(p.id) else inPlay.filter { it !== target }.map { it.id }), config.timers.guessSeconds)
    }
  }

  private fun guess(p: Player, ph: Phase, a: Action.Guess): String? {
    if (ph !is Phase.Guess || p.id !in ph.waitingFor) return "Nothing to guess"
    if (a.color != null && (a.rank == null || a.rank.isWild)) return "Pick a number or symbol too"
    votes[p.id] = a
    val left = ph.copy(waitingFor = ph.waitingFor - p.id)
    phase = left
    if (left.waitingFor.isEmpty()) resolveGuess(left)
    return null
  }

  private fun resolveGuess(ph: Phase.Guess) {
    val target = player(ph.target)
    val card = target.hand.single()
    if (votes.isEmpty()) {
      say("Nobody guessed. ${target.name} takes another turn", LogKind.ICHI)
      note(What.Guessed(target.id, 0))
      bonusTurn = target
      resolve()
      return
    }
    val color = majority(ph.caller) { it.color ?: "action" } as? CardColor
    val rank = if (color == null) null else majority(ph.caller) { it.rank } as Rank?
    val cardColor = card.color.takeUnless { m.ichi.coloredActionsAreAction && card.rank.isAction }
    val colorRight = color == cardColor
    val right = (if (colorRight) 1 else 0) + (if (color == null) (if (colorRight) 1 else 0) else if (rank == card.rank) 1 else 0)
    val said = if (color == null) (if (m.ichi.coloredActionsAreAction) "an action card" else "a wild") else "${color.name.lowercase()} ${rank?.label}"
    note(What.Guessed(target.id, right, card.takeIf { right > 0 }))
    when (right) {
      0 -> {
        say("The table guessed $said. Wrong! ${target.name} takes another turn", LogKind.ICHI)
        bonusTurn = target
      }
      1 -> {
        show("Half right", "The table guessed $said. ${target.name} draws ${m.ichi.oneRightDraw}", listOf(card), false)
        draw(target, m.ichi.oneRightDraw, "for a half-right guess")
      }
      else -> {
        show("Nailed it", "The table guessed $said. ${target.name} draws ${m.ichi.bothRightDraw} and skips a turn", listOf(card), false)
        draw(target, m.ichi.bothRightDraw, "for a correct guess")
        target.skipTurns++
      }
    }
    resolve()
  }

  /** Most common answer; ties go to the player who called the challenge, then to the earliest vote. */
  private fun majority(caller: Int, pick: (Action.Guess) -> Any?): Any? {
    val counts = votes.values.mapNotNull(pick).groupingBy { it }.eachCount()
    val best = counts.filterValues { it == counts.values.max() }.keys
    return votes[caller]?.let(pick)?.takeIf { it in best } ?: best.firstOrNull()
  }

  // ---- Helpers ----

  private fun player(id: Int) = players.first { it.id == id }
  private fun wrap(i: Int) = i.mod(players.size)
  private val Player.at get() = players.indexOf(this)
  /** The next one still playing, [p] only if there is nobody else. */
  private fun nextAfter(p: Player) = (1..players.size).map { players[wrap(p.at + it * direction)] }.first { it.playing }

  /** Draws [n] cards. When both piles run dry, another deck comes in or the player gets fewer. */
  private fun draw(p: Player, n: Int, why: String): List<Card> {
    val got = mutableListOf<Card>()
    while (got.size < n) {
      if (drawPile.isEmpty()) {
        if (pile.size <= 1) {
          if (!config.baseRules.newDeckWhenEmpty || decks == MAX_DECKS) break
          // There is only ever one Totem.
          val more = Deck.build(rng, config.deck.copy(totem = false)).map { it.copy(id = it.id + nextId) }
          nextId += more.size
          decks++
          drawPile.addAll(more)
          say("No cards are left, so another deck is shuffled in", LogKind.INFO)
          note(What.Reshuffled)
          continue
        }
        val top = pile.removeLast()
        drawPile.addAll(pile.shuffled(rng))
        pile.clear()
        pile += top
        say("The discard pile is reshuffled", LogKind.INFO)
        note(What.Reshuffled)
      }
      got += drawPile.removeLast()
      p.hand += got.last()
    }
    if (got.isNotEmpty()) note(What.Drew(p.id, got.size, penalty = why.isNotEmpty()))
    if (got.isNotEmpty()) say("${p.name} draws ${got.size} $why".trim(), if (why.isEmpty()) LogKind.INFO else LogKind.PENALTY)
    return got
  }

  private fun enter(next: Phase, seconds: Int?) {
    phase = next
    phaseId++
    phaseMs = seconds?.takeIf { config.timers.enabled }?.let { it * 1000L }
    deadline = phaseMs?.let { clock + it }
  }

  private fun say(text: String, kind: LogKind) {
    log += LogEntry(++logSeq, text, kind)
    while (log.size > 40) log.removeFirst()
  }

  private fun note(what: What) {
    happenings += Happening(++happeningSeq, what)
    while (happenings.size > 32) happenings.removeFirst()
  }

  private fun show(title: String, detail: String, cards: List<Card>, good: Boolean) {
    reveal = Reveal((reveal?.seq ?: 0) + 1, title, detail, cards, good)
  }

  fun viewFor(playerId: Int, now: Long): GameView {
    val t = table
    val ph = phase
    return GameView(
      you = playerId,
      players = players.map { p ->
        PlayerView(p.id, p.name, p.isBot, p.hand.size, p.skipTurns > 0,
          if (t.revealHighestDigit) p.hand.filter { it.rank.isNumber }.maxByOrNull { it.rank.digit!! } else null, p.place, p.outAt != null)
      },
      direction = direction,
      hand = player(playerId).hand.toList(),
      table = t,
      deckCount = drawPile.size,
      phase = if (ph is Phase.Choice && ph.player != playerId) ph.copy(cards = emptyList()) else if (ph is Phase.Turn && ph.player != playerId) ph.copy(mustUse = null) else ph,
      phaseId = phaseId,
      remainingMs = deadline?.let { (it - now).coerceAtLeast(0) },
      totalMs = phaseMs,
      turn = turn,
      effects = effects.map { ActiveEffect(it.effect, it.endsAtTurn?.minus(turn)?.coerceAtMost(it.effect.duration.value)) },
      log = log.toList(),
      reveal = reveal,
      happenings = happenings.toList(),
      hands = if (ph is Phase.Over || config.baseRules.spectatorsSeeHands && !player(playerId).playing) allHands() else emptyMap(),
      stack = if (config.baseRules.spectatorsSeeHands && !player(playerId).playing) stack?.cards.orEmpty() else emptyList(),
    )
  }

  private fun allHands() = players.associate { it.id to it.hand.toList() }

  /** Everything, for a recording. */
  fun openView(now: Long) = viewFor(players[0].id, now).copy(hand = emptyList(), phase = phase, hands = allHands(), stack = stack?.cards.orEmpty())

  /** Whether any of [ids] can still win. */
  fun anyPlaying(ids: Collection<Int>) = players.any { it.playing && it.id in ids }

  companion object {
    const val MAX_PLAYERS = 8
    /** Past this many decks, nobody needs more cards. */
    const val MAX_DECKS = 4
  }
}
