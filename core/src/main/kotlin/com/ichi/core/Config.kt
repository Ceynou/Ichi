package com.ichi.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNamingStrategy

@Serializable
data class GameConfig(
  val baseRules: BaseRules = BaseRules(),
  val deck: DeckRules = DeckRules(),
  val timers: Timers = Timers(),
  val elimination: Elimination = Elimination(),
  val modules: Modules = Modules(),
) {
  /** Forces every knob into a range the engine and UI can handle; applied to anything imported. */
  fun sanitized() = copy(
    deck = deck.sanitized().let { it.copy(totem = it.totem && elimination.enabled) },
    elimination = elimination.run { copy(maxHand = maxHand.coerceIn(10, 60), totemKeeps = totemKeeps.coerceIn(3, maxHand.coerceIn(10, 60))) },
    baseRules = baseRules.copy(
      startingHand = baseRules.startingHand.coerceIn(3, 12),
      punishmentMultiplierOnStack = baseRules.punishmentMultiplierOnStack.coerceIn(1, 5),
      drawStackPenaltyCap = baseRules.drawStackPenaltyCap.coerceIn(0, 50),
      contestorPoolBonus = baseRules.contestorPoolBonus.coerceIn(0, 10),
      drawCount = baseRules.drawCount.coerceIn(1, 5),
      swapMaxGap = baseRules.swapMaxGap.coerceIn(0, 30),
    ),
    timers = timers.copy(
      turnSeconds = timers.turnSeconds.coerceIn(5, 120),
      contestWindowSeconds = timers.contestWindowSeconds.coerceIn(2, 30),
      ichiWindowSeconds = timers.ichiWindowSeconds.coerceIn(2, 15),
      guessSeconds = timers.guessSeconds.coerceIn(5, 60),
      choiceSeconds = timers.choiceSeconds.coerceIn(5, 60),
      blitzEveryRounds = timers.blitzEveryRounds.coerceIn(1, 50),
      suddenDeathDraw = timers.suddenDeathDraw.coerceIn(1, 10),
    ),
    modules = modules.copy(
      stackBluffing = modules.stackBluffing.run { copy(
        drawCap = drawCap.coerceIn(1, 20), fixedContestDraw = fixedContestDraw.coerceIn(0, 20),
        minCheaterDraw = minCheaterDraw.coerceIn(0, 10), maxStackSize = maxStackSize.coerceIn(2, 10), bluffPenaltyPercent = bluffPenaltyPercent.coerceIn(25, 400)) },
      combos = modules.combos.copy(rewardMinCards = modules.combos.rewardMinCards.coerceIn(2, 10)),
      pokerHands = modules.pokerHands.run { copy(minCards = minCards.coerceIn(3, 6), mismatchK = mismatchK.coerceIn(1, 10)) },
      jackpot = modules.jackpot.run { copy(cheaterDraw = cheaterDraw.coerceIn(0, 20), contestorDraw = contestorDraw.coerceIn(0, 20)) },
      square = modules.square.run { smallest.coerceIn(3, 9).let { copy(smallest = it, largest = largest.coerceIn(it, 9), maxDraw = maxDraw.coerceIn(0, 81)) } },
      customCombos = modules.customCombos.take(30).map { it.sanitized() }.distinctBy { it.id },
      ichi = modules.ichi.run { copy(opponentDraw = opponentDraw.coerceIn(0, 10),
        bothRightDraw = bothRightDraw.coerceIn(0, 10), oneRightDraw = oneRightDraw.coerceIn(0, 10)) },
      fieldEffects = modules.fieldEffects.run { copy(
        maxActive = maxActive.coerceIn(1, 4),
        rotateEveryTurns = rotateEveryTurns.coerceIn(0, 100),
        custom = custom.take(30).map { it.sanitized() }.distinctBy { it.id }) },
    ),
  )
}

