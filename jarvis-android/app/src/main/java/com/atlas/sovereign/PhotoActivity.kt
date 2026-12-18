package com.atlas.sovereign

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class PictureProvider:FileProvider()

internal object Pictures {
    fun decode(c:Context,uri:Uri):Bitmap {
        require(uri.scheme==ContentResolver.SCHEME_CONTENT)
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)) {decoder,info,_ ->
            val width=info.size.width
            val height=info.size.height
            require(width>0 && height>0 && width.toLong()*height<=150000000L)
            val scale=minOf(1.0,2048.0/maxOf(width,height))
            decoder.setTargetSize((width*scale).roundToInt().coerceAtLeast(1),(height*scale).roundToInt().coerceAtLeast(1))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    fun render(input:Bitmap,turns:Int,story:Boolean,mono:Boolean,brightness:Float):Bitmap {
        val rotation=turns % 4
        val w=if(rotation%2==0)input.width else input.height
        val h=if(rotation%2==0)input.height else input.width
        val ow=if(story) minOf(w,h*9/16).coerceAtLeast(1) else w
        val oh=if(story) minOf(h,w*16/9).coerceAtLeast(1) else h
        val output=Bitmap.createBitmap(ow,oh,Bitmap.Config.ARGB_8888)
        val matrix=ColorMatrix()
        if(mono) matrix.setSaturation(0f)
        val b=brightness.coerceIn(-60f,60f)
        matrix.postConcat(ColorMatrix(floatArrayOf(1f,0f,0f,0f,b,0f,1f,0f,0f,b,0f,0f,1f,0f,b,0f,0f,0f,1f,0f)))
        val p=Paint(Paint.FILTER_BITMAP_FLAG).apply{colorFilter=ColorMatrixColorFilter(matrix)}
        Canvas(output).apply {
            drawColor(android.graphics.Color.WHITE)
            translate(ow/2f,oh/2f)
            rotate(90f*rotation)
            drawBitmap(input,-input.width/2f,-input.height/2f,p)
        }
        return output
    }
    fun write(image:Bitmap,output:OutputStream) {output.use{check(image.compress(Bitmap.CompressFormat.JPEG,94,it))}}
    fun share(c:Context,image:Bitmap):Intent {
        val folder=File(c.cacheDir,"pictures").apply{mkdirs()}
        folder.listFiles()?.filter{it.lastModified()<System.currentTimeMillis()-86400000}?.forEach{it.delete()}
        val file=File.createTempFile("jarvis-",".jpg",folder)
        write(image,file.outputStream())
        val uri=FileProvider.getUriForFile(c,c.packageName+".pictures",file)
        return Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM,uri)
            .apply{clipData=ClipData.newUri(c.contentResolver,"Edited photo",uri)}
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

class PhotoActivity:ComponentActivity() {
    private val worker=Executors.newSingleThreadExecutor()
    private var original by mutableStateOf<Bitmap?>(null)
    private var preview by mutableStateOf<Bitmap?>(null)
    private var mono by mutableStateOf(false)
    private var story by mutableStateOf(false)
    private var turns by mutableIntStateOf(0)
    private var light by mutableFloatStateOf(0f)
    private var message by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private fun <T> job(work:()->T,done:(T)->Unit){
        if(busy) return
        busy=true
        message=""
        worker.execute{
            val result=runCatching(work)
            runOnUiThread {
                if(!isDestroyed && !isFinishing) {
                    busy=false
                    runCatching{done(result.getOrThrow())}.onFailure{message="Couldn’t complete that edit. Try another picture or destination."}
                }
            }
        }
    }
    private fun update(){
        val input=original?:return
        val r=turns
        val crop=story
        val filter=mono
        val b=light
        job({Pictures.render(input,r,crop,filter,b)}){preview=it}
    }
    private fun reset(){
        mono=false
        story=intent.getBooleanExtra("story",false)
        turns=0
        light=0f
        update()
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent{
            val pick=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){ uri ->
                if(uri!=null && unlocked()) job({Pictures.decode(this,uri)}) {original=it;reset()}
            }
            val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")){ uri ->
                val output=preview
                if(output!=null && uri!=null && unlocked()) job({Pictures.write(output,checkNotNull(contentResolver.openOutputStream(uri)))}){message="Copy saved."}
            }
            MaterialTheme(colorScheme=darkColorScheme(primary=Mint,onPrimary=Ink,surface=Panel,onSurface=White)){
                Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("JARVIS   /   PHOTO",color=Mint,fontWeight=FontWeight.Bold,fontSize=21.sp)
                    Text("Edit a copy of one image. The longest side is limited to 2048 pixels. Your original stays unchanged.",color=Muted)
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        Button(enabled=!busy,onClick={pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))}){Text("Choose photo")}
                        TextButton(onClick={finish()}){Text("Close")}
                    }
                    preview?.let{bitmap->
                        Image(bitmap.asImageBitmap(),"Edited preview",modifier=Modifier.fillMaxWidth().height(310.dp))
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected=story,enabled=!busy,onClick={story=!story;update()},label={Text("Story 9∶16")})
                            FilterChip(selected=mono,enabled=!busy,onClick={mono=!mono;update()},label={Text("B&W")})
                            TextButton(enabled=!busy,onClick={turns=(turns+1)%4;update()}){Text("Rotate")}
                        }
                        Text("Brightness",color=White)
                        Slider(value=light,onValueChange={light=it},valueRange=-55f..55f,enabled=!busy,onValueChangeFinished={update()})
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(enabled=!busy,onClick={save.launch("JARVIS-photo.jpg")}){Text("Save copy")}
                            OutlinedButton(enabled=!busy,onClick={
                                job({Pictures.share(this@PhotoActivity,bitmap)}){share->if(unlocked() && hasWindowFocus()) startActivity(Intent.createChooser(share,"Share picture"))}
                            }){Text("Share")}
                            TextButton(enabled=!busy,onClick={reset()}){Text("Reset")}
                        }
                    }
                    if(busy) LinearProgressIndicator()
                    if(message.isNotEmpty()) Text(message,color=Mint)
                }
            }
        }
    }
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
}
