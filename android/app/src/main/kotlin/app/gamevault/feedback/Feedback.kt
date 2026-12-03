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
    Move, Victory, Defeat, Draw, Select,

    /** A slab pressed (haptic only). */
    Press,

    /** An illegal move (haptic only). */
    Reject,
}

/**
 * Low-latency sounds through SoundPool (preloaded at startup) and haptics
 * through the view, each switched by its own setting.
 */
class Feedback(context: Context, private val settings: SettingsRepository) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val loaded = mutableSetOf<Int>()
    private val sounds: Map<FeedbackEvent, Int>

    init {
        pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) synchronized(loaded) { loaded += id } }
        sounds = mapOf(
            FeedbackEvent.Move to pool.load(context, R.raw.move, 1),
            FeedbackEvent.Victory to pool.load(context, R.raw.victory, 1),
            FeedbackEvent.Defeat to pool.load(context, R.raw.defeat, 1),
            FeedbackEvent.Draw to pool.load(context, R.raw.draw, 1),
        )
    }

    fun play(event: FeedbackEvent, view: View?) {
        val s = settings.current
        if (s.sound) {
            sounds[event]?.let { id ->
                if (synchronized(loaded) { id in loaded }) pool.play(id, 1f, 1f, 1, 0, 1f)
            }
        }
        if (s.haptics && view != null) view.performHapticFeedback(hapticFor(event))
    }

    private fun hapticFor(event: FeedbackEvent): Int = when (event) {
        FeedbackEvent.Move -> HapticFeedbackConstants.KEYBOARD_TAP
        FeedbackEvent.Select, FeedbackEvent.Press -> HapticFeedbackConstants.CLOCK_TICK
        FeedbackEvent.Reject ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        FeedbackEvent.Victory ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
        FeedbackEvent.Defeat ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        FeedbackEvent.Draw ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK
    }
}
