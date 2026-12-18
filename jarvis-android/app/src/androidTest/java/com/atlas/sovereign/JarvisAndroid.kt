package com.atlas.sovereign

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import com.atlas.sovereign.core.*
import com.atlas.sovereign.runtime.LocalInference
import com.atlas.sovereign.storage.ModelRepository
import com.atlas.speech.UrduSpeech
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.nio.*

@RunWith(AndroidJUnit4::class)
class JarvisAndroid {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    @Test fun starterWorksWithoutImport(){
        val repo=ModelRepository(c)
        val record=checkNotNull(repo.state().record)
        assertEquals(Starter.SHA,record.digest)
        assertEquals(Integrity.VERIFIED,repo.verify{}.integrity)
        LocalInference().use{engine->
            engine.beginRequest()
            var partial=0
            val answer=engine.generate(repo.inferenceFile(),record.digest,emptyList(),Personal(c).prompt("What is a planet?",false),
                RuntimeConfig(2,512,44),0f,onText={partial++})
            println("JARVIS STARTER "+answer.text+" / "+answer.stats)
            assertFalse(answer.stats.cancelled)
            assertTrue(answer.text.isNotBlank() && partial>0 && answer.stats.generatedTokens>0)
        }
    }
    @Test fun rememberCorrectAndForget() {
        val id="memory-fixture"
        val m=Personal(c,id)
        try {
            m.clearLearned()
            m.fact("coffee before class")
            m.fact("prefer examples")
            assertEquals("coffee before class",Personal(c,id).relevant("coffee").first())
            val turns=ConversationPolicy.remember(emptyList(),"Hi","Hello")
            m.remember(turns)
            assertTrue(m.restore().isEmpty())
            m.p.edit().putBoolean("history",true).putBoolean("habits",true).putString("shortcut:focus mode","volume up").apply()
            m.remember(turns)
            repeat(2){m.count(Command.Battery)}
            assertTrue(m.tip().contains("battery level"))
            assertEquals(turns,Personal(c,id).restore())
            assertEquals("volume up",m.aliases()["focus mode"])
            assertTrue(m.prompt("I'm confused",false).contains("frustration"))
            m.clearLearned()
            assertTrue(Personal(c,id).facts().isEmpty() && m.restore().isEmpty() && m.aliases().isEmpty())
        } finally {m.p.edit().clear().commit()}
    }
    @Test fun pictureCopyAndShareIntent() {
        val photo=android.graphics.Bitmap.createBitmap(320,180,android.graphics.Bitmap.Config.ARGB_8888)
        photo.eraseColor(android.graphics.Color.RED)
        val result=Pictures.render(photo,1,true,true,0f)
        assertEquals(180,result.width)
        assertEquals(320,result.height)
        val pixel=result.getPixel(90,160)
        assertEquals(android.graphics.Color.red(pixel),android.graphics.Color.blue(pixel))
        assertEquals(android.graphics.Color.RED,photo.getPixel(0,0))
        val share=Pictures.share(c,result)
        val url=checkNotNull(share.clipData?.getItemAt(0)?.uri)
        assertEquals("content",url.scheme)
        assertEquals(320,Pictures.decode(c,url).height)
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,share.flags)
    }
    @Test fun forecastAndStream() {
        val json=JSONObject("""{"current":{"temperature_2m":22.7,"weather_code":0},"daily":{"temperature_2m_max":[24,25],"temperature_2m_min":[10,11],"weather_code":[0,66]}}""")
        assertTrue(Online.forecast("Lahore",json,false,false).contains("23°C"))
        assertTrue(Online.forecast("Lahore",json,true,true).contains("بارش"))
        assertEquals("https://home.example/api/chat",Online.endpoint("https://home.example").toString())
        assertTrue(runCatching{Online.endpoint("http://home.example")}.isFailure)
        assertTrue(runCatching{Online.endpoint("https://me@home.example")}.isFailure)
        assertEquals("Hello",Online.answer("""{"message":{"content":"Hello"},"done":false}"""))
        val live=runCatching{Online.weather(AgentStep.Weather("Lahore",false),false)}
        println("JARVIS WEATHER "+(live.getOrNull()?:live.exceptionOrNull()?.javaClass?.simpleName))
        live.onSuccess{assertTrue(it.contains("Open-Meteo"))}
    }
    @Test fun alarmFiresAndStops() {
        assertTrue("Grant SCHEDULE_EXACT_ALARM to emulator",Alarms.allowed(c))
        try {
            inst.runOnMainSync {Alarms.schedule(c,System.currentTimeMillis()+4500)}
            val deadline=SystemClock.elapsedRealtime()+30000
            while(!Alarms.ringing && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(150)
            assertTrue("Ring service did not start",Alarms.ringing)
            assertEquals(0L,Alarms.current)
            println("JARVIS ALARM started")
        } finally {inst.runOnMainSync{Alarms.stop(c);Alarms.cancel(c)}}
        val stop=SystemClock.elapsedRealtime()+4000
        while(Alarms.ringing && SystemClock.elapsedRealtime()<stop) SystemClock.sleep(100)
        assertFalse(Alarms.ringing)
    }
    @Test fun multilingualAutomaticDecoder() {
        for(name in listOf("command","ur-time")){
            val raw=File(c.filesDir,name+".pcm").readBytes()
            val pcm=ShortArray(raw.size/2)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
            val text=UrduSpeech.transcribe(c,pcm,true)
            println("JARVIS AUTO "+name+" -> "+text)
            assertTrue("Empty automatic transcript",text.isNotBlank())
        }
    }
}
@RunWith(AndroidJUnit4::class)
class JarvisUi {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun say(s:String) {
        ui.onNodeWithTag("type-cmd").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("command-text").performTextReplacement(s)
        ui.onNodeWithTag("run-cmd").performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }
    @Test fun alarmReviewAndFollowup(){
        ui.onNodeWithTag("lang-auto").performSemanticsAction(SemanticsActions.OnClick)
        say("Kal subah 7 bajay mujhe utha dena")
        ui.onNodeWithText("Review alarm").assertExists()
        ui.onNodeWithTag("alarm-back").performSemanticsAction(SemanticsActions.OnClick)
        say("Jarvis, mujhe Python programming sikhao")
        ui.runOnIdle{assertEquals(Slot.QUIZ,Agent.waiting?.slot)}
        say("5")
        ui.runOnIdle{assertNull(Agent.waiting);assertTrue(Assistant.status.contains("درست"));Assistant.clearPrivate()}
    }
}
