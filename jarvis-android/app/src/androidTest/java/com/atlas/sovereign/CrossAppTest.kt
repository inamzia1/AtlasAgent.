package com.atlas.sovereign

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrossAppTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val c=inst.targetContext
    private fun waitFor(what:String,predicate:()->Boolean){
        val deadline=SystemClock.elapsedRealtime()+25000
        while(SystemClock.elapsedRealtime()<deadline){
            var matched=false
            inst.runOnMainSync{matched=predicate()}
            if(matched) return
            SystemClock.sleep(150)
        }
        fail("Timeout waiting for "+what+" running="+LiveScreen.running+" connected="+(LiveScreen.instance!=null)+" labels="+LiveScreen.instance?.names+" page="+LiveScreen.instance?.visible?.take(4))
    }
    private fun say(s:String){inst.runOnMainSync{Assistant.microphone(c,s)}}
    @Test fun directsSeparateShelfAndVerifiesNewScreen(){
        inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ActivityScenario.launch(MainActivity::class.java).use { main->
            waitFor("system connection"){LiveScreen.instance!=null}
            val service=checkNotNull(LiveScreen.instance)
            val pkg="dev.jarvis.fixture"
            try {
                main.onActivity { a->
                    assertFalse(service.begin("com.android.settings"))
                    assertTrue(service.begin(pkg))
                    a.startActivity(Intent(Intent.ACTION_MAIN).setClassName(pkg,pkg+".Shelf").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                waitFor("initial shelf"){"Books" in service.names}
                println("JARVIS LIVE first "+service.names)
                say("Tap books then tap fiction")
                waitFor("second selection"){"Fiction shelf" in service.visible}
                assertTrue(service.updates>=3)
                assertFalse("Send" in service.names)
                println("JARVIS LIVE after taps "+service.visible.take(4))
                say("tap send")
                SystemClock.sleep(700)
                assertTrue("Fiction shelf" in service.visible)
                val before=service.visible
                say("نیچے سکرول کرو")
                waitFor("changed visible rows"){service.visible.isNotEmpty() && service.visible!=before && service.visible.any{it.startsWith("Story ")}}
                println("JARVIS LIVE scrolled "+service.visible.take(4))
                say("go back")
                waitFor("back to bookshelf"){"Poetry" in service.names}
                println("JARVIS LIVE back "+service.names)
                say("stop live screen")
                waitFor("stopped"){!LiveScreen.running && service.visible.isEmpty() && service.names.isEmpty()}
                println("JARVIS LIVE stopped")
            } finally {
                inst.runOnMainSync {service.end();Assistant.clearPrivate()}
            }
        }
    }
}
