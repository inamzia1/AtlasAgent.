package com.atlas.sovereign

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import com.atlas.sovereign.core.StudyTopics
import java.io.ByteArrayOutputStream
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

object Study {
    private const val JOB = 4401
    private fun prefs(c: Context) = c.getSharedPreferences("code-study",Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("enabled",false)
    fun report(c: Context) = prefs(c).getString("report","No web study yet.").orEmpty()
    fun enable(c: Context, on: Boolean) {
        val jobs=checkNotNull(c.getSystemService(JobScheduler::class.java))
        if (on) {
            val job=JobInfo.Builder(JOB,ComponentName(c,StudyService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(true).setPeriodic(24L*60*60*1000).build()
            check(jobs.schedule(job)==JobScheduler.RESULT_SUCCESS) { "Android could not schedule study." }
        } else jobs.cancel(JOB)
        prefs(c).edit().putBoolean("enabled",on).apply()
    }
    fun restore(c: Context) {
        if (enabled(c) && c.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB)==null)
            runCatching { enable(c,true) }.onFailure { prefs(c).edit().putBoolean("enabled",false).apply() }
    }
    // Fixed URLs only. No app data, prompt, selection or notification is used in a request.
    fun download(slug: String): String {
        val connection=URL(StudyTopics.url(slug)).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=9000
            connection.readTimeout=12000
            connection.useCaches=false
            connection.requestMethod="GET"
            connection.setRequestProperty("Accept","text/plain")
            check(connection.responseCode == 200)
            val out=ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val bytes=ByteArray(8192)
                while (true) {
                    val n=input.read(bytes)
                    if (n<0) break
                    check(!Thread.currentThread().isInterrupted && out.size()+n <= 256000)
                    out.write(bytes,0,n)
                }
            }
            return out.toString("UTF-8")
        } finally { connection.disconnect() }
    }
    @Synchronized fun refresh(c: Context, scheduled: Boolean = false): String {
        var total=0
        var updated=0
        Project(c).use { db ->
            for(slug in StudyTopics.files) {
                if(Thread.currentThread().isInterrupted || (scheduled && !enabled(c))) return "Study stopped."
                runCatching {
                    val items=StudyTopics.entries(slug,download(slug))
                    if (!Thread.currentThread().isInterrupted && (!scheduled || enabled(c))) {
                        db.replaceWeb(slug,items)
                        updated++
                        total+=items.size
                    }
                }
            }
        }
        val now=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date())
        val result = if (updated==0) "Could not update. Previous notes kept." else
            "$updated of 5 topics updated · $total reference entries."
        prefs(c).edit().putString("report",result+" "+now).apply()
        return result
    }
}
class StudyService : JobService() {
    private val worker=Executors.newSingleThreadExecutor()
    private var current: java.util.concurrent.Future<*>? = null
    @Volatile private var stopped=false
    override fun onStartJob(p: JobParameters): Boolean {
        if (!Study.enabled(this)) return false
        stopped=false
        current=worker.submit {
            try { Study.refresh(this,true) }
            finally { if(!stopped) jobFinished(p,false) }
        }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean {
        stopped=true
        current?.cancel(true)
        return false
    }
    override fun onDestroy() { worker.shutdownNow();super.onDestroy() }
}
