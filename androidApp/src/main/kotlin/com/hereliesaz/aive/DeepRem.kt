package com.hereliesaz.aive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hereliesaz.geministrator.memory.DeepRemSchedule
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Deep REM (docs/architecture/SLEEP.md): the app is closed with processing left, so a scheduled background process finishes it. It builds the
 * memory layer without a screen, tells it the app is not running (deep REM: heavy short work, then heavy long work), drains, and stops.
 *
 * It runs only while neither a screen of the app ([AppScreens]) nor a swarm working with the app closed ([ClosedAppSwarms]) holds a memory
 * layer in this process: two layers consolidating the same databases at once would do the work twice.
 */
internal class DeepRemWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // The app's own layer is alive here: leave the work to it, and look again later.
        if (AppScreens.open || ClosedAppSwarms.working) return Result.retry()
        val client = HttpClient(OkHttp)
        val runtime = AndroidMemoryLayerRuntime(
            context = applicationContext,
            httpClient = client,
            cacheDirectory = applicationContext.cacheDir,
            orchestrationInstaller = AndroidOrchestrationSpecialistInstaller(applicationContext, client),
        )
        return try {
            runtime.attach()
            runtime.controller.setAppRunning(false)
            runtime.controller.drain()
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        } finally {
            runtime.close()
            client.close()
        }
    }
}

/** How many of the app's screens exist in this process, and with them a memory layer. */
internal object AppScreens {
    private val mutableCount = MutableStateFlow(0)
    val count: StateFlow<Int> = mutableCount.asStateFlow()

    val open: Boolean get() = count.value > 0

    fun created() = mutableCount.update { it + 1 }

    fun destroyed() = mutableCount.update { it - 1 }
}

/** Schedules and cancels deep REM's background process. One at a time: a new request replaces a waiting one. */
internal object DeepRemScheduler {
    private const val NAME = "aive-deep-rem"

    fun schedule(context: Context, schedule: DeepRemSchedule) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .setRequiresCharging(schedule.requiresChargingAndIdle)
            .setRequiresDeviceIdle(schedule.requiresChargingAndIdle)
            .build()
        val request = OneTimeWorkRequestBuilder<DeepRemWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
