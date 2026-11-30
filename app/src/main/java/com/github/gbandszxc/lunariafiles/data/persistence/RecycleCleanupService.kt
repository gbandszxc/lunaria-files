package com.github.gbandszxc.lunariafiles.data.persistence

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class RecycleCleanupService : JobService() {
    private var cleanup: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        cleanup = CoroutineScope(Dispatchers.Main).launch {
            val retry = try {
                RecycleBinRepository(applicationContext).entries()
                false
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cleanup?.cancel()
        return true
    }

    companion object {
        internal fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val jobId = 0x4C554E
            if (scheduler.allPendingJobs.any { it.id == jobId }) return
            scheduler.schedule(JobInfo.Builder(jobId, ComponentName(context, RecycleCleanupService::class.java))
                .setPeriodic(TimeUnit.HOURS.toMillis(4))
                .setPersisted(true)
                .build())
        }
    }
}
