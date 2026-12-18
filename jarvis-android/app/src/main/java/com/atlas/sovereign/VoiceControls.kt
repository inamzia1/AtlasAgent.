package com.atlas.sovereign

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.atlas.sovereign.core.*

private val protectedDialog=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn)
@Composable internal fun VoiceLanguages() {
    val c=LocalContext.current
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        FilterChip(selected=Speak.auto,onClick={Speak.automatic(c);Assistant.show("Automatic language detection")},
            modifier=Modifier.weight(1f).testTag("lang-auto"),enabled=VoiceStandby.state in listOf(VoiceState.OFF,VoiceState.WAITING),
            label={Text("Auto",fontWeight=FontWeight.SemiBold)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Mint,selectedLabelColor=Ink))
        listOf(false,true).forEach { ur ->
            FilterChip(selected=!Speak.auto && Speak.urdu==ur, onClick={Assistant.chooseLanguage(c,ur)},
                modifier=Modifier.weight(1f).testTag(if(ur)"lang-ur" else "lang-en"),
                enabled=VoiceStandby.state in listOf(VoiceState.OFF,VoiceState.WAITING),
                label={Text(if(ur)"اردو" else "English",fontSize=16.sp,fontWeight=FontWeight.SemiBold)},
                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Mint,selectedLabelColor=Ink))
        }
    }
}

@Composable internal fun VoiceControls() {
    val c=LocalContext.current
    var people by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val ur=Speak.urdu
    val extra=Personal(c).p.getString("language","").orEmpty()
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ result ->
        val words=result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if(result.resultCode==Activity.RESULT_OK && words!=null && c.unlocked()) {
            input=words.take(500)
            typing=true
        }
    }
    val heard=Assistant.heard
    if(heard.isNotEmpty()) {
        OutlinedButton(onClick={input=heard;typing=true},modifier=Modifier.fillMaxWidth().testTag("fix-heard")) {
            Text((if(ur)"تصحیح کریں  ·  " else "Edit what I heard  ·  ")+heard.take(90))
        }
    }
    PhoneActions.waiting?.let { command ->
        val action=when(command) {
            is Command.App -> command.name
            is Command.Timer -> "Timer • "+command.seconds+" s"
            is Command.Studio -> if(command.page==2) "Screen reader" else "Studio"
            else -> "Continue"
        }
        Button(onClick={ if(PhoneActions.waiting===command) PhoneActions.launch(c,command) },modifier=Modifier.fillMaxWidth()) {Text(action)}
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={people=true},modifier=Modifier.weight(1f).testTag("people"),contentPadding=PaddingValues(10.dp)){
            Text(if(ur)"لوگ  ·  People" else "People")
        }
        OutlinedButton(onClick={input="";typing=true},modifier=Modifier.weight(1f).testTag("type-cmd"),contentPadding=PaddingValues(10.dp)){
            Text(if(ur)"حکم لکھیں" else "Type command")
        }
    }
    if (typing) AlertDialog(properties=protectedDialog,onDismissRequest={typing=false;input=""},title={Text(if(ur)"اپنا حکم لکھیں" else "Give a command")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("English, اردو or Roman Urdu",color=Mint)
            OutlinedTextField(input,{input=it.take(500)},modifier=Modifier.fillMaxWidth().testTag("command-text"),label={Text("Command")},
                placeholder={Text(if(ur)"علی کو کال کرو" else "Open Ali’s WhatsApp chat")},minLines=2,maxLines=4)
            Text("Try “Ali ko call karo”, “What time is it?” or “کیمرہ کھولو”.",fontSize=14.sp,color=Muted)
            HorizontalDivider()
            Text("Optional phone recognizer",fontWeight=FontWeight.SemiBold)
            Text(if(VoiceStandby.running)"Stop JARVIS voice standby to use your phone’s speech service."
                 else "Android’s speech service may use the internet. Check the returned text before tapping Run.",fontSize=13.sp,color=Muted)
            OutlinedButton(enabled=!VoiceStandby.running,onClick={
                Assistant.stopSpeaking()
                val i=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE,extra.ifEmpty{if(ur)"ur-PK" else "en-US"})
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                runCatching {mic.launch(i)}.onFailure {error="No Android speech service is available."}
            }){Text("Phone mic · "+extra.ifEmpty{if(ur)"اردو" else "English"})}
            if(error.isNotEmpty()) Text(error,color=Amber)
        }
    },confirmButton={
        Button(onClick={val command=input;typing=false;input="";Assistant.microphone(c,command)},enabled=input.isNotBlank(),modifier=Modifier.testTag("run-cmd")){
            Text(if(ur)"چلائیں" else "Run")
        }
    },dismissButton={TextButton(onClick={typing=false;input=""}){Text("Cancel")}})
    if(people) PeopleDialog(c){people=false}
}

