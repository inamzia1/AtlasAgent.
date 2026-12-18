package com.atlas.sovereign.core

sealed interface ScreenAction {
    data class Tap(val label:String):ScreenAction
    data class Number(val index:Int):ScreenAction
    data class Scroll(val down:Boolean):ScreenAction
    data object Read:ScreenAction
    data object ListControls:ScreenAction
    data object Back:ScreenAction
    data object Home:ScreenAction
    data object Stop:ScreenAction
}

object ScreenVoice {
    private val front=Regex("""^(?:tap|press|click|select|touch|tap on|click on|ٹیپ کرو|دباؤ) (?:on |the )?(.+)$""")
    private val tail=Regex("""^(.+?) (?:pe |par |کو |پر )?(?:tap karo|click karo|dabao|دباؤ|دبا دو|ٹیپ کرو|کلک کرو)$""")
    private val avoid=Regex("""(?:^| )(?:not|don't|never|nahi|mat|نہیں|مت|نہ)(?: |$)""")
    private val number=Regex("""^(?:number |option |button |نمبر )?(\d{1,2}|one|two|three|four|five|six|seven|eight|nine|ten|ایک|دو|تین|چار|پانچ)$""")
    private val sensitive=Regex("""(?i)(?:^|[^\p{L}])(?:passcode|password|pin|debit|verification|otp|sign in|log in|security code|two.factor|bank|passwords|credit card|one.time code|پاس ورڈ|پن کوڈ|بینک)(?:$|[^\p{L}])""")
    private val manual=Regex("""(?i)(?:^|[^\p{L}])(?:confirm|submit|approve|pay|payment|purchase|buy|checkout|order|transfer|donate|withdraw|sell|trade|bet|send|share|post|publish|reply|call|dial|delete|erase|remove|uninstall|install|enable|disable|allow|grant|accept|agree|authorize|subscribe|record|join|upload|save|sign out|log out|reset|proceed|continue|ok|yes|purchase|اجازت|تصدیق|ادائیگی|خریدیں|منظور|بھیجیں|بھیجو|کال|مٹائیں|حذف|ہاں)(?:$|[^\p{L}])""")
    fun privateContent(raw:String)=sensitive.containsMatchIn(raw)
    fun allowedLabel(raw:String):Boolean {
        val s=Bilingual.normalize(raw)
        return s.length in 1..70 && !privateContent(s) && !manual.containsMatchIn(s) && !NoticePolicy.hidden(s)
    }
    fun allowedPackage(pkg:String)=pkg.isNotEmpty() && pkg !in setOf("android","com.android.settings","com.android.systemui","com.android.vending") &&
        listOf("packageinstaller","permissioncontroller","bank","wallet","paypal","easypaisa","jazzcash","authenticator","password","keyguard","lockscreen","parental","devicepolicy","familylink").none{pkg.contains(it,true)}
    fun parse(raw:String):List<ScreenAction> {
        val text=Brain.clean(raw)
        if(raw.length>175 || avoid.containsMatchIn(text) || raw.contains("[unk]") || '\n' in raw) return emptyList()
        val parts=text.split(Regex(" (?:then|and then|phir|aur phir|پھر|اور پھر) "))
        if(parts.size !in 1..3) return emptyList()
        val actions=parts.map{single(it)?:return emptyList()}
        if(actions.size>1 && actions.any{it !is ScreenAction.Tap && it !is ScreenAction.Scroll}) return emptyList()
        return actions
    }
    private fun single(s:String):ScreenAction? {
        when(s) {
            "what's on my screen","what is on my screen","read my screen","read screen","describe this screen","what do you see","screen parho","سکرین پڑھو","سکرین پر کیا ہے","اسکرین پڑھو" -> return ScreenAction.Read
            "list buttons","list controls","what can i tap","what can i press","what buttons are there","buttons batao","بٹن بتاؤ" -> return ScreenAction.ListControls
            "go back","back","go back one screen","wapas jao","peeche jao","واپس جاؤ","پیچھے جاؤ" -> return ScreenAction.Back
            "home screen","go home","go to home screen","ہوم سکرین" -> return ScreenAction.Home
            "scroll down","scroll forward","page down","swipe up","neeche jao","neechay scroll karo","neeche scroll karo","نیچے جاؤ","نیچے سکرول کرو","نیچے اسکرول کرو" -> return ScreenAction.Scroll(true)
            "scroll up","scroll backward","page up","swipe down","upar jao","upar scroll karo","اوپر جاؤ","اوپر سکرول کرو","اوپر اسکرول کرو" -> return ScreenAction.Scroll(false)
            "stop screen","stop live screen","stop screen control","close live screen","stop controlling","screen band karo","سکرین بند کرو" -> return ScreenAction.Stop
        }
        val name=(front.matchEntire(s)?:tail.matchEntire(s))?.groupValues?.get(1)?.trim()?:return null
        number.matchEntire(name)?.let{
            val n=it.groupValues[1]
            val i=n.toIntOrNull()?:listOf("one","two","three","four","five","six","seven","eight","nine","ten").indexOf(n).takeIf{it>=0}?.plus(1)
                ?: (listOf("ایک","دو","تین","چار","پانچ").indexOf(n)+1)
            return if(i in 1..40)ScreenAction.Number(i) else null
        }
        if(name.length !in 1..70 || " and " in name || " اور " in name || " aur " in name) return null
        return ScreenAction.Tap(name)
    }
    fun resolve(action:ScreenAction,labels:List<String>):Int {
        val index=when(action){
            is ScreenAction.Number -> action.index-1
            is ScreenAction.Tap -> labels.indices.singleOrNull {Bilingual.normalize(labels[it])==action.label}?:return -1
            else->return -1
        }
        return index.takeIf {it in labels.indices && allowedLabel(labels[it])}?:-1
    }
}
