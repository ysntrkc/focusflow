package dev.ysntrkc.focusflow.android.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.ysntrkc.focusflow.android.FocusFlowApplication
import dev.ysntrkc.focusflow.app.AppGraph
import dev.ysntrkc.focusflow.app.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext

/** Tells the graph at once when a network arrives or changes, while the process lives. */
fun watchNetwork(context: Context, graph: AppGraph) {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val main = ContextCompat.getMainExecutor(context)
    connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = main.execute { graph.networkReturned() }
    })
}

/** Leaves a job with the system for as long as something is unsent, so it goes out with the app closed. */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun sendLaterWhenUnsent(context: Context, graph: AppGraph) {
    graph.state.flatMapLatest { (it as? AppState.SignedIn)?.session?.unsentWork ?: emptyFlow() }
        .collect { unsent -> if (unsent) SyncWorker.enqueue(context) }
}

/** The reconnect steps of §3.13 with the app closed: once there is a network, and again until it is all sent. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        val graph = (applicationContext as FocusFlowApplication).graph
        val session = (graph.state.first { it != AppState.Loading } as? AppState.SignedIn)?.session
            ?: return@withContext Result.success()
        val reached = session.syncNow()
        when {
            session.unsentWork.first() -> Result.retry()
            // News for the widget is not worth many tries; the next update asks again.
            !reached && runAttemptCount < MAX_REFRESH_RETRIES -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        const val NAME = "sync"
        private const val MAX_REFRESH_RETRIES = 2

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
