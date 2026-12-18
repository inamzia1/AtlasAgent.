package com.atlas.sovereign

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.os.Bundle
import android.os.Build
import android.provider.OpenableColumns
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.*
import com.atlas.sovereign.runtime.NativeBridge
import com.atlas.sovereign.runtime.LocalInference
import com.atlas.sovereign.storage.*
import java.util.Locale
import java.util.concurrent.Executors

internal val Ink=Color(0xFF070F1A)
internal val Panel=Color(0xFF0E2134)
internal val Panel2=Color(0xFF18374D)
internal val Mint=Color(0xFF72DCF8)
internal val White=Color(0xFFE9F6FA)
internal val Muted=Color(0xFFA8BFC9)
internal val Amber=Color(0xFFFFC377)

class MainActivity : ComponentActivity() {
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var store:ModelRepository
    private lateinit var configStore:ConfigurationStore
    private var report by mutableStateOf(RuntimeReport(false,"unknown",1,"Starting native runtime…"))
    private var model by mutableStateOf(ModelState(null,Integrity.NOT_IMPORTED,"No model imported"))
    private var config by mutableStateOf(RuntimeConfig(1,1024))
    private var busy by mutableStateOf(false)
    private var progress by mutableStateOf("")
    private var error by mutableStateOf<String?>(null)
    private var screen by mutableStateOf(5)
    private var refresh by mutableIntStateOf(0)
    private var foreground by mutableStateOf(false)
    private var wantStandby = false
    private val voicePermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasMicAccess()) VoiceStandby.begin(this,wantStandby)
        else Assistant.show("Allow microphone and notifications to use visible voice controls.")
    }
    private fun voiceAccess() = buildList {
        add(android.Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    private fun hasMicAccess() = voiceAccess().all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    private fun startVoice(continuous: Boolean) {
        wantStandby = continuous
        Assistant.stopSpeaking()
        if (hasMicAccess()) VoiceStandby.begin(this,continuous)
        else voicePermissions.launch(voiceAccess().toTypedArray())
    }
    internal fun working()=busy
    internal fun forgetConversation(){ if(!busy) newChat() }
    internal fun canAskByVoice() = modelReady && !busy && foreground && draft.isBlank()
    internal fun askByVoice(question: String) {
        if (!canAskByVoice()) {
            Assistant.say(this,if(!modelReady) "Import an offline chat model in Setup first." else "Finish the current draft or task first.")
            return
        }
        screen = 0
        mode = Mode.AUTO
        draft = question
        sendMessage(voice = true)
    }
    internal fun openStudio(page: Int = 0) {
        if (busy) { Assistant.show("Finish the current task first."); return }
        inference.unload()
        startActivity(Intent(this,StudioActivity::class.java).putExtra("page",page))
    }
    private val lockEvents = object: android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                Assistant.clearPrivate()
                refresh++
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == VoiceStandby.SHOW) screen = 5
    }
    override fun onResume() {
        super.onResume()
        foreground = true
        Speak.refreshVoices()
        Assistant.host = java.lang.ref.WeakReference(this)
        refresh++
    }
    override fun onPause() {
        foreground = false
        if (Assistant.host.get() === this) Assistant.host.clear()
        super.onPause()
    }
    private var confirmRemove by mutableStateOf(false)
    private val inference = LocalInference()
    private lateinit var planStore:PlanStore
    private var plans by mutableStateOf<List<Plan>>(emptyList())
    private var canSave by mutableStateOf(true)
    private var editor by mutableStateOf<PlanDraft?>(null)
    private var decision by mutableStateOf(DecisionDraft())
    private var mode by mutableStateOf(Mode.AUTO)
    private var lastTask by mutableStateOf<Task?>(null)
    private var assessment by mutableStateOf<Assessment?>(null)
    private val modelReady get() = report.ready && model.record != null && model.integrity != Integrity.FAILED

    private fun savePlans(next: List<Plan>) {
        check(canSave) { "Could not read saved plans. Existing data is unchanged." }
        planStore.save(next)
        plans = next
    }
    private fun newChat() {
        chatHistory = emptyList()
        Personal(this).p.edit().remove("turns").apply()
        lastStats = null
        assessment = null
        lastTask = null
        draft = ""
        mode = Mode.AUTO
        error = null
    }
    private fun editReplyAsPlan() {
        val question = chatHistory.getOrNull(chatHistory.lastIndex - 1)?.text ?: return
        val response = chatHistory.lastOrNull()?.text ?: return
        val items = assessment?.steps.orEmpty()
        editor = PlanDraft(question.lineSequence().first().take(Plan.MAX_TITLE),
            if (items.size >= 2 && assessment?.warning == false) items.joinToString("\n") else response)
    }
    private var chatHistory by mutableStateOf<List<ChatTurn>>(emptyList())
    private var draft by mutableStateOf("")
    private var activePrompt by mutableStateOf("")
    private var streamText by mutableStateOf("")
    private var generating by mutableStateOf(false)
    private var lastStats by mutableStateOf<GenerationStats?>(null)
    private val recommendedSha = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    private val modelDownload = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    private val selectModel=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if(uri!=null) importFile(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(lockEvents,android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        Assistant.init(this)
        Study.restore(this)
        store=ModelRepository(this); configStore=ConfigurationStore(this)
        report=NativeBridge.report()
        config=configStore.read(report.threads)
        model=store.state()
        chatHistory=Personal(this).restore()
        Alarms.restore(this)
        if(model.record==null && Personal(this).p.getBoolean("autoInstall",true)){
            runTask("Preparing offline chat…"){Starter.install(this,store)}
        }
        planStore = PlanStore(this)
        runCatching { planStore.read() }.onSuccess { plans = it }.onFailure {
            canSave = false
            error = "Could not read saved plans. Existing data is unchanged."
        }
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(
                primary=Mint,onPrimary=Ink,background=Ink,onBackground=White,surface=Panel,onSurface=White,
                secondary=Muted,surfaceVariant=Panel2,onSurfaceVariant=Muted,error=Amber
            )) { SovereignHome() }
        }
    }

    private fun runTask(label:String,task:()->ModelState){
        if(busy)return
        busy=true;progress=label;error=null
        worker.execute {
            val r=runCatching(task)
            runOnUiThread {
                if(!isFinishing&&!isDestroyed){
                    r.onSuccess{
                        if (model.record?.digest != it.record?.digest && model.record != null) newChat()
                        model=it
                    }.onFailure{error=it.message ?: "Operation failed"}
                    busy=false;progress=""
                }
            }
        }
    }

    private fun importFile(uri:Uri) {
        runTask("Reading selected document…") {
            inference.unload()
            var name="Imported GGUF"
            var size:Long?=null
            contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { c->
                if(c.moveToFirst()){
                    val n=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(n>=0&&!c.isNull(n)) name=c.getString(n)
                    val s=c.getColumnIndex(OpenableColumns.SIZE);if(s>=0&&!c.isNull(s)) size=c.getLong(s)
                }
            }
            val input=contentResolver.openInputStream(uri) ?: throw IllegalStateException("Cannot read the selected file")
            input.use { store.importModel(it,name,size) { count -> updateProgress("Importing "+sizeLabel(count)) } }
        }
    }
    private fun openModelDownload(){
        try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(modelDownload))) }
        catch(e:ActivityNotFoundException){error="No browser is available. Import a compatible GGUF file instead."}
    }
    private fun sendMessage(review: Boolean = false, voice: Boolean = false) {
        if (busy) return
        val text = if (review) "Review the last answer" else draft.trim()
        if (text.isEmpty()) return
        error = null
        if (!review && mode == Mode.AUTO) {
            Arithmetic.answer(text)?.let { result ->
                chatHistory = ConversationPolicy.remember(chatHistory, text, result)
                Personal(this).remember(chatHistory)
                draft = ""
                lastTask = null
                lastStats = null
                assessment = Assessment("Calculated on device", false)
                if (voice) Assistant.say(this, result, "Calculated on device")
                return
            }
        }
        if(!voice && !review && mode==Mode.AUTO && text.length<=500 && !text.contains('\n')){
            val data=Personal(this)
            val plan=Brain.plan(text,data.p.getString("city","").orEmpty(),data.aliases(),Agent.waiting)
            if(plan.none{it is AgentStep.Chat}) {
                draft=""
                screen=5
                Assistant.microphone(this,text)
                return
            }
        }
        val request = runCatching { Thinking.request(text, if (review) Mode.AUTO else mode, chatHistory) }
            .getOrElse { error = it.message; return }
        val record = model.record
        if (record == null || !modelReady) {
            screen = 3
            error = "Import a working GGUF model for AI replies. Your question is still in Chat."
            return
        }
        val settings=config
        val contextHistory=chatHistory
        val useUrdu=if(voice) Assistant.replyUrdu else Bilingual.usesUrdu(text)
        val prompt=if(request.task==Task.CHAT) Personal(this).prompt(request.prompt,useUrdu) else request.prompt
        val speaker=if(voice && request.task==Task.CHAT) Speak.Stream(this) else null
        if (!review) draft=""
        activePrompt=text;streamText="";error=null
        busy=true;generating=true;progress="Preparing local inference…"
        inference.beginRequest()
        worker.execute {
            val result=runCatching {
                val f=store.inferenceFile()
                if(!inference.isLoaded(record.digest)&&!inference.isCancelled()){
                    val info=ActivityManager.MemoryInfo()
                    getSystemService(ActivityManager::class.java).getMemoryInfo(info)
                    check(!info.lowMemory && info.availMem>record.bytes+384L*1024*1024) {"Not enough available memory for this model. Close other apps or use a smaller model."}
                    updateProgress("Checking model integrity…")
                    val checked=store.verify { bytes->
                        if(inference.isCancelled()) throw IllegalStateException("Verification stopped")
                        updateProgress("Verified "+sizeLabel(bytes))
                    }
                    if(!inference.isCancelled()){
                        check(checked.integrity==Integrity.VERIFIED){checked.detail}
                        runOnUiThread{if(!isFinishing&&!isDestroyed)model=checked}
                    }
                }
                val phase = when (request.task) {
                    Task.PLAN -> "Drafting a checklist…"
                    Task.COMPARE -> "Comparing options…"
                    Task.REVIEW -> "Reviewing the last answer…"
                    Task.CODE, Task.EDIT, Task.CHAT -> "Generating on device…"
                }
                inference.generate(f,record.digest,request.history,prompt,settings,
                    if(request.task==Task.CHAT) 0.6f else 0f,
                    { updateProgress(if (it.startsWith("Generating")) phase else it) },{part->
                    if (request.task != Task.COMPARE) runOnUiThread{if(!isFinishing&&!isDestroyed){streamText=part;if(foreground && unlocked()) speaker?.feed(part,false)}}
                },task=request.task)
            }
            runOnUiThread {
                if(!isFinishing&&!isDestroyed){
                    result.onSuccess { generated ->
                        if (generated.stats.cancelled || generated.text.isBlank()) {
                            if(voice) Speak.stop()
                            if (!review) draft = text
                            error = if (generated.stats.cancelled) "Stopped. No reply added." else "No answer generated. Try a shorter question."
                        } else {
                            lastTask = request.task
                            lastStats = generated.stats
                            val check = Thinking.assess(request.task, generated.text,
                                generated.stats.generatedTokens >= settings.outputTokens.toLong())
                            assessment = check
                            val answer = check.present(generated.text)
                            chatHistory=ConversationPolicy.remember(contextHistory,text,answer)
                            Personal(this).remember(chatHistory)
                            if (voice && foreground && unlocked()) {
                                if(speaker?.feed(answer,true)==true) Assistant.show("Spoken answer in Chat")
                                else Assistant.say(this,answer,"Spoken answer in Chat")
                            }
                        }
                    }.onFailure{
                        if (!review) draft=text
                        error=it.message ?: "Local inference failed"
                    }
                    activePrompt="";streamText="";busy=false;generating=false;progress=""
                }
            }
        }
    }
    private fun updateProgress(value:String){runOnUiThread{if(!isFinishing&&!isDestroyed)progress=value}}
    private fun updateConfig(value:RuntimeConfig){runCatching{configStore.write(value,report.threads)}.onSuccess{config=it}.onFailure{error=it.message}}
    private fun memoryLabel():String{
        val am=getSystemService(ActivityManager::class.java)
        val info=ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        return sizeLabel(info.availMem)+" available / "+sizeLabel(info.totalMem)+" total"
    }
    private fun copyDiagnostics(){
        val text="JARVIS 1.0.0\nNative: "+report.ready+"\nABI: "+report.architecture+
            "\nCPU threads: "+report.threads+"\nAndroid API: "+Build.VERSION.SDK_INT+"\nRAM: "+memoryLabel()+
            "\nModel status: "+model.integrity+"\nThread preference: "+config.threads+"\nContext preference: "+config.contextTokens+
            "\nLanguage inference: llama.cpp CPU\nWeb study enabled: "+Study.enabled(this)+""
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("JARVIS diagnostics",text))
        Toast.makeText(this,"Diagnostics copied",Toast.LENGTH_SHORT).show()
    }

    @Composable private fun SovereignHome(){
        Scaffold(
            modifier=Modifier.fillMaxSize(),
            containerColor=Ink,
            bottomBar={
                if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) NavigationBar(containerColor=Panel,contentColor=White){
                    listOf("Home","Inbox","Chat","Tools","Setup").forEachIndexed { index,label ->
                        val target = listOf(5,6,0,1,3)[index]
                        NavigationBarItem(selected=screen==target || (screen==2 && index==3) || (screen==4 && index==4),
                            onClick={screen=target},
                            icon={NavMark(index)},
                            label={Text(label,fontSize=11.sp,maxLines=1)},modifier=Modifier.testTag("tab-"+index),colors=NavigationBarItemDefaults.colors(indicatorColor=Panel2,selectedIconColor=Mint,selectedTextColor=Mint,unselectedIconColor=Muted,unselectedTextColor=Muted))
                    }
                }
            }
        ){ padding->
            Column(Modifier.padding(padding).fillMaxSize().imePadding().padding(horizontal=20.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                if (WindowInsets.ime.getBottom(LocalDensity.current) == 0 && !generating) Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()){
                    Box(Modifier.size(42.dp).background(Panel2,RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center){
                        Icon(painterResource(R.drawable.sovereign_icon),null,Modifier.size(42.dp),tint=Color.Unspecified)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)){
                        Text("JARVIS",fontWeight=FontWeight.Bold,fontSize=24.sp,letterSpacing=2.sp,color=White)
                        Text("ASSISTANT",fontSize=12.sp,letterSpacing=2.sp,color=Mint)
                    }
                    if(Speak.audible) TextButton(onClick={Speak.stop()}){Text("Mute")}
                    Text(if(VoiceStandby.running) "MIC ON" else "ON DEVICE",fontSize=11.sp,fontWeight=FontWeight.Bold,color=Mint)
                }
                if(busy){LinearProgressIndicator(modifier=Modifier.fillMaxWidth(),color=Mint,trackColor=Panel2);Text(progress,color=Muted,fontSize=13.sp)}
                error?.let{message->Card(colors=CardDefaults.cardColors(containerColor=Color(0xFF382A25))){Column(Modifier.padding(16.dp)){Text(message,color=Amber);TextButton(onClick={error=null}){Text("Dismiss")}}}}
                if(screen==0) ChatScreen(Modifier.weight(1f))
                else key(screen) { Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(15.dp)){
                    if (screen in 1..4) {
                        val tools = screen <= 2
                        val start = if (tools) 1 else 3
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            (if (tools) listOf("Plans","Decide") else listOf("Model","Settings")).forEachIndexed { i, title ->
                                FilterChip(selected=screen==start+i,onClick={screen=start+i},label={Text(title)},
                                    modifier=Modifier.testTag("section-"+(start+i)))
                            }
                        }
                    }
                    when (screen) {
                        5 -> HomeScreen(::startVoice) { if(it>=7) openStudio(it-7) else screen = it }
                        6 -> if (foreground && unlocked()) InboxScreen(refresh) else Text("Unlock to view notifications.")
                        1 -> if (canSave) PlansScreen(plans, { editor = it },
                            { removed -> savePlans(plans.filterNot { it.id == removed.id }) },
                            { updated -> savePlans(plans.map { if (it.id == updated.id) updated else it }) },
                            { mode = Mode.PLAN; screen = if(modelReady) 0 else 3 }, modelReady)
                            else Text("Saved plans are unavailable.", color = Amber)
                        2 -> DecideScreen(decision) { decision = it }
                        3 -> ModelScreen()
                        else -> {
                            SettingsScreen()
                            Overview()
                            Text("JARVIS 1.0.0",fontSize=12.sp,color=Muted,modifier=Modifier.padding(vertical=6.dp))
                        }
                    }
                } }
            }
        }
        val secure = screen == 6 || Assistant.pending != null || PhoneActions.draft!=null || Assistant.heard.isNotBlank()
        DisposableEffect(secure) {
            if (secure) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
        if (foreground && unlocked()) ConfirmAlarm(refresh)
        if (foreground && unlocked()) PhoneActions.draft?.let { ReviewContact(this,it) }
        if (foreground && unlocked()) Assistant.pending?.let { NoticeConfirmation(it) }
        editor?.let { draftPlan ->
            PlanEditor(draftPlan, { editor = null }) { plan ->
                val updated = if (draftPlan.original == null) listOf(plan) + plans
                    else plans.map { if (it.id == plan.id) plan else it }
                savePlans(updated)
                editor = null
                screen = 1
            }
        }
        if(confirmRemove) AlertDialog(onDismissRequest={confirmRemove=false},title={Text("Remove local model?")},
            text={Text("Only JARVIS's private copy will be removed. Your original document will not be changed.")},
            confirmButton={TextButton(onClick={confirmRemove=false;Personal(this).p.edit().putBoolean("autoInstall",false).apply();runTask("Removing local copy…"){inference.unload();store.remove()}}){Text("Remove")}},
            dismissButton={TextButton(onClick={confirmRemove=false}){Text("Cancel")}})
    }
    @Composable private fun Block(title:String,content:@Composable ColumnScope.()->Unit){
        Card(modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=Panel)){
            Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(title,color=White,fontSize=17.sp,fontWeight=FontWeight.SemiBold);content()
            }
        }
    }
    @Composable private fun ValueLine(label:String,value:String,marked:Boolean=false){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.Top){
            Text(label,color=Muted,fontSize=13.sp,modifier=Modifier.weight(1f))
            Text(value,color=if(marked)Mint else White,fontSize=13.sp,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1.3f))
        }
    }