@Composable private fun PeopleDialog(c:Context,close:()->Unit) {
    val store=remember { People(c) }
    var entries by remember { mutableStateOf(store.list()) }
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var aliases by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ result ->
        val uri=result.data?.data
        if(result.resultCode==Activity.RESULT_OK && c.unlocked() && uri!=null) runCatching {
            require(uri.scheme=="content")
            checkNotNull(c.contentResolver.query(uri,arrayOf(Phone.DISPLAY_NAME,Phone.NUMBER),null,null,null)).use { cursor ->
                check(cursor.moveToFirst())
                name=cursor.getString(0).orEmpty().take(55)
                number=cursor.getString(1).orEmpty().take(32)
                problem=""
            }
        }.onFailure {problem="Could not read the chosen phone number. You can enter it below."}
    }
    AlertDialog(properties=protectedDialog,onDismissRequest=close,title={Text("People  ·  رابطے")},text={
        Column(Modifier.fillMaxWidth().heightIn(max=495.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Choose one number or type it below. Add English and Urdu names to help JARVIS find the same person.",color=Muted,fontSize=14.sp)
            OutlinedButton(onClick={runCatching {picker.launch(Intent(Intent.ACTION_PICK,Phone.CONTENT_URI))}.onFailure {problem="Enter a phone number manually."}},
                modifier=Modifier.fillMaxWidth()){Text("Choose a contact")}
            OutlinedTextField(name,{name=it.take(55)},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("person-name"),
                label={Text("Name")},placeholder={Text("Ali")})
            OutlinedTextField(number,{number=it.take(32)},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("person-number"),
                label={Text("Phone with country code")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone))
            OutlinedTextField(aliases,{aliases=it.take(180)},maxLines=3,modifier=Modifier.fillMaxWidth().testTag("person-aliases"),
                label={Text("Other names")},placeholder={Text("علی, Ali bhai")})
            if(problem.isNotEmpty()) Text(problem,color=Amber)
            Button(onClick={
                if(c.unlocked()) runCatching {store.add(name,aliases,number);name="";aliases="";number="";problem="";entries=store.list()}
                    .onFailure {problem=it.message?:"Unable to save."}
            },enabled=name.isNotBlank() && number.isNotBlank(),modifier=Modifier.fillMaxWidth().testTag("save-person")){Text("Save person")}
            entries.forEach { p ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)) {
                        Text(p.name,fontWeight=FontWeight.Bold)
                        Text(p.phone,color=Mint)
                        Text(p.aliases.joinToString(" · "),color=Muted)
                    }
                    TextButton(onClick={store.remove(p);entries=store.list();PhoneActions.clear()}){Text("Remove",color=Amber)}
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Channel.entries.forEach { channel ->
                        TextButton(onClick={close();PhoneActions.prepare(c,Command.Contact(channel,p.aliases.first()))},contentPadding=PaddingValues(4.dp)){
                            Text(when(channel){Channel.CALL->"Call";Channel.SMS->"SMS";Channel.WHATSAPP->"WhatsApp"})
                        }
                    }
                }
            }
        }
    },confirmButton={TextButton(onClick=close){Text("Done")}})
}

@Composable internal fun ReviewContact(activity:MainActivity,d:CallDraft) {
    var body by remember(d){mutableStateOf(d.body)}
    val call=d.via==Channel.CALL
    val label=when(d.via){Channel.CALL->"Open dialer";Channel.SMS->"Open Messages";Channel.WHATSAPP->"Open WhatsApp"}
    AlertDialog(properties=protectedDialog,onDismissRequest={PhoneActions.clear()},title={Text(if(call)"Review call" else "Review chat")},
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(d.person.name,fontSize=22.sp,fontWeight=FontWeight.Bold)
            val target=if(d.via==Channel.WHATSAPP) "+"+Bilingual.international(d.person.phone) else d.person.phone
            Text(target,color=Mint,fontSize=18.sp)
            if(!call) OutlinedTextField(body,{body=it.take(450)},modifier=Modifier.fillMaxWidth(),maxLines=6,label={Text("Optional draft")})
            Text(if(call)"Check the number, then tap Call in your phone app." else "The other app opens the conversation. Check the recipient and tap Send there.",color=Muted)
        }},confirmButton={Button(onClick={PhoneActions.confirm(activity,d,body)},modifier=Modifier.testTag("confirm-target")){Text(label)}},
        dismissButton={TextButton(onClick={PhoneActions.clear()},modifier=Modifier.testTag("cancel-target")){Text("Cancel")}})
}
