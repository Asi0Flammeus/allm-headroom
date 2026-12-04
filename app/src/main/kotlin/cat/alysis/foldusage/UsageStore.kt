package cat.alysis.foldusage

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

/**
 * App-private persistence: pairing config (base URL + bearer token), display
 * settings, and the last fetch outcome. The token never leaves this app-private
 * file; it grants read-only usage percentages over a tailnet-only listener.
 */
class UsageStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("usage", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString(KEY_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_URL, Endpoint.normalize(value)).apply()

    var token: String
        get() = prefs.getString(KEY_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TOKEN, value.trim()).apply()

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && token.isNotBlank()

    /** Background refresh cadence, one of [Refresh.CHOICES_MIN]. */
    var refreshMinutes: Int
        get() = Refresh.coerce(prefs.getInt(KEY_REFRESH_MIN, Refresh.DEFAULT_MIN))
        set(value) = prefs.edit().putInt(KEY_REFRESH_MIN, Refresh.coerce(value)).apply()

    /** Provider keys ("openai") and window keys ("anthropic/5h") the user hid from the widget. */
    var hidden: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_HIDDEN, value.toSet()).apply()

    /** Provider the Headroom and full-screen chart views show ("anthropic" / "openai"); the last choice sticks. */
    var selectedProvider: String
        get() = prefs.getString(KEY_PROVIDER, null)?.takeIf { it in DisplayState.PROVIDERS } ?: DisplayState.PROVIDERS.first()
        set(value) = prefs.edit().putString(KEY_PROVIDER, value).apply()

    /** When the last fetch attempt finished, success or not; 0 if never. */
    val lastAttemptAtMs: Long
        get() = prefs.getLong(KEY_ATTEMPT_AT, 0L)

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    /** Raw JSON body of the last 200 response that parsed cleanly; null if never. */
    val lastBody: String?
        get() = prefs.getString(KEY_BODY, null)

    val lastSuccessAtMs: Long
        get() = prefs.getLong(KEY_SUCCESS_AT, 0L)

    /** Non-null iff the MOST RECENT attempt failed. */
    val lastError: String?
        get() = prefs.getString(KEY_ERROR, null)

    fun saveSuccess(body: String, atMs: Long) {
        prefs.edit()
            .putString(KEY_BODY, body)
            .putLong(KEY_SUCCESS_AT, atMs)
            .putLong(KEY_ATTEMPT_AT, atMs)
            .remove(KEY_ERROR)
            .apply()
        recordCapacitySnapshot(body, atMs)
    }

    fun saveError(message: String, atMs: Long) {
        prefs.edit().putString(KEY_ERROR, message).putLong(KEY_ATTEMPT_AT, atMs).apply()
    }

    /** One local daily capacity observation per provider/window, kept for 30 days.
     * This is deliberately capacity history, not fabricated token-by-model data. */
    fun capacityHistory(): List<CapacitySnapshot> = try {
        val a = JSONArray(prefs.getString(KEY_HISTORY, "[]"))
        (0 until a.length()).map { i -> CapacitySnapshot.fromJson(a.getJSONObject(i)) }
    } catch (_: Exception) { emptyList() }

    private fun recordCapacitySnapshot(body: String, atMs: Long) {
        val day = Instant.ofEpochMilli(atMs).atZone(ZoneOffset.UTC).toLocalDate().toString()
        val entries = try {
            parseUsage(body).providers.flatMap { (provider, usage) -> usage.windows.mapNotNull { w ->
                w.remainingPercent?.let { CapacitySnapshot(day, provider, w.label.ifBlank { w.id }, it) }
            } }
        } catch (_: Exception) { return }
        val old = capacityHistory().filterNot { it.day == day }
        val merged = (old + entries).takeLast(30 * 8)
        prefs.edit().putString(KEY_HISTORY, JSONArray(merged.map { it.toJson() }).toString()).apply()
    }

    // The weekly view per provider: Anthropic keeps the original keys ("weekly_body"),
    // others get a suffix ("weekly_body_openai"), so 0.4.x data carries over.
    private fun key(base: String, provider: String) = if (provider == "anthropic") base else "${base}_$provider"

    /** Raw body of the last `/usage/weekly[/provider]` 200 that parsed; null if never. */
    fun weeklyBody(provider: String = "anthropic"): String? = prefs.getString(key(KEY_WEEKLY_BODY, provider), null)

    fun weeklySuccessAtMs(provider: String = "anthropic"): Long = prefs.getLong(key(KEY_WEEKLY_SUCCESS_AT, provider), 0L)

    /** Non-null iff the MOST RECENT weekly fetch for [provider] failed. */
    fun weeklyError(provider: String = "anthropic"): String? = prefs.getString(key(KEY_WEEKLY_ERROR, provider), null)

    fun saveWeeklySuccess(provider: String, body: String, parsed: WeeklyUsage, atMs: Long) {
        val history = key(KEY_WEEKLY_HISTORY, provider)
        prefs.edit()
            .putString(key(KEY_WEEKLY_BODY, provider), body)
            .putLong(key(KEY_WEEKLY_SUCCESS_AT, provider), atMs)
            .remove(key(KEY_WEEKLY_ERROR, provider))
            .putString(history, WeeklyHistory.merge(prefs.getString(history, null), parsed))
            .apply()
    }

    fun saveWeeklyError(provider: String, message: String) {
        prefs.edit().putString(key(KEY_WEEKLY_ERROR, provider), message).apply()
    }

    /** Per-window totals seen on this phone, newest first; survives the bridge losing its history. */
    fun weeklyHistory(provider: String = "anthropic"): List<WeeklyHistory.Entry> =
        WeeklyHistory.parse(prefs.getString(key(KEY_WEEKLY_HISTORY, provider), null))

    private companion object {
        const val KEY_URL = "base_url"
        const val KEY_TOKEN = "token"
        const val KEY_BODY = "last_body"
        const val KEY_SUCCESS_AT = "last_success_at"
        const val KEY_ERROR = "last_error"
        const val KEY_HISTORY = "capacity_history"
        const val KEY_ATTEMPT_AT = "last_attempt_at"
        const val KEY_REFRESH_MIN = "refresh_minutes"
        const val KEY_PROVIDER = "selected_provider"
        const val KEY_HIDDEN = "hidden"
        const val KEY_WEEKLY_BODY = "weekly_body"
        const val KEY_WEEKLY_SUCCESS_AT = "weekly_success_at"
        const val KEY_WEEKLY_ERROR = "weekly_error"
        const val KEY_WEEKLY_HISTORY = "weekly_history"
    }
}

data class CapacitySnapshot(val day: String, val provider: String, val window: String, val remaining: Int) {
    fun toJson() = JSONObject().put("day", day).put("provider", provider).put("window", window).put("remaining", remaining)
    companion object { fun fromJson(o: JSONObject) = CapacitySnapshot(o.getString("day"), o.getString("provider"), o.getString("window"), o.getInt("remaining")) }
}
