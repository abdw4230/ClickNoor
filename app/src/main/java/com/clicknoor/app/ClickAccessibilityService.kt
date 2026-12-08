package com.clicknoor.app
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.*
import android.graphics.Path
import android.graphics.PixelFormat
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

class ClickAccessibilityService: AccessibilityService() {
 companion object { const val START="com.clicknoor.START"; const val STOP="com.clicknoor.STOP"; const val REC_START="com.clicknoor.REC_START"; const val REC_STOP="com.clicknoor.REC_STOP"; const val REC_PLAY="com.clicknoor.REC_PLAY" }
 private val h=Handler(Looper.getMainLooper()); private var active=false; private var delay=1000L; private var tapDuration=60L; private var maxCycles=0; private var cycles=0; private var pts=listOf<Pair<Float,Float>>(); private var index=0; private var target=""; private var bubble:View?=null; private var recording=false; private var playbackEvents=listOf<String>(); private var playbackIndex=0
 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context?,i:Intent?){ if(i?.action==REC_PLAY){ startPlayback(i.getLongExtra("delay",1000L).coerceIn(250,60000)) }; if(i?.action==REC_START){ recording=true; getSharedPreferences("clicknoor_recording",MODE_PRIVATE).edit().putString("events","").apply() }; if(i?.action==REC_STOP){recording=false}; if(i?.action==STOP) stop(); if(i?.action==START){ delay=i.getLongExtra("delay",1000).coerceIn(100,60000); tapDuration=i.getLongExtra("tapDuration",60).coerceIn(40,1000); maxCycles=i.getIntExtra("cycles",0).coerceIn(0,100000); cycles=0; target=i.getStringExtra("target").orEmpty(); pts=i.getStringExtra("points").orEmpty().split(";").mapNotNull { s-> val a=s.split(","); if(a.size<2)null else { val x=a[0].trim().toFloatOrNull(); val y=a[1].trim().toFloatOrNull(); if(x==null||y==null)null else x to y } }; index=0; start() } } }
 private val task=object:Runnable { override fun run(){ if(!active)return; if(maxCycles>0 && cycles>=maxCycles){stop();return}; val clicked=if(target.isNotBlank()) clickText(target) else false; if(!clicked && pts.isNotEmpty()){ val p=pts[index++%pts.size]; tap(p.first,p.second) }; cycles++; if(maxCycles>0 && cycles>=maxCycles){stop()}else{h.postDelayed(this,delay)} } }
 override fun onServiceConnected(){ super.onServiceConnected(); val f=IntentFilter().apply{addAction(START);addAction(STOP);addAction(REC_START);addAction(REC_STOP);addAction(REC_PLAY)}; if(android.os.Build.VERSION.SDK_INT>=33) registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver,f) }
 private fun start(){ active=true; h.removeCallbacks(task); showBubble(); h.post(task) }
 private fun stop(){ active=false; h.removeCallbacks(task); h.removeCallbacks(playbackTask); bubble?.let{ try{(getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)}catch(_:Exception){}}; bubble=null }
 private fun showBubble(){ if(!Settings.canDrawOverlays(this)) return; val wm=getSystemService(WINDOW_SERVICE) as WindowManager; val p=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.END;x=20;y=180}; val v=TextView(this).apply{ text="ClickNoor · إيقاف"; setTextColor(-1); textSize=14f; setPadding(22,14,22,14); setBackgroundColor(0xFF147D73.toInt()); var downX=0f; var downY=0f; var startX=0; var startY=0; var moved=false; setOnTouchListener { view,event -> when(event.action){ MotionEvent.ACTION_DOWN -> {downX=event.rawX;downY=event.rawY;startX=p.x;startY=p.y;moved=false;true}; MotionEvent.ACTION_MOVE -> {val dx=(event.rawX-downX).toInt();val dy=(event.rawY-downY).toInt();if(kotlin.math.abs(dx)>4||kotlin.math.abs(dy)>4)moved=true;p.x=startX-dx;p.y=startY+dy;try{wm.updateViewLayout(view,p)}catch(_:Exception){};true}; MotionEvent.ACTION_UP -> {if(!moved)stop();true}; else -> true } } }; try{wm.addView(v,p);bubble=v}catch(_:Exception){} }
 private fun tap(x:Float,y:Float){ val path=Path().apply{moveTo(x,y)}; val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,tapDuration)).build(); dispatchGesture(g,null,null) }
 private fun clickText(t:String):Boolean { val root=rootInActiveWindow?:return false; return try{ val found=root.findAccessibilityNodeInfosByText(t); val node=found?.firstOrNull{it.isVisibleToUser&&it.isEnabled}; var n=node?.let{AccessibilityNodeInfo.obtain(it)}; while(n!=null&&!n.isClickable){val p=n.parent;n.recycle();n=p}; val ok=n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true; n?.recycle(); found?.forEach{it.recycle()}; ok }finally{root.recycle()} }

 private val playbackTask=object:Runnable { override fun run(){
  if(!active || playbackIndex>=playbackEvents.size){stop();return}
  val parts=playbackEvents[playbackIndex++].split("|")
  if(parts.size>=3){ if(parts[0]=="CLICK"){ val label=parts[2]; val done=label.isNotBlank() && clickText(label); if(!done && parts.size>=5){val x=parts[3].toFloatOrNull();val y=parts[4].toFloatOrNull();if(x!=null&&y!=null)tap(x,y)} }; if(parts[0]=="SCROLL") scrollForward() }
  if(playbackIndex<playbackEvents.size) h.postDelayed(this,delay) else h.postDelayed({stop()},250)
 } }
 private fun startPlayback(interval:Long){
  val raw=getSharedPreferences("clicknoor_recording",MODE_PRIVATE).getString("events","").orEmpty()
  playbackEvents=raw.lineSequence().filter{it.isNotBlank()}.toList()
  if(playbackEvents.isEmpty()) return
  delay=interval; playbackIndex=0; active=true; h.removeCallbacks(task); h.removeCallbacks(playbackTask); showBubble(); h.post(playbackTask)
 }
 private fun scrollForward():Boolean {
  val root=rootInActiveWindow?:return false
  var targetNode:AccessibilityNodeInfo?=null
  return try { targetNode=findScrollable(root); targetNode?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)==true } finally { targetNode?.recycle(); root.recycle() }
 }
 private fun findScrollable(node:AccessibilityNodeInfo):AccessibilityNodeInfo? {
  if(node.isScrollable && node.isVisibleToUser) return AccessibilityNodeInfo.obtain(node)
  for(i in 0 until node.childCount){ val child=node.getChild(i)?:continue; val found=try{findScrollable(child)}finally{child.recycle()}; if(found!=null)return found }
  return null
 }
 override fun onAccessibilityEvent(event:AccessibilityEvent?){ if(!recording || event==null) return; if(event.eventType!=AccessibilityEvent.TYPE_VIEW_CLICKED && event.eventType!=AccessibilityEvent.TYPE_VIEW_SCROLLED) return; val label=(event.text?.joinToString(" ") ?: event.contentDescription?.toString() ?: "").replace("|"," ").replace("\n"," ").take(160); val cls=event.className?.toString()?.substringAfterLast(".") ?: "View"; val type=if(event.eventType==AccessibilityEvent.TYPE_VIEW_CLICKED) "CLICK" else "SCROLL"; var coordinates=""; if(type=="CLICK"){ val source=event.source; if(source!=null){ val bounds=android.graphics.Rect(); source.getBoundsInScreen(bounds); coordinates="|"+bounds.centerX()+"|"+bounds.centerY(); source.recycle() } }; if(label.isBlank() && coordinates.isBlank() && type=="CLICK") return; val prefs=getSharedPreferences("clicknoor_recording",MODE_PRIVATE); val old=prefs.getString("events","").orEmpty(); prefs.edit().putString("events",old+type+"|"+cls+"|"+label+coordinates+"\n").apply() }; override fun onInterrupt(){stop()}; override fun onDestroy(){stop(); try{unregisterReceiver(receiver)}catch(_:Exception){}; super.onDestroy()}
}
