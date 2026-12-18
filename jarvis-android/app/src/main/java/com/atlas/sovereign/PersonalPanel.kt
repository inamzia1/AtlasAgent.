package com.atlas.sovereign

import android.app.Activity
import android.content.Intent
import android.os.*
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.atlas.sovereign.core.*
import java.util.concurrent.Executors

@Composable internal fun AgentPanel() {
    val c=LocalContext.current
    var personal by remember {mutableStateOf(false)}
    var computer by remember {mutableStateOf(false)}
    if(Agent.resume.isNotEmpty()) Button(onClick={Agent.continueChat(c)},modifier=Modifier.fillMaxWidth()){Text("Continue in Chat")}
    if(Agent.fetching) TextButton(onClick={Agent.reset();Assistant.show("Cancelled.")}) {Text("Cancel weather lookup")}
    if(Agent.log.size>1) Text(Agent.log.joinToString("\n"),fontSize=14.sp,color=Mint)
    if(Alarms.ringing) Button(onClick={Alarms.stop(c)},modifier=Modifier.fillMaxWidth()){Text("Stop alarm")}
    if(Alarms.current>0) OutlinedButton(onClick={Alarms.cancel(c);Assistant.show("Alarm cancelled.")},modifier=Modifier.fillMaxWidth()) {
        Text("Cancel alarm  •  "+Alarms.label(Alarms.current))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        TextButton(onClick={personal=true},modifier=Modifier.weight(1f).testTag("personal")){Text("Personal settings")}
        TextButton(onClick={computer=true},modifier=Modifier.weight(1f)){Text("Ask computer")}
    }
    if(personal) Profile{personal=false}
    if(computer) Computer{computer=false}
}
@Composable internal fun ConfirmAlarm(refresh:Int) {
    val c=LocalContext.current
    val time=Alarms.request
    if(time==0L) return
    val visible=remember(refresh){Alarms.visible(c)}
    val access=remember(refresh){Alarms.allowed(c)}
    var issue by remember(time){mutableStateOf("")}
    val notify=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(!it) issue="Allow notifications in Android settings first."}
    AlertDialog(onDismissRequest={Alarms.request=0},title={Text("Review alarm")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(Alarms.label(time),color=Mint,fontSize=22.sp)
            Text("One alarm, in the phone’s current time zone. Check your alarm volume.")
            if(Alarms.current>0) Text("This will replace your JARVIS alarm for "+Alarms.label(Alarms.current),color=Amber)
            if(!visible) OutlinedButton(onClick={
                if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=0)
                    notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))
            }){Text("Allow alarm notifications")}
            if(!access) OutlinedButton(onClick={runCatching{c.startActivity(Alarms.settings(c))}.onFailure{issue="Open Alarms & reminders in Android settings."}}){Text("Allow alarms & reminders")}
            if(issue.isNotEmpty()) Text(issue,color=Amber)
        }
    },confirmButton={
        Button(enabled=access && visible,onClick={
            runCatching{Alarms.schedule(c,time)}.onSuccess{Assistant.say(c,"Alarm set.")}.onFailure{issue="Could not set this alarm. Check the date and permissions."}
        },modifier=Modifier.testTag("alarm-save")){Text("Set alarm")}
    },dismissButton={TextButton(onClick={Alarms.request=0},modifier=Modifier.testTag("alarm-back")){Text("Cancel")}})
}

