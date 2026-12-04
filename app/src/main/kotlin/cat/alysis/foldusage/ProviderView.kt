package cat.alysis.foldusage

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Per-provider text of the Headroom and full-screen chart views. Pure JVM except [toggle]. */
object ProviderView {

    private val RESET = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

    /** "Claude" / "Codex": the subscription each logo stands for. */
    fun name(provider: String): String = if (provider == "openai") "Codex" else "Claude"

    /** "4h55" under a day, "3d 20h" beyond. */
    fun countdown(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0L) / 60_000L).toInt()
        return if (minutes < 24 * 60) "${minutes / 60}h${(minutes % 60).toString().padStart(2, '0')}"
        else "${minutes / (24 * 60)}d ${(minutes / 60) % 24}h"
    }

    /**
     * One line per window of [provider]: "5h: 12% used, 88% left · resets Fri 4 Dec 20:57 (in 4h55)".
     * A window without data says so and keeps its label. [only] keeps just those window ids.
     */
    fun windowLines(usage: UsageResponse?, provider: String, nowMs: Long, zone: ZoneId, only: Set<String>? = null): List<String> {
        val windows = usage?.providers?.get(provider)?.windows.orEmpty().filter { only == null || it.id in only }
        if (windows.isEmpty()) return listOf("No ${name(provider)} data yet")
        return windows.map { w ->
            val label = when (w.id) { "5h" -> "5 hours"; "weekly" -> "Week"; else -> w.label.ifBlank { w.id } }
            if (!w.available || w.usedPercent == null) return@map "$label: no data"
            val reset = w.resetsAt?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            val resetText = reset?.let { " \u00b7 resets ${RESET.format(it.atZone(zone))} (in ${countdown(it.toEpochMilli() - nowMs)})" } ?: ""
            "$label: ${w.usedPercent}% used, ${w.remainingPercent ?: (100 - w.usedPercent)}% left$resetText"
        }
    }

    /** Plan and extra-usage credits, or null when the bridge serves neither. */
    fun creditsLine(usage: UsageResponse?, provider: String): String? {
        val p = usage?.providers?.get(provider) ?: return null
        val c = p.credits
        val plan = p.plan?.let { "Plan ${it.replaceFirstChar(Char::uppercase)}" }
        val credits = when {
            c == null -> null
            c.unlimited == true -> "credits unlimited"
            c.hasCredits != null -> if (c.hasCredits) "credits balance ${fmt(c.balance)}" else "no extra credits"
            c.enabled == true -> "extra usage ${fmt(c.usedAmount)}${c.monthlyLimit?.let { " of ${fmt(it)}" } ?: ""}${c.currency?.let { " $it" } ?: ""} this month"
            c.enabled == false -> "extra usage off"
            else -> null
        }
        return listOfNotNull(plan, credits).joinToString(" \u00b7 ").ifBlank { null }
    }

    private fun fmt(v: Double?): String = v?.let { if (it == it.roundToInt().toDouble()) it.roundToInt().toString() else String.format(Locale.ENGLISH, "%.2f", it) } ?: "?"

    /**
     * The two logo buttons. The picked one sits on a filled pill; tapping the other
     * stores the choice in [store] and calls [onPick].
     */
    fun toggle(activity: Activity, store: UsageStore, dark: Boolean, onPick: () -> Unit): LinearLayout {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val buttons = mutableMapOf<String, ImageView>()
        fun paint() {
            for ((p, b) in buttons) {
                val on = p == store.selectedProvider
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (on) (if (dark) 0x33FFFFFF else 0x1F16201C) else Color.TRANSPARENT)
                    setStroke(dp(1), if (on) (if (dark) 0x99FFFFFF.toInt() else 0x9916201C.toInt()) else (if (dark) 0x33FFFFFF else 0x3316201C))
                }
                b.alpha = if (on) 1f else 0.45f
            }
        }
        for (p in DisplayState.PROVIDERS) {
            val b = ImageView(activity).apply {
                setImageResource(if (p == "openai") R.drawable.ic_mark_openai else R.drawable.ic_mark_anthropic)
                // The OpenAI mark is drawn white for the dark widget; ink it on light pages.
                if (p == "openai" && !dark) setColorFilter(0xFF16201C.toInt())
                setPadding(dp(12), dp(8), dp(12), dp(8))
                contentDescription = "Show ${name(p)}"
                isClickable = true
                setOnClickListener {
                    if (store.selectedProvider != p) {
                        store.selectedProvider = p
                        paint()
                        WidgetToggle.renderAll(activity)
                        onPick()
                    }
                }
            }
            buttons[p] = b
            row.addView(b, LinearLayout.LayoutParams(dp(52), dp(36)).apply { marginEnd = dp(8) })
        }
        paint()
        return row
    }
}
