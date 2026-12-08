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
 companion object { const val START="com.clicknoor.START"; const val STOP="com.clicknoor.STOP" }
 private val h=Handler(Looper.getMainLooper()); private var active=false; private var delay=1000L; private var pts=listOf<Pair<Float,Float>>(); private var index=0; private var target=""; private var bubble:View?=null
 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context?,i:Intent?){ if(i?.action==STOP) stop(); if(i?.action==START){ delay=i.getLongExtra("delay",1000).coerceIn(100,60000); target=i.getStringExtra("target").orEmpty(); pts=i.getStringExtra("points").orEmpty().split(";").mapNotNull { s-> val a=s.split(","); if(a.size<2)null else { val x=a[0].trim().toFloatOrNull(); val y=a[1].trim().toFloatOrNull(); if(x==null||y==null)null else x to y } }; index=0; start() } } }
 private val task=object:Runnable { override fun run(){ if(!active)return; val clicked=if(target.isNotBlank()) clickText(target) else false; if(!clicked && pts.isNotEmpty()){ val p=pts[index++%pts.size]; tap(p.first,p.second) }; h.postDelayed(this,delay) } }
 override fun onServiceConnected(){ super.onServiceConnected(); val f=IntentFilter().apply{addAction(START);addAction(STOP)}; if(android.os.Build.VERSION.SDK_INT>=33) registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver,f) }
 private fun start(){ active=true; h.removeCallbacks(task); showBubble(); h.post(task) }
 private fun stop(){ active=false; h.removeCallbacks(task); bubble?.let{ try{(getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)}catch(_:Exception){}}; bubble=null }
 private fun showBubble(){ if(!Settings.canDrawOverlays(this)) return; val v=TextView(this).apply{ text="ClickNoor · إيقاف"; setTextColor(-1); textSize=14f; setPadding(22,14,22,14); setBackgroundColor(0xFF147D73.toInt()); setOnClickListener{stop()} }; val p=WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.END;x=20;y=180}; try{(getSystemService(WINDOW_SERVICE) as WindowManager).addView(v,p);bubble=v}catch(_:Exception){} }
 private fun tap(x:Float,y:Float){ val path=Path().apply{moveTo(x,y)}; val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,60)).build(); dispatchGesture(g,null,null) }
 private fun clickText(t:String):Boolean { val root=rootInActiveWindow?:return false; return try{ val found=root.findAccessibilityNodeInfosByText(t); val node=found?.firstOrNull{it.isVisibleToUser&&it.isEnabled}; var n=node?.let{AccessibilityNodeInfo.obtain(it)}; while(n!=null&&!n.isClickable){val p=n.parent;n.recycle();n=p}; val ok=n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true; n?.recycle(); found?.forEach{it.recycle()}; ok }finally{root.recycle()} }
 override fun onAccessibilityEvent(event:AccessibilityEvent?){}; override fun onInterrupt(){stop()}; override fun onDestroy(){stop(); try{unregisterReceiver(receiver)}catch(_:Exception){}; super.onDestroy()}
}
