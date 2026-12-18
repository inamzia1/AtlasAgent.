package com.atlas.sovereign

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.ScreenVoice

@Composable internal fun LiveControls(){
    val c=LocalContext.current
    val service=LiveScreen.instance
    var open by remember{mutableStateOf(false)}
    val active=LiveScreen.running
    OutlinedButton(onClick={if(active) service?.end() else open=true},
        modifier=Modifier.fillMaxWidth().testTag("live-screen")) {
        Text(if(active)"Stop live screen" else "Live screen control")
    }
    if(!open) return
    var filter by remember{mutableStateOf("")}
    var chosen by remember{mutableStateOf<Pair<String,String>?>(null)}
    var problem by remember{mutableStateOf("")}
    @Suppress("DEPRECATION")
    val apps=remember {
        val pm=c.packageManager
        val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent,0).filter{it.activityInfo.exported}.map {
            it.loadLabel(pm).toString() to it.activityInfo.packageName
        }.filter{it.second!=c.packageName && ScreenVoice.allowedPackage(it.second)}
            .distinctBy{it.second}.sortedBy{it.first.lowercase()}
    }
    AlertDialog(onDismissRequest={open=false}, title={Text("Live screen control")},text={
        LazyColumn(Modifier.heightIn(max=470.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            item{
                Text("Android accessibility access lets JARVIS read screen content and operate controls. Live mode follows one app you choose. Labels stay on this phone and clear when the session ends.",fontSize=14.sp)
                Spacer(Modifier.height(8.dp))
                Text("Tap the floating Live button to list controls. Use the arrows, Back or Stop. A session ends on lock, leaving the app or after 15 minutes.",color=Muted,fontSize=14.sp)
                Spacer(Modifier.height(8.dp))
                Text(if(VoiceStandby.standby)"Say “Hey Jarvis”, pause, then “tap Search”, “list controls” or “scroll down”." else "For hands-free commands, turn on Voice standby on Home first.",color=Mint,fontSize=14.sp)
                if(service==null) {
                    Spacer(Modifier.height(8.dp))
                    Text("Choose JARVIS • Live screen in Android Accessibility, enable it, then return here.",fontWeight=FontWeight.SemiBold)
                } else {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value=filter,onValueChange={filter=it.take(80);chosen=null},
                        modifier=Modifier.fillMaxWidth().testTag("live-filter"),singleLine=true,label={Text("Choose an app")})
                }
                if(problem.isNotBlank()) Text(problem,color=Amber)
            }
            if(service!=null) items(apps.filter{it.first.contains(filter,true) || it.second.contains(filter,true)},key={it.second}){app->
                TextButton(onClick={chosen=app;problem=""},modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text((if(chosen==app)"✓  " else "")+app.first,color=if(chosen==app) Mint else White)
                        Text(app.second,fontSize=11.sp,color=Muted,maxLines=1)
                    }
                }
            }
        }
    },confirmButton={
        if(service==null) Button(onClick={runCatching{c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}
            .onFailure{problem="Open Accessibility in Android Settings."}}){Text("Open Accessibility")}
        else Button(enabled=chosen!=null,onClick={
            val pkg=chosen?.second.orEmpty()
            val intent=c.packageManager.getLaunchIntentForPackage(pkg)
            if(intent==null || !service.begin(pkg)) problem="Unable to start this session."
            else runCatching{c.startActivity(intent)}.onSuccess{open=false}.onFailure{service.end();problem="Could not open that app."}
        },modifier=Modifier.testTag("start-live")){ Text("Start live") }
    },dismissButton={TextButton(onClick={open=false}){Text("Close")}})
}
