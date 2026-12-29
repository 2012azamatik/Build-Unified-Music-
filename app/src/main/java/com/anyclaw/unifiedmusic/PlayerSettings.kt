package com.anyclaw.unifiedmusic

import android.content.Context

object PlayerSettings {
    private const val PREFS = "unified_player_prefs"
    private const val KEY_AUTO_SKIP = "auto_skip_on_error"
    private const val KEY_SPEED = "playback_speed"
    private const val KEY_SLEEP_UNTIL = "sleep_until_ms"
    private const val KEY_SLEEP_TRACK = "sleep_track_id"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isAutoSkipEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SKIP, true)

    fun setAutoSkipEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SKIP, enabled).apply()
    }

    fun getPlaybackSpeed(context: Context): Float =
        prefs(context).getFloat(KEY_SPEED, 1f).coerceIn(0.5f, 3f)

    fun setPlaybackSpeed(context: Context, speed: Float) {
        prefs(context).edit().putFloat(KEY_SPEED, speed.coerceIn(0.5f, 3f)).apply()
    }

    fun setSleepMinutes(context: Context, minutes: Int) {
        if (minutes <= 0) {
            clearSleep(context)
        } else {
            val until = System.currentTimeMillis() + minutes * 60_000L
            prefs(context).edit()
                .putLong(KEY_SLEEP_UNTIL, until)
                .remove(KEY_SLEEP_TRACK)
                .apply()
        }
    }

    fun setSleepAfterCurrentTrack(context: Context, mediaId: String) {
        if (mediaId.isBlank()) {
            clearSleep(context)
        } else {
            prefs(context).edit()
                .putString(KEY_SLEEP_TRACK, mediaId)
                .remove(KEY_SLEEP_UNTIL)
                .apply()
        }
    }

    fun clearSleep(context: Context) {
        prefs(context).edit()
            .remove(KEY_SLEEP_UNTIL)
            .remove(KEY_SLEEP_TRACK)
            .apply()
    }

    fun getSleepUntilMs(context: Context): Long =
        prefs(context).getLong(KEY_SLEEP_UNTIL, 0L)

    fun getSleepTrackMediaId(context: Context): String? =
        prefs(context).getString(KEY_SLEEP_TRACK, null)?.takeIf { it.isNotBlank() }

    fun getSleepRemainingSeconds(context: Context): Int {
        val until = getSleepUntilMs(context)
        if (until <= 0L) return 0
        val leftMs = until - System.currentTimeMillis()
        if (leftMs <= 0L) return 0
        return ((leftMs + 999L) / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
}
