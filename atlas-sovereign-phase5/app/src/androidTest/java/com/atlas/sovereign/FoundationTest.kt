package com.atlas.sovereign
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.atlas.sovereign.core.*
import com.atlas.sovereign.runtime.NativeBridge
import com.atlas.sovereign.storage.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FoundationTest {
    private val ctx=ApplicationProvider.getApplicationContext<Context>()
    private fun fixture()=byteArrayOf(71,71,85,70,3,0,0,0,1,0,0,0,0,0,0,0,2,0,0,0,0,0,0,0)+ByteArray(104){42}
    private fun namespace()="test-"+UUID.randomUUID().toString()
    @Test fun nativeRuntimeLoadsAndSelfTests() {
        val r=NativeBridge.report()
        assertTrue(r.message,r.ready)
        assertTrue(r.threads>=1)
        assertEquals(ModelHeader(3,1,2),NativeBridge.inspect(fixture()))
    }
    @Test fun modelImportPersistsAndVerifies() {
        val ns=namespace();val repo=ModelRepository(ctx,ns)
        try {
            val data=fixture()
            val result=repo.importModel(ByteArrayInputStream(data),"fixture.gguf",data.size.toLong()){}
            assertEquals(Integrity.VERIFIED,result.integrity)
            assertEquals(Integrity.HEADER_CHECKED,ModelRepository(ctx,ns).state().integrity)
            assertEquals(result.record!!.digest,repo.state().record!!.digest)
            assertEquals(Integrity.VERIFIED,repo.verify{}.integrity)
        } finally { repo.remove() }
        assertEquals(Integrity.NOT_IMPORTED,repo.state().integrity)
    }
    @Test fun rejectsMalformedHeaderWithoutReplacingOriginal() {
        val ns=namespace();val repo=ModelRepository(ctx,ns)
        try {
            val bytes=fixture();val valid=repo.importModel(ByteArrayInputStream(bytes),"valid header fixture",bytes.size.toLong()){}
            val bad=bytes.copyOf().apply { this[0]=0 }
            assertTrue(runCatching{repo.importModel(ByteArrayInputStream(bad),"bad",bad.size.toLong()){} }.isFailure)
            assertEquals(valid.record!!.digest,repo.state().record!!.digest)
        } finally { repo.remove() }
    }
    @Test fun detectsModelBodyCorruption() {
        val ns=namespace();val repo=ModelRepository(ctx,ns)
        try {
            val data=fixture();val r=repo.importModel(ByteArrayInputStream(data),"fixture.gguf",data.size.toLong()){}
            val f=File(File(ctx.filesDir,"models-$ns"),ModelPolicy.filename(r.record!!.digest))
            RandomAccessFile(f,"rw").use{it.seek(30);it.write(99)}
            assertEquals(Integrity.FAILED,repo.verify{}.integrity)
        } finally {repo.remove()}
    }
    @Test fun localConfigurationPersists() {
        val ns=namespace()
        try{
            assertEquals(RuntimeConfig(2,2048),ConfigurationStore(ctx,ns).write(RuntimeConfig(2,2048),4))
            assertEquals(RuntimeConfig(2,2048),ConfigurationStore(ctx,ns).read(4))
        } finally {ctx.getSharedPreferences("atlas-config-$ns",Context.MODE_PRIVATE).edit().clear().commit()}
    }
}
