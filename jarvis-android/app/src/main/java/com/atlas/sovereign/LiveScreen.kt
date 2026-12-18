package com.atlas.sovereign

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.compose.runtime.*
import com.atlas.sovereign.core.*

/** A session is started by the local chooser only. No IPC command receiver, screenshots, logging or model input.
 * Each action uses a new traversal of the selected app's active window. Nothing retains a node between traversals. */
class LiveScreen:AccessibilityService() {
    companion object {
        internal var instance by mutableStateOf<LiveScreen?>(null)
            private set
        internal var running by mutableStateOf(false)
            private set
        internal fun handle(c:Context,text:String):Boolean {
            val service=instance?:return false
            if(!running || !c.unlocked()) return false
            val actions=ScreenVoice.parse(text)
            if(actions.isEmpty()) return false
            service.execute(actions)
            return true
        }
    }
    private data class Target(val name:String,val rect:Rect,val node:AccessibilityNodeInfo)
    private data class Frame(val window:Int,val text:List<String>,val targets:List<Target>,
        val scroll:List<AccessibilityNodeInfo>,val blocked:Boolean) {
        val stamp get()=listOf(window,text,targets.map{it.name to it.rect.toShortString()}).hashCode()
    }
    private val main=Handler(Looper.getMainLooper())
    private val wm by lazy {getSystemService(WINDOW_SERVICE) as WindowManager}
    private var scope=""
    private var overlay:LinearLayout?=null
    private var info:TextView?=null
    private var body:LinearLayout?=null
    private var layout:WindowManager.LayoutParams?=null
    private var expanded=false
    private var sessionStart=0L
    private var missingSince=0L
    private var found=false
    private var lastStamp=0
    private var prevStamp=0
    private var pending=emptyList<ScreenAction>()
    private var waitUntil=0L
    private var nextAllowed=0L
    private var feedbackUntil=0L
    private var listedStamp:Int?=null
    internal var names:List<String> = emptyList()
        private set
    internal var visible:List<String> = emptyList()
        private set
    internal var updates=0
        private set
    private val off=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){if(i.action==Intent.ACTION_SCREEN_OFF) end()}
    }
    private val update=Runnable{refresh()}
    override fun onServiceConnected(){
        instance=this
        restrict(packageName)
        registerReceiver(off,IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
    private fun restrict(pkg:String) {
        val current=serviceInfo?:return
        current.packageNames=arrayOf(pkg)
        serviceInfo=current
    }
    override fun onInterrupt(){ end() }
    override fun onDestroy(){
        end()
        runCatching{unregisterReceiver(off)}
        if(instance===this) instance=null
        super.onDestroy()
    }
    override fun onAccessibilityEvent(e:AccessibilityEvent?) {
        if(!running || e?.packageName?.toString()!=scope) return
        if(!main.hasCallbacks(update)) main.postDelayed(update,150)
    }
    private val tick=object:Runnable{
        override fun run(){
            if(!running) return
            refresh()
            if(running) main.postDelayed(this,if(pending.isEmpty()) 650 else 180)
        }
    }
    internal fun begin(pkg:String):Boolean {
        if(!unlocked() || pkg==packageName || !ScreenVoice.allowedPackage(pkg)) return false
        end()
        return runCatching{
            restrict(pkg)
            scope=pkg
            sessionStart=SystemClock.elapsedRealtime()
            updates=0
            found=false
            missingSince=0
            attachPanel()
            running=true
            main.postDelayed(tick,350)
            true
        }.getOrElse{end();false}
    }
    internal fun end(){
        running=false
        main.removeCallbacksAndMessages(null)
        names=emptyList();visible=emptyList()
        overlay?.let{runCatching{wm.removeViewImmediate(it)}}
        overlay=null;info=null;body=null;layout=null;expanded=false
        lastStamp=0;prevStamp=0;feedbackUntil=0;listedStamp=null
        pending=emptyList()
        scope=""
        runCatching{restrict(packageName)}
    }
    private fun frame():Frame? {
        if(!running || !unlocked()) return null
        val root=rootInActiveWindow?:return null
        if(root.packageName?.toString()!=scope) return null
        val items=mutableListOf<Target>()
        val lines=mutableListOf<String>()
        val lists=mutableListOf<AccessibilityNodeInfo>()
        var protected=false
        var remaining=350
        fun visit(n:AccessibilityNodeInfo,depth:Int,owner:AccessibilityNodeInfo?) {
            if(--remaining<0 || depth>28 || protected || n.packageName?.toString()!=scope || !n.isVisibleToUser) return
            if(n.isPassword){protected=true;return}
            if(Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive) return
            if(n.isEditable) return
            val click=if(n.isClickable && n.isEnabled)n else owner
            if(n.isScrollable && n.isEnabled) lists.add(n)
            val value=NoticePolicy.redactControls(n.contentDescription?.takeIf{it.isNotBlank()}?:n.text).take(150)
            if(ScreenVoice.privateContent(value)){protected=true;return}
            if(value.isNotBlank() && !NoticePolicy.hidden(value)) {
                if(lines.size<35 && value !in lines) lines.add(value)
                if(click!=null && items.size<40 && items.none{it.node==click} && ScreenVoice.allowedLabel(value)){
                    val bounds=Rect()
                    click.getBoundsInScreen(bounds)
                    if(!bounds.isEmpty) items.add(Target(value,bounds,click))
                }
            }
            for(i in 0 until minOf(n.childCount,100)) {
                if(remaining<=0 || protected) break
                n.getChild(i)?.let{visit(it,depth+1,click)}
            }
        }
        visit(root,0,null)
        if(protected) return Frame(root.windowId,emptyList(),emptyList(),emptyList(),true)
        return Frame(root.windowId,lines,items.sortedWith(compareBy({it.rect.top},{it.rect.left})),lists,false)
    }
    private fun refresh(){
        if(!running) return
        val now=SystemClock.elapsedRealtime()
        if(!unlocked() || now-sessionStart>=15*60*1000L){end();return}
        val f=runCatching{frame()}.getOrNull()
        if(f==null){
            visible=emptyList();names=emptyList()
            lastStamp=0;listedStamp=null
            body?.removeAllViews()
            if(found) pending=emptyList()
            if(missingSince==0L) missingSince=now
            if(now-missingSince>(if(found)1200L else 7500L)) end()
            else info?.text=if(found)"Paused" else "Opening…"
            return
        }
        missingSince=0;found=true
        if(f.blocked) {
            pending=emptyList();names=emptyList();visible=emptyList()
            lastStamp=0;listedStamp=null;body?.removeAllViews()
            info?.text="Private screen"
            return
        }
        if(f.stamp!=lastStamp) {
            lastStamp=f.stamp
            updates++
            names=f.targets.map{it.name}
            visible=f.text
            if(expanded) showTargets()
        }
        if(pending.isNotEmpty()) {
            if(now>waitUntil) {pending=emptyList();feedback("Next step unavailable");return}
            if(now>=nextAllowed && f.stamp!=prevStamp) {
                val next=pending.first()
                if(next !is ScreenAction.Tap || ScreenVoice.resolve(next,names)>=0) {
                    execute(pending)
                    return
                }
            }
        }
        if(now>=feedbackUntil) {
            val status=if(pending.isNotEmpty()) "Waiting • "+pending.size else "Live  ·  "+names.size
            if(info?.text?.toString()!=status) info?.text=status
        }
    }
    private fun feedback(text:String,speak:Boolean=false){
        info?.text=text.take(23)
        feedbackUntil=SystemClock.elapsedRealtime()+2000
        if(speak && unlocked()) Speak.play(this,text,Assistant.replyUrdu)
    }
    internal fun execute(actions:List<ScreenAction>,shown:Int?=null) {
        if(!running || actions.isEmpty()) return
        pending=emptyList()
        val action=actions.first()
        if(action==ScreenAction.Stop || !unlocked()){end();return}
        val f=runCatching{frame()}.getOrNull()
        if(f==null || f.blocked){feedback("Screen unavailable");return}
        val labels=f.targets.map{it.name}
        val success=when(action){
            ScreenAction.Read,ScreenAction.ListControls -> {
                val say=if(action==ScreenAction.Read) f.text.take(10).joinToString(". ").take(700)
                    else labels.take(12).mapIndexed{i,v->(i+1).toString()+". "+v}.joinToString(". ")
                listedStamp=f.stamp
                feedback(if(say.isBlank())"No readable controls" else say,true)
                return
            }
            ScreenAction.Back -> performGlobalAction(GLOBAL_ACTION_BACK)
            ScreenAction.Home -> {performGlobalAction(GLOBAL_ACTION_HOME);end();return}
            ScreenAction.Stop -> return
            is ScreenAction.Scroll -> {
                val code=if(action.down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                val list=f.scroll.firstOrNull{it.actionList.any{a->a.id==code}}?:f.scroll.firstOrNull()
                list!=null && list.refresh() && list.packageName?.toString()==scope && list.performAction(code)
            }
            is ScreenAction.Number,is ScreenAction.Tap -> {
                if(action is ScreenAction.Number && (shown?:listedStamp)!=f.stamp){
                    feedback("List controls first",true)
                    return
                }
                val position=ScreenVoice.resolve(action,labels)
                if(position<0){feedback("No unique match",true);return}
                val item=f.targets[position]
                val node=item.node
                val bounds=Rect()
                if(!node.refresh() || !node.isEnabled || !node.isVisibleToUser || node.isPassword || node.isEditable || !node.isClickable ||
                    node.packageName?.toString()!=scope || node.windowId!=f.window) {feedback("Screen changed");return}
                node.getBoundsInScreen(bounds)
                bounds==item.rect && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
        if(success) {
            listedStamp=null
            if(actions.size>1){
                prevStamp=f.stamp
                pending=actions.drop(1)
                nextAllowed=SystemClock.elapsedRealtime()+350
                waitUntil=nextAllowed+6000
                feedback("Waiting • "+pending.size)
            } else feedback("Requested")
            main.postDelayed(update,220)
        } else feedback("Unavailable")
    }
    private fun dp(size:Int)=(size*resources.displayMetrics.density).toInt()
    private fun chip(title:String,action:()->Unit)=TextView(this).apply{
        setText(title)
        setTextColor(Color.rgb(148,231,255))
        textSize=15f
        gravity=Gravity.CENTER
        setPadding(dp(10),dp(9),dp(10),dp(9))
        minHeight=dp(44)
        isClickable=true
        setOnClickListener{action()}
    }
    private fun showTargets(){
        val panel=body?:return
        panel.removeAllViews()
        panel.visibility=if(expanded) View.VISIBLE else View.GONE
        if(!expanded) return
        val stamp=lastStamp
        listedStamp=stamp
        val scroll=ScrollView(this)
        val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        list.addView(chip("Read screen aloud"){execute(listOf(ScreenAction.Read))})
        names.forEachIndexed{i,value->
            list.addView(chip((i+1).toString()+"   "+value){
                expanded=false
                showTargets()
                execute(listOf(ScreenAction.Number(i+1)),stamp)
            }.apply{gravity=Gravity.START or Gravity.CENTER_VERTICAL;maxLines=2})
        }
        scroll.addView(list)
        panel.addView(scroll,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,dp(232)))
    }
    private fun attachPanel(){
        val box=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            background=GradientDrawable().apply {
                setColor(Color.rgb(10,31,47));cornerRadius=dp(20).toFloat()
                setStroke(dp(1),Color.rgb(64,140,172))
            }
            setPadding(dp(4),dp(3),dp(4),dp(3))
        }
        val bar=LinearLayout(this)
        info=chip("JARVIS"){expanded=!expanded;showTargets()}.apply{maxWidth=dp(110);maxLines=2}
        bar.addView(info,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))
        bar.addView(chip("↑"){execute(listOf(ScreenAction.Scroll(false)))}.apply{contentDescription="Scroll up"})
        bar.addView(chip("↓"){execute(listOf(ScreenAction.Scroll(true)))}.apply{contentDescription="Scroll down"})
        bar.addView(chip("Back"){execute(listOf(ScreenAction.Back))})
        bar.addView(chip("Move"){
            val spec=layout?:return@chip
            spec.gravity=(if((spec.gravity and Gravity.VERTICAL_GRAVITY_MASK)==Gravity.TOP)Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            wm.updateViewLayout(box,spec)
        })
        bar.addView(chip("Stop"){end()}.apply{setTextColor(Color.rgb(255,184,122))})
        box.addView(bar)
        body=LinearLayout(this)
        box.addView(body)
        val options=WindowManager.LayoutParams(minOf(dp(350),resources.displayMetrics.widthPixels-dp(8)),
            WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT).apply {gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL;y=dp(8)}
        layout=options
        wm.addView(box,options)
        overlay=box
    }
}
