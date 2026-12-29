package com.ichi.game

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log

/** Short sounds for what happens at the table. They follow the media volume. */
object Sounds {
  enum class Sound(val file: Int) {
    CARD(R.raw.card), STACK(R.raw.stack), DRAW(R.raw.draw), SHUFFLE(R.raw.shuffle), PLUS(R.raw.plus), SKIP(R.raw.skip), REVERSE(R.raw.reverse),
    BLUFF(R.raw.bluff), TRUTH(R.raw.truth), TURN(R.raw.turn), AGAIN(R.raw.again), ICHI(R.raw.ichi), FIELD(R.raw.field), SHIELD(R.raw.shield),
    OUT(R.raw.out), WIN(R.raw.win), LOSE(R.raw.lose), SWAP(R.raw.swap), TICK(R.raw.tick), NO(R.raw.no),
  }

  @Volatile var on = false
  private var pool: SoundPool? = null
  private val ids = IntArray(Sound.entries.size)

  /** Loads everything, so that nothing comes late. */
  fun open(context: Context) {
    if (pool != null) return
    try {
      pool = SoundPool.Builder().setMaxStreams(6).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
        .also { p -> Sound.entries.forEach { ids[it.ordinal] = p.load(context.applicationContext, it.file, 1) } }
    } catch (e: RuntimeException) { Log.w("Ichi", "No sound", e) }
  }

  fun close() { pool?.release(); pool = null }

  fun play(s: Sound, volume: Float = 1f, pitch: Float = 1f) {
    if (on) pool?.play(ids[s.ordinal], volume, volume, 1, 0, pitch)
  }
}
