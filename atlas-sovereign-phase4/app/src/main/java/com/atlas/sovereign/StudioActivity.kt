package com.atlas.sovereign

import android.app.Activity
import android.content.*
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.*
import java.util.concurrent.Executors

class StudioActivity : ComponentActivity() {
    private lateinit var project: Project
    private val writer=Writer(this)
    private val io=Executors.newSingleThreadExecutor()
    private var page by mutableIntStateOf(0)
    private var path by mutableStateOf(CodeTools.FUNCTIONS)
    private var saved by mutableStateOf("")
    private var buffer by mutableStateOf(TextFieldValue(""))
    private var instruction by mutableStateOf("")
    private var message by mutableStateOf("")
    private var pending by mutableStateOf<String?>(null)
    private var chooser by mutableStateOf(false)
    private var confirmUndo by mutableStateOf(false)
    private var discardTo by mutableStateOf<String?>(null)
    private var lessons by mutableStateOf(listOf<Lesson>())
    private var used by mutableStateOf(listOf<Lesson>())
    private var studying by mutableStateOf(false)
    private var scheduled by mutableStateOf(false)
    private var status by mutableStateOf("")
    private var writingZip by mutableStateOf(false)
    private var github by mutableStateOf(false)
    private val dirty get()=buffer.text!=saved
    private val locked get()=writer.busy || writingZip
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri!=null) {
            writingZip=true
            io.execute {
                val result=runCatching { checkNotNull(contentResolver.openOutputStream(uri)).use { project.export(it) } }
                runOnUiThread {
                    writingZip=false
                    message=if(result.isSuccess) "Saved the complete project ZIP." else "Export failed. Check the destination."
                }
            }
        }
    }
    private val picker=registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri!=null && !Reading.capturing) {
            val ticket=Reading.start("Recognizing screenshot…")
            io.execute {
                val result=runCatching { ScreenReader.decode(this,uri) }
                runOnUiThread {
                    if(result.isSuccess) {
                        runCatching { ScreenReader.recognize(result.getOrThrow()) { text -> Reading.finish(ticket,if(unlocked())text else "") } }
                            .onFailure { Reading.finish(ticket,"","Could not recognize this image.") }
                    } else Reading.finish(ticket,"","Could not open the screenshot.")
                }
            }
        }
    }
    private val capture=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if(result.resultCode==Activity.RESULT_OK && result.data!=null && !Reading.capturing) {
            val id=Reading.start("Switch to the screen you want to read. One frame in 4.5 seconds.")
            runCatching {
                startForegroundService(Intent(this,ScreenShotService::class.java)
                    .putExtra("approval",result.data).putExtra("ticket",id))
            }.onFailure { Reading.finish(id,"","Android did not start sharing. Try a screenshot.") }
        } else if (!Reading.capturing) Reading.status="Sharing cancelled."
    }
    private val lockEvents=object: BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent) {
            if (i.action==Intent.ACTION_SCREEN_OFF) {
                Reading.clear()
                stopService(Intent(c,ScreenShotService::class.java))
                Assistant.stopSpeaking()
            }
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        registerReceiver(lockEvents, IntentFilter(Intent.ACTION_SCREEN_OFF))
        project=Project(applicationContext)
        page=intent.getIntExtra("page",0).coerceIn(0,2)
        load(CodeTools.FUNCTIONS)
        refresh()
        onBackPressedDispatcher.addCallback(this,object: OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { leave() }
        })
        setContent {
            MaterialTheme(colorScheme=workshopColors) {
                Surface(color=Ink, modifier=Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=18.dp)) {
                        Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text("Atlas Studio",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=24.sp)
                            TextButton(onClick={leave()}) { Text("Close") }
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("Code","Learn","Screen").forEachIndexed { index, label ->
                                FilterChip(page==index, onClick={ page=index; if(index==1) refresh() },
                                    enabled=!locked,label={Text(label)},modifier=Modifier.testTag("studio-"+index),
                                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Mint,selectedLabelColor=Ink))
                            }
                        }
                        if (writer.busy) StatusLine(writer)
                        key(page,path) {
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical=10.dp),
                                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                when(page) { 0 -> CodePage(); 1 -> LearnPage();else -> ScreenPage() }
                                Spacer(Modifier.height(20.dp))
                            }
                        }
                    }
                    Dialogs()
                }
            }
        }
    }

    private fun refresh() {
        lessons=project.lessons()
        scheduled=Study.enabled(this)
        status=Study.report(this)
    }
    private fun leave() {
        if(writer.busy) { writer.cancel();return }
        if(writingZip) return
        if(dirty) discardTo="" else finish()
    }
    private fun load(file: String) {
        path=file
        saved=project.read(path)
        buffer=TextFieldValue(saved)
        instruction=""
        writer.feedback=""
        message=""
        pending=null
        used=emptyList()
    }
    private fun choose(file:String) {
        chooser=false
        if(file==path) return
        if (dirty) discardTo=file else load(file)
    }
    private fun copy(body: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Atlas",body))
    }
    private fun generate() {
        val old=buffer
        val from=old.selection.min
        val to=old.selection.max
        runCatching {
            message=""
            writer.feedback=""
            if (path==CodeTools.CUSTOM) {
                val result=CodeTools.addReply(buffer.text,instruction)
                buffer=TextFieldValue(result)
                pending=result
            } else {
                val selection=old.text.substring(from,to)
                used=CodeTools.best(instruction+" "+selection,project.lessons())
                val prompt=CodeTools.prompt(path,instruction,selection,used)
                writer.generate(Task.CODE,prompt) { generated ->
                    val result=CodeTools.edit(old.text,from,to,generated)
                    require(result.length<=100000)
                    buffer=TextFieldValue(result,TextRange(if(from==to) result.length else minOf(from+generated.length,result.length)))
                    message="Draft ready. Check the code before saving."
                    pending=result
                }
            }
        }.onFailure { message=it.message ?: "Could not draft that edit." }
    }
    @Composable private fun CodePage() {
        val live=path==CodeTools.CUSTOM
        Text("Working copy",color=Mint,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(path.substringAfterLast('/'),fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(if(dirty)"Unsaved changes" else if(project.undoable(path)) "Edited on this phone" else "Bundled source",
                    color=if(dirty)Amber else Muted,fontSize=13.sp)
            }
            TextButton(onClick={chooser=true},enabled=!locked,modifier=Modifier.testTag("open-files")){Text("Files")}
        }
        if(!live) OutlinedButton(onClick={choose(CodeTools.CUSTOM)},enabled=!locked,modifier=Modifier.fillMaxWidth().testTag("add-phrase")) { Text("Add a voice reply") }
        else Text("Edit plain phrase pairs. Saving activates the new spoken replies immediately.",color=Muted,fontSize=14.sp)
        OutlinedTextField(instruction,{instruction=it.take(550)},enabled=!locked,modifier=Modifier.fillMaxWidth().testTag("change-request"),
            minLines=2,maxLines=4,label={Text(if(live)"Voice rule" else "Requested change")},
            placeholder={Text(if(live)"When I say study time, say Open your notes." else "Write a function that converts hours to minutes")})
        if (live && instruction.isEmpty()) TextButton(onClick={instruction="When I say study time, say Open your notes."}) { Text("Try the example") }
        val selected=!buffer.selection.collapsed
        Button(onClick={generate()},enabled=!locked && instruction.isNotBlank() && !instruction.trimEnd().endsWith("My requested change:"),modifier=Modifier.fillMaxWidth().testTag("propose")) {
            Text(if(live)"Preview voice reply" else if(selected)"Draft replacement" else "Draft new function")
        }
        if (!writer.busy) StatusLine(writer)
        if(message.isNotEmpty()) Text(message,color=Mint,fontSize=14.sp)
        if(used.isNotEmpty()) Text("Referenced • "+used.joinToString(" · "){it.title},color=Muted,fontSize=12.sp)
        Text(if(live)"Only data in this list goes live." else "Select code to replace it, or leave the selection empty to append. AI drafts need a local model.",
            color=Muted,fontSize=13.sp)
        OutlinedTextField(buffer,{ if(it.text.length<=100000) buffer=it },modifier=Modifier.fillMaxWidth().testTag("source"),
            textStyle=LocalTextStyle.current.copy(fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=18.sp),
            enabled=!locked,minLines=5,maxLines=15)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(onClick={pending=buffer.text},enabled=dirty && !locked,modifier=Modifier.weight(1f)) { Text("Review edit") }
            OutlinedButton(onClick={ if (dirty) {buffer=TextFieldValue(saved);message="Draft discarded."} else confirmUndo=true },
                enabled=!locked && (dirty || project.undoable(path)),modifier=Modifier.weight(1f)) { Text(if(dirty)"Discard" else "Undo save") }
        }
        HorizontalDivider(color=Panel2)
        Text("Build a new version",fontWeight=FontWeight.SemiBold,fontSize=17.sp)
        Text("Save your edits, then export the Android project. Kotlin changes require a rebuild and installation. No source is uploaded automatically.",
            color=Muted,fontSize=14.sp)
        Button(onClick={ export.launch("Atlas-edited-source.zip") },enabled=!locked && !dirty,modifier=Modifier.fillMaxWidth()) {
            Text(if(writingZip)"Exporting…" else "Export project ZIP")
        }
        ActionPair("Copy file","GitHub editor",{ copy(saved);message="Copied saved source." },{ github=true },!dirty && !locked)
    }
    @Composable private fun LearnPage() {
        var note by remember { mutableStateOf("") }
        var failed by remember { mutableStateOf(false) }
        var search by remember { mutableStateOf("") }
        var issue by remember { mutableStateOf("") }
        val mine=lessons.count{it.origin=="mine"}
        Text("Coding memory",fontSize=22.sp,fontWeight=FontWeight.Bold)
        Text("$mine personal lessons · "+(lessons.size-mine)+" web entries",color=Mint)
        Text("Save what worked or how you fixed a bug. Atlas retrieves up to three related notes for each code request.",color=Muted)
        OutlinedTextField(note,{ note=it.take(850) },minLines=2,maxLines=5,modifier=Modifier.fillMaxWidth().testTag("lesson"),
            label={Text("Lesson or example")})
        Row(verticalAlignment=Alignment.CenterVertically) {
            Checkbox(failed,{failed=it})
            Text("A mistake to avoid",Modifier.weight(1f),fontSize=14.sp)
            Button(onClick={ runCatching { project.teach(note,failed);note="";failed=false;issue="";refresh() }
                .onFailure {issue=it.message.orEmpty()} },enabled=note.trim().length>=3){Text("Save")}
        }
        HorizontalDivider(color=Panel2)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Background study",Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
            Switch(scheduled,{ value -> runCatching { Study.enable(this@StudioActivity,value);refresh();issue="" }
                .onFailure {issue="Could not change the schedule."} })
        }
        Text("Once a day while charging on an unmetered network. Fetches Kotlin topics from JetBrains and indexes syntax locally. Study now uses your current connection.",fontSize=14.sp,color=Muted)
        Text(if(studying)"Updating topics…" else status,color=Mint,fontSize=13.sp)
        ActionPair("Study now","Clear web notes",{
            studying=true
            io.execute {
                val result=runCatching { Study.refresh(applicationContext) }
                runOnUiThread {
                    if(!isDestroyed && !isFinishing) {
                        studying=false
                        refresh()
                        issue=if(result.isFailure)"Study stopped." else ""
                    }
                }
            }
        },{ project.forgetWeb();refresh() },!studying)
        if(issue.isNotEmpty()) Text(issue,color=Amber)
        if (lessons.isNotEmpty()) {
            OutlinedTextField(search,{search=it},singleLine=true,label={Text("Search lessons")},modifier=Modifier.fillMaxWidth())
            val shown=if(search.isBlank()) lessons.sortedByDescending {it.origin=="mine"}.take(15) else CodeTools.best(search,lessons,15)
            if(shown.isEmpty()) Text("No matching notes.",color=Muted)
            shown.forEach { lesson ->
                Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(lesson.title,fontWeight=FontWeight.SemiBold)
                        Text(lesson.body,fontSize=14.sp,color=Muted)
                        Row {
                            if(lesson.origin!="mine") TextButton(onClick={
                                if(StudyTopics.files.any{StudyTopics.url(it)==lesson.origin})
                                    runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(lesson.origin))) }
                            }){Text("Kotlin source")}
                            TextButton(onClick={project.forget(lesson);refresh()}){Text("Forget",color=Amber)}
                        }
                    }
                }
            }
        }
    }
    @Composable private fun ScreenPage() {
        val result=Reading.text
        Text("Read one screen",fontSize=23.sp,fontWeight=FontWeight.Bold)
        Text("Select an app in Android’s sharing prompt, or share the screen and switch to the app within 4.5 seconds. Return here to see the text. Private windows may appear blank.",color=Muted)
        Button(onClick={
            runCatching { capture.launch(checkNotNull(getSystemService(MediaProjectionManager::class.java)).createScreenCaptureIntent()) }
                .onFailure { Reading.status="Sharing unavailable. Choose a screenshot instead." }
        },enabled=!locked && !Reading.capturing,modifier=Modifier.fillMaxWidth().testTag("capture")) { Text("Capture one screen") }
        OutlinedButton(onClick={picker.launch("image/*")},enabled=!locked && !Reading.capturing,modifier=Modifier.fillMaxWidth()) { Text("Choose screenshot") }
        if (Reading.status.isNotEmpty()) Text(Reading.status,color=Mint,fontSize=14.sp)
        if (Reading.capturing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick={Reading.clear();stopService(Intent(this@StudioActivity,ScreenShotService::class.java))}) { Text("Cancel") }
        }
        if (result.isNotBlank()) {
            key(result) {
                var corrected by remember { mutableStateOf(result) }
                var request by remember { mutableStateOf("") }
                Text("Recognized text",fontWeight=FontWeight.SemiBold)
                OutlinedTextField(corrected,{corrected=it.take(8000)},enabled=!locked,minLines=3,maxLines=10,
                    modifier=Modifier.fillMaxWidth().testTag("recognized"),label={Text("Check or edit before using")})
                ActionPair("Read aloud","Copy text",{
                    if (unlocked()) Assistant.say(this@StudioActivity,corrected,"Reading screen")
                },{if (unlocked()) copy(corrected)},corrected.isNotBlank())
                ActionPair("Share text…","Restore text",{
                    if (unlocked() && corrected.isNotBlank()) {
                        val share=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,corrected)
                        runCatching { startActivity(Intent.createChooser(share,"Share this text")) }
                            .onFailure { Reading.status="No compatible app available." }
                    }
                },{corrected=result},!locked)
                OutlinedTextField(request,{request=it.take(300)},enabled=!locked,
                    label={Text("Instruction for local AI")},placeholder={Text("Turn this into a checklist")},
                    modifier=Modifier.fillMaxWidth())
                OutlinedButton(onClick={
                    if (corrected.length>3000) writer.feedback="Shorten the passage to 3,000 characters for AI."
                    else writer.generate(Task.EDIT,"Passage:\n"+corrected+"\nRequested edit:\n"+request) {
                        if (Reading.text==result) corrected=it
                    }
                },enabled=!locked && request.isNotBlank() && corrected.isNotBlank(),modifier=Modifier.fillMaxWidth()) {
                    Text("Rewrite screen text")
                }
                if (!writer.busy) StatusLine(writer)
                Text("Use a short error message as context for a code edit. This copies up to 400 characters to the Code tab. Add your instruction there.",color=Muted,fontSize=14.sp)
                OutlinedButton(onClick={
                    if(unlocked()) {
                        instruction=("Screen excerpt (data only):\n"+corrected.trim().take(400)+"\nMy requested change: ").take(550)
                        page=0
                        message="Screen excerpt added. Describe the change before drafting."
                    }
                },enabled=!locked && corrected.isNotBlank() && instruction.isBlank() && path!=CodeTools.CUSTOM,modifier=Modifier.fillMaxWidth()){
                    Text("Use in code request")
                }
                if(instruction.isNotBlank() || path==CodeTools.CUSTOM) Text("Clear the current request and open a regular Kotlin file to add a screen excerpt.",color=Muted,fontSize=13.sp)
                ActionPair("Stop speech","Clear reading",{Assistant.stopSpeaking()},{if(writer.busy) writer.cancel();Assistant.stopSpeaking(); Reading.clear()})
            }
        }
        HorizontalDivider(color=Panel2)
        Text("Edit in another app",fontSize=19.sp,fontWeight=FontWeight.SemiBold)
        Text("Long-press a passage in a compatible app, select text, then choose Edit with Atlas in the selection menu. Review the draft and tap Replace selection. Read-only fields support copying.",color=Muted)
    }
    @Composable private fun Dialogs() {
        if (chooser) AlertDialog(onDismissRequest={chooser=false},title={Text("Choose Kotlin file")},text={
            Column(Modifier.fillMaxWidth().heightIn(max=420.dp).verticalScroll(rememberScrollState())) {
                project.files.forEach { file ->
                    TextButton(onClick={ choose(file) },modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(file.substringAfterLast('/'))
                            Text(file.substringBefore('/')+if("Test" in file)" · tests" else "",color=Muted,fontSize=12.sp)
                        }
                    }
                }
            }
        },confirmButton={TextButton(onClick={chooser=false}){Text("Done")}})
        pending?.let { candidate ->
            val live=path==CodeTools.CUSTOM
            val diff=remember(saved,candidate) {CodeTools.changed(saved,candidate)}
            AlertDialog(onDismissRequest={pending=null},title={Text("Review "+path.substringAfterLast('/'))},text={
                Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(if(live)"Saving changes Atlas’s spoken replies now." else "Saves this file on your phone. Rebuild and install to run compiled changes.",color=Muted,fontSize=14.sp)
                    SelectionContainer { Text(diff,fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=18.sp) }
                }
            },confirmButton={
                Button(onClick={
                    pending=null
                    runCatching {
                        project.save(path,saved,candidate)
                        load(path)
                        message=if(live)"Saved. Your voice replies are active." else "Source saved. Export or open GitHub to build it."
                    }.onFailure {message=it.message ?: "Could not save this file."}
                },enabled=candidate!=saved,modifier=Modifier.testTag("save-source")){Text(if(live)"Save and activate" else "Save file")}
            },dismissButton={TextButton(onClick={pending=null}){Text("Keep editing")}})
        }
        discardTo?.let { destination ->
            AlertDialog(onDismissRequest={discardTo=null},title={Text("Discard this draft?")},
                text={Text("Your last saved version will stay on this phone.")},
                confirmButton={TextButton(onClick={discardTo=null;if(destination.isEmpty()) finish() else load(destination)}){Text("Discard")}},
                dismissButton={TextButton(onClick={discardTo=null}){Text("Keep editing")}})
        }
        if(confirmUndo) AlertDialog(onDismissRequest={confirmUndo=false},title={Text("Undo last save?")},
            text={Text("Revert the last saved change to "+path.substringAfterLast('/')+" on this phone.")},
            confirmButton={TextButton(onClick={
                confirmUndo=false
                runCatching { project.undo(path,saved);load(path);message="Last save undone." }
                    .onFailure {message=it.message ?: "Could not undo."}
            },modifier=Modifier.testTag("undo-source")){Text("Undo")}},
            dismissButton={TextButton(onClick={confirmUndo=false}){Text("Cancel")}})
        if(github) AlertDialog(onDismissRequest={github=false},title={Text("Open GitHub editor?")},text={
            Text("Atlas will copy the saved file and open the public project in your browser. Check for other changes before pasting. A commit makes the file public and starts the build on the main branch.")
        },confirmButton={TextButton(onClick={
            github=false
            if (unlocked()) {
                copy(saved)
                val url="https://github.com/inamzia1/AtlasAgent./edit/main/atlas-sovereign-phase4/"+path
                runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
                    .onFailure {message="Source copied. No browser available."}
            }
        }){Text("Copy and open")}},dismissButton={TextButton(onClick={github=false}){Text("Cancel")}})
    }
    override fun onDestroy() {
        unregisterReceiver(lockEvents)
        if (isFinishing) {
            Reading.clear()
            stopService(Intent(this,ScreenShotService::class.java))
            Assistant.stopSpeaking()
        }
        writer.close()
        io.execute { project.close() }
        io.shutdown()
        super.onDestroy()
    }
}
