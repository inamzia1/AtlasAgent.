package com.atlas.sovereign

import android.app.Activity
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.graphics.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.atlas.sovereign.core.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class PhaseFourTest {
    private val c=ApplicationProvider.getApplicationContext<Context>()
    private fun isolated(test:(Project)->Unit) {
        val db="test-"+UUID.randomUUID()
        try {Project(c,db).use {test(it)}} finally { c.deleteDatabase(db) }
    }
    @Test fun editsActualSourceExportsTreeAndReverts() = isolated { p ->
        assertTrue(p.files.size>20)
        assertEquals(CustomReplies.entries,CodeTools.readPairs(p.read(CodeTools.CUSTOM)))
        val file=CodeTools.FUNCTIONS
        val before=p.read(file)
        val now=CodeTools.edit(before,0,0,"fun sumForTest(n: Int) = n + n")
        p.save(file,before,now)
        assertEquals(now,p.read(file))
        assertTrue(runCatching { p.save(file,before,"anything") }.isFailure)
        assertTrue(runCatching { p.save(CodeTools.CUSTOM,p.read(CodeTools.CUSTOM),"invalid") }.isFailure)
        val out=ByteArrayOutputStream()
        p.export(out)
        val files=mutableMapOf<String,String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { input ->
            while(true){
                val entry=input.nextEntry ?: break
                files[entry.name]=input.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(now,files[file])
        assertTrue(files.keys.containsAll(listOf("settings.gradle","app/build.gradle","scripts/fetch-voice.sh",
            "scripts/fetch-runtime.sh","runtime/src/main/cpp/CMakeLists.txt","runtime/src/main/cpp/inference.cpp",
            "app/src/main/java/com/atlas/sovereign/StudioActivity.kt")))
        assertTrue(files.keys.none { it.contains("project.zip") || it.endsWith(".gguf") })
        assertEquals(before,p.undo(file,now))
        assertFalse(p.undoable(file))
        println("ATLAS SOURCE: "+files.size+" files exported, "+p.files.size+" Kotlin files editable")
    }
    @Test fun studiesLiveReferenceFixtureAndRetainsFeedback()=isolated { p ->
        p.teach("Use Long to prevent overflow",true)
        p.teach("Use Long to prevent overflow",true)
        val live=runCatching { Study.download("functions") }
        println("ATLAS STUDY: Android HTTPS "+(if(live.isSuccess) "fetched functions.md" else "unavailable, using downloaded fixture"))
        val data=live.getOrElse { File(c.filesDir,"functions.md").readText() }
        val notes=StudyTopics.entries("functions",data)
        assertTrue(notes.size>=3)
        p.replaceWeb("functions",notes)
        p.replaceWeb("functions",notes)
        assertEquals(notes.distinct().size+1,p.lessons().size)
        assertTrue(CodeTools.best("overflow",p.lessons()).first().title.startsWith("Avoid"))
        println("ATLAS STUDY: "+notes.size+" Kotlin reference entries from functions.md")
        p.forgetWeb()
        p.forget(p.lessons().single())
        assertTrue(p.lessons().isEmpty())
    }
    @Test fun androidSchedulesAndCancelsDailyStudy(){
        val state=Study.enabled(c)
        try {
            Study.enable(c,true)
            val jobs=checkNotNull(c.getSystemService(JobScheduler::class.java))
            val job=jobs.allPendingJobs.first { it.service.className==StudyService::class.java.name }
            assertTrue(job.isPeriodic && job.isRequireCharging)
            assertEquals(86400000L,job.intervalMillis)
            Study.enable(c,false)
            assertNull(jobs.getPendingJob(job.id))
        } finally {Study.enable(c,state)}
    }
    @Test fun readsRealPixelsLocally(){
        val picture=Bitmap.createBitmap(1200,320,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(picture)
        canvas.drawColor(Color.WHITE)
        canvas.drawText("ATLAS STUDIO",70f,200f,Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.BLACK;textSize=114f;typeface=Typeface.DEFAULT_BOLD
        })
        val done=CountDownLatch(1)
        var actual=""
        ScreenReader.recognize(picture){actual=it;done.countDown()}
        assertTrue(done.await(50,TimeUnit.SECONDS))
        println("ATLAS OCR: "+actual)
        assertTrue(actual,actual.contains("ATLAS",true) && actual.contains("STUDIO",true))
        assertEquals("",ScreenReader.safeForDisplay("Verification code"))
    }
    @Test fun cancelledScreenCannotReappear(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val ticket=Reading.start("Test")
            Reading.clear()
            Reading.finish(ticket,"stale result")
            assertEquals("",Reading.text)
            assertFalse(Reading.capturing)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class StudioScreenTest {
    @get:Rule val ui=createAndroidComposeRule<StudioActivity>()
    @Test fun editActivateAndUndoByButton(){
        val previous=Project(ui.activity).use { it.liveReply("study time") }
        ui.onNodeWithTag("add-phrase").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("Try the example").performSemanticsAction(SemanticsActions.OnClick)
        val expected=if (previous=="Open your notes.") "Review your notes." else "Open your notes."
        if (expected!="Open your notes.")
            ui.onNodeWithTag("change-request").performTextReplacement("When I say study time, say "+expected)
        ui.onNodeWithTag("propose").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("save-source").performClick()
        ui.onNodeWithText("Saved. Your voice replies are active.").assertExists()
        Project(ui.activity).use { p ->
            assertEquals(expected,p.liveReply("study time"))
            ui.onNodeWithText("Undo save").performSemanticsAction(SemanticsActions.OnClick)
            ui.onNodeWithTag("undo-source").performClick()
            ui.onNodeWithText("Last save undone.").assertExists()
            assertEquals(previous,p.liveReply("study time"))
        }
    }
    @Test fun imageTextRequiresExplicitTransfer(){
        ui.onNodeWithTag("studio-2").performClick()
        ui.onNodeWithTag("capture").assertExists()
        ui.runOnIdle { Reading.finish(Reading.start("reading"),"Sample error in text") }
        ui.onNodeWithTag("recognized").assertTextContains("Sample error in text",substring=true)
        ui.onNodeWithText("Use in code request").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("change-request").assertTextContains("Sample error in text",substring=true)
        ui.onNodeWithTag("propose").assertIsNotEnabled()
        ui.runOnIdle { Reading.clear() }
    }
}

@RunWith(AndroidJUnit4::class)
class TextSelectionTest {
    @get:Rule val ui=createEmptyComposeRule()
    @Test fun sharedTextCanOnlyBeCopiedOrCancelled(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val intent=Intent(ctx,TextActionActivity::class.java).setAction(Intent.ACTION_SEND)
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT,"A short passage")
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,false)
        ActivityScenario.launchActivityForResult<TextActionActivity>(intent).use { scenario ->
            ui.onNodeWithTag("edit-selection").assertTextContains("A short passage",substring=true)
            ui.onNodeWithText("Copy and close").assertExists()
            ui.onNodeWithText("Replace selection").assertDoesNotExist()
            ui.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(Activity.RESULT_CANCELED,scenario.result.resultCode)
        }
    }
    @Test fun returnsOnlyTheConfirmedReplacement(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val intent=Intent(ctx,TextActionActivity::class.java).setAction(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT,"my notes")
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,false)
        ActivityScenario.launchActivityForResult<TextActionActivity>(intent).use { scenario ->
            ui.onNodeWithTag("return-selection").assertIsNotEnabled()
            ui.onNodeWithText("Uppercase").performSemanticsAction(SemanticsActions.OnClick)
            ui.onNodeWithTag("return-selection").performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(Activity.RESULT_OK,scenario.result.resultCode)
            assertEquals("MY NOTES",scenario.result.resultData?.getStringExtra(Intent.EXTRA_PROCESS_TEXT))
        }
    }
}
