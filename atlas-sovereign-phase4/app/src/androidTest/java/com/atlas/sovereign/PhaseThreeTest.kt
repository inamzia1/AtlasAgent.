package com.atlas.sovereign

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.*
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.atlas.sovereign.core.*
import com.atlas.sovereign.storage.PlanStore
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PhaseThreeTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    @Test fun planSurvivesReload() {
        val ns = "test-"+UUID.randomUUID()
        val plan = Plan.edited("id","Review notes","Study\nQuiz").toggle(0)
        try {
            PlanStore(c,ns).save(listOf(plan))
            assertEquals(plan,PlanStore(c,ns).read().single())
            assertEquals("Quiz",PlanStore(c,ns).read().single().next?.text)
        } finally { PlanStore(c,ns).save(emptyList()) }
    }
    @Test fun directReplyOnlyGoesToLocalFixture() {
        val actionName = c.packageName + ".TEST_REPLY"
        val done = CountDownLatch(1)
        var received: String? = null
        val receiver = object: BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                received = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("test-text")?.toString()
                done.countDown()
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(c,receiver,IntentFilter(actionName),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val target = PendingIntent.getBroadcast(c,37,Intent(actionName).setPackage(c.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        try {
            val remote = RemoteInput.Builder("test-text").setAllowFreeFormInput(true).build()
            val reply = Notification.Action.Builder(null,"Reply",target).addRemoteInput(remote)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build()
            val n = Notification.Builder(c,"test").addAction(reply).build()
            val found = DirectReply.action(n,c.packageName)!!
            assertNull(DirectReply.action(n,"unrelated.app"))
            assertTrue(runCatching { DirectReply.intent(found,"") }.isFailure)
            assertTrue(runCatching { DirectReply.intent(found,"Verification code") }.isFailure)
            assertEquals(1L,done.count)
            found.actionIntent.send(c,0,DirectReply.intent(found,"After class"))
            assertTrue(done.await(5,TimeUnit.SECONDS))
            assertEquals("After class",received)
        } finally { target.cancel();c.unregisterReceiver(receiver) }
    }
    @Suppress("DEPRECATION")
    @Test fun filtersAndBindsExactNotification() {
        val pkg = "com.google.android.apps.messaging"
        val permitted = setOf(pkg)
        fun fixture(text:String, visibility:Int = Notification.VISIBILITY_PRIVATE): android.service.notification.StatusBarNotification {
            val n = Notification.Builder(c,"local-test").setContentTitle("Class group")
                .setContentText(text).setCategory(Notification.CATEGORY_MESSAGE).setVisibility(visibility).build()
            return android.service.notification.StatusBarNotification(pkg,pkg,37,"local-test",android.os.Process.myUid(),
                android.os.Process.myPid(),0,n,android.os.Process.myUserHandle(),1000L)
        }
        val first = fixture("See you after class")
        assertNull(NoticeReader.from(first,emptySet()))
        assertNull(NoticeReader.from(fixture("Login verification code"),permitted))
        assertNull(NoticeReader.from(fixture("Private",Notification.VISIBILITY_SECRET),permitted))
        val item=NoticeReader.from(first,permitted)!!
        assertEquals("Class group",item.title)
        assertTrue(item.isMessage && !item.reply)
        assertTrue(item.speech().contains("after class"))
        assertNotEquals(item.id,NoticeReader.from(fixture("Changed"),permitted)!!.id)
    }
    @Test fun ignoresNonReplyActions() {
        val pi = PendingIntent.getBroadcast(c,39, Intent("fixture").setPackage(c.packageName),PendingIntent.FLAG_IMMUTABLE)
        val action = Notification.Action.Builder(null,"Delete",pi).build()
        assertNull(DirectReply.action(Notification.Builder(c,"test").addAction(action).build(),c.packageName))
        pi.cancel()
    }
    @Test fun userSelectsApps() {
        val prev = AssistantListener.selected(c)
        val inst = InstrumentationRegistry.getInstrumentation()
        try {
            inst.runOnMainSync { AssistantListener.select(c,setOf("com.whatsapp","random.unapproved")) }
            assertEquals(setOf("com.whatsapp"),AssistantListener.selected(c))
        } finally { inst.runOnMainSync { AssistantListener.select(c,prev) } }
    }
    @Test fun decodeVoiceFixture() {
        val sample = File(c.filesDir,"wake.pcm")
        val command = File(c.filesDir,"command.pcm")
        fun transcribe(rec: Recognizer, file: File): String {
            val bytes = file.readBytes()
            assertTrue(bytes.size > 5000)
            val texts = mutableListOf<String>()
            var offset = 0
            while (offset < bytes.size) {
                val end = minOf(bytes.size, offset + 3200)
                if (rec.acceptWaveForm(bytes.copyOfRange(offset,end), end-offset))
                    texts.add(JSONObject(rec.result).optString("text"))
                offset = end
            }
            texts.add(JSONObject(rec.finalResult).optString("text"))
            return texts.joinToString(" ").trim()
        }
        Model(SpeechFiles.install(c).absolutePath).use { model ->
            val wake = Recognizer(model,16000f,VoiceCommands.WAKE_GRAMMAR).use { transcribe(it,sample) }
            val heard = Recognizer(model,16000f).use { transcribe(it,command) }
            println("ATLAS VOICE FIXTURE: wake=" + wake + " command=" + heard)
            val read = Recognizer(model,16000f).use { transcribe(it,File(c.filesDir,"read.pcm")) }
            val response = Recognizer(model,16000f).use { transcribe(it,File(c.filesDir,"reply.pcm")) }
            println("ATLAS VOICE FIXTURE: read=" + read + " ; reply=" + response)
            println("ATLAS VOICE FIXTURE: read routed=" + (VoiceCommands.parse(read)==Command.Read(true)) +
                " ; reply routed=" + (VoiceCommands.parse(response) is Command.Reply))
            assertTrue("Wake sample decoded as " + wake, VoiceCommands.isWake(wake))
            assertEquals("Command decoded as " + heard, Command.Time,VoiceCommands.parse(heard))
        }
    }
}

@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @Test fun actualStartScreenAndLocalMath() {
        ui.onNodeWithText("Tap to speak").assertIsDisplayed()
        ui.onNodeWithTag("tab-2").performClick()
        ui.onNodeWithTag("prompt").performTextInput("(12+3)*4")
        ui.onNodeWithTag("send").performClick()
        ui.onNodeWithText("60").assertExists()
    }
    @Test fun openInboxWithoutAccess() {
        ui.onNodeWithTag("tab-1").performClick()
        ui.onNodeWithText("Allow notification access").assertExists()
    }
    @Test fun createCheckAndReopenPlan() {
        ui.onNodeWithTag("tab-3").performClick()
        ui.onNodeWithText("New plan").performClick()
        ui.onNodeWithTag("goal").performTextInput("Revision")
        ui.onNodeWithTag("steps").performTextInput("Read\nPractice")
        ui.onNodeWithText("Save plan").performClick()
        ui.onNodeWithTag("step-0").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithText("1 of 2 complete").assertExists()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithTag("tab-3").performClick()
        ui.onNodeWithText("1 of 2 complete").assertExists()
    }
    @Test fun compareInApp() {
        ui.onNodeWithTag("tab-3").performClick()
        ui.onNodeWithTag("section-2").performClick()
        ui.onNodeWithTag("left").performTextInput("A")
        ui.onNodeWithTag("right").performTextInput("B")
        ui.onNodeWithTag("criterion-0").performTextInput("Time")
        ui.onNodeWithTag("a-0-5").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithTag("b-0-3").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        ui.onNodeWithTag("verdict").assertTextEquals("A leads")
    }
    @Test fun startAndStopRealVoiceService() {
        ui.onNodeWithText("Voice standby").performScrollTo().performClick()
        ui.waitUntil(timeoutMillis=45000) { VoiceStandby.state == VoiceState.WAITING }
        ui.onNodeWithText("Stop listening").performClick()
        ui.waitUntil(timeoutMillis=8000) { !VoiceStandby.running }
    }
}
