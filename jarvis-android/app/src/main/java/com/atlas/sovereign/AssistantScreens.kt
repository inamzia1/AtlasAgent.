package com.atlas.sovereign

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.*

@Composable internal fun NavMark(index: Int) {
    Icon(listOf(Icons.Filled.Home,Icons.Filled.Notifications,Icons.Filled.Send,Icons.Filled.List,Icons.Filled.Settings)[index],
        contentDescription = null, modifier = Modifier.size(22.dp))
}

@Composable private fun SettingSwitch(label: String, description: String, active: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(active, enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            if (description.isNotBlank()) Text(description, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Switch(active, onCheckedChange = null, enabled = enabled)
    }
}

@Composable internal fun HomeScreen(start: (Boolean) -> Unit, go: (Int) -> Unit) {
    val c = LocalContext.current
    VoiceLanguages()
    val ur=Speak.urdu
    val state = VoiceStandby.state
    val running = VoiceStandby.running
    val title = when (state) {
        VoiceState.OFF -> if(ur)"بولنے کے لیے دبائیں" else "Tap to speak"
        VoiceState.PREPARING -> if(ur)"آواز تیار ہو رہی ہے" else "Preparing voice…"
        VoiceState.WAITING -> if(ur)"ہے جاروس کہیں" else "Say “Hey Jarvis”"
        VoiceState.COMMAND -> if(ur)"سن رہا ہوں" else "Listening…"
        VoiceState.DECODING -> if(ur)"سمجھ رہا ہوں…" else "Transcribing…"
    }
    val hint = when (state) {
        VoiceState.OFF -> if(ur)"اردو میں ایک حکم دیں" else if(Speak.auto) "English  /  اردو   •   On device" else "English  •  On device"
        VoiceState.PREPARING -> "Loading the offline speech model"
        VoiceState.WAITING -> "Pause for the reply, then speak"
        VoiceState.COMMAND -> if(ur)"مثلاً، ابھی کیا وقت ہے؟" else if(Speak.auto) "Speak English or Urdu" else "Say a command in English"
        VoiceState.DECODING -> "Processing on this phone"
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(
        Brush.verticalGradient(listOf(Panel2, Panel))).padding(horizontal=16.dp,vertical=18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(148.dp).clip(CircleShape).testTag("microphone")
            .clickable(role = Role.Button, onClickLabel = if (running) "Stop microphone" else "Listen once") {
                if (running) VoiceStandby.stop(c) else start(false)
            },contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(listOf(Mint.copy(alpha=.28f), Color.Transparent), radius = r))
                drawCircle(Mint.copy(alpha=.23f), r * .94f, style = Stroke(1.dp.toPx()))
                drawCircle(Mint.copy(alpha=.52f), r * .76f, style = Stroke(1.dp.toPx()))
                drawCircle(if (running) Panel2 else Mint, r * .59f)
                if (running) {
                    listOf(.12f,.21f,.33f,.17f,.27f,.13f,.08f).forEachIndexed { i,h ->
                        val x = center.x + (i-3)*r*.115f
                        drawLine(Mint, Offset(x,center.y-r*h),Offset(x,center.y+r*h),r*.059f,StrokeCap.Round)
                    }
                }
            }
            if (!running) Icon(painterResource(R.drawable.ic_mic), "Microphone", Modifier.size(36.dp), tint = Ink)
        }
        Text(title, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Text(hint, fontSize = 14.sp, color = Muted, textAlign = TextAlign.Center)
        if (running && VoiceStandby.partial.isNotEmpty()) Text(VoiceStandby.partial,color=Mint)
        if (running && VoiceStandby.route.isNotEmpty()) Text(VoiceStandby.route,fontSize=12.sp,color=Muted)
        if (running) TextButton(onClick = { VoiceStandby.stop(c) }) { Text("Stop listening") }
        if (Assistant.status != "Ready when you are") {
            HorizontalDivider(Modifier.padding(vertical=12.dp),color=Panel2)
            Text(Assistant.status, color = Mint, textAlign = TextAlign.Center)
        }
    }
    if (Assistant.launch != null) {
        val tool = Assistant.launch!!
        Button(onClick = { Assistant.open(c,tool) },modifier = Modifier.fillMaxWidth()) { Text("Open " + tool.title) }
    }
    VoiceControls()
    Assistant.voiceProblem?.let { Text(it, color=Amber, fontSize=13.sp) }
    SettingSwitch("Voice standby", "Keeps the microphone on with a visible Stop control. Unlock to give commands.",
        VoiceStandby.standby, !running || VoiceStandby.standby) { if (it) start(true) else VoiceStandby.stop(c) }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={ go(7) },modifier=Modifier.weight(1f).testTag("studio"),contentPadding=PaddingValues(10.dp)){Text("Code studio")}
        Button(onClick={ go(9) },modifier=Modifier.weight(1f).testTag("screen-reader"),contentPadding=PaddingValues(10.dp)){Text("Read screen")}
    }
    OutlinedButton(onClick={PhoneActions.launch(c,Command.App("photo editor"))},modifier=Modifier.fillMaxWidth().testTag("photo-editor")){Text("Edit or share a photo")}
    AgentPanel()
    Text("Quick actions",fontWeight=FontWeight.SemiBold,fontSize=18.sp)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={ Assistant.run(c,Command.Read(true)) },modifier=Modifier.weight(1f),contentPadding=PaddingValues(8.dp)){Text("Read messages")}
        OutlinedButton(onClick={ Assistant.run(c,Command.NextStep) },modifier=Modifier.weight(1f),contentPadding=PaddingValues(8.dp)){Text("Next step")}
    }
    if (AssistantListener.connected == null || AssistantListener.selected(c).isEmpty())
        Button(onClick = { go(6) }, modifier = Modifier.fillMaxWidth()) { Text("Set up notification access") }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Try saying",fontWeight=FontWeight.SemiBold)
        Text("“What time is it?”  ·  ابھی کیا وقت ہے؟\n“Call Ali”  ·  علی کو کال کرو\n“Open Ali’s WhatsApp chat”\nعلی کی واٹس ایپ چیٹ کھولو\n“Turn up the volume”  ·  آواز بڑھاؤ\n“Stop listening”  ·  سننا بند کرو",color=Muted,lineHeight=25.sp)
        Text("Save call and chat names in People. Try “Kal subah 7 bajay mujhe utha dena” or “Mujhe Python programming sikhao”. Ask a question in your own words to use local chat.",fontSize=13.sp,color=Muted)
    }
}