@Composable private fun ChatScreen(modifier: Modifier) {
        val focus = LocalFocusManager.current
        val messages = chatHistory + if (generating)
            listOf(ChatTurn("user",activePrompt), ChatTurn("assistant",streamText)) else emptyList()
        val list = rememberLazyListState()
        LaunchedEffect(messages.size, streamText, generating) {
            if (messages.isNotEmpty()) list.scrollToItem(messages.lastIndex)
        }
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!generating && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Local chat", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = White)
                        if (modelReady) Text(model.record!!.name, fontSize = 12.sp, color = Muted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (chatHistory.isNotEmpty() || draft.isNotEmpty())
                        TextButton(enabled = !busy, onClick = { newChat() }) { Text("New chat") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Mode.entries.forEach { option ->
                        FilterChip(selected = mode == option, onClick = { mode = option },
                            label = { Text(option.label, fontSize = 13.sp) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Mint, selectedLabelColor = Ink))
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (messages.isEmpty()) item {
                    if (!modelReady) {
                        Block("Set up offline AI") {
                            Text("Import a model once for conversation and AI drafts. Plans, ratings and arithmetic work now.",
                                color=Muted, fontSize=14.sp)
                            Button(onClick = { screen = 3 }, modifier = Modifier.fillMaxWidth()) { Text("Set up local model") }
                        }
                    } else {
                        val examples = when (mode) {
                            Mode.AUTO -> listOf("Plan a week of revision for my exams", "Compare handwritten and typed notes", "Check 18 × 7 = 126")
                            Mode.COMPARE -> listOf("Flashcards or practice tests for a quiz tomorrow?", "Compare Kotlin and Java for a beginner")
                            Mode.PLAN -> listOf("Prepare for my physics quiz in two hours", "Build a simple Android calculator")
                            Mode.CHAT -> listOf("Explain a truth table with a small example", "How does a compiler work?")
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Try a question", color = Muted, fontSize = 14.sp)
                            examples.forEach { example ->
                                OutlinedButton(onClick = { draft = example }, modifier = Modifier.fillMaxWidth()) { Text(example) }
                            }
                        }
                    }
                }
                itemsIndexed(messages) { index, message ->
                    val user = message.role == "user"
                    val latest = !generating && index == messages.lastIndex && !user
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                        Card(colors = CardDefaults.cardColors(containerColor = if (user) Color(0xFF17413F) else Panel),
                            shape = RoundedCornerShape(16.dp), modifier = Modifier.widthIn(max = 440.dp)) {
                            SelectionContainer {
                                Text(message.text.ifEmpty { "Working…" }, color = White, fontSize = 16.sp, lineHeight = 23.sp,
                                    modifier = Modifier.padding(14.dp))
                            }
                        }
                        if (latest) {
                            assessment?.let {
                                Text(it.label, color = if (it.warning) Amber else Muted, fontSize = 12.sp, modifier = Modifier.padding(top=6.dp))
                            }
                            if (lastTask != null && lastTask != Task.REVIEW) {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (lastTask == Task.PLAN) TextButton(onClick = { editReplyAsPlan() }, enabled = canSave && !busy) { Text("Edit & save plan") }
                                    if (lastTask == Task.COMPARE) TextButton(onClick = { screen = 2 }) { Text("Score options") }
                                    if (assessment?.replacement == null) TextButton(enabled = modelReady && !busy, onClick = { sendMessage(review = true) }) { Text("Review answer") }
                                }
                            }
                            lastStats?.let { st ->
                                val speed = String.format(Locale.ROOT,"%.1f",st.tokensPerSecond)
                                Text(st.generatedTokens.toString() + " tokens · " + speed + " tok/s incl. prompt" +
                                    if (st.droppedTurns > 0) " · context trimmed" else "", color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            if (generating) OutlinedButton(onClick = { inference.cancel(); progress = "Stopping…" },
                modifier = Modifier.fillMaxWidth().testTag("stop")) { Text("Stop") }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val hint = when (mode) {
                    Mode.AUTO -> if (modelReady) "Ask JARVIS…" else "Try (12 + 3) × 4"
                    Mode.CHAT -> "Ask a question…"
                    Mode.PLAN -> "What's the goal?"
                    Mode.COMPARE -> "Options and priorities…"
                }
                OutlinedTextField(value = draft, onValueChange = { if (it.length <= ConversationPolicy.MAX_USER_CHARS) draft = it },
                    modifier = Modifier.weight(1f).testTag("prompt"), placeholder = { Text(hint, fontSize=14.sp) },
                    maxLines = 3, enabled = !busy)
                Button(onClick = { focus.clearFocus(); sendMessage() }, enabled = !busy && draft.isNotBlank(),
                    modifier = Modifier.testTag("send")) { Text("Send") }
            }
            if (!generating && WindowInsets.ime.getBottom(LocalDensity.current) == 0)
                Text("Chat lasts for this session. Saved plans stay on this device.", fontSize = 11.sp, color = Muted)
        }
    }

    @Composable private fun Overview(){
        Text("System overview",fontSize=27.sp,fontWeight=FontWeight.Bold,color=White)
        Block("Core status"){
            Text(if(report.ready)"Native runtime ready" else "Native runtime unavailable",fontSize=19.sp,fontWeight=FontWeight.Bold,color=if(report.ready)Mint else Amber)
            Text(report.message,color=Muted,fontSize=13.sp)
            HorizontalDivider(color=Panel2)
            ValueLine("Runtime","C++ / JNI")
            ValueLine("Inference","On device",true)
            ValueLine("Language inference","llama.cpp · CPU",true)
            ValueLine("Model",if(model.record==null)"No model imported" else model.record!!.name)
        }
        Block("Device diagnostics"){
            ValueLine("Architecture",report.architecture)
            ValueLine("CPU threads",report.threads.toString())
            ValueLine("Android API",Build.VERSION.SDK_INT.toString())
            ValueLine("Memory",memoryLabel())
            OutlinedButton(onClick={report=NativeBridge.report()},modifier=Modifier.fillMaxWidth()){Text("Run native self-test")}
            TextButton(onClick={copyDiagnostics()},modifier=Modifier.fillMaxWidth()){Text("Copy diagnostics")}
        }
        Block("Local model"){
            Text(if(model.record==null)"Import an instruct GGUF model to start a local conversation." else model.detail,color=Muted,fontSize=14.sp)
            Button(onClick={screen=3},modifier=Modifier.fillMaxWidth()){Text("Manage model")}
        }
    }
    @Composable private fun ModelScreen(){
        Text("Model library",fontSize=27.sp,fontWeight=FontWeight.Bold)
        Block("Selected model"){
            val m=model.record
            if(m==null){Button(onClick={runTask("Preparing offline chat…"){Starter.install(this@MainActivity,store)}},enabled=!busy){Text("Restore built-in chat")};Text("Select an instruct GGUF file you have obtained under its license. No account or server is needed.",color=Muted,fontSize=13.sp)}
            else {
                Text(m.name,color=White,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                ValueLine("Size",sizeLabel(m.bytes));ValueLine("GGUF version",m.header.version.toString())
                ValueLine("Tensors",m.header.tensors.toString());ValueLine("Metadata entries",m.header.metadata.toString())
                Text("SHA-256",color=Muted,fontSize=12.sp);Text(m.digest,color=White,fontSize=11.sp)
                if(m.digest==Starter.SHA) Text("Built in for basic English chat. For more capable reasoning, import a larger compatible model.",color=Mint,fontSize=13.sp)
                if(m.digest==recommendedSha)Text("Matches recommended Qwen model SHA-256",color=Mint,fontSize=12.sp)
                Text(model.detail,color=if(model.integrity==Integrity.FAILED)Amber else Muted,fontSize=13.sp)
                OutlinedButton(enabled=!busy,onClick={runTask("Verifying SHA-256…"){store.verify{updateProgress("Verified "+sizeLabel(it))}}},modifier=Modifier.fillMaxWidth()){Text("Verify file integrity")}
                TextButton(enabled=!busy,onClick={confirmRemove=true},modifier=Modifier.fillMaxWidth()){Text("Remove local copy",color=Amber)}
            }
            if (modelReady) Button(onClick={screen=0},modifier=Modifier.fillMaxWidth()){Text("Back to chat")}
            OutlinedButton(enabled=!busy&&report.ready,onClick={selectModel.launch(arrayOf("*/*"))},modifier=Modifier.fillMaxWidth()){Text(if(m==null)"Import GGUF model" else "Replace model")}
        }
        Block("Recommended local model"){
            Text("Qwen2.5 0.5B Instruct · Q4_K_M",color=White,fontWeight=FontWeight.Medium)
            Text("491 MB · Apache-2.0 model release. Opens the public model file in your browser; then import the downloaded GGUF into JARVIS.",color=Muted,fontSize=13.sp)
            OutlinedButton(enabled=!busy,onClick={openModelDownload()},modifier=Modifier.fillMaxWidth()){Text("Open model download")}
        }
        Block("Import requirements"){
            ValueLine("Supported header","GGUF v2/v3 · little-endian")
            ValueLine("Import limit","8 GiB")
            ValueLine("Inference limit","2 GiB")
            ValueLine("Free storage reserve","256 MiB")
            Text("Header checks and SHA-256 detect format errors and later file changes. They do not prove a model can generate text or establish the original publisher's authenticity.",color=Muted,fontSize=13.sp)
        }
    }
    @Composable private fun SettingsScreen(){
        Text("Local settings",fontSize=27.sp,fontWeight=FontWeight.Bold)
        Block("Inference preferences"){
            Text("Context and generation settings apply to the next reply.",color=Muted,fontSize=13.sp)
            ValueLine("CPU threads",config.threads.toString())
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(enabled=config.threads>1,onClick={updateConfig(config.copy(threads=config.threads-1))},modifier=Modifier.weight(1f)){Text("−")}
                OutlinedButton(enabled=config.threads<report.threads.coerceIn(1,8),onClick={updateConfig(config.copy(threads=config.threads+1))},modifier=Modifier.weight(1f)){Text("+")}
            }
            Text("Context tokens",color=Muted,fontSize=13.sp)
            listOf(listOf(512,1024),listOf(2048,4096)).forEach{values->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    values.forEach{value->if(config.contextTokens==value){Button(onClick={updateConfig(config.copy(contextTokens=value))},modifier=Modifier.weight(1f)){Text(value.toString())}}
                    else{OutlinedButton(onClick={updateConfig(config.copy(contextTokens=value))},modifier=Modifier.weight(1f)){Text(value.toString())}}}
                }
            }
            Text("Maximum reply tokens",color=Muted,fontSize=13.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf(64,128,256).forEach{value->
                    if(config.outputTokens==value)Button(onClick={updateConfig(config.copy(outputTokens=value))},modifier=Modifier.weight(1f)){Text(value.toString())}
                    else OutlinedButton(onClick={updateConfig(config.copy(outputTokens=value))},modifier=Modifier.weight(1f)){Text(value.toString())}
                }
            }
            Text("Saved on this device",color=Mint,fontSize=12.sp)
        }
        Block("Runtime boundaries"){
            ValueLine("Backend","Not required")
            ValueLine("AI API keys","None")
            ValueLine("Web study",if(Study.enabled(this@MainActivity))"Scheduled" else "Off")
            ValueLine("Storage","App-private")
        }
        OutlinedButton(onClick={updateConfig(RuntimeConfig(minOf(4,report.threads),1024))},modifier=Modifier.fillMaxWidth()){Text("Reset preferences")}
    }
    private fun sizeLabel(bytes: Long):String=when{
        bytes>=1024L*1024*1024 -> String.format(Locale.ROOT,"%.2f GiB",bytes/(1024.0*1024*1024))
        bytes>=1024*1024 -> String.format(Locale.ROOT,"%.1f MiB",bytes/(1024.0*1024))
        bytes>=1024 -> String.format(Locale.ROOT,"%.1f KiB",bytes/1024.0)
        else -> "$bytes B"
    }
    override fun onDestroy(){
        unregisterReceiver(lockEvents)
        inference.close()
        worker.shutdownNow()
        super.onDestroy()
    }
}