/** Rules saved by an older app: what was still at its old default moves to the new one. [version] is the one they were saved with. */
fun GameConfig.fromOlderApp(version: Int): GameConfig {
  var m = modules
  if (version < 2) m = m.copy(
    combos = m.combos.copy(bigComboReward = false),
    stackBluffing = m.stackBluffing.run { copy(
      returnMode = if (returnMode == ReturnMode.ACTION_STAYS_BUT_DRAW) ReturnMode.ALL_TO_HAND else returnMode,
      capMode = if (capMode == CapMode.CAPPED && drawCap == 4) CapMode.GAMBLER_EXEMPT_CAP else capMode) },
  )
  if (version < 4) m = m.copy(fieldEffects = m.fieldEffects.renamed())
  // Version 5 had turned this off for everyone.
  if (version == 5) m = m.copy(stackBluffing = m.stackBluffing.copy(mismatchIsBluff = true))
  if (version < 6) m = m.copy(fieldEffects = m.fieldEffects.run { copy(custom = custom.map {
    if (it.id == "inverted_colors" && it.name == "Inverted Colors") it.copy(name = "Soulmates") else if (it.id == "swapped_colors" && it.name == "Swapped Colors") it.copy(name = "Twins") else it
  }) })
  return copy(modules = m)
}

/** What was called Double Speed is now Skip Ahead, and the new effects join a list that had them all. */
private fun FieldEffects.renamed(): FieldEffects {
  val old = setOf("red_inferno", "tax_zone", "double_speed", "combo_surge", "inverted_colors", "swapped_colors", "shadow_realm", "flat_caps", "open_hand")
  if ("skip_ahead" in pool || "skip_ahead" in active || custom.any { it.id == "skip_ahead" } || pool == Presets.main.map { it.id }) return this
  fun id(s: String) = if (s == "double_speed") "skip_ahead" else s
  return copy(
    active = active.map(::id),
    pool = if (pool.containsAll(old)) Presets.main.map { it.id } + (pool - old) else pool.map(::id),
    custom = custom.map { if (it.id == "double_speed") it.copy(id = "skip_ahead") else it },
  )
}

@Serializable
enum class PlayAfterDraw {
  @SerialName("any_card") ANY_CARD,
  @SerialName("drawn_card") DRAWN_CARD,
  @SerialName("none") NONE,
}

@Serializable
data class BaseRules(
  val startingHand: Int = 10,
  val drawStacking: Boolean = true,
  /** Whether +2 may answer +4. +2 on +2 and +4 on anything are always fine when stacking is on. */
  val draw2OnDraw4: Boolean = false,
  val drawSkipsTurn: Boolean = false,
  /** What you may play after drawing by choice. */
  val playAfterDraw: PlayAfterDraw = PlayAfterDraw.ANY_CARD,
  val punishmentMultiplierOnStack: Int = 2,
  /** Upper limit for a caught draw-stack bluff; 0 means no limit. */
  val drawStackPenaltyCap: Int = 12,
  /** Extra cards for wrongly contesting a real draw stack. */
  val contestorPoolBonus: Int = 0,
  /** Cards drawn when you choose to draw. */
  val drawCount: Int = 1,
  /** The others play on after someone gets rid of their cards, until one player is left. */
  val playOn: Boolean = true,
  /** Whoever is done or out may look at every hand. */
  val spectatorsSeeHands: Boolean = true,
  /** Hands can only be swapped if yours isn't more than this much bigger than the other. 0 means no limit. */
  val swapMaxGap: Int = 0,
  /** Shuffles in another deck once every card is in someone's hand. Off: whoever has to draw gets what is left. */
  val newDeckWhenEmpty: Boolean = true,
)

/** What happens to someone who holds more than [Elimination.maxHand] cards. */
@Serializable
enum class TooMany {
  /** Out of the game. The hand goes under the pile. */
  @SerialName("out") OUT,
  /** Out of the game. The others get the action cards at random, the rest goes under the pile. */
  @SerialName("give_actions") GIVE_ACTIONS,
  /** Stays in: the action cards go back into the deck and the player loses a turn. Out if that isn't enough. */
  @SerialName("return_actions") RETURN_ACTIONS,
}

/** Too many cards put you out of the game. */
@Serializable
data class Elimination(
  val enabled: Boolean = false,
  val maxHand: Int = 25,
  val tooMany: TooMany = TooMany.OUT,
  /** Cards left in the hand of someone the Totem saved. */
  val totemKeeps: Int = 10,
)

@Serializable
enum class TimeoutAction {
  @SerialName("auto_draw_and_pass") AUTO_DRAW_AND_PASS,
  @SerialName("auto_play_random_valid") AUTO_PLAY_RANDOM_VALID,
}

