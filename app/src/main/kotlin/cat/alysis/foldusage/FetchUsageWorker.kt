package cat.alysis.foldusage

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.Duration

/**
 * Fetches /usage and /usage/weekly from the paired bridge, persists each
 * outcome, re-renders all widget instances of both providers. Always returns
 * success: the periodic tick (user-chosen cadence, 15 min by default) is the
 * retry; explicit error state is the user-visible signal.
 */
class FetchUsageWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val store = UsageStore(applicationContext)
        if (store.isConfigured) {
            fetchInto(store)
            fetchWeeklyInto(store, "anthropic", "/usage/weekly")
            fetchWeeklyInto(store, "openai", "/usage/weekly/openai")
        }
        WidgetRenderer.updateAll(applicationContext)
        WeeklyWidgetRenderer.updateAll(applicationContext)
        return Result.success()
    }

    /** The weekly views are their own requests so an older bridge (404 there) never breaks the main widget. */
    private fun fetchWeeklyInto(store: UsageStore, provider: String, path: String) {
        try {
            val resp = Http.get("${store.baseUrl}$path", store.token)
            when (resp.code) {
                200 -> store.saveWeeklySuccess(provider, resp.body, parseWeekly(resp.body), System.currentTimeMillis())
                404 -> store.saveWeeklyError(provider, "bridge has no weekly view yet")
                else -> store.saveWeeklyError(provider, Http.describeStatus(resp.code, resp.body))
            }
        } catch (e: Exception) {
            store.saveWeeklyError(provider, Http.describeFailure(e))
        }
    }

    private fun fetchInto(store: UsageStore) {
        try {
            val resp = Http.get("${store.baseUrl}/usage", store.token)
            if (resp.code == 200) {
                parseUsage(resp.body) // reject bodies the renderer can't use
                store.saveSuccess(resp.body, System.currentTimeMillis())
            } else {
                store.saveError(Http.describeStatus(resp.code, resp.body), System.currentTimeMillis())
            }
        } catch (e: Exception) {
            store.saveError(Http.describeFailure(e), System.currentTimeMillis())
        }
    }

    companion object {
        private const val PERIODIC = "usage-periodic"
        private const val NOW = "usage-now"

        /** Periodic fetch at the user's cadence (WorkManager floor: 15 min), network-gated. */
        fun schedulePeriodic(context: Context, policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP) {
            val minutes = UsageStore(context).refreshMinutes.toLong()
            val request = PeriodicWorkRequestBuilder<FetchUsageWorker>(Duration.ofMinutes(minutes))
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, policy, request)
        }

        fun refreshNow(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, refreshNowRequest())
        }

        /**
         * A user-asked fetch runs at once, without the periodic tick's network constraint:
         * CONNECTED means a VALIDATED network to JobScheduler, so a bridge reachable on the
         * tailnet from a network without internet validation was never fetched and the widget
         * kept its old data silently. Unreachable now is saved as an error ("offline").
         */
        fun refreshNowRequest(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<FetchUsageWorker>().build()

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }

        private fun networkConstraints() = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
    }
}
