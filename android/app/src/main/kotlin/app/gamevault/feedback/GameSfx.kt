package app.gamevault.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import androidx.compose.runtime.staticCompositionLocalOf
import app.gamevault.R
import app.gamevault.data.SettingsRepository

/** Per-game sound effects from the CC0 bank (see assets/sound_credits.txt). */
enum class GameSfx {
    DiceRoll,
    DiceLand,
    CardFlip,
    CardPlace,
    Shuffle,
    Chip,
    Pop,
    Pour,
    Splash,
    Thud,
    Bounce,
    Coin,
    Bell,
    Swoosh,
}

/**
 * Game effects through their own SoundPool (preloaded at startup),
 * gated only by the sound setting — no haptic channel here.
 */
class GameSfxPlayer(
    context: Context,
    private val settings: SettingsRepository,
) {
    private val pool: SoundPool =
        SoundPool
            .Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            ).build()

    private val loaded = mutableSetOf<Int>()

    // Keep a brief load-race request, but never play it after the game state
    // has moved on; delayed effects feel worse than dropping a stale sound.
    private val pending = mutableMapOf<GameSfx, Long>()
    private var soundsReady = false
    private var sounds: Map<GameSfx, Int> = emptyMap()

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            val toFire =
                synchronized(loaded) {
                    if (status == 0) loaded += id
                    if (!soundsReady) {
                        emptyList()
                    } else {
                        val now = SystemClock.elapsedRealtime()
                        val matching = pending.filterKeys { sounds[it] == id }
                        pending.keys.removeAll(matching.keys)
                        matching.filterValues { now - it <= MAX_PENDING_AGE_MS }.keys.toList()
                    }
                }
            if (status == 0 && toFire.isNotEmpty() && settings.current.sound) {
                toFire.forEach { pool.play(id, 1f, 1f, 1, 0, 1f) }
            }
        }
        sounds =
            mapOf(
                GameSfx.DiceRoll to pool.load(context, R.raw.dice_roll, 1),
                GameSfx.DiceLand to pool.load(context, R.raw.dice_land, 1),
                GameSfx.CardFlip to pool.load(context, R.raw.card_flip, 1),
                GameSfx.CardPlace to pool.load(context, R.raw.card_place, 1),
                GameSfx.Shuffle to pool.load(context, R.raw.shuffle, 1),
                GameSfx.Chip to pool.load(context, R.raw.chip, 1),
                GameSfx.Pop to pool.load(context, R.raw.pop, 1),
                GameSfx.Pour to pool.load(context, R.raw.pour, 1),
                GameSfx.Splash to pool.load(context, R.raw.splash, 1),
                GameSfx.Thud to pool.load(context, R.raw.thud, 1),
                GameSfx.Bounce to pool.load(context, R.raw.bounce, 1),
                GameSfx.Coin to pool.load(context, R.raw.coin, 1),
                GameSfx.Bell to pool.load(context, R.raw.bell, 1),
                GameSfx.Swoosh to pool.load(context, R.raw.swoosh, 1),
            )
        synchronized(loaded) { soundsReady = true }
    }

    fun play(sfx: GameSfx) {
        if (!settings.current.sound) return
        sounds[sfx]?.let { id ->
            if (synchronized(loaded) { id in loaded }) {
                pool.play(id, 1f, 1f, 1, 0, 1f)
            } else {
                synchronized(loaded) { pending[sfx] = SystemClock.elapsedRealtime() }
            }
        }
    }

    private companion object {
        const val MAX_PENDING_AGE_MS = 250L
    }
}

/** Null in previews/tests (no-op); provided once at the root in MainActivity. */
val LocalGameSfx = staticCompositionLocalOf<GameSfxPlayer?> { null }
