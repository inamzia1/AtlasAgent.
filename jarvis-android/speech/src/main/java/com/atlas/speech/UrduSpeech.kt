package com.atlas.speech

import android.content.Context
import java.io.File
import java.security.MessageDigest

object UrduSpeech {
    init { System.loadLibrary("atlas_speech") }
    private external fun recognize(path:String,raw:ShortArray,threads:Int,automatic:Boolean):ByteArray?
    private const val sha="422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
    @Synchronized fun prepare(c:Context): File {
        val model=File(c.noBackupFilesDir,"ur-"+sha.take(12)+".bin")
        if(model.isFile && model.length()>55000000L) return model
        val temp=File(c.noBackupFilesDir,"speech.tmp")
        try {
            val hash=MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(c.assets.open("whisper-base-q5.bin"),hash).use { input ->
                temp.outputStream().buffered().use { input.copyTo(it,65536) }
            }
            check(hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==sha)
            check(temp.renameTo(model))
            return model
        } finally { temp.delete() }
    }
    @Synchronized fun transcribe(c:Context,pcm:ShortArray,automatic:Boolean=false):String {
        val path=prepare(c).absolutePath
        val bytes=recognize(path,pcm,Runtime.getRuntime().availableProcessors(),automatic)?:error("Urdu audio unavailable.")
        val text=bytes.toString(Charsets.UTF_8).trim().take(500)
        if(automatic && text.any{ it in '\u0900'..'\u097f' }) return transcribe(c,pcm,false)
        if(text.contains('\uFFFD') || text.contains('[') || text.contains('(')) return ""
        val words=text.split(Regex("\\s+"))
        if(words.size>5 && words.distinct().size<words.size/2) return ""
        return text
    }
}
