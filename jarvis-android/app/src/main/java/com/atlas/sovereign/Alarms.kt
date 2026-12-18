package com.atlas.sovereign

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import androidx.compose.runtime.*
import java.time.*
import java.time.format.DateTimeFormatter

internal object Alarms {
    private const val TIME="alarm"
    const val FIRE="com.atlas.sovereign.jarvis.ALARM"
    private const val CHANNEL="alarm-1"
    private val fmt=DateTimeFormatter.ofPattern("EEE d MMM  •  HH:mm")
    fun label(ms:Long)=fmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    var request by mutableLongStateOf(0)
    var current by mutableLongStateOf(0)
        private set
    var ringing by mutableStateOf(false)
    fun settings(c:Context)=Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+c.packageName))
    private fun alarms(c:Context)=checkNotNull(c.getSystemService(AlarmManager::class.java))
    private fun notifications(c:Context)=checkNotNull(c.getSystemService(NotificationManager::class.java))
    fun allowed(c:Context)=alarms(c).canScheduleExactAlarms()
    fun visible(c:Context)=notifications(c).areNotificationsEnabled() &&
        notifications(c).getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
    fun home(c:Context)=PendingIntent.getActivity(c,85,Intent(c,MainActivity::class.java).setAction(VoiceStandby.SHOW)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
    private fun event(c:Context,time:Long)=PendingIntent.getBroadcast(c,85,Intent(c,AlarmReceiver::class.java).setAction(FIRE)
        .setData(Uri.parse("jarvis-alarm://local/"+time)),PendingIntent.FLAG_IMMUTABLE)
    fun channel(c:Context):String {
        notifications(c).createNotificationChannel(NotificationChannel(CHANNEL,"Wake alarms",NotificationManager.IMPORTANCE_HIGH).apply{setSound(null,null)})
        return CHANNEL
    }
    fun schedule(c:Context,ms:Long) {
        channel(c)
        check(ms>System.currentTimeMillis() && allowed(c) && visible(c))
        val old=Personal(c).p.getLong(TIME,0)
        alarms(c).setAlarmClock(AlarmManager.AlarmClockInfo(ms,home(c)),event(c,ms))
        if(old!=ms && old>0) alarms(c).cancel(event(c,old))
        Personal(c).p.edit().putLong(TIME,ms).apply()
        current=ms
        request=0
    }
    fun stop(c:Context) {
        c.stopService(Intent(c,RingService::class.java))
    }
    fun cancel(c:Context) {
        val ms=Personal(c).p.getLong(TIME,0)
        if(ms!=0L) alarms(c).cancel(event(c,ms))
        Personal(c).p.edit().remove(TIME).apply()
        current=0
    }
    fun restore(c:Context) {
        val time=Personal(c).p.getLong(TIME,0)
        if(time==0L){current=0;return}
        if(time<=System.currentTimeMillis()) {
            if(System.currentTimeMillis()-time>120000) cancel(c)
            return
        }
        if(allowed(c) && visible(c)) runCatching{schedule(c,time)}.onFailure { current=0 }
        else current=0
    }
    fun consume(c:Context,time:Long):Boolean {
        if(time<=0 || Personal(c).p.getLong(TIME,0)!=time || System.currentTimeMillis()<time-2000) return false
        cancel(c)
        return true
    }
}

class AlarmReceiver:BroadcastReceiver() {
    override fun onReceive(c:Context,intent:Intent){
        when(intent.action) {
            Intent.ACTION_BOOT_COMPLETED,AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Alarms.restore(c)
            Alarms.FIRE -> {
                if(Alarms.consume(c,intent.data?.lastPathSegment?.toLongOrNull()?:return))
                    c.startForegroundService(Intent(c,RingService::class.java))
            }
        }
    }
}

class RingService:Service() {
    private var sound:Ringtone?=null
    private val handler=Handler(Looper.getMainLooper())
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop"){stopSelf();return START_NOT_STICKY}
        val stop=PendingIntent.getService(this,86,Intent(this,RingService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,Alarms.channel(this)).setSmallIcon(R.drawable.sovereign_icon)
            .setContentTitle("JARVIS  •  Wake alarm").setContentText("Time to wake up, Sir.")
            .setContentIntent(Alarms.home(this)).setOngoing(true).setCategory(Notification.CATEGORY_ALARM)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null,"Stop alarm",stop).build()).build()
        startForeground(86,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        Alarms.ringing=true
        sound?.stop()
        sound=runCatching {
            val uri=RingtoneManager.getActualDefaultRingtoneUri(this,RingtoneManager.TYPE_ALARM)
                ?:RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            RingtoneManager.getRingtone(this,uri)?.apply {
                audioAttributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                isLooping=true
                play()
            }
        }.getOrNull()
        handler.postDelayed({stopSelf(startId)},300000)
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        handler.removeCallbacksAndMessages(null)
        sound?.stop()
        Alarms.ringing=false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