@Composable internal fun InboxScreen(refresh: Int) {
    val c = LocalContext.current
    val listener = AssistantListener.connected
    val rev = Assistant.revision
    val allowed = remember(refresh,listener) { AssistantListener.permitted(c) }
    var selected by remember(refresh,rev) { mutableStateOf(AssistantListener.selected(c)) }
    var announce by remember(refresh) { mutableStateOf(AssistantListener.announce(c)) }
    var editing by remember { mutableStateOf(selected.isEmpty()) }
    var reload by remember { mutableIntStateOf(0) }
    val notices = remember(listener, refresh, rev, selected, reload) { listener?.current().orEmpty() }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Inbox",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=25.sp)
        TextButton(onClick = { reload++ }) { Text("Refresh") }
    }
    Text("Android grants notification access across apps. JARVIS uses active alerts from the apps you choose below. It doesn’t save them.", color = Muted, fontSize = 14.sp)
    OutlinedButton(onClick = {
        runCatching { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { Assistant.show("Look for Notification access in Android Settings.") }
    }, modifier = Modifier.fillMaxWidth()) { Text(if (allowed) "Manage Android access" else "Allow notification access") }
    if (allowed && listener == null) Text("Waiting for Android to connect the listener.", color=Amber)
    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=Panel)) {
        Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(selected.size.toString()+" apps selected", Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                TextButton(onClick={editing=!editing}){Text(if(editing)"Done" else "Choose apps")}
            }
            if (editing) NoticePolicy.apps.forEach { (pkg,name) ->
                SettingSwitch(name, "", pkg in selected) { on ->
                    val next = if (on) selected + pkg else selected - pkg
                    AssistantListener.select(c, next)
                    selected = next
                }
            }
            HorizontalDivider(color=Panel2)
            SettingSwitch("Announce new messages", "Speaks the app name during standby while unlocked.", announce) {
                AssistantListener.setAnnounce(c,it)
                announce = it
            }
        }
    }
    if (allowed && selected.isNotEmpty() && notices.isEmpty()) Text("No readable alerts right now.", color=Muted)
    notices.forEach { notice ->
        Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=Panel)) {
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(notice.app,color=Mint,fontSize=13.sp)
                if (notice.title.isNotBlank()) Text(notice.title,fontWeight=FontWeight.SemiBold)
                Text(notice.body,color=Muted)
                Row {
                    TextButton(onClick={ Assistant.read(c,notice) }) { Text("Read") }
                    if (notice.reply) TextButton(onClick={ Assistant.prepare(c,notice,"") }) { Text("Reply") }
                    if (notice.dismiss) TextButton(onClick={ Assistant.prepare(c,notice,null) }) { Text("Dismiss") }
                }
            }
        }
    }
    if(Assistant.status != "Ready when you are") Text(Assistant.status,color=Mint,fontSize=14.sp)
}

@Composable internal fun NoticeConfirmation(p: PendingNotice) {
    val c = LocalContext.current
    var draft by remember(p) { mutableStateOf(p.body.orEmpty()) }
    val reply = p.body != null
    val sensitive = NoticePolicy.hidden(draft)
    AlertDialog(onDismissRequest = { Assistant.dismissDraft() },
        title = { Text(if (reply) "Review reply" else "Dismiss this alert?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.item.app + " · " + p.item.title,fontWeight=FontWeight.Bold)
                Text(p.item.body,color=Muted)
                if (reply) {
                    OutlinedTextField(draft, { draft = it.take(450) }, label={Text("Your reply")}, maxLines=5)
                    if (sensitive) Text("Send sensitive details in the original app.", color=Amber)
                }
            }
        },
        confirmButton = { Button(enabled = !reply || (draft.isNotBlank() && !sensitive),
            onClick = { Assistant.confirm(c, p, if (reply) draft else null) }) { Text(if (reply) "Send reply" else "Dismiss") } },
        dismissButton = { TextButton(onClick = { Assistant.dismissDraft() }) { Text("Cancel") } })
}
