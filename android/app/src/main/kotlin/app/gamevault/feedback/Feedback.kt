package app.gamevault.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import app.gamevault.R
import app.gamevault.data.SettingsRepository

/** Game feedback: one sound and one haptic per event (PARITY.md, shared behaviour). */
enum class FeedbackEvent {
    Move,
    Victory,
    Defeat,
    Draw,
    Select,

    /** An illegal move (quiet sample + haptic). */
    Reject,

    /**
     * Simon pad tones, one per pad (0–7): pads 0–3 use their real
     * recorded/synthesized samples (`simon0`–`simon3`); pads 4–7
     * (Medium/Hard) reuse `simon0`–`simon3` at natural pitch for now
     * (distinct samples for pads 4–7 are a follow-up) — distinctness
     * for them also comes from the pad visuals and haptics.
     */
    SimonTone0,
    SimonTone1,
    SimonTone2,
    SimonTone3,
    SimonTone4,
    SimonTone5,
    SimonTone6,
    SimonTone7,
}

/**
 * Low-latency sounds through SoundPool (preloaded at startup) and haptics
 * through the view, each switched by its own setting.
 */
class Feedback(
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

    // Plays requested before their sample finished loading: one per event,
    // fired when that sample's load completes instead of being dropped.
    private val pending = mutableSetOf<FeedbackEvent>()
    private var soundsReady = false
    private var sounds: Map<FeedbackEvent, Int> = emptyMap()

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            val toFire =
                synchronized(loaded) {
                    if (status == 0) loaded += id
                    if (!soundsReady) {
                        emptyList()
                    } else {
                        pending.filter { sounds[it] == id }.also { pending.removeAll(it.toSet()) }
                    }
                }
            if (status == 0 && toFire.isNotEmpty() && settings.current.sound) {
                toFire.forEach { pool.play(id, 1f, 1f, 1, 0, playbackRate(it)) }
            }
        }
        // CC0 bank (see assets/sound_credits.txt): each event has its own
        // sample. Simon pads 4–7 reuse pads 0–3 samples at natural pitch.
        val simon0 = pool.load(context, R.raw.simon0, 1)
        val simon1 = pool.load(context, R.raw.simon1, 1)
        val simon2 = pool.load(context, R.raw.simon2, 1)
        val simon3 = pool.load(context, R.raw.simon3, 1)
        sounds =
            mapOf(
                FeedbackEvent.Move to pool.load(context, R.raw.move, 1),
                FeedbackEvent.Victory to pool.load(context, R.raw.victory, 1),
                FeedbackEvent.Defeat to pool.load(context, R.raw.defeat, 1),
                FeedbackEvent.Draw to pool.load(context, R.raw.draw, 1),
                // Select intentionally unmapped: haptic-only (see fixH88).
                FeedbackEvent.Reject to pool.load(context, R.raw.reject, 1),
                FeedbackEvent.SimonTone0 to simon0,
                FeedbackEvent.SimonTone1 to simon1,
                FeedbackEvent.SimonTone2 to simon2,
                FeedbackEvent.SimonTone3 to simon3,
                FeedbackEvent.SimonTone4 to simon0,
                FeedbackEvent.SimonTone5 to simon1,
                FeedbackEvent.SimonTone6 to simon2,
                FeedbackEvent.SimonTone7 to simon3,
            )
        synchronized(loaded) { soundsReady = true }
    }

    fun play(
        event: FeedbackEvent,
        view: View?,
    ) {
        val s = settings.current
        if (s.sound) {
            sounds[event]?.let { id ->
                if (synchronized(loaded) { id in loaded }) {
                    pool.play(id, 1f, 1f, 1, 0, playbackRate(event))
                } else {
                    // Sample not decoded yet: queue one play for when it loads.
                    synchronized(loaded) { pending += event }
                }
            }
        }
        if (s.haptics && view != null) view.performHapticFeedback(hapticFor(event))
    }

    /** Natural pitch for every event: Simon tones are real samples now. */
    private fun playbackRate(event: FeedbackEvent): Float = 1f

    private fun hapticFor(event: FeedbackEvent): Int = when (event) {
        FeedbackEvent.Move -> {
            HapticFeedbackConstants.KEYBOARD_TAP
        }

        FeedbackEvent.Select -> {
            HapticFeedbackConstants.CLOCK_TICK
        }

        FeedbackEvent.Reject -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        }

        FeedbackEvent.Victory -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
        }

        FeedbackEvent.Defeat -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        }

        FeedbackEvent.Draw -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK
        }

        // One distinct constant per Simon pad, reusing only the
        // constants above: light tap → tick → gesture-end click → long press.
        FeedbackEvent.SimonTone0 -> {
            HapticFeedbackConstants.KEYBOARD_TAP
        }

        FeedbackEvent.SimonTone1 -> {
            HapticFeedbackConstants.CLOCK_TICK
        }

        FeedbackEvent.SimonTone2 -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK
        }

        FeedbackEvent.SimonTone3 -> {
            HapticFeedbackConstants.LONG_PRESS
        }

        // Pads 4–7 cycle the same four constants in the same order.
        FeedbackEvent.SimonTone4 -> {
            HapticFeedbackConstants.KEYBOARD_TAP
        }

        FeedbackEvent.SimonTone5 -> {
            HapticFeedbackConstants.CLOCK_TICK
        }

        FeedbackEvent.SimonTone6 -> {
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK
        }

        FeedbackEvent.SimonTone7 -> {
            HapticFeedbackConstants.LONG_PRESS
        }
    }
}