@Serializable
data class Timers(
  val enabled: Boolean = true,
  val turnSeconds: Int = 15,
  val contestWindowSeconds: Int = 5,
  val ichiWindowSeconds: Int = 3,
  val guessSeconds: Int = 10,
  /** Time for reward choices such as the Jackpot hand swap. */
  val choiceSeconds: Int = 10,
  val timeoutAction: TimeoutAction = TimeoutAction.AUTO_DRAW_AND_PASS,
  val speedBlitz: Boolean = false,
  val blitzEveryRounds: Int = 5,
  val suddenDeath: Boolean = false,
  val suddenDeathDraw: Int = 2,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Modules(
  val stackBluffing: StackBluffing = StackBluffing(),
  val combos: Combos = Combos(),
  val pokerHands: PokerHands = PokerHands(),
  val jackpot: Jackpot = Jackpot(),
  val square: Square = Square(),
  /** Stacks you made up yourself. */
  val customCombos: List<ComboRule> = emptyList(),
  val ichi: IchiRules = IchiRules(),
  @JsonNames("passive_effects") val fieldEffects: FieldEffects = FieldEffects(),
)

@Serializable
enum class ReturnMode {
  @SerialName("all_to_hand") ALL_TO_HAND,
  @SerialName("action_stays") ACTION_STAYS,
  @SerialName("action_stays_but_draw") ACTION_STAYS_BUT_DRAW,
  @SerialName("top_stays_rest_return") TOP_STAYS_REST_RETURN,
}

@Serializable
enum class CapMode {
  @SerialName("uncapped") UNCAPPED,
  @SerialName("capped") CAPPED,
  @SerialName("gambler_exempt_cap") GAMBLER_EXEMPT_CAP,
}

@Serializable
enum class ContestPenalty {
  /** A real draw stack hits the contestor with its pool; anything else costs the fixed amount. */
  @SerialName("same_as_draw_or_fixed") SAME_AS_DRAW_OR_FIXED,
  /** One card per card in the stack, subject to the cap mode. */
  @SerialName("stack_size") STACK_SIZE,
  @SerialName("fixed") FIXED,
}

@Serializable
enum class ValidStackReward {
  @SerialName("none") NONE,
  @SerialName("next_draws_one") NEXT_DRAWS_ONE,
  @SerialName("skip_next") SKIP_NEXT,
  @SerialName("card_of_choice") CARD_OF_CHOICE,
}

/** What someone gets for catching a bluff. */
@Serializable
enum class CatchReward {
  @SerialName("none") NONE,
  /** Play goes on from the one who contested. */
  @SerialName("take_turn") TAKE_TURN,
  @SerialName("discard") DISCARD,
  @SerialName("take_turn_and_discard") TAKE_TURN_AND_DISCARD;

  val turn get() = this == TAKE_TURN || this == TAKE_TURN_AND_DISCARD
  val discard get() = this == DISCARD || this == TAKE_TURN_AND_DISCARD
}

/** Which card of a stack must be able to go on the pile. */
@Serializable
enum class StackConnect {
  @SerialName("any_card") ANY_CARD,
  @SerialName("visible_card") VISIBLE_CARD,
  @SerialName("bottom_card") BOTTOM_CARD,
}

@Serializable
data class StackBluffing(
  /** Off means stacks are played openly and must be genuine. */
  val enabled: Boolean = true,
  val maxStackSize: Int = 6,
  val returnMode: ReturnMode = ReturnMode.ALL_TO_HAND,
  val capMode: CapMode = CapMode.GAMBLER_EXEMPT_CAP,
  val drawCap: Int = 4,
  val contestPenaltyMode: ContestPenalty = ContestPenalty.SAME_AS_DRAW_OR_FIXED,
  val fixedContestDraw: Int = 2,
  /** Floor for a caught cheater, so that hiding only number cards is not free. */
  val minCheaterDraw: Int = 2,
  /** Bonus for the owner of a stack that survives a contest. */
  val validStackReward: ValidStackReward = ValidStackReward.NONE,
  val connect: StackConnect = StackConnect.ANY_CARD,
  /** On: a claim includes that a card matches the pile, so that can be a lie too. Off: a true claim that doesn't match can't be played. */
  val mismatchIsBluff: Boolean = true,
  val catchReward: CatchReward = CatchReward.TAKE_TURN,
  /** Action cards a caught bluffer leaves on the pile still skip, reverse and add draws. */
  val caughtActionsTakeEffect: Boolean = false,
  /** Lets [drawCap] also limit straight, jackpot and draw-stack penalties. */
  val capComboPenalties: Boolean = false,
  /** Scales everything a caught bluffer draws. */
  val bluffPenaltyPercent: Int = 100,
  /** Any card and any claim may be played, even one that everyone can see is wrong. It stands unless someone contests it. */
  val anythingGoes: Boolean = false,
)

@Serializable
data class Combos(
  val sameDigit: Boolean = true,
  val sameColor: Boolean = true,
  val sameAction: Boolean = true,
  /** On: three claimed Skips skip three players. Off: only the visible card counts. */
  val sameActionMultiplies: Boolean = true,
  /** Big combos also skip the next player (a wild on top gives its colour pick instead). */
  val bigComboReward: Boolean = false,
  val rewardMinCards: Int = 3,
)

@Serializable
enum class StraightPunishment {
  /** Claimed 3-4-5-6: draw 7. */
  @SerialName("claimed_next_rank") CLAIMED_NEXT_RANK,
  /** Claimed 3-4-5-6: draw 6 + 4. */
  @SerialName("next_rank_plus_len") NEXT_RANK_PLUS_LEN,
  /** Highest number actually in the stack, plus one. */
  @SerialName("max_card_in_stack") MAX_CARD_IN_STACK,
  @SerialName("mismatch_count_x_k") MISMATCH_COUNT_X_K,
  @SerialName("hand_dump_tax") HAND_DUMP_TAX,
}

@Serializable
data class PokerHands(
  val enabled: Boolean = true,
  val minCards: Int = 4,
  val allowTopPileCard: Boolean = true,
  /** Same digit with two differences: the pile card and wilds can be part of it. */
  val fourOfAKind: Boolean = false,
  val wildsAsJokers: Boolean = true,
  val straightPunishmentMode: StraightPunishment = StraightPunishment.CLAIMED_NEXT_RANK,
  val mismatchK: Int = 2,
  val reward: PokerReward = PokerReward.DISCARD_ONE,
)

@Serializable
enum class JackpotReward {
  @SerialName("none") NONE,
  @SerialName("swap_hands") SWAP_HANDS,
  @SerialName("discard_extra") DISCARD_EXTRA,
}

@Serializable
data class Jackpot(
  val enabled: Boolean = true,
  val reward: JackpotReward = JackpotReward.SWAP_HANDS,
  /** On: whoever loses the contest draws [cheaterDraw]. Off: a wrong contestor draws [contestorDraw]. */
  val symmetricOnContest: Boolean = true,
  /** Both sides draw whenever a jackpot is contested, whoever was right. */
  val bothDrawOnContest: Boolean = false,
  val cheaterDraw: Int = 7,
  val contestorDraw: Int = 3,
)

/** Four 4s, five 5s and so on up to nine 9s; with [anyNumber] that many of any number. Losing a contest costs the size squared. */
@Serializable
data class Square(
  val enabled: Boolean = true,
  val anyNumber: Boolean = false,
  val smallest: Int = 4,
  /** Nine takes 5 colors; the usual deck has only eight cards of each number. */
  val largest: Int = 9,
  /** [JackpotReward.DISCARD_EXTRA] is as many cards as the shape has. */
  val reward: JackpotReward = JackpotReward.DISCARD_EXTRA,
  /** A wrong contestor draws only the size, not its square. */
  val lightContest: Boolean = false,
  /** 0 means no limit. */
  val maxDraw: Int = 0,
  /** Both sides draw whenever a shape is contested, whoever was right. */
  val bothDrawOnContest: Boolean = false,
) {
  fun cheaterDraws(n: Int) = if (maxDraw > 0) minOf(n * n, maxDraw) else n * n
  fun contestorDraws(n: Int) = if (lightContest) minOf(n, cheaterDraws(n)) else cheaterDraws(n)

  companion object {
    fun nameOf(n: Int) = when (n) { 3 -> "Triangle"; 4 -> "Square"; 5 -> "Pentagon"; 6 -> "Hexagon"; 7 -> "Heptagon"; 8 -> "Octagon"; else -> "Nonagon" }
  }
}

/** A small bonus for a poker hand that stands, since it is harder to put together than one color. */
@Serializable
enum class PokerReward {
  @SerialName("none") NONE,
  @SerialName("discard_one") DISCARD_ONE,
  @SerialName("take_card") TAKE_CARD,
  @SerialName("skip_next") SKIP_NEXT,
  @SerialName("extra_turn") EXTRA_TURN,
}

@Serializable
enum class GuessMode { @SerialName("majority") MAJORITY, @SerialName("caller_only") CALLER_ONLY }

@Serializable
data class IchiRules(
  val enabled: Boolean = true,
  val opponentDraw: Int = 2,
  val guessChallenge: Boolean = true,
  val bothRightDraw: Int = 2,
  val oneRightDraw: Int = 1,
  val guessMode: GuessMode = GuessMode.MAJORITY,
  /** Off: only colorless wilds are "action". On: Skip, Reverse and +2 are too, and have no color to guess. */
  val coloredActionsAreAction: Boolean = false,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FieldEffects(
  val enabled: Boolean = true,
  @JsonNames("max_active_terrains") val maxActive: Int = 1,
  /** Lets effects that take no slot be active together with each other and with the main one. */
  @JsonNames("allow_stacking_passives") val allowStacking: Boolean = true,
  /** Effects in play from the first turn. */
  @JsonNames("active_passives") val active: List<String> = listOf("red_inferno"),
  /** Effects that rotation and combos can bring in. */
  @JsonNames("terrain_pool") val pool: List<String> = Presets.main.map { it.id },
  /** 0 turns rotation off. */
  val rotateEveryTurns: Int = 12,
  /** A Jackpot, Square or Four of a Kind brings in a random effect. */
  @JsonNames("combo_activates_terrain") val comboBringsEffect: Boolean = true,
  /** Your own effects. One with the ID of a built-in effect replaces it. */
  @JsonNames("custom_passives") val custom: List<FieldEffect> = emptyList(),
) {
  fun find(id: String): FieldEffect? = custom.firstOrNull { it.id == id } ?: Presets.all.firstOrNull { it.id == id }
  val catalogue: List<FieldEffect> get() = Presets.all.map { find(it.id)!! } + custom.filter { c -> Presets.all.none { it.id == c.id } }
}

/** Ready-made rules to start from. */
enum class RuleSet(val title: String, val summary: String, val config: GameConfig) {
  SIMPLE("Simple", "Stacks, bluffs and Ichi, with more time to think. No poker hands, jackpot, shapes, guessing or field effects.", GameConfig(
    BaseRules(startingHand = 7),
    DeckRules(),
    Timers(turnSeconds = 30, contestWindowSeconds = 10, ichiWindowSeconds = 5),
    Elimination(),
    Modules(pokerHands = PokerHands(enabled = false), jackpot = Jackpot(enabled = false), square = Square(enabled = false), ichi = IchiRules(guessChallenge = false), fieldEffects = FieldEffects(enabled = false)),
  )),
  STANDARD("Standard", "Everything on: poker hands, jackpots, shapes, guessing the last card and field effects.", GameConfig()),
  /** Found by simulation, see Balance.kt. */
  BALANCED("Balanced", "Standard with 7 starting cards, 6 colors and three new cards: Again, Shield and Swap. A caught +2 or +4 bluff costs the stack once, not twice. The fairest mix in thousands of bot games.", GameConfig(
    BaseRules(startingHand = 7, punishmentMultiplierOnStack = 1), DeckRules(colors = 6, again = 1, shield = 1, swap = 1)));

  /** These rules, keeping the effects and combos someone made themselves. */
  fun applyTo(old: GameConfig) = config.withCustom(old)

  companion object {
    /** Null means the rules have been changed by hand. */
    fun of(c: GameConfig) = entries.firstOrNull { it.applyTo(c) == c }
  }
}

private fun GameConfig.withCustom(old: GameConfig) =
  copy(modules = modules.copy(customCombos = old.modules.customCombos, fieldEffects = modules.fieldEffects.copy(custom = old.modules.fieldEffects.custom)))

object ConfigJson {
  @OptIn(ExperimentalSerializationApi::class)
  private val json = Json {
    namingStrategy = JsonNamingStrategy.SnakeCase
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    explicitNulls = false
  }

  @Serializable
  private data class Root(val gameConfig: GameConfig)

  internal fun flat(c: GameConfig): Map<String, String> = buildMap {
    fun walk(path: String, e: JsonElement) { if (e is JsonObject) e.forEach { (k, v) -> walk(if (path.isEmpty()) k else "$path.$k", v) } else put(path, (e as? JsonPrimitive)?.content ?: e.toString()) }
    walk("", json.encodeToJsonElement(GameConfig.serializer(), c))
  }

  fun encode(config: GameConfig): String = json.encodeToString(Root.serializer(), Root(config))

  /** Accepts partial configs; missing knobs take their defaults. Throws IllegalArgumentException on bad input. */
  fun decode(text: String): GameConfig = json.decodeFromString(Root.serializer(), text).gameConfig.sanitized()
}
