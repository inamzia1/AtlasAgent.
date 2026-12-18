package com.atlas.sovereign

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.*
import com.atlas.sovereign.storage.*
import com.atlas.sovereign.runtime.LocalInference
import java.util.concurrent.Executors

internal val workshopColors = darkColorScheme(primary=Mint,onPrimary=Ink,background=Ink,onBackground=White,
    surface=Panel,onSurface=White,onSurfaceVariant=Muted,surfaceVariant=Panel2,secondary=Mint,error=Amber)

internal class Writer(private val activity: ComponentActivity) {
    private val jobs=Executors.newSingleThreadExecutor()
    private val inference=LocalInference()
    var busy by mutableStateOf(false)
        private set
    var feedback by mutableStateOf("")
    fun generate(task: Task, prompt: String, done: (String) -> Unit) {
        if (busy) return
        inference.beginRequest()
        busy=true
        feedback="Checking local model…"
        jobs.execute {
            val output = runCatching {
                val models=ModelRepository(activity)
                val record=models.state().record ?: error("Import a local GGUF model in Setup → Model to generate text.")
                val ram=ActivityManager.MemoryInfo()
                checkNotNull(activity.getSystemService(ActivityManager::class.java)).getMemoryInfo(ram)
                check(!ram.lowMemory && ram.availMem > record.bytes+384L*1024*1024) { "Free some memory and try again." }
                if (!inference.isLoaded(record.digest)) {
                    val check=models.verify { if(inference.isCancelled()) error("Stopped.") }
                    check(check.integrity==Integrity.VERIFIED) { check.detail }
                }
                val config=ConfigurationStore(activity).read(Runtime.getRuntime().availableProcessors())
                val limits=config.copy(contextTokens=maxOf(2048,config.contextTokens),outputTokens=256)
                val result=inference.generate(models.inferenceFile(),record.digest,emptyList(),prompt,limits,
                    0.0f,onStatus={ value -> activity.runOnUiThread { feedback=value } },task=task)
                check(!result.stats.cancelled) { "Stopped." }
                check(result.stats.generatedTokens<256L) { "The answer was cut off. Request a smaller edit." }
                check(result.text.isNotBlank()) { "No answer. Try a shorter request." }
                if(task==Task.CODE) CodeTools.extract(result.text) else result.text
            }
            activity.runOnUiThread {
                if(!activity.isDestroyed && !activity.isFinishing) {
                    busy=false
                    feedback=""
                    if (!activity.unlocked()) feedback="Unlock the screen and try again."
                    else output.mapCatching { done(it) }.onFailure { feedback=it.message ?: "Generation failed." }
                }
            }
        }
    }
    fun cancel() { inference.cancel();feedback="Stopping…" }
    fun close() { inference.close();jobs.shutdownNow() }
}

@Composable internal fun StatusLine(writer: Writer) {
    if(writer.busy) {
        LinearProgressIndicator(modifier=Modifier.fillMaxWidth(),color=Mint,trackColor=Panel2)
        TextButton(onClick={writer.cancel()}) { Text("Stop writing") }
    }
    if(writer.feedback.isNotBlank()) Text(writer.feedback,color=if(writer.busy)Muted else Amber,fontSize=14.sp)
}

@Composable internal fun ActionPair(a: String, b: String, first: () -> Unit, second: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick=first,enabled=enabled,modifier=Modifier.weight(1f),contentPadding=PaddingValues(10.dp)){Text(a)}
        OutlinedButton(onClick=second,enabled=enabled,modifier=Modifier.weight(1f),contentPadding=PaddingValues(10.dp)){Text(b)}
    }
}

class TextActionActivity : ComponentActivity() {
    private val writer=Writer(this)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val shared=intent.action==Intent.ACTION_SEND && intent.type=="text/plain"
        val original=intent.getCharSequenceExtra(if(shared) Intent.EXTRA_TEXT else Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        if ((!shared && intent.action!=Intent.ACTION_PROCESS_TEXT) || original.isBlank() || original.length>4000 ||
            ScreenReader.safeForDisplay(original).isBlank() || !unlocked()) {
            setResult(RESULT_CANCELED);finish();return
        }
        val readOnly=shared || intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true)
        setContent {
            MaterialTheme(colorScheme=workshopColors) {
                Surface(modifier=Modifier.fillMaxSize(),color=Ink) {
                    var value by remember { mutableStateOf(original) }
                    var instruction by remember { mutableStateOf("") }
                    Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Text("Edit selection",fontSize=26.sp,fontWeight=FontWeight.Bold)
                        Text(if(readOnly)"This app shared read-only text. You can listen or copy an edit."
                            else "Review the edit before returning it to the other app.",color=Muted)
                        OutlinedTextField(value,{ if (it.length<=4000) value=it },minLines=4,maxLines=12,
                            enabled=!writer.busy,modifier=Modifier.fillMaxWidth().testTag("edit-selection"),label={Text("Selected text")})
                        ActionPair("Uppercase","Trim spaces",{value=value.uppercase()},{value=value.lines().joinToString("\n"){it.trimEnd()}.trim()},!writer.busy)
                        ActionPair("Read aloud","Reset",{if(unlocked())Assistant.say(this@TextActionActivity,value,"Reading selection")},{value=original},!writer.busy)
                        OutlinedTextField(instruction,{instruction=it.take(300)},modifier=Modifier.fillMaxWidth(),enabled=!writer.busy,
                            label={Text("Edit instruction")},placeholder={Text("Make this shorter")})
                        OutlinedButton(onClick={
                            if (value.length>3000) writer.feedback="Select up to 3,000 characters to use AI."
                            else writer.generate(Task.EDIT,"Passage:\n"+value+"\nRequested edit:\n"+instruction) { value=it }
                        }, enabled=!writer.busy && instruction.isNotBlank() && value.isNotBlank(),modifier=Modifier.fillMaxWidth()){ Text("Draft with local AI") }
                        StatusLine(writer)
                        Button(onClick={
                            if (!unlocked()) return@Button
                            if(readOnly) {
                                getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("JARVIS selection",value))
                                setResult(RESULT_CANCELED)
                            } else setResult(RESULT_OK,Intent().putExtra(Intent.EXTRA_PROCESS_TEXT,value))
                            finish()
                        },modifier=Modifier.fillMaxWidth().testTag("return-selection"),
                            enabled=!writer.busy && value.isNotBlank() && (readOnly || value!=original)) {
                            Text(if(readOnly)"Copy and close" else "Replace selection")
                        }
                        TextButton(onClick={setResult(RESULT_CANCELED);finish()}){Text("Cancel")}
                    }
                }
            }
        }
    }
    override fun onDestroy(){writer.close();super.onDestroy()}
}
