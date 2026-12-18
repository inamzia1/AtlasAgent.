package com.atlas.sovereign.core
import org.junit.Assert.*
import org.junit.Test

class VoiceFiveTest {
    private fun examples(expected:Command,vararg requests:String) {
        requests.forEach{assertEquals(it,expected,Bilingual.command(it))}
    }
    @Test fun flexibleEnglish() {
        examples(Command.Time,"Hey JARVIS, could you please tell me the current time?","What's the time?","Please tell me the time for me.")
        examples(Command.Open(PhoneTool.CAMERA),"Would you open my camera please?","launch the camera","Go to the camera")
        examples(Command.Media(Playback.NEXT),"Play the next song")
        examples(Command.Greeting,"How are you?","hello")
        examples(Command.App("instagram"),"Could you please open Instagram for me?")
        examples(Command.Battery,"How much charge is left?","Check my battery.")
    }
    @Test fun urduScriptAndRomanUrdu() {
        examples(Command.Time,"جاروس، ابھی کیا وقت ہے؟","مجھے وقت بتاؤ","zara waqt batao","time kya hai?")
        examples(Command.Battery,"میری بیٹری کتنی ہے؟","battery kitni hai")
        examples(Command.Open(PhoneTool.CAMERA),"براہ کرم کیمرہ کھولو۔","کیمرہ کھول دو","camera kholo","zara kamera khol do")
        examples(Command.Read(true),"میرے پیغامات پڑھو","mere messages parho")
        examples(Command.Stop,"سننا بند کرو","mic band karo")
        examples(Command.Language(true),"Speak in Urdu","اردو میں بات کرو")
        examples(Command.Language(false),"انگریزی میں بات کرو")
        examples(Command.Greeting,"السلام عليكم","آپ کیسے ہیں؟","salam")
        examples(Command.Studio(2),"میری سکرین پڑھو","screen parho","read my screen")
    }
    @Test fun contactOrderAndAlias() {
        examples(Command.Contact(Channel.CALL,"ali"),"Call Ali","give Ali a call","Please phone Ali","ali ko call karo","Ali ko phone krdo")
        examples(Command.Contact(Channel.CALL,"علی"),"علی کو کال کرو","ذرا علی کو فون کر دو")
        examples(Command.Contact(Channel.WHATSAPP,"ali"),"Open Ali’s WhatsApp chat","start a chat with Ali on WhatsApp","Open WhatsApp chat with Ali","Ali ki WhatsApp chat kholo","whatsapp par ali ki chat kholo")
        examples(Command.Contact(Channel.WHATSAPP,"علی"),"علی کی واٹس ایپ چیٹ کھولو","واٹس ایپ پر علی کی چیٹ کھولو")
        examples(Command.Contact(Channel.SMS,"ali","on my way"),"text Ali saying on my way")
        examples(Command.Contact(Channel.WHATSAPP,"ali","hi"),"whatsapp Ali saying hi")
        examples(Command.App("whatsapp"),"Open WhatsApp","واٹس ایپ کھولو","WhatsApp kholo")
    }
    @Test fun contactDraftsAreNeverNestedActions() {
        examples(Command.Reply("open camera"),"Reply open camera")
        examples(Command.Reply("فون کرو"),"جواب دو کہ فون کرو")
        examples(Command.Unknown,"don't call Ali","Ali ko call mat karo","علی کو فون مت کرو","do not open camera",
            "call Ali and call Hina","call *100#","call 555;555","open camera then call Ali","[unk] contact","")
    }
    @Test fun naturalInformationQuestionsSurviveTranscriptionNoise() {
        examples(Command.Time,"اب بھی کیا وقت ہے؟","اس وقت کتنے بجے ہیں؟","can you tell me what time it is now","abhi kitne baje hain")
        examples(Command.Battery,"مریک بیٹری کتنی ہے۔","میرے فون کی بیٹری کتنی ہے","اب بیٹری کتنی باقی ہے","how much battery do I have left")
        examples(Command.Greeting,"آپ کیسے؟","آپ کیسی ہیں","آپ کا حال کیسا ہے؟")
        assertFalse(Bilingual.command("call Battery") is Command.Battery)
        assertFalse(Bilingual.command("set time for later") is Command.Time)
        assertFalse(Bilingual.command("open time settings") is Command.Time)
        assertFalse(Bilingual.command("call Alex") == Command.Contact(Channel.CALL,"ali"))
    }
    @Test fun phoneFormats() {
        assertEquals("+12025550125",Bilingual.number("+1 (202) 555-0125"))
        assertEquals("03123456789",Bilingual.number("۰۳۱۲۳۴۵۶۷۸۹"))
        assertEquals("0300",Bilingual.number("صفر تین صفر صفر"))
        assertEquals("0300",Bilingual.number("zero three zero zero"))
        assertEquals("923123456789",Bilingual.international("03123456789"))
        assertEquals("12025550125",Bilingual.international("0012025550125"))
        assertNull(Bilingual.international("123"))
        for(n in listOf("*#123#","22","9,112","1+121212","hello","1234567890123456","555-1234,0","tel:123456"))
            assertNull(n,Bilingual.number(n))
    }
    @Test fun deviceControls() {
        examples(Command.Volume(true),"Turn up the volume","آواز بڑھاؤ")
        examples(Command.Volume(false),"Lower the volume","آواز کم کرو")
        examples(Command.Timer(300),"Set a timer for five minutes","پانچ منٹ کا ٹائمر لگاؤ","start a 5 minute timer")
        examples(Command.Timer(15),"set a timer for 15 seconds")
        examples(Command.Unknown,"set a timer for 0 minutes")
    }
    @Test fun voiceEndpointRejectsSilenceAndClicks() {
        val u=Utterance()
        val quiet=ShortArray(1600)
        repeat(35){assertNull(u.accept(quiet,1600))}
        assertNull(u.accept(ShortArray(1600){2000},1600))
        repeat(12){assertNull(u.accept(quiet,1600))}
        repeat(9){assertNull(u.accept(ShortArray(1600){3200},1600))}
        repeat(7){assertNull(u.accept(quiet,1600))}
        assertTrue(u.accept(quiet,1600)!!.size>=1600*17)
        u.reset()
        assertNull(u.accept(quiet,1600))
    }
}