@Composable private fun Profile(close:()->Unit) {
    val c=LocalContext.current
    val mem=remember{Personal(c)}
    val p=mem.p
    var city by remember{mutableStateOf(p.getString("city","").orEmpty())}
    var facts by remember{mutableStateOf(mem.facts())}
    var aliases by remember{mutableStateOf(mem.aliases())}
    var search by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf(false)}
    var language by remember{mutableStateOf(p.getString("language","").orEmpty())}
    val cityOk=city.isBlank() || Brain.cityName(city.trim())
    val langOk=language.isBlank() || language.matches(Regex("[a-z]{2,3}(-[A-Z]{2})?"))
    AlertDialog(properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),onDismissRequest=close,
        title={Text("Personal settings")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Voice",fontSize=17.sp,color=Mint)
            listOf("rate" to "Speed","pitch" to "Pitch").forEach{ (key,label)->
                var level by remember{mutableFloatStateOf(p.getFloat(key,1f))}
                Text(label+"  "+(level*100).toInt()+"%")
                Slider(value=level,onValueChange={level=it},valueRange=0.7f..1.4f,onValueChangeFinished={p.edit().putFloat(key,level).apply()})
            }
            OutlinedButton(onClick={Assistant.say(c,"At your service, Sir.")}){Text("Preview voice")}
            listOf("follow" to "One hands-free follow-up", "bt" to "Prefer Bluetooth headset",
                "history" to "Keep recent chat on device", "habits" to "Suggest routines from counts").forEach{(key,label)->
                var on by remember{mutableStateOf(p.getBoolean(key,false))}
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(label,modifier=Modifier.weight(1f))
                    Switch(on,onCheckedChange={
                        on=it
                        val e=p.edit().putBoolean(key,it)
                        if(!it && key=="history") e.remove("turns")
                        if(!it && key=="habits") p.all.keys.filter{n->n.startsWith("count:")}.forEach{n->e.remove(n)}
                        e.apply()
                    })
                }
            }
            Text("Follow-up listens for one more turn in standby. Restart standby after changing the headset or follow-up setting.",fontSize=13.sp,color=Muted)
            OutlinedTextField(language,{language=it.take(6)},label={Text("Extra phone mic language")},placeholder={Text("fr-FR")},singleLine=true,isError=!langOk)
            Text("Optional Android recognition language for Type command. Results appear for editing.",fontSize=13.sp,color=Muted)
            HorizontalDivider()
            Text("Weather & memory",fontSize=17.sp,color=Mint)
            OutlinedTextField(city,{city=it.take(55)},label={Text("Weather city")},placeholder={Text("Gujranwala")},singleLine=true,isError=!cityOk)
            Text("Weather requests send the city to Open-Meteo. Check the returned location. No GPS needed.",fontSize=13.sp,color=Muted)
            Text("Say “Remember that I prefer examples” or “When I say focus mode I mean pause music”. Teach a phrase again to correct it.",fontSize=14.sp)
            if(aliases.isNotEmpty()) Text("Shortcuts",color=Mint)
            aliases.forEach{ (k,v)->TextButton(onClick={p.edit().remove("shortcut:"+k).apply();aliases=mem.aliases()}){Text("Remove   "+k+" → "+v)}}
            Text("Notes  ·  "+facts.size,color=Mint)
            if(facts.isNotEmpty()) OutlinedTextField(search,{search=it},label={Text("Search notes")})
            facts.filter{it.contains(search,true)}.take(12).forEach{f->TextButton(onClick={mem.remove(f);facts=mem.facts()}){Text("Forget   "+f)}}
            TextButton(onClick={
                if(confirm){mem.clearLearned(); (c as? MainActivity)?.forgetConversation();Agent.reset();close()} else confirm=true
            }){Text(if(confirm)"Confirm clear chat, notes, city and routines" else "Clear personal memory",color=Amber)}
        }
    },confirmButton={Button(enabled=cityOk && langOk,onClick={
        p.edit().putString("city",city.trim()).putString("language",language.trim()).apply()
        close()
    }){Text("Done")}})
}

@Composable private fun Computer(close:()->Unit) {
    val c=LocalContext.current
    val p=remember{Personal(c).p}
    var server by remember{mutableStateOf(p.getString("server","").orEmpty())}
    var model by remember{mutableStateOf(p.getString("remoteModel","").orEmpty())}
    var query by remember{mutableStateOf("")}
    var reply by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    val worker=remember{Executors.newSingleThreadExecutor()}
    val handler=remember{Handler(Looper.getMainLooper())}
    DisposableEffect(Unit){onDispose {worker.shutdownNow();handler.removeCallbacksAndMessages(null)}}
    AlertDialog(properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),onDismissRequest=close,
        title={Text("Ask your computer")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Optional Ollama server on a trusted private network. Send only this question over HTTPS. Keep your server private.",color=Muted,fontSize=14.sp)
            OutlinedTextField(server,{server=it.take(260)},enabled=!busy,label={Text("HTTPS address")},placeholder={Text("https://my-computer.local")},singleLine=true)
            OutlinedTextField(model,{model=it.take(110)},enabled=!busy,label={Text("Installed model")},singleLine=true)
            OutlinedTextField(query,{query=it.take(4000)},enabled=!busy,label={Text("Question")},minLines=2,maxLines=6)
            if(busy) LinearProgressIndicator()
            if(reply.isNotBlank()) Text(reply)
        }
    },confirmButton={Button(enabled=!busy && query.isNotBlank() && model.isNotBlank() && runCatching{Online.endpoint(server)}.isSuccess,onClick={
        val base=server
        val name=model
        val question=query
        busy=true
        reply=""
        worker.execute{
            val r=runCatching{Online.remote(base,name,question){text->handler.post{if(!worker.isShutdown) reply=text}}}
            handler.post{
                if(!worker.isShutdown) {
                    if(r.isSuccess) p.edit().putString("server",base).putString("remoteModel",name).apply()
                    else reply="Could not get a complete response. Check your server, certificate and model name."
                    busy=false
                }
            }
        }
    }){Text("Send question")}},dismissButton={TextButton(onClick=close){Text("Close")}})
}
