package com.atlas.sovereign.storage

import android.content.Context
import com.atlas.sovereign.core.*
import com.atlas.sovereign.runtime.NativeBridge
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.security.MessageDigest
import java.util.Locale

data class ModelState(val record: ModelRecord?, val integrity: Integrity, val detail: String)

class ConfigurationStore(context: Context, namespace: String = "main") {
    init { require(namespace.matches(Regex("^[a-zA-Z0-9_-]{1,80}$"))) }
    private val prefs = context.getSharedPreferences("atlas-config-$namespace", Context.MODE_PRIVATE)
    fun read(cores: Int): RuntimeConfig =
        RuntimeConfig(prefs.getInt("threads", minOf(4, cores)), prefs.getInt("context", 1024), prefs.getInt("output", 128)).normalized(cores)
    fun write(config: RuntimeConfig, cores: Int): RuntimeConfig {
        val value = config.normalized(cores)
        check(prefs.edit().putInt("threads",value.threads).putInt("context",value.contextTokens).putInt("output",value.outputTokens).commit()) { "Configuration could not be saved" }
        return value
    }
}

class ModelRepository(context: Context, namespace: String = "main") {
    init { require(namespace.matches(Regex("^[a-zA-Z0-9_-]{1,80}$"))) }
    private val dir = File(context.filesDir, "models-$namespace").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("atlas-model-$namespace", Context.MODE_PRIVATE)

    private fun readRecord(): ModelRecord? {
        val digest = prefs.getString("digest",null) ?: return null
        return runCatching {
            ModelPolicy.filename(digest)
            val bytes = prefs.getLong("bytes",0)
            require(ModelPolicy.validateSize(bytes))
            ModelRecord(prefs.getString("name","Imported model") ?: "Imported model",digest,bytes,
                ModelHeader(prefs.getLong("version",0),prefs.getLong("tensors",0),prefs.getLong("metadata",0)))
        }.getOrNull()
    }
    private fun file(record: ModelRecord) = File(dir,ModelPolicy.filename(record.digest))
    @Synchronized fun state(): ModelState {
        val r=readRecord() ?: return ModelState(null,Integrity.NOT_IMPORTED,"No model imported")
        return try {
            val stored=file(r)
            check(stored.isFile && stored.length()==r.bytes) { "Model file is missing or changed" }
            val header=stored.inputStream().use { readHeader(it) }
            check(header==r.header) { "Model header changed" }
            ModelState(r,Integrity.HEADER_CHECKED,"Header checked. Full model loading is not tested.")
        } catch(e: Exception) {
            ModelState(r,Integrity.FAILED,e.message ?: "Model unavailable")
        }
    }
    private fun readHeader(input: InputStream, bytes: ByteArray = ByteArray(24)): ModelHeader {
        DataInputStream(input).readFully(bytes)
        return NativeBridge.inspect(bytes)
    }
    @Synchronized fun importModel(input: InputStream, name: String, declaredSize: Long?, progress: (Long)->Unit): ModelState {
        if(declaredSize!=null && declaredSize>=0) require(ModelPolicy.fits(declaredSize,dir.usableSpace)) { "Invalid model size or insufficient free storage" }
        check(dir.usableSpace > ModelPolicy.RESERVE_BYTES) { "Insufficient storage" }
        val temp=File.createTempFile("import-",".part",dir)
        try {
            val headerBytes=ByteArray(24)
            val header=readHeader(input,headerBytes)
            val sha=MessageDigest.getInstance("SHA-256")
            var count=24L
            val buf=ByteArray(65536)
            var nextCheck=8L * 1024 * 1024
            FileOutputStream(temp).use { out ->
                out.write(headerBytes); sha.update(headerBytes)
                while(true){
                    check(!Thread.currentThread().isInterrupted) { "Import cancelled" }
                    val n=input.read(buf)
                    if(n<0) break
                    if(n==0) continue
                    count+=n
                    require(count<=ModelPolicy.MAX_BYTES) { "Model exceeds import size limit" }
                    out.write(buf,0,n); sha.update(buf,0,n)
                    if(count>=nextCheck){
                        check(dir.usableSpace>=ModelPolicy.RESERVE_BYTES) { "Storage reserve exhausted" }
                        progress(count); nextCheck=count+8L*1024*1024
                    }
                }
                out.fd.sync()
            }
            require(ModelPolicy.validateSize(count)) { "Invalid model size" }
            if(declaredSize!=null&&declaredSize>=0) require(count==declaredSize) { "Selected document size changed" }
            check(!Thread.currentThread().isInterrupted) { "Import cancelled" }
            val digest=hex(sha.digest())
            val record=ModelRecord(name.filter { !it.isISOControl() }.take(120).ifBlank { "Imported GGUF" },digest,count,header)
            val dest=file(record)
            val previous=readRecord()
            try { Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
            catch(e:AtomicMoveNotSupportedException){ Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING) }
            val saved=prefs.edit().putString("digest",record.digest).putString("name",record.name).putLong("bytes",record.bytes)
                .putLong("version",header.version).putLong("tensors",header.tensors).putLong("metadata",header.metadata).commit()
            if(!saved){
                if(previous?.digest!=record.digest) dest.delete()
                throw IOException("Model selection could not be saved")
            }
            if(previous!=null&&previous.digest!=record.digest) file(previous).delete()
            progress(count)
            return ModelState(record,Integrity.VERIFIED,"Imported; SHA-256 recorded. Model decoding is checked when a conversation starts.")
        } finally { temp.delete() }
    }
    @Synchronized fun verify(progress: (Long)->Unit): ModelState {
        val state=state(); val record=state.record ?: return state
        if(state.integrity==Integrity.FAILED) return state
        return try {
            val md=MessageDigest.getInstance("SHA-256")
            var count=0L
            var mark=8L*1024*1024
            file(record).inputStream().buffered().use { input ->
                val buf=ByteArray(65536)
                while(true){ check(!Thread.currentThread().isInterrupted) { "Verification cancelled" }; val n=input.read(buf);if(n<0)break;md.update(buf,0,n);count+=n;if(count>=mark){progress(count);mark=count+8L*1024*1024} }
            }
            check(count==record.bytes && hex(md.digest())==record.digest) { "SHA-256 integrity mismatch" }
            ModelState(record,Integrity.VERIFIED,"SHA-256 matches the original imported bytes")
        } catch(e:Exception){ ModelState(record,Integrity.FAILED,e.message ?: "Verification failed") }
    }
    @Synchronized fun inferenceFile(): File {
        val value = state()
        val record = value.record ?: throw IllegalStateException("Import a GGUF model first")
        check(value.integrity != Integrity.FAILED) { value.detail }
        return file(record)
    }
    @Synchronized fun remove(): ModelState {
        val r=readRecord()
        if(r!=null && file(r).exists()) check(file(r).delete()) { "Could not remove local copy" }
        check(prefs.edit().clear().commit()) { "Could not clear model selection" }
        return ModelState(null,Integrity.NOT_IMPORTED,"No model imported")
    }
    private fun hex(bytes: ByteArray)=bytes.joinToString("") { String.format(Locale.ROOT,"%02x",it.toInt() and 255) }
}
