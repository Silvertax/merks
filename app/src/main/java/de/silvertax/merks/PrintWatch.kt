package de.silvertax.merks

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings

/**
 * Started by Android when the size of the print, or bold text, was changed in the phone's settings. The
 * widgets are drawn for the print there was, and unlike a change of the display size nothing tells them:
 * they kept the old look until something else made Merks draw them. Only set up while one of them is on
 * the home screen.
 */
class PrintWatch : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            Glance.refresh(this)
            // It rings once per setting up, and counts as set up until it is over.
            if (Glance.shown(this)) setUp(this)
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        internal const val JOB = 72

        /** "Bold text", see [android.content.res.Configuration.fontWeightAdjustment]. */
        private const val BOLD = "font_weight_adjustment"

        /** Once per drawing of the widgets, so it costs next to nothing when it is set up already. */
        fun start(ctx: Context, needed: Boolean) {
            val jobs = ctx.getSystemService(JobScheduler::class.java) ?: return
            val there = runCatching { jobs.getPendingJob(JOB) != null }.getOrDefault(false)
            if (there == needed) return
            if (needed) setUp(ctx) else jobs.cancel(JOB)
        }

        private fun setUp(ctx: Context) {
            val job = JobInfo.Builder(JOB, ComponentName(ctx, PrintWatch::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(Settings.System.getUriFor(Settings.System.FONT_SCALE), 0))
                .addTriggerContentUri(JobInfo.TriggerContentUri(Settings.Secure.getUriFor(BOLD), 0))
                // The slider in the settings goes through some sizes: once it rests, and the phone has the new one.
                .setTriggerContentUpdateDelay(1_500L)
                .setTriggerContentMaxDelay(6_000L)
                .build()
            runCatching { ctx.getSystemService(JobScheduler::class.java).schedule(job) }
        }
    }
}
