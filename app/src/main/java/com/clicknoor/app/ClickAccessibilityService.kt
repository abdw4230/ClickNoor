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
import android.widget.LinearLayout
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri

class ClickAccessibilityService: AccessibilityService() {
 companion object { const val START="com.clicknoor.START"; const val STOP="com.clicknoor.STOP"; const val REC_START="com.clicknoor.REC_START"; const val REC_STOP="com.clicknoor.REC_STOP"; const val REC_PLAY="com.clicknoor.REC_PLAY"; const val SHOW_CONTROLS="com.clicknoor.SHOW_CONTROLS"; const val REC_IMAGE_SAVED="com.clicknoor.REC_IMAGE_SAVED" }
 private val h=Handler(Looper.getMainLooper()); private val scrollCommit=Runnable { pendingScrollLine?.let{appendRecordedEvent(it)}; pendingScrollLine=null }; private var active=false; private var delay=1000L; private var tapDuration=60L; private var maxCycles=0; private var cycles=0; private var pts=listOf<Pair<Float,Float>>(); private var index=0; private var targetImageUri: String?=null; private var waitingForImage=false; private var target=""; private var bubble:View?=null; private var overlayParams:WindowManager.LayoutParams?=null; private var overlayManager:WindowManager?=null; private var statusLabel:TextView?=null; private var recording=false; private var playbackEvents=listOf<String>(); private var playbackIndex=0; private var playbackWaiting=false; private var pendingScrollLine:String?=null; private val scrollPositions=HashMap<String,Pair<Int,Int>>()
 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context?,i:Intent?){ if(i?.action==SHOW_CONTROLS){showControlPanel()}; if(i?.action==REC_PLAY){ startPlayback(i.getLongExtra("delay",1000L).coerceIn(250,60000)) }; if(i?.action==REC_IMAGE_SAVED){ val path=i.getStringExtra("path").orEmpty(); val eventId=i.getStringExtra("eventId").orEmpty(); if(eventId.isNotBlank() && path.isNotBlank()) updateRecordedImage(eventId,path) }; if(i?.action==REC_START){ recording=true; getSharedPreferences("clicknoor_recording",MODE_PRIVATE).edit().putString("events","").apply(); showControlPanel(); updateStatus() }; if(i?.action==REC_STOP){flushPendingScroll();recording=false; updateStatus()}; if(i?.action==STOP) stop(); if(i?.action==ScreenCaptureService.ACTION_IMAGE_MATCH && active && waitingForImage){ val x=i.getFloatExtra("x",-1f); val y=i.getFloatExtra("y",-1f); if(x>=0 && y>=0){waitingForImage=false;pendingPlaybackEvent=null;tap(x,y); if(playbackWaiting){playbackWaiting=false;h.removeCallbacks(playbackTimeout);h.postDelayed(playbackTask,delay)}else finishCycle()} }; if(i?.action==START){ targetImageUri=i.getStringExtra("targetImageUri"); delay=i.getLongExtra("delay",1000).coerceIn(100,60000); tapDuration=i.getLongExtra("tapDuration",60).coerceIn(40,1000); maxCycles=i.getIntExtra("cycles",0).coerceIn(0,100000); cycles=0; target=i.getStringExtra("target").orEmpty(); pts=i.getStringExtra("points").orEmpty().split(";").mapNotNull { s-> val a=s.split(","); if(a.size<2)null else { val x=a[0].trim().toFloatOrNull(); val y=a[1].trim().toFloatOrNull(); if(x==null||y==null)null else x to y } }; index=0; start() } } }
 private val task=object:Runnable { override fun run(){
  if(!active)return
  if(maxCycles>0 && cycles>=maxCycles){stop();return}
  val clicked=if(target.isNotBlank()) clickText(target) else false
  if(clicked){finishCycle();return}
  if(!targetImageUri.isNullOrBlank()){
   waitingForImage=true
   h.postDelayed(this,delay.coerceAtLeast(500L))
   return
  }
  if(pts.isNotEmpty()){val p=pts[index++%pts.size];tap(p.first,p.second)}
  finishCycle()
 } }
 private fun finishCycle(){cycles++;waitingForImage=false;if(maxCycles>0&&cycles>=maxCycles){stop()}else if(active){h.removeCallbacks(task);h.postDelayed(task,delay)}}
 override fun onServiceConnected(){ super.onServiceConnected(); val f=IntentFilter().apply{addAction(START);addAction(STOP);addAction(REC_START);addAction(REC_STOP);addAction(REC_PLAY);addAction(SHOW_CONTROLS);addAction(ScreenCaptureService.ACTION_IMAGE_MATCH);addAction(REC_IMAGE_SAVED)}; if(android.os.Build.VERSION.SDK_INT>=33) registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver,f) }
 private fun start(){ active=true; h.removeCallbacks(task); showControlPanel(); updateStatus(); h.post(task) }
 private fun stop(){ active=false; waitingForImage=false; h.removeCallbacks(task); h.removeCallbacks(playbackTask); try{stopService(Intent(this,ScreenCaptureService::class.java))}catch(_:Exception){}; updateStatus() }
 private fun showControlPanel(){
  if(!Settings.canDrawOverlays(this)) return
  val wm=getSystemService(WINDOW_SERVICE) as WindowManager
  try { bubble?.let{wm.removeView(it)} } catch(_:Exception){}
  val panel=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   setPadding(12,12,12,12)
   background=GradientDrawable().apply{setColor(Color.rgb(18,30,48));cornerRadius=dp(16).toFloat();setStroke(dp(1),Color.rgb(38,67,85))}
   layoutDirection=View.LAYOUT_DIRECTION_RTL
  }
  val params=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.END;x=16;y=150}
  overlayManager=wm;overlayParams=params
  val header=TextView(this).apply{text="✦ ClickNoor  ⋮";setTextColor(Color.WHITE);textSize=15f;setPadding(12,10,12,12);setBackgroundColor(Color.rgb(25,119,112))}
  var downX=0f;var downY=0f;var startX=0;var startY=0
  header.setOnTouchListener{_,e->when(e.action){
   MotionEvent.ACTION_DOWN->{downX=e.rawX;downY=e.rawY;startX=params.x;startY=params.y;true}
   MotionEvent.ACTION_MOVE->{params.x=startX-(e.rawX-downX).toInt();params.y=startY+(e.rawY-downY).toInt();try{wm.updateViewLayout(panel,params)}catch(_:Exception){};true}
   else->true
  }}
  panel.addView(header,LinearLayout.LayoutParams(-1,-2))
  statusLabel=TextView(this).apply{textSize=11f;setTextColor(Color.LTGRAY);setPadding(8,8,8,8)}
  panel.addView(statusLabel)
  fun control(label:String,color:Int,action:()->Unit){
   val v=TextView(this).apply{text=label;textSize=13f;gravity=Gravity.CENTER;setTextColor(Color.WHITE);setPadding(14,12,14,12);background=GradientDrawable().apply{setColor(color);cornerRadius=dp(10).toFloat()};setOnClickListener{action();updateStatus()}}
   val lp=LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);panel.addView(v,lp)
  }
  control("● بدء التسجيل",Color.rgb(35,130,96)){recording=true;getSharedPreferences("clicknoor_recording",MODE_PRIVATE).edit().putString("events","").apply()}
  control("■ إيقاف التسجيل",Color.rgb(75,88,108)){flushPendingScroll();recording=false}
  control("▶ تشغيل التسجيل",Color.rgb(20,145,135)){startPlayback(getSharedPreferences("clicknoor_runtime",MODE_PRIVATE).getLong("delay",1000L))}
  control("⏵ بدء النقر التلقائي",Color.rgb(20,110,160)){startFromSavedSettings()}
  control("■ إيقاف كل التشغيل",Color.rgb(165,55,70)){stop();recording=false}
  control("× إخفاء اللوحة",Color.rgb(70,75,90)){hideControlPanel()}
  try{wm.addView(panel,params);bubble=panel;updateStatus()}catch(_:Exception){}
 }
 private fun updateStatus(){statusLabel?.text=when{active&&recording->"الحالة: نقر تلقائي + تسجيل";active->"الحالة: قيد التشغيل";recording->"الحالة: جاري التسجيل";else->"الحالة: متوقف"}}
 private fun hideControlPanel(){try{bubble?.let{overlayManager?.removeView(it)}}catch(_:Exception){};bubble=null;statusLabel=null}
 private fun startFromSavedSettings(){
  val p=getSharedPreferences("clicknoor_runtime",MODE_PRIVATE)
  targetImageUri=p.getString("targetImageUri",null)
  if(!targetImageUri.isNullOrBlank() && !ScreenCaptureService.running){android.widget.Toast.makeText(this,"افتح ClickNoor واضغط بدء التشغيل لمنح إذن التقاط الشاشة",android.widget.Toast.LENGTH_LONG).show();return}
  delay=p.getLong("delay",1000L).coerceIn(100,60000);tapDuration=p.getLong("tapDuration",60L).coerceIn(40,1000);maxCycles=p.getInt("cycles",0).coerceIn(0,100000);cycles=0;target=p.getString("target","").orEmpty()
  pts=p.getString("points","500,900").orEmpty().split(";").mapNotNull{v->val a=v.split(",");if(a.size<2)null else{val x=a[0].trim().toFloatOrNull();val y=a[1].trim().toFloatOrNull();if(x==null||y==null)null else x to y}}
  index=0;start()
 }
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun tap(x:Float,y:Float){ val path=Path().apply{moveTo(x,y)}; val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,tapDuration)).build(); dispatchGesture(g,null,null) }
 private fun longTap(x:Float,y:Float){ val path=Path().apply{moveTo(x,y)}; val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,850L)).build(); dispatchGesture(g,null,null) }
 private fun longClickText(t:String):Boolean { val root=rootInActiveWindow?:return false; return try{ val found=root.findAccessibilityNodeInfosByText(t); val node=found?.firstOrNull{it.isVisibleToUser&&it.isEnabled}; val ok=node?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)==true; found?.forEach{it.recycle()}; ok }finally{root.recycle()} }
 private fun clickText(t:String):Boolean { val root=rootInActiveWindow?:return false; return try{ val found=root.findAccessibilityNodeInfosByText(t); val node=found?.firstOrNull{it.isVisibleToUser&&it.isEnabled}; var n=node?.let{AccessibilityNodeInfo.obtain(it)}; while(n!=null&&!n.isClickable){val p=n.parent;n.recycle();n=p}; val ok=n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true; n?.recycle(); found?.forEach{it.recycle()}; ok }finally{root.recycle()} }

 private var pendingPlaybackEvent: String? = null
 private val playbackTimeout: Runnable = Runnable {
  if(playbackWaiting){
   playbackWaiting=false
   waitingForImage=false
   pendingPlaybackEvent?.let { playbackFallback(it) }
   pendingPlaybackEvent=null
   h.postDelayed(playbackTask,delay)
  }
 }
 private fun playbackFallback(line:String){
  val parts=line.split("|")
  if(parts.size<3)return
  val isLong=parts[0]=="LONG_CLICK"
  val label=parts[2]
  // Prefer the actual accessible control over the saved bounds center.
  val acted=if(label.isNotBlank()){
   if(isLong) longClickText(label) else clickText(label)
  }else false
  if(!acted && parts.size>=5){
   val x=parts[3].toFloatOrNull()
   val y=parts[4].toFloatOrNull()
   if(x!=null && y!=null && x>0 && y>0){
    if(isLong) longTap(x,y) else tap(x,y)
   }
  }
 }
 private val playbackTask: Runnable = object:Runnable { override fun run(){
  if(!active || playbackIndex>=playbackEvents.size){stop();return}
  val parts=playbackEvents[playbackIndex++].split("|")
  if(parts.size>=3){ if(parts[0]=="CLICK" || parts[0]=="LONG_CLICK"){ if(parts[0]=="CLICK" && parts.size>=6 && parts[5].isNotBlank() && ScreenCaptureService.running){ playbackWaiting=true; waitingForImage=true; pendingPlaybackEvent=playbackEvents[playbackIndex-1]; startService(Intent(this@ClickAccessibilityService,ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_UPDATE_TEMPLATE_FILE).putExtra(ScreenCaptureService.EXTRA_IMAGE_FILE,parts[5])); h.removeCallbacks(playbackTimeout); h.postDelayed(playbackTimeout,2500L); return }; playbackFallback(playbackEvents[playbackIndex-1]) }; if(parts[0]=="SCROLL"){ if(parts.getOrNull(1)=="BACKWARD") scrollBackward() else scrollForward() } }
  if(playbackIndex<playbackEvents.size) h.postDelayed(this,playbackGap(playbackEvents.getOrNull(playbackIndex-1), playbackEvents.getOrNull(playbackIndex))) else h.postDelayed({stop()},250)
 } }
 private fun playbackGap(current:String?, next:String?):Long {
  val currentTime=current?.split("|")?.lastOrNull()?.toLongOrNull()
  val nextTime=next?.split("|")?.lastOrNull()?.toLongOrNull()
  if(currentTime==null || nextTime==null) return delay
  return (nextTime-currentTime).coerceIn(80L,60000L)
 }
 private fun startPlayback(interval:Long){
  val raw=getSharedPreferences("clicknoor_recording",MODE_PRIVATE).getString("events","").orEmpty()
  playbackEvents=raw.lineSequence().filter{it.isNotBlank()}.toList()
  if(playbackEvents.isEmpty()) return
  flushPendingScroll(); recording=false; delay=interval; playbackIndex=0; playbackWaiting=false; active=true; h.removeCallbacks(task); h.removeCallbacks(playbackTask); showControlPanel(); updateStatus(); h.post(playbackTask)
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
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(!recording || event==null) return
  if(event.eventType==AccessibilityEvent.TYPE_VIEW_SCROLLED){
   recordScrollEvent(event)
   return
  }
  val isLongClick = event.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
  if(event.eventType!=AccessibilityEvent.TYPE_VIEW_CLICKED && !isLongClick) return
  val source=event.source
  var x=0
  var y=0
  val boundsForEvent=android.graphics.Rect()
  var label=(event.text?.joinToString(" ") ?: "").trim()
  try {
   if(source!=null){
    if(label.isBlank()) label=source.text?.toString()?.trim().orEmpty()
    if(label.isBlank()) label=source.contentDescription?.toString()?.trim().orEmpty()
    if(label.isBlank()) label=source.viewIdResourceName?.substringAfterLast("/")?.substringAfterLast(":").orEmpty()
    source.getBoundsInScreen(boundsForEvent)
    if(!boundsForEvent.isEmpty){x=boundsForEvent.centerX();y=boundsForEvent.centerY()}
   }
  } finally { source?.recycle() }
  label=label.replace("|"," ").replace("\n"," ").take(160)
  val cls=event.className?.toString()?.substringAfterLast(".") ?: "View"
  // Save the click before its screenshot is ready; attach the image by event ID.
  val eventId=java.util.UUID.randomUUID().toString()
  val eventTime = if (event.eventTime > 0L) event.eventTime else android.os.SystemClock.uptimeMillis()
  appendRecordedEvent("${if (isLongClick) "LONG_CLICK" else "CLICK"}|$cls|$label|$x|$y||$eventId|$eventTime")
  if (ScreenCaptureService.running && x > 0 && y > 0) {
   try {
    startService(Intent(this, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_CAPTURE_EVENT)
     .putExtra("eventId",eventId).putExtra("x", x).putExtra("y", y)
     .putExtra("left", if (source == null) 0 else boundsForEvent.left)
     .putExtra("top", if (source == null) 0 else boundsForEvent.top)
     .putExtra("right", if (source == null) 0 else boundsForEvent.right)
     .putExtra("bottom", if (source == null) 0 else boundsForEvent.bottom)
     .putExtra("label", label).putExtra("className", cls))
   } catch (_: Exception) { }
  }
 }
 private fun recordScrollEvent(event:AccessibilityEvent){
  val source=event.source
  var label=""
  var key=event.className?.toString().orEmpty()
  try{
   if(source!=null){
    label=(source.contentDescription?.toString() ?: source.text?.toString()).orEmpty()
    val b=android.graphics.Rect(); source.getBoundsInScreen(b)
    key += "|"+(source.viewIdResourceName ?: "")+"|"+b.flattenToString()
   }
  }finally{source?.recycle()}
  var dx=0; var dy=0
  if(android.os.Build.VERSION.SDK_INT>=28){ dx=event.scrollDeltaX; dy=event.scrollDeltaY }
  if(dx==0 && dy==0){
   val now=event.scrollX to event.scrollY
   val prev=scrollPositions.put(key,now)
   if(prev!=null){ dx=now.first-prev.first; dy=now.second-prev.second }
  }else scrollPositions[key]=event.scrollX to event.scrollY
  // Ignore scroll notifications that do not report actual movement.
  if(dx==0 && dy==0) return
  val direction=if(kotlin.math.abs(dy)>=kotlin.math.abs(dx)){
   if(dy>0) "FORWARD" else "BACKWARD"
  }else{
   if(dx>0) "FORWARD" else "BACKWARD"
  }
  val safeLabel=label.replace("|"," ").replace("\n"," ").take(100)
  pendingScrollLine="SCROLL|$direction|$safeLabel|$dx|$dy|${event.eventTime}"
  h.removeCallbacks(scrollCommit)
  h.postDelayed(scrollCommit,500L)
 }
 private fun scrollBackward():Boolean {
  val root=rootInActiveWindow?:return false
  var targetNode:AccessibilityNodeInfo?=null
  return try { targetNode=findScrollable(root); targetNode?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)==true } finally { targetNode?.recycle(); root.recycle() }
 }
 private fun flushPendingScroll(){ h.removeCallbacks(scrollCommit); pendingScrollLine?.let{appendRecordedEvent(it)}; pendingScrollLine=null }
 private fun appendRecordedEvent(line:String){ val prefs=getSharedPreferences("clicknoor_recording",MODE_PRIVATE); val old=prefs.getString("events","").orEmpty(); prefs.edit().putString("events",old+line+"\n").apply() }
 private fun updateRecordedImage(eventId:String,path:String){
  val prefs=getSharedPreferences("clicknoor_recording",MODE_PRIVATE)
  val lines=prefs.getString("events","").orEmpty().lineSequence().map { line ->
   val p=line.split("|")
   if(p.size>=7 && (p[0]=="CLICK" || p[0]=="LONG_CLICK") && p[6]==eventId) p.toMutableList().also{it[5]=path}.joinToString("|") else line
  }.toList()
  prefs.edit().putString("events",lines.filter{it.isNotBlank()}.joinToString("\n",postfix="\n")).apply()
 }; override fun onInterrupt(){stop()}; override fun onDestroy(){flushPendingScroll();stop();hideControlPanel();try{unregisterReceiver(receiver)}catch(_:Exception){};super.onDestroy()}
}
