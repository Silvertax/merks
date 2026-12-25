package de.silvertax.merks

import android.app.Application
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.widget.TextView
import de.silvertax.merks.parse.Kind
import de.silvertax.merks.parse.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import java.time.LocalDate

/** The widgets follow when the size of the print is changed in the phone's settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrintWatchTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val jobs: JobScheduler get() = app.getSystemService(JobScheduler::class.java)
    private val widgets get() = shadowOf(AppWidgetManager.getInstance(app))

    /** As Android starts it, up to the end of its work. */
    private fun ring(): PrintWatch {
        val service = Robolectric.buildService(PrintWatch::class.java).create().get()
        assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
        val until = System.currentTimeMillis() + 20_000
        while (!shadowOf(service).isJobFinished && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue(shadowOf(service).isJobFinished)
        return service
    }

    @Test fun onlyWithAWidgetOnTheHomeScreen() {
        Glance.refresh(app)
        assertNull(jobs.getPendingJob(PrintWatch.JOB))

        // A button has no print that would have to follow.
        widgets.createWidget(SpeakWidget::class.java, R.layout.widget_speak)
        Glance.refresh(app)
        assertNull(jobs.getPendingJob(PrintWatch.JOB))

        for (widget in listOf(NextWidget::class.java, AllInOneWidget::class.java, NotesWidget::class.java)) {
            jobs.cancelAll()
            widgets.createWidget(widget, R.layout.widget_next)
            Glance.refresh(app)
            val job = jobs.getPendingJob(PrintWatch.JOB)
            assertNotNull(widget.simpleName, job)
            assertEquals(
                listOf("content://settings/system/font_scale", "content://settings/secure/font_weight_adjustment"),
                job!!.triggerContentUris!!.map { it.uri.toString() },
            )
        }
    }

    @Test fun drawsTheWidgetsAnewAndGoesOnWatching() {
        Store.save(app, Parsed(Kind.APPOINTMENT, "Zahnarzt", LocalDate.now().plusDays(1).atTime(10, 0), null, false), "x")
        val id = widgets.createWidget(NextWidget::class.java, R.layout.widget_next)
        Glance.refresh(app)
        fun size() = widgets.getViewFor(id).findViewById<TextView>(R.id.next_title).textSize
        val before = size()

        RuntimeEnvironment.setFontScale(1.5f)
        // Android has the job on its list until it is over, but it rings only once per setting up.
        jobs.cancel(PrintWatch.JOB)
        ring()
        assertTrue("$before, then ${size()}", size() > before)
        assertNotNull(jobs.getPendingJob(PrintWatch.JOB))
    }

    @Test fun endsWithTheLastWidget() {
        ring()
        assertNull(jobs.getPendingJob(PrintWatch.JOB))
    }
}
