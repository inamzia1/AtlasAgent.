package com.atlas.sovereign.core
import org.junit.Assert.*
import org.junit.Test

class ScreenVoiceTest {
    @Test fun englishAndUrdu(){
        assertEquals(listOf(ScreenAction.Tap("search")),ScreenVoice.parse("Hey Jarvis, please tap on Search"))
        assertEquals(listOf(ScreenAction.Tap("search")),ScreenVoice.parse("Search pe tap karo"))
        assertEquals(listOf(ScreenAction.Tap("تلاش")),ScreenVoice.parse("تلاش پر ٹیپ کرو"))
        assertEquals(listOf(ScreenAction.Number(2)),ScreenVoice.parse("Tap number two"))
        assertEquals(listOf(ScreenAction.Back),ScreenVoice.parse("واپس جاؤ"))
        assertEquals(listOf(ScreenAction.Scroll(true)),ScreenVoice.parse("neeche scroll karo"))
        assertEquals(listOf(ScreenAction.Scroll(false)),ScreenVoice.parse("اوپر سکرول کرو"))
    }
    @Test fun boundSequences(){
        assertEquals(listOf(ScreenAction.Tap("books"),ScreenAction.Tap("fiction")),ScreenVoice.parse("Tap Books then tap Fiction"))
        assertTrue(ScreenVoice.parse("tap Books then do something else").isEmpty())
        assertTrue(ScreenVoice.parse("tap Books then go home").isEmpty())
        assertTrue(ScreenVoice.parse("tap books then tap fiction then tap next then tap home").isEmpty())
        assertTrue(ScreenVoice.parse("do not tap Books").isEmpty())
        assertTrue(ScreenVoice.parse("Reply tap Books").isEmpty())
    }
    @Test fun matchesExactlyOne(){
        val list=listOf("Book","Books","Next","Next")
        assertEquals(1,ScreenVoice.resolve(ScreenAction.Tap("books"),list))
        assertEquals(-1,ScreenVoice.resolve(ScreenAction.Tap("next"),list))
        assertEquals(3,ScreenVoice.resolve(ScreenAction.Number(4),list))
        assertEquals(-1,ScreenVoice.resolve(ScreenAction.Number(5),list))
        assertEquals(-1,ScreenVoice.resolve(ScreenAction.Tap("boo"),list))
    }
    @Test fun manualActions(){
        for(s in listOf("Pay now","Send","Delete all","Log in","Share post","Allow","Confirm","OTP","Install","Buy","phone verification","بھیجیں"))
            assertFalse(s,ScreenVoice.allowedLabel(s))
        assertFalse(ScreenVoice.allowedPackage("com.android.settings"))
        assertFalse(ScreenVoice.allowedPackage("com.example.bank.app"))
        assertTrue(ScreenVoice.allowedPackage("dev.jarvis.fixture"))
    }
}
