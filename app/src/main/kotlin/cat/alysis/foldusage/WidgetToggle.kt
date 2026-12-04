package cat.alysis.foldusage

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * The Anthropic/OpenAI logo pair on both home-screen widgets. The picked mark sits on a
 * pill, the other is dimmed. A tap broadcasts to [UsageWidgetProvider], which stores the
 * choice in the same `selected_provider` pref the app views read, then repaints every widget.
 */
object WidgetToggle {

    const val ACTION_SELECT = "cat.alysis.foldusage.SELECT_PROVIDER"
    private const val EXTRA_PROVIDER = "provider"

    private fun buttonId(provider: String) = if (provider == "openai") R.id.toggle_openai else R.id.toggle_anthropic

    fun bind(context: Context, v: RemoteViews, selected: String) {
        DisplayState.PROVIDERS.forEachIndexed { i, p ->
            val id = buttonId(p)
            val on = p == selected
            v.setInt(id, "setBackgroundResource", if (on) R.drawable.widget_logo_on else R.drawable.widget_logo_off)
            v.setInt(id, "setImageAlpha", if (on) 255 else 110)
            val intent = Intent(context, UsageWidgetProvider::class.java)
                .setAction(ACTION_SELECT)
                .putExtra(EXTRA_PROVIDER, p)
            v.setOnClickPendingIntent(
                id,
                PendingIntent.getBroadcast(context, 20 + i, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        }
    }

    /** Handles a logo tap from either widget. */
    fun onSelect(context: Context, intent: Intent) {
        val p = intent.getStringExtra(EXTRA_PROVIDER)?.takeIf { it in DisplayState.PROVIDERS } ?: return
        UsageStore(context).selectedProvider = p
        renderAll(context)
    }

    /** Repaints both widget kinds; the app calls it too after its own toggle. */
    fun renderAll(context: Context) {
        WidgetRenderer.updateAll(context)
        WeeklyWidgetRenderer.updateAll(context)
    }
}
