package com.atlas.sovereign.runtime

import com.atlas.sovereign.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

fun interface TokenSink { fun onToken(bytes: ByteArray) }
object LlamaBridge {
    init { System.loadLibrary("atlas_native") }
    external fun createSession(): Long
    external fun resetCancellation(handle: Long)
    external fun cancelSession(handle: Long)
    external fun closeSession(handle: Long)
    external fun loadModel(handle: Long, path: String)
    external fun generate(handle: Long, roles: Array<String>, messages: Array<ByteArray>, context: Int, threads: Int, output: Int, temperature: Float, sink: TokenSink): LongArray
}
data class GenerationResult(val text: String, val stats: GenerationStats)

class LocalInference : AutoCloseable {
    private val lock=Any()
    private val stopped=AtomicBoolean(false)
    @Volatile private var handle=0L
    @Volatile private var loadedIdentity:String?=null
    @Volatile private var closed=false

    fun beginRequest() { check(!closed); stopped.set(false) }
    fun cancel() { stopped.set(true); val h=handle; if(h!=0L) runCatching{LlamaBridge.cancelSession(h)} }
    fun isLoaded(identity:String)=handle!=0L&&loadedIdentity==identity&&!closed
    fun isCancelled()=stopped.get()||closed
    fun unload() {
        val h=synchronized(lock){val old=handle;handle=0L;loadedIdentity=null;old}
        if(h!=0L)runCatching{LlamaBridge.closeSession(h)}
    }
    override fun close(){synchronized(lock){closed=true};cancel();unload()}

    private fun cancelledResult()=GenerationResult("",GenerationStats(0,0,0,0,true))
    private fun prepare(file:File,identity:String,onStatus:(String)->Unit):Long{
        check(!closed){"Local runtime was closed"}
        if(isLoaded(identity)){
            val h=handle;LlamaBridge.resetCancellation(h)
            if(isCancelled())LlamaBridge.cancelSession(h)
            return h
        }
        unload()
        check(file.isFile&&file.length()>24){"Selected model file is not available"}
        require(file.length()<=2L*1024*1024*1024){"Use a model up to 2 GiB for phone memory"}
        val h=synchronized(lock) {
            check(!closed){"Local runtime was closed"}
            val new=LlamaBridge.createSession()
            check(new!=0L){"Cannot create native session"}
            handle=new;new
        }
        if(isCancelled())LlamaBridge.cancelSession(h)
        onStatus("Loading local model…")
        try{
            LlamaBridge.loadModel(h,file.absolutePath)
            synchronized(lock){check(handle==h&&!closed){"Local runtime was closed"};loadedIdentity=identity}
        } catch(e:Exception){unload();throw e}
        return h
    }
    fun generate(file:File,identity:String,history:List<ChatTurn>,current:String,config:RuntimeConfig,temperature:Float=0.6f,
                 onStatus:(String)->Unit={},onText:(String)->Unit={},task:Task=Task.CHAT):GenerationResult{
        if(isCancelled())return cancelledResult()
        val turns=ConversationPolicy.window(history,current)
        val roles=(listOf("system")+turns.map{it.role}).toTypedArray()
        val guidance=Thinking.instructions(task)
        val system=if(guidance.isEmpty()) ConversationPolicy.SYSTEM else ConversationPolicy.SYSTEM+"\n"+guidance
        val messages=(listOf(system)+turns.map{it.text}).map{it.toByteArray(Charsets.UTF_8)}.toTypedArray()
        try{
            val h=prepare(file,identity,onStatus)
            if(isCancelled()){LlamaBridge.cancelSession(h);return cancelledResult()}
            onStatus("Generating on device…")
            val buffer=ByteArrayOutputStream()
            var last=0L
            val s=LlamaBridge.generate(h,roles,messages,config.contextTokens,config.threads,config.outputTokens,temperature,TokenSink { bytes->
                buffer.write(bytes)
                val now=System.nanoTime()
                if(now-last>=80_000_000L){
                    onText(buffer.toString("UTF-8").trimEnd('\uFFFD'));last=now
                }
            })
            require(s.size==5){"Unexpected inference statistics"}
            val result=buffer.toString("UTF-8").trim()
            val stats=GenerationStats(s[0],s[1],s[2],s[3],s[4]!=0L||isCancelled())
            if(result.isNotEmpty())onText(result)
            return GenerationResult(result,stats)
        }catch(e:Exception){
            if(isCancelled())return cancelledResult()
            throw e
        }
    }
}
