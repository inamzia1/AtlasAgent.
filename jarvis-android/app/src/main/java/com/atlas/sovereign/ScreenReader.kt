package com.atlas.sovereign

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.view.WindowManager
import androidx.compose.runtime.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.roundToInt

object ScreenReader {
    private val protected=Regex("""(?i)\b(?:password|passcode|verification code|authenticator|sign in|one.time code|otp|recovery phrase|credit card|secret key)\b|sk-proj-""")
    fun safeForDisplay(s: String) = if (protected.containsMatchIn(s)) "" else s.trim().take(8000)

    fun decode(c: Context, uri: Uri): Bitmap {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)) { decoder,info,_ ->
            val width=info.size.width
            val height=info.size.height
            require(width in 1..20000 && height in 1..20000)
            val scale=minOf(1.0,2200.0/maxOf(width,height))
            decoder.setTargetSize(maxOf(1,(width*scale).toInt()),maxOf(1,(height*scale).toInt()))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    fun recognize(image: Bitmap, done: (String) -> Unit) {
        val client=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        client.process(InputImage.fromBitmap(image,0)).addOnCompleteListener { task ->
            val raw=if(task.isSuccessful) task.result?.text.orEmpty() else ""
            client.close()
            image.recycle()
            done(safeForDisplay(raw))
        }
    }
}

/** Holds one requested result in memory. This never feeds the voice parser or a web request. */
internal object Reading {
    var text by mutableStateOf("")
    var status by mutableStateOf("")
    var capturing by mutableStateOf(false)
    private var generation=0L
    private val main = Handler(Looper.getMainLooper())
    fun start(label: String): Long {
        check(!capturing)
        generation++
        text=""; status=label; capturing=true
        return generation
    }
    fun finish(id: Long, result: String, message: String = "") {
        if (generation != id) return
        capturing=false
        text=result
        status=message.ifBlank { if(result.isEmpty()) "No readable text, or protected content." else "Read locally · clears in two minutes" }
        main.postDelayed({ if (generation == id) clear() },120000L)
    }
    fun clear() { generation++;text="";capturing=false;status="" }
}

class ScreenShotService : Service() {
    private var projection: MediaProjection?=null
    private var surface: VirtualDisplay?=null
    private var reader: ImageReader?=null
    private var id = -1L
    private var done=false
    private var obtained=false
    private val handler=Handler(Looper.getMainLooper())
    private val callback=object: MediaProjection.Callback() {
        override fun onStop() {
            if (!obtained) finish("","Sharing ended before a frame was available.")
        }
    }
    private fun releaseCapture() {
        runCatching { surface?.release() };surface=null
        runCatching { reader?.close() };reader=null
        runCatching { projection?.unregisterCallback(callback) }
        runCatching { projection?.stop() };projection=null
    }
    private fun finish(result: String, label: String = "") {
        if(done) return
        done=true
        releaseCapture()
        handler.removeCallbacksAndMessages(null)
        if (id>=0) Reading.finish(id,if(unlocked()) result else "",label)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    private fun frame(source: ImageReader, width: Int, height: Int) {
        if (done || obtained) return
        if (!unlocked()) { finish("", "Screen locked. Capture stopped.");return }
        try {
            val image=source.acquireLatestImage() ?: return
            val bitmap=image.use { frame ->
                val plane=frame.planes[0]
                val stride=plane.rowStride / plane.pixelStride
                val copy=Bitmap.createBitmap(stride,height,Bitmap.Config.ARGB_8888)
                val pixels=plane.buffer
                if (pixels.remaining() >= copy.byteCount) copy.copyPixelsFromBuffer(pixels)
                else {
                    // Some devices omit padding after the final row.
                    val full=java.nio.ByteBuffer.allocateDirect(copy.byteCount)
                    full.put(pixels)
                    full.rewind()
                    copy.copyPixelsFromBuffer(full)
                }
                val cropped=Bitmap.createBitmap(copy,0,0,width,height)
                if(cropped !== copy) copy.recycle()
                cropped
            }
            obtained=true
            releaseCapture()
            Reading.status="Recognizing text on device…"
            ScreenReader.recognize(bitmap) { result -> finish(result) }
        } catch (_:Exception) { finish("","Could not read the shared screen. Try a screenshot.") }
    }
    private fun display() {
        if(done) return
        if (!unlocked()) { finish("","Unlock the phone and try again.");return }
        try {
            val bounds=checkNotNull(getSystemService(WindowManager::class.java)).maximumWindowMetrics.bounds
            val scale=minOf(1.0,2100.0/maxOf(bounds.width(),bounds.height()))
            val width=(scale*bounds.width()).roundToInt().coerceAtLeast(1)
            val height=(scale*bounds.height()).roundToInt().coerceAtLeast(1)
            val images=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)
            reader=images
            images.setOnImageAvailableListener({ frame(it,width,height) },handler)
            surface=checkNotNull(projection).createVirtualDisplay("JARVIS single frame",width,height,
                resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,images.surface,null,handler)
        } catch (_: Exception) { finish("","Android declined the screen capture.") }
    }
    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == "stop") {
            finish("", "Capture cancelled.")
            return START_NOT_STICKY
        }
        if (id >= 0) return START_NOT_STICKY
        id=intent.getLongExtra("ticket",-1L)
        val token=intent.getParcelableExtra<Intent>("approval")
        try {
            require(id>=0 && token!=null && Reading.capturing)
            val notifications=checkNotNull(getSystemService(NotificationManager::class.java))
            notifications.createNotificationChannel(NotificationChannel("one-screen","One screen",NotificationManager.IMPORTANCE_LOW))
            val cancel=PendingIntent.getService(this,405,Intent(this,javaClass).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
            val note=Notification.Builder(this,"one-screen").setSmallIcon(R.drawable.sovereign_icon)
                .setContentTitle("JARVIS · reading one screen").setContentText("Return to JARVIS for the result.")
                .setOngoing(true).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(Notification.Action.Builder(null,"Cancel",cancel).build()).build()
            startForeground(405,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val manager=checkNotNull(getSystemService(MediaProjectionManager::class.java))
            projection=checkNotNull(manager.getMediaProjection(Activity.RESULT_OK,token))
            projection!!.registerCallback(callback,handler)
            handler.postDelayed({ display() },4500L)
            handler.postDelayed({ finish("","Capture timed out. Try a screenshot.") },22000L)
        } catch (_: Exception) { finish("","Screen sharing unavailable. Try a screenshot.") }
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        done=true
        releaseCapture()
        handler.removeCallbacksAndMessages(null)
        if(Reading.capturing && id>=0) Reading.finish(id,"","Capture ended.")
        super.onDestroy()
    }
}
