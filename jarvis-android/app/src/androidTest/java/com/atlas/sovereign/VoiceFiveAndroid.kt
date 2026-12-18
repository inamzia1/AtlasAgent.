package com.atlas.sovereign

import android.content.*
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import com.atlas.sovereign.core.*
import com.atlas.speech.UrduSpeech
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VoiceFiveAndroid {
    private val c=ApplicationProvider.getApplicationContext<Context>()
    private val number="+12025550125"
    @Test fun exactNamesAreUniqueAndRemovable() {
        val db="test-"+UUID.randomUUID()
        val people=People(c,db)
        try {
            people.add("Ali","علی, ali bhai",number)
            val ali=checkNotNull(people.find("علی"))
            assertEquals(ali,People(c,db).find("Ali Bhai"))
            assertNull(people.find("al"))
            assertTrue(runCatching{people.add("Someone","علی",number)}.isFailure)
            assertEquals(number,ali.phone)
            people.remove(ali)
            assertNull(people.find("Ali"))
        } finally {c.getSharedPreferences(db,0).edit().clear().commit()}
    }
    @Test fun dialAndComposeWithoutSending() {
        val person=Person("Fixture",listOf("fixture"),number)
        val phone=PhoneActions.intent(CallDraft(person,Channel.CALL,"",0L))
        assertEquals(Intent.ACTION_DIAL,phone.action)
        assertEquals("tel",phone.data?.scheme)
        assertEquals(number,phone.data?.schemeSpecificPart)
        val message="Meet me at 2 & 3? #صحت"
        val whatsapp=PhoneActions.intent(CallDraft(person,Channel.WHATSAPP,message,0L))
        assertEquals("com.whatsapp",whatsapp.getPackage())
        assertEquals(Intent.ACTION_VIEW,whatsapp.action)
        assertEquals("wa.me",whatsapp.data?.host)
        assertEquals("12025550125",whatsapp.data?.lastPathSegment)
        assertEquals(message,whatsapp.data?.getQueryParameter("text"))
        val sms=PhoneActions.intent(CallDraft(person,Channel.SMS,message,0L))
        assertEquals("smsto",sms.data?.scheme)
        assertEquals(Intent.ACTION_SENDTO,sms.action)
        assertEquals(message,sms.getStringExtra("sms_body"))
        assertTrue(runCatching{ PhoneActions.intent(CallDraft(person.copy(phone="*#21#"),Channel.CALL,"",0L)) }.isFailure)
    }
    @Test fun bilingualResponseAudioIsPackaged() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { Speak.init(c) }
        assertTrue(Speak.local("I'm listening.",true).contains("سن رہا"))
        assertEquals("Battery is at 32 percent.",Speak.local("Battery is at 32 percent.",false))
        assertTrue(Speak.local("Battery is at 32 percent.",true).contains("فیصد"))
        assertEquals(listOf("battery","n32","percent"),Speak.clips("Battery is at 32 percent."))
        assertEquals(listOf("time","n7","hours","n5","minutes"),Speak.clips("07:05"))
        for(lang in listOf("en","ur")) {
            val files=c.assets.list("spoken/"+lang)!!.toSet()
            assertTrue(files.size>=140)
            for(name in listOf("ready","hello","dial","chat","wake","n0","n32","n100","battery","minutes","percent","time")) {
                val bytes=c.assets.open("spoken/$lang/$name.pcm").use { it.readBytes() }
                assertTrue(bytes.size>2500 && bytes.size%2==0 && bytes.any{it>10})
            }
            println("ATLAS PROMPTS: "+lang+" "+files.size)
        }
    }
    @Test fun urduModelProcessesRecordedFixtures() {
        val samples=listOf("time" to Command.Time,"camera" to Command.Open(PhoneTool.CAMERA),
            "power" to Command.Battery,"hello" to Command.Greeting)
        var matched=0
        for((key,expected) in samples) {
            val raw=File(c.filesDir,"ur-"+key+".pcm").readBytes()
            val pcm=ShortArray(raw.size/2)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
            val start=SystemClock.elapsedRealtime()
            val text=UrduSpeech.transcribe(c,pcm)
            val actual=Bilingual.command(text)
            println("ATLAS URDU: "+key+" -> "+text.take(80)+" -> "+actual+" in "+(SystemClock.elapsedRealtime()-start)+"ms")
            if (actual==expected) matched++
            assertFalse(actual is Command.Contact)
        }
        println("ATLAS URDU: "+matched+" of "+samples.size+" synthetic commands matched")
        assertTrue("Urdu speech recognition regression. Review recorded outputs.", matched>=2)
    }
}

@RunWith(AndroidJUnit4::class)
class VoiceFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun switchUrduAndReviewTypedCall() {
        ui.onNodeWithTag("lang-ur").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("بولنے کے لیے دبائیں").assertExists()
        ui.onNodeWithTag("type-cmd").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("command-text").performTextReplacement("۱۲۰۲۵۵۵۰۱۲۵ کو کال کرو")
        ui.onNodeWithTag("run-cmd").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("Review call").assertExists()
        ui.onNodeWithTag("confirm-target").assertExists()
        ui.onNodeWithTag("cancel-target").performSemanticsAction(SemanticsActions.OnClick)
        assertNull(PhoneActions.draft)
        ui.onNodeWithTag("lang-en").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("Tap to speak").assertExists()
        ui.runOnIdle{ Assistant.clearPrivate() }
    }
}
