package com.ichi.core

/**
 * Three dials that turn many numbers at once, from -2 (punished) over 0 (as it is) to 2 (rewarded). They always start from the
 * rules as they were, so turning one back undoes it.
 */
data class Tuning(val bluffing: Int = 0, val contesting: Int = 0, val patience: Int = 0) {
  fun applyTo(c: GameConfig): GameConfig {
    if (this == Tuning()) return c
    val m = c.modules
    val s = m.stackBluffing
    fun Int.by(n: Int, from: Int, to: Int) = if (n == 0) this else (this + n).coerceIn(minOf(from, this), maxOf(to, this))
    return c.copy(
      baseRules = c.baseRules.copy(
        // Drawing is what patient players do most.
        drawCount = c.baseRules.drawCount.by(if (patience < 0) 1 else 0, 1, 5),
        playAfterDraw = if (patience == -2) PlayAfterDraw.NONE else if (patience == 2) PlayAfterDraw.ANY_CARD else c.baseRules.playAfterDraw,
      ),
      modules = m.copy(
        stackBluffing = s.copy(
          bluffPenaltyPercent = when (bluffing) { -2 -> s.bluffPenaltyPercent * 2; -1 -> s.bluffPenaltyPercent * 3 / 2; 1 -> s.bluffPenaltyPercent * 3 / 4; 2 -> s.bluffPenaltyPercent / 2; else -> s.bluffPenaltyPercent },
          minCheaterDraw = s.minCheaterDraw.by(-bluffing, 1, 6),
          fixedContestDraw = s.fixedContestDraw.by(-contesting, 0, 6),
          catchReward = when (contesting) {
            2 -> CatchReward.TAKE_TURN_AND_DISCARD
            1 -> if (s.catchReward == CatchReward.NONE) CatchReward.TAKE_TURN else s.catchReward
            -2 -> CatchReward.NONE
            else -> s.catchReward
          },
          // Smaller stacks leave less to gain from anything but plain cards.
          maxStackSize = s.maxStackSize.by(-patience, 3, 8),
        ),
        jackpot = m.jackpot.copy(
          symmetricOnContest = m.jackpot.symmetricOnContest && contesting <= 0,
          contestorDraw = m.jackpot.contestorDraw.by(-contesting, 0, 10),
        ),
        square = m.square.copy(lightContest = m.square.lightContest || contesting > 0),
      ),
    ).sanitized()
  }
}

/** Every setting that differs, as its path with the old and the new value. */
fun GameConfig.changesTo(other: GameConfig): List<Triple<String, String, String>> = ConfigJson.flat(this).let { old ->
  ConfigJson.flat(other).mapNotNull { (k, v) -> old[k]?.takeIf { it != v }?.let { Triple(k, it, v) } }
}
