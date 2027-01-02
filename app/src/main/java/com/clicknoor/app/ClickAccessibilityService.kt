package com.clicknoor.app
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.*
import android.graphics.Path
import android.graphics.Region
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.PixelFormat
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray

class ClickAccessibilityService: AccessibilityService() {
 companion object { const val START="com.clicknoor.START"; const val STOP="com.clicknoor.STOP"; const val REC_START="com.clicknoor.REC_START"; const val REC_STOP="com.clicknoor.REC_STOP"; const val REC_PLAY="com.clicknoor.REC_PLAY"; const val SHOW_CONTROLS="com.clicknoor.SHOW_CONTROLS"; const val REC_IMAGE_SAVED="com.clicknoor.REC_IMAGE_SAVED"; const val AI_GET_CONTEXT="com.clicknoor.AI_GET_CONTEXT"; const val AI_CONTEXT_RESULT="com.clicknoor.AI_CONTEXT_RESULT"; const val AI_EXECUTE="com.clicknoor.AI_EXECUTE"; const val AI_SELECT_TAP="com.clicknoor.AI_SELECT_TAP"; const val AI_TAP_RESULT="com.clicknoor.AI_TAP_RESULT"; const val AI_LEARNING_START="com.clicknoor.AI_LEARNING_START"; const val AI_PAUSE="com.clicknoor.AI_PAUSE"; const val AI_RESUME="com.clicknoor.AI_RESUME"; const val AI_ISSUE_IMAGE_SAVED="com.clicknoor.ISSUE_IMAGE_SAVED"; const val VPN_CANCEL_ADDITIONAL_TAPS="com.clicknoor.VPN_CANCEL_ADDITIONAL_TAPS" }
 private val h=Handler(Looper.getMainLooper());
 private val automaticAdMonitor=object:Runnable{
  override fun run(){
   try{AutomaticAdUiDetector.monitorForeground(this@ClickAccessibilityService)}catch(_:Exception){}
   h.postDelayed(this,1400L)
  }
 }
 private var floatingOverlayRequested=false
 private val floatingOverlayWatch=object:Runnable{
  override fun run(){
   if(!floatingOverlayRequested)return
   if(hasActivePaidSubscription())removeFreePlanSubscriptionCard()
   if(Settings.canDrawOverlays(this@ClickAccessibilityService) &&
      temporarilyRemovedFloatingOverlay==null && !aiFloatingMenuHiddenForRun && !aiGestureDispatchInProgress &&
      bubble?.isAttachedToWindow!=true){
    showControlPanel()
   }
   h.postDelayed(this,1500L)
  }
 }
 private var visualPermissionPromptPending=false
 private var captureLossDialogShowing=false
 private var globalStopPollBusy=false
 private val globalStopPoll=object:Runnable{ override fun run(){
  if(!active && !aiPlanRunning){h.postDelayed(this,3000L);return}
  if(globalStopPollBusy){h.postDelayed(this,400L);return}
  globalStopPollBusy=true
  Thread{
   var stopped=false
   try{
    val connection=(URL("https://clicknoor-accounts.bdw423058.workers.dev/v1/runtime-status").openConnection() as HttpURLConnection).apply{requestMethod="GET";connectTimeout=1500;readTimeout=1500;useCaches=false}
    try{if(connection.responseCode in 200..299){val body=connection.inputStream.bufferedReader().use{it.readText()};stopped=org.json.JSONObject(body).optBoolean("stopped",false)}}finally{connection.disconnect()}
   }catch(_:Exception){}
   h.post{globalStopPollBusy=false;if(stopped){emergencyStopForGlobalSwitch()}else h.postDelayed(this,900L)}
  }.start()
 }}
 private fun emergencyStopForGlobalSwitch(){
  if(!active && !aiPlanRunning)return
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("interruptedRunPending",false).remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").apply()
  aiPlanPauseRequested=false;aiPlanPaused=false;aiManualTouchResumeRequired=false
  h.removeCallbacks(task);h.removeCallbacks(playbackTask);playbackWaiting=false;waitingForImage=false
  stopAiStepTouchGuard();releaseInternetWaitScreen();stop()
  statusLabel?.text="تم إيقاف ClickNoor مركزيًا بواسطة المدير — حاجز اللمس مرفوع"
  android.widget.Toast.makeText(this,"تم إيقاف ClickNoor عن بُعد بواسطة المدير",android.widget.Toast.LENGTH_LONG).show()
 }
 private val scrollCommit=Runnable { pendingScrollLine?.let{appendRecordedEvent(it)}; pendingScrollLine=null }; private var active=false; private var delay=1000L; private var tapDuration=120L; private var maxCycles=0; private var cycles=0; private var pts=listOf<Pair<Float,Float>>(); private var index=0; private var targetImageUri: String?=null; private var waitingForImage=false; private var target=""; private var bubble:View?=null; private var overlayParams:WindowManager.LayoutParams?=null; private var overlayManager:WindowManager?=null; private var statusLabel:TextView?=null; @Volatile private var vpnAdditionalTapsCancelled=false; @Volatile private var vpnAdditionalTapCancellationAvailable=false; private var recording=false; private var playbackEvents=listOf<String>(); private var playbackIndex=0; private var playbackWaiting=false; private var pendingScrollLine:String?=null; private val scrollPositions=HashMap<String,Pair<Int,Int>>(); private var relayWindow:FrameLayout?=null; private var relayManager:WindowManager?=null; private var relayParams:WindowManager.LayoutParams?=null; private var relayOverlayTemporarilyRemoved=false; private val aiMovedButtonAlerts=HashSet<String>(); private var aiPlanCycles=1; private var aiPlanStartIndex=0; private var aiPlanCyclesDone=0; private var aiPlanFreshRun=false; private var aiVpnProfileTestMode=false; private var aiVpnQuickRouteTestMode=false; private var aiVpnSpeedInspectionMode=false; private var aiVpnQuickVerifiedOpenCount=0; private var aiVpnTestPackage=""; private var aiVpnTestCountry=""; private var aiVpnBaseRouteSteps:org.json.JSONArray?=null; private var aiVpnProfileIndex=-1; private var aiVpnSetupStepsCount=0; private var aiVpnRecoveryActive=false; private var aiVpnRecoveryRequireOpen=false; private var aiVpnRecoveryMainSteps:org.json.JSONArray?=null; private var aiVpnRecoveryResumeIndex=0; private var aiVpnRecoveryOriginalSetupCount=0; private var aiVpnBackgroundMonitor:Runnable?=null; private var aiVpnBackgroundBadSamples=0; private var aiVpnBackgroundSpeedBadSamples=0; private var aiVpnBackgroundLastSpeedCheckAt=0L; private var aiVpnExternalTunnelVerified=false; private val aiVpnCountryCheckKeys=HashSet<String>(); private var aiVpnBaseStartIndex=0; private var aiRunEditableRouteSnapshot:org.json.JSONArray?=null; private var aiRunEditableRouteName=""; private val aiPlanFailedCycles=ArrayList<Int>(); private var aiCycleFailureKey=""; private var aiRecentsStepPending=false; @Volatile private var aiPlanRunning=false; private var aiRouteScreenshotPendingId=""; private var aiRouteScreenshotPendingIndex=-1; private var aiRouteScreenshotTimeout:Runnable?=null; private var aiManualTouchActive=false; private var aiManualTouchResumeRequired=false; private var aiGestureDispatchInProgress=false; private var aiPreWaitStepIndex=-1; private var aiPreWaitCycle=-1; private var aiPreWaitDeadlineMs=0L; private var aiCoverWaitStepIndex=-1; private var aiCoverWaitCycle=-1; private var aiLastStepStartedAt=0L; private var aiWaitingForInternet=false; private var aiInternetAppInPath=false; private var aiInternetWaitRunnable:Runnable?=null; private var aiInternetWakeLock:PowerManager.WakeLock?=null; private var aiCallPauseActive=false; @Volatile private var aiLastForegroundPackageName=""; @Volatile private var aiLastForegroundPageSignature=""; private var aiVpnOpenObservedPackage=""; private var aiVpnOpenEntryGeneration=0L; private val aiVpnOpenExecutedEntries=HashMap<String,Long>(); private val aiVpnNavigationDispatchInFlight=HashSet<String>(); private var aiVpnOpenPendingStepIndex=-1; private var aiVpnOpenPendingPackage=""; private var aiVpnOpenPendingGeneration=0L; private var aiCallResumeRunnable:Runnable?=null; private var countdownLabel:TextView?=null; private var aiPlanDeadlineMs=0L; private var aiPlanStartedAtMs=0L; private var aiPlanTimer:Runnable?=null; @Volatile private var aiCachedCapacityFactor=1.0f; private var aiCapacityMonitorThread:Thread?=null; private var aiPlanPauseRequested=false; private var aiPlanPaused=false; private var aiPausedAtIndex=0; private var aiActiveSteps:org.json.JSONArray?=null; private var aiFallbackExecutionSteps:org.json.JSONArray?=null; private var aiFallbackParentSteps:org.json.JSONArray?=null; private var aiFallbackResumeIndex=-1; private val aiFallbackFailedIndexes=HashSet<Int>(); private var aiFallbackLastStartedIndex=-1; private val aiCycleRetryAttempts=HashMap<Int,Int>(); private val aiCycleFirstFailureDetails=HashMap<Int,String>(); private val aiFallbackRestartedCycles=HashSet<Int>(); private var aiLearningMode=false; private var aiRouteScreenObservations=org.json.JSONArray(); private var aiAdaptiveDelayMs=380L; private var aiLastUiLatencyMs=0L; private var aiEstimateAdaptiveMs=380L; private var aiEstimateUiMs=380L; private var aiCurrentStepIndex=0; private var aiStepTimingKey=""; private var aiStepStartedAtMs=0L; private var aiPreDelayAppliedKey=""; private var aiGenericTargetWaitKey=""; private var aiDeferredTargetSteps:org.json.JSONArray?=null; private var aiDeferredTargetStep:org.json.JSONObject?=null; private var aiDeferredTargetIndex=-1; private var aiDeferredTargetReady=false; private var aiDeferredTargetWatcher:Runnable?=null; private var aiStepUiEventCount=0; private var aiStepEventBaseline=0; private var aiStepLocalBaselineSignature=""; private var aiStepLastEventType=""; private var aiStepLastEventText=""; private var aiSkipThroughIndex=-1; private var aiConditionalSkipWord=""; private var aiConditionalSkipCount=0; private var aiConditionalSkipStartStep=1; private var relayRecordingActive=false; private val relayPoints=ArrayList<Pair<Float,Float>>(); private var relayDownAt=0L; private var relayLastSampleAt=0L
 private var activeFloatingMenu:View?=null; private var activeFloatingBubble:TextView?=null
 private var aiFloatingMenuHiddenForRun=false
 private var temporarilyRemovedFloatingOverlay:View?=null
 private var aiStepTouchGuard:View?=null; private var aiStepTouchGuardManager:WindowManager?=null; private var aiStepTouchGuardParams:WindowManager.LayoutParams?=null; private var aiStepTouchGuardAllowedRegion:Region?=null
 private var freePlanCard:View?=null
 private var freePlanCardManager:WindowManager?=null
 private var freePlanCardPricesLoaded=false
 private var aiVpnAutoSelectedLatchedPackage=""
 private var aiVpnAutoSelectedLastTapAt=0L

 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context?,i:Intent?){ if(i?.action==SHOW_CONTROLS){showControlPanel()}; if(i?.action==VPN_CANCEL_ADDITIONAL_TAPS){val enabled=i.getBooleanExtra("enabled",false);if(vpnAdditionalTapCancellationAvailable){vpnAdditionalTapsCancelled=!enabled;statusLabel?.text=if(enabled)"تم تفعيل النقرتين الإضافيتين من مدير VPN" else "تم إلغاء النقرتين الإضافيتين من مدير VPN — سيستمر التحقق من الاتصال فقط"}}; if(i?.action==AI_LEARNING_START){aiLearningMode=true;getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("learning_active",true).putBoolean("path_capture_active",true).apply();showControlPanel();android.widget.Toast.makeText(this@ClickAccessibilityService,"بدأ مسار تعلم جديد. اضغط الزر العائم لتسجيل الخطوة التالية.",android.widget.Toast.LENGTH_LONG).show()}; if(i?.action==AI_GET_CONTEXT){broadcastAiContext()}; if(i?.action==AI_EXECUTE){getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putString("pendingLearningRuns","[]").apply();val rawSteps=i.getStringExtra("steps").orEmpty();aiVpnProfileTestMode=i.getBooleanExtra("vpnProfileTest",false);aiVpnQuickRouteTestMode=i.getBooleanExtra("vpnQuickRouteTest",false);aiVpnSpeedInspectionMode=i.getBooleanExtra("vpnSpeedInspection",false);aiVpnQuickVerifiedOpenCount=0;aiVpnTestPackage=i.getStringExtra("vpnTestPackage").orEmpty();aiVpnTestCountry=i.getStringExtra("vpnTestCountry").orEmpty();visualPermissionPromptPending=false;executeAiPlan(rawSteps,i.getIntExtra("cycles",1),i.getIntExtra("startIndex",0),i.getIntExtra("startCycle",1))}; if(i?.action==AI_PAUSE){pauseAiPlanImmediately()}; if(i?.action==AI_RESUME){val steps=getSharedStepsForPlayback();aiActiveSteps=steps;if(aiPlanRunning&&aiPlanPaused&&steps.length()>0){val pending=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("lastUnconfirmedStepIndex",-1);if(pending>=0){showAiUnconfirmedDecision(steps,pending.coerceIn(0,steps.length()-1))}else{aiPlanPaused=false;aiPlanPauseRequested=false;runAiStep(steps,aiPausedAtIndex)}}else if(!resumeInterruptedAiPlan()){android.widget.Toast.makeText(this@ClickAccessibilityService,"لا يوجد مسار متوقف للاستكمال",android.widget.Toast.LENGTH_SHORT).show()}}; if(i?.action==AI_SELECT_TAP){
  val count=i.getIntExtra("tapCount",1).coerceIn(1,20)
  val interval=aiAdaptiveDelayMs.coerceIn(220L,1600L)
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
   .putInt("pendingMultiTapCount",count).putLong("pendingMultiTapIntervalMs",interval)
   .putBoolean("pendingLongPress",i.getBooleanExtra("longPress",false))
   .putBoolean("pendingReplacement",i.getBooleanExtra("replacement",false)).apply()
  visualPermissionPromptPending=false;startAiTapSelection(i.getStringExtra("prompt").orEmpty())
 }; if(i?.action==REC_PLAY){ startPlayback(i.getLongExtra("delay",1000L).coerceIn(250,60000)) }; if(i?.action==REC_START){ recording=true; getSharedPreferences("clicknoor_recording",MODE_PRIVATE).edit().putString("events","").apply(); showControlPanel(); startRelayCapture(); updateStatus() }; if(i?.action==REC_STOP){flushPendingScroll();recording=false; stopRelayCapture(); updateStatus()}; if(i?.action==STOP) { getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("interruptedRunPending",false).apply(); stopRelayCapture(); stop() }; if(i?.action==START){ targetImageUri=null; delay=i.getLongExtra("delay",1000).coerceIn(100,60000); tapDuration=i.getLongExtra("tapDuration",120).coerceIn(120,1000); maxCycles=i.getIntExtra("cycles",0).coerceIn(0,100000); cycles=0; target=i.getStringExtra("target").orEmpty(); pts=i.getStringExtra("points").orEmpty().split(";").mapNotNull { s-> val a=s.split(","); if(a.size<2)null else { val x=a[0].trim().toFloatOrNull(); val y=a[1].trim().toFloatOrNull(); if(x==null||y==null)null else x to y } }; index=0; start() } } }
 private val task=object:Runnable { override fun run(){
  if(!active)return
  if(maxCycles>0 && cycles>=maxCycles){stop();return}
  val clicked=if(target.isNotBlank()) clickText(target) else false
  if(clicked){finishCycle();return}
if(pts.isNotEmpty()){val p=pts[index++%pts.size];tap(p.first,p.second)}
  finishCycle()
 } }
 private fun finishCycle(){cycles++;waitingForImage=false;if(maxCycles>0&&cycles>=maxCycles){stop()}else if(active){h.removeCallbacks(task);h.postDelayed(task,delay)}}
 override fun onTaskRemoved(rootIntent:Intent?){
  super.onTaskRemoved(rootIntent)
  if(floatingOverlayRequested || getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("floatingOverlayEnabled",false)){
   floatingOverlayRequested=true
   h.postDelayed({if(Settings.canDrawOverlays(this) && !aiFloatingMenuHiddenForRun && temporarilyRemovedFloatingOverlay==null && bubble?.isAttachedToWindow!=true)showControlPanel()},450L)
   h.removeCallbacks(floatingOverlayWatch)
   h.postDelayed(floatingOverlayWatch,900L)
  }
 }
 override fun onServiceConnected(){ super.onServiceConnected(); ClickNoorDiagnostics.initialize(this, "ClickAccessibilityService.onServiceConnected"); h.removeCallbacks(automaticAdMonitor); h.post(automaticAdMonitor); aiAdaptiveDelayMs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getLong("adaptiveDelayMs",380L).coerceIn(220L,2200L); aiLearningMode=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("learning_active",false); val f=IntentFilter().apply{addAction(START);addAction(STOP);addAction(REC_START);addAction(REC_STOP);addAction(REC_PLAY);addAction(SHOW_CONTROLS);addAction(AI_GET_CONTEXT);addAction(AI_EXECUTE);addAction(AI_PAUSE);addAction(AI_RESUME);addAction(AI_SELECT_TAP);addAction(AI_LEARNING_START);addAction(VPN_CANCEL_ADDITIONAL_TAPS)}; if(android.os.Build.VERSION.SDK_INT>=33) registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver,f);h.removeCallbacks(globalStopPoll);h.postDelayed(globalStopPoll,900L);h.removeCallbacks(floatingOverlayWatch);h.postDelayed(floatingOverlayWatch,1200L);if(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("floatingOverlayEnabled",false)){floatingOverlayRequested=true;h.postDelayed({if(floatingOverlayRequested && bubble?.isAttachedToWindow!=true)showControlPanel()},500L)} }
 private fun start(){ active=true; h.removeCallbacks(task); showControlPanel(); updateStatus(); h.post(task) }
 private fun stop(){ clearDeferredAiTarget();legacyVisualCaptureTimeout?.let{h.removeCallbacks(it)};legacyVisualCaptureTimeout=null;legacyVisualCaptureEventId="";legacyVisualCaptureIndex=-1;stopAiStepTouchGuard(); if(aiPlanRunning)finishAiRunTracking("stopped"); stopAiRouteForeground(); releaseInternetWaitScreen(); stopRelayCapture(); active=false; aiPlanRunning=false; aiPlanTimer?.let{h.removeCallbacks(it)}; waitingForImage=false; h.removeCallbacks(task); h.removeCallbacks(playbackTask); updateStatus() }
 private fun hideFloatingMenuAfterRun(){
  val keepVisible=!getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getBoolean("floatingAutoHideAfterRun",true)
  if(keepVisible){
   // The saved option means the complete menu stays open for the entire run.
   aiFloatingMenuHiddenForRun=false
   if(bubble?.isAttachedToWindow!=true || activeFloatingMenu==null)showControlPanel()
   activeFloatingMenu?.visibility=View.VISIBLE
   activeFloatingBubble?.apply{
    visibility=View.VISIBLE
    text="✦"
    textSize=16f
    layoutParams=LinearLayout.LayoutParams(dp(30),dp(30))
    contentDescription="قائمة ClickNoor AI ظاهرة أثناء التشغيل"
   }
   setRelayOverlayTouchEnabled(false)
   try{bubble?.let{overlayManager?.updateViewLayout(it,overlayParams)}}catch(_:Exception){}
   return
  }
  aiFloatingMenuHiddenForRun=true
  // Default behavior: collapse the full menu but keep its small launcher tappable.
  activeFloatingMenu?.visibility=View.GONE
  activeFloatingBubble?.apply{
   visibility=View.VISIBLE
   text="✦"
   textSize=13f
   layoutParams=LinearLayout.LayoutParams(dp(22),dp(22))
   contentDescription="فتح قائمة ClickNoor AI أثناء التشغيل"
  }
  setRelayOverlayTouchEnabled(true)
  try{bubble?.let{overlayManager?.updateViewLayout(it,overlayParams)}}catch(_:Exception){}
 }
 private fun restoreFloatingMenuAfterRun(){
  if(!aiFloatingMenuHiddenForRun)return
  aiFloatingMenuHiddenForRun=false
  val shouldShow=floatingOverlayRequested || getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("floatingOverlayEnabled",false)
  if(shouldShow && Settings.canDrawOverlays(this))showControlPanel()
 }
 private inner class ThemedFloatingAlertBuilder(context:android.content.Context):android.app.AlertDialog.Builder(context){
  override fun create():android.app.AlertDialog{
   return super.create().also{it.window?.setBackgroundDrawable(floatingMenuBackground("floating_dialogs"))}
  }
 }
 private fun floatingMenuBackground(category:String="floating_menu"):android.graphics.drawable.Drawable{
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val uri=prefs.getString("bg_${category}_uri","").orEmpty()
  if(uri.isNotBlank()){
   try{
    val decodeBounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    contentResolver.openInputStream(Uri.parse(uri))?.use{BitmapFactory.decodeStream(it,null,decodeBounds)}
    var sample=1
    while(decodeBounds.outWidth/sample>1200 || decodeBounds.outHeight/sample>1600)sample*=2
    val options=BitmapFactory.Options().apply{inSampleSize=sample.coerceAtLeast(1)}
    val bitmap=contentResolver.openInputStream(Uri.parse(uri))?.use{BitmapFactory.decodeStream(it,null,options)}
    if(bitmap!=null)return object:android.graphics.drawable.Drawable(){
     private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
     override fun draw(canvas:android.graphics.Canvas){
      val area=bounds
      canvas.drawBitmap(bitmap,null,area,paint)
      paint.color=Color.argb(155,5,10,24)
      canvas.drawRect(area,paint)
      paint.color=Color.WHITE
     }
     override fun setAlpha(alpha:Int){paint.alpha=alpha}
     override fun setColorFilter(filter:android.graphics.ColorFilter?){paint.colorFilter=filter}
     @Deprecated("Deprecated in Android API")
     override fun getOpacity():Int=PixelFormat.TRANSLUCENT
    }
   }catch(_:Exception){}
  }
  val preset=prefs.getInt("bg_${category}_preset",prefs.getInt("appBackgroundPreset",0)).mod(6)
  val colors=arrayOf(
   intArrayOf(Color.rgb(25,92,145),Color.rgb(10,31,73)),
   intArrayOf(Color.rgb(104,48,145),Color.rgb(35,20,77)),
   intArrayOf(Color.rgb(12,116,112),Color.rgb(7,43,72)),
   intArrayOf(Color.rgb(154,65,91),Color.rgb(55,25,70)),
   intArrayOf(Color.rgb(150,91,28),Color.rgb(58,39,24)),
   intArrayOf(Color.rgb(43,94,125),Color.rgb(30,35,91))
  )
  return GradientDrawable(GradientDrawable.Orientation.TL_BR,colors[preset]).apply{cornerRadius=dp(10).toFloat();setStroke(dp(1),Color.rgb(52,91,116))}
 }
 private fun showControlPanel(){
  if(aiFloatingMenuHiddenForRun || !Settings.canDrawOverlays(this)) return
  floatingOverlayRequested=true
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("floatingOverlayEnabled",true).apply()
  val wm=getSystemService(WINDOW_SERVICE) as WindowManager
  try { bubble?.let{overlayManager?.removeView(it)} } catch(_:Exception){}
  val root=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_HORIZONTAL
   setPadding(dp(3),dp(3),dp(3),dp(3))
   background=GradientDrawable().apply{setColor(Color.TRANSPARENT);cornerRadius=dp(16).toFloat()}
  }
  val params=WindowManager.LayoutParams(
   -2,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT
  ).apply{gravity=Gravity.TOP or Gravity.END;x=8;y=110}
  overlayManager=wm;overlayParams=params
  setRelayOverlayTouchEnabled(true)

  val bubbleButton=TextView(this).apply{
   text="✦";textSize=16f;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
   typeface=android.graphics.Typeface.DEFAULT_BOLD
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(116,78,190),Color.rgb(28,145,157))).apply{
     shape=GradientDrawable.OVAL;setStroke(dp(1),Color.rgb(190,220,255))
    }
   elevation=dp(7).toFloat()
   contentDescription="فتح قائمة ClickNoor AI"
  }
  root.addView(bubbleButton,LinearLayout.LayoutParams(dp(30),dp(30)))

  val menu=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL;visibility=View.GONE
   setPadding(dp(4),dp(4),dp(4),dp(4))
   background=floatingMenuBackground()
   clipToOutline=true
   elevation=dp(9).toFloat();layoutDirection=View.LAYOUT_DIRECTION_LTR
  }
  // Pass touches through the full-screen recording relay while the menu is open.
  fun setFloatingMenuVisible(visible:Boolean){
   menu.visibility=if(visible)View.VISIBLE else View.GONE
   setRelayOverlayTouchEnabled(!visible)
  }
  val initialTileSize=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("floatingTileSize",46).coerceIn(24,120)
  root.addView(menu,LinearLayout.LayoutParams(dp(initialTileSize*3+8),-2).apply{topMargin=dp(4)})
  activeFloatingMenu=menu;activeFloatingBubble=bubbleButton
  val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  val headerTitle=TextView(this).apply{
   text="✦ Noor AI";textSize=9f;typeface=android.graphics.Typeface.DEFAULT_BOLD
   setTextColor(Color.WHITE);gravity=Gravity.CENTER;setPadding(dp(2),dp(2),dp(2),dp(4))
  }
  header.addView(headerTitle,LinearLayout.LayoutParams(0,dp(30),1f))
  val tileGrid=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER_HORIZONTAL
   tag="clicknoor_floating_tile_grid"
  }
  var menuMinimized=false
  fun expandFloatingMenuFromSquare(){
   if(!menuMinimized)return
   menuMinimized=false
   menu.animate().cancel()
   val expandedTileSize=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("floatingTileSize",46).coerceIn(24,120)
   menu.layoutParams=LinearLayout.LayoutParams(dp(expandedTileSize*3+8),-2).apply{topMargin=dp(4)}
   menu.scaleX=1f;menu.scaleY=1f
   header.visibility=View.VISIBLE
   statusLabel?.visibility=View.VISIBLE
   countdownLabel?.visibility=View.VISIBLE
   tileGrid.layoutParams=LinearLayout.LayoutParams(-1,-2)
   tileGrid.scaleX=1f;tileGrid.scaleY=1f
   for(r in 0 until tileGrid.childCount){
    val row=tileGrid.getChildAt(r) as? LinearLayout?:continue
    for(c in 0 until row.childCount)row.getChildAt(c).isClickable=true
   }
   bubbleButton.visibility=View.VISIBLE
   bubbleButton.layoutParams=LinearLayout.LayoutParams(dp(30),dp(30))
   bubbleButton.text="✦";bubbleButton.textSize=16f
   bubbleButton.contentDescription="فتح قائمة ClickNoor AI"
   menu.requestLayout();root.requestLayout()
   try{wm.updateViewLayout(root,params)}catch(_:Exception){}
   statusLabel?.text="القائمة العائمة بالحجم الطبيعي"
  }
  fun minimizeFloatingMenuToSquare(){
   menuMinimized=true
   setFloatingMenuVisible(true)
   menu.animate().cancel()
   header.visibility=View.GONE
   statusLabel?.visibility=View.GONE
   countdownLabel?.visibility=View.GONE
   menu.layoutParams=LinearLayout.LayoutParams(dp(44),dp(44)).apply{topMargin=dp(4)}
   menu.scaleX=1f;menu.scaleY=1f
   tileGrid.layoutParams=LinearLayout.LayoutParams(-1,-1)
   tileGrid.pivotX=dp(22).toFloat();tileGrid.pivotY=dp(22).toFloat()
   tileGrid.scaleX=0.16f;tileGrid.scaleY=0.16f
   for(r in 0 until tileGrid.childCount){
    val row=tileGrid.getChildAt(r) as? LinearLayout?:continue
    for(c in 0 until row.childCount)row.getChildAt(c).isClickable=false
   }
   bubbleButton.visibility=View.GONE
   menu.requestLayout();root.requestLayout()
   try{wm.updateViewLayout(root,params)}catch(_:Exception){}
  }
  menu.setOnClickListener{if(menuMinimized)expandFloatingMenuFromSquare()}
  val collapseButton=TextView(this).apply{
   text="⌄";textSize=16f;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
   contentDescription="تصغير القائمة إلى مربع صغير يحتوي أزرارها"
   background=GradientDrawable().apply{setColor(Color.rgb(65,83,111));cornerRadius=dp(7).toFloat()}
   setOnClickListener{minimizeFloatingMenuToSquare()}
  }
  header.addView(collapseButton,LinearLayout.LayoutParams(dp(26),dp(26)).apply{leftMargin=dp(3)})
  menu.addView(header,LinearLayout.LayoutParams(-1,-2))
  statusLabel=TextView(this).apply{
   text="جاهز";textSize=8f;setTextColor(Color.LTGRAY);gravity=Gravity.CENTER
   setPadding(dp(1),0,dp(1),dp(3))
  }
  menu.addView(statusLabel,LinearLayout.LayoutParams(-1,-2))
countdownLabel=TextView(this).apply{text="المتبقي: --:--:--";textSize=8f;setTextColor(Color.rgb(130,225,210));gravity=Gravity.CENTER;setPadding(dp(1),0,dp(1),dp(4))}
  menu.addView(countdownLabel,LinearLayout.LayoutParams(-1,-2))

  val buttonNameLabel=TextView(this).apply{
   textSize=12f;typeface=android.graphics.Typeface.DEFAULT_BOLD
   setTextColor(Color.WHITE);gravity=Gravity.CENTER
   setPadding(dp(7),dp(5),dp(7),dp(5))
   background=GradientDrawable().apply{
    setColor(Color.argb(225,12,22,43));cornerRadius=dp(9).toFloat()
    setStroke(dp(1),Color.rgb(105,165,220))
   }
   visibility=View.GONE
  }
  var buttonNameHideTask:Runnable?=null
  fun showFloatingButtonName(name:String){
   buttonNameHideTask?.let{h.removeCallbacks(it)}
   buttonNameLabel.text=name
   buttonNameLabel.visibility=View.VISIBLE
   val hide=Runnable{buttonNameLabel.visibility=View.GONE}
   buttonNameHideTask=hide
   h.postDelayed(hide,1000L)
  }
  menu.addView(buttonNameLabel,LinearLayout.LayoutParams(-1,-2).apply{
   leftMargin=dp(3);rightMargin=dp(3);bottomMargin=dp(4)
  })

  // All floating-menu controls are stacked in one compact vertical column.
  menu.addView(tileGrid,LinearLayout.LayoutParams(-1,-2))
  val pendingTiles=ArrayList<Triple<String,String,()->Unit>>()
  fun addTileRow(items:List<Triple<String,String,()->Unit>>){pendingTiles.addAll(items)}
  var floatingTileColorIndex=0
  fun renderTileRow(items:List<Triple<String,String,()->Unit>>){
   val row=LinearLayout(this).apply{
    orientation=LinearLayout.HORIZONTAL
    gravity=Gravity.CENTER
   }
   tileGrid.addView(row,LinearLayout.LayoutParams(-1,-2))
   val tileSize=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("floatingTileSize",46).coerceIn(24,120)
   val tileWidth=LinearLayout.LayoutParams(dp(tileSize),dp(tileSize)).apply{setMargins(0,0,0,0)}
   items.take(3).forEach{item->
    val tile=LinearLayout(this).apply{
     orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
     setPadding(dp(1),dp(2),dp(1),dp(2))
     contentDescription=item.second
     val colorIndex=floatingTileColorIndex++
     val hue=(colorIndex*137.508f)%360f
     val tileColors=intArrayOf(
      Color.HSVToColor(floatArrayOf(hue,0.78f,0.96f)),
      Color.HSVToColor(floatArrayOf(hue,0.88f,0.48f))
     )
     background=GradientDrawable(GradientDrawable.Orientation.TL_BR,tileColors).apply{
      cornerRadius=dp(9).toFloat()
      setStroke(dp(1),Color.argb(90,255,255,255))
     }
     elevation=dp(1).toFloat()
     val glyph=TextView(this@ClickAccessibilityService).apply{
      text=item.first;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
      includeFontPadding=false
      textSize=(tileSize*0.62f).coerceIn(14f,42f)
      typeface=android.graphics.Typeface.DEFAULT_BOLD
      maxLines=1;setSingleLine(true)
     }
     addView(glyph,LinearLayout.LayoutParams(-1,-1))
     var longPressHintTask:Runnable?=null
     setOnTouchListener{view,event->
      when(event.actionMasked){
       MotionEvent.ACTION_DOWN->{
        longPressHintTask=Runnable{
         if(view.isPressed && !menuMinimized)showFloatingButtonName(item.second)
        }
        h.postDelayed(longPressHintTask!!,ViewConfiguration.getLongPressTimeout().toLong())
       }
       MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
        longPressHintTask?.let{h.removeCallbacks(it)}
        longPressHintTask=null
       }
      }
      false
     }
     setOnClickListener{
      item.third.invoke()
      val isPathRunAction =
       (item.second.startsWith("تشغيل") && item.second!="تشغيل/إيقاف رصد الخطوة التالية") ||
       item.second=="اختيار مسار محفوظ" ||
       (item.second=="إيقاف مؤقت / استئناف المسار" && aiPlanRunning && !aiPlanPaused && !aiPlanPauseRequested)
      if(isPathRunAction && aiPlanRunning && !aiPlanPaused && !aiPlanPauseRequested)hideFloatingMenuAfterRun()
     }
    }
    row.addView(tile,tileWidth)
   }
  }

  addTileRow(listOf(
   Triple("⇄","استبدال خطوة برقم",{
    val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    if(steps.length()==0){
     android.widget.Toast.makeText(this,"سجّل خطوات المسار أولاً قبل الاستبدال",android.widget.Toast.LENGTH_LONG).show()
    }else{
     val number=android.widget.EditText(this).apply{
      hint="رقم الخطوة من 1 إلى "+steps.length()
      inputType=android.text.InputType.TYPE_CLASS_NUMBER
      setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
     }
     var stepNumberDialog:android.app.AlertDialog?=null
     val form=LinearLayout(this).apply{
      orientation=LinearLayout.VERTICAL
      setPadding(dp(18),dp(8),dp(18),0)
      addView(number,LinearLayout.LayoutParams(-1,dp(54)))
      addView(android.widget.Button(this@ClickAccessibilityService).apply{
       text="＋ إضافة خطوة بين الخطوات"
       isAllCaps=false
       setOnClickListener{
        val n=number.text.toString().trim()
         .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3')
         .replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7')
         .replace('٨','8').replace('٩','9').toIntOrNull()
        if(n==null || n !in 1..steps.length()){
         android.widget.Toast.makeText(this@ClickAccessibilityService,"رقم الخطوة غير صحيح",android.widget.Toast.LENGTH_SHORT).show()
         return@setOnClickListener
        }
        prefs.edit().putInt("replaceStepIndex",-1).putInt("insertStepIndex",n)
         .putBoolean("pendingReplacement",true).putBoolean("pendingManualSwipe",false)
         .putString("pendingReplacementGesture","tap")
         .putString("replaceSavedPath",prefs.getString("activeSavedPath","")?: "").apply()
        stepNumberDialog?.dismiss();setFloatingMenuVisible(true)
        android.widget.Toast.makeText(this@ClickAccessibilityService,"وضع إضافة خطوة بعد الخطوة "+n+" جاهز — اختر نوع الخطوة من القائمة العائمة",android.widget.Toast.LENGTH_LONG).show()
       }
      },LinearLayout.LayoutParams(-1,dp(48)))
     }
     val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("استبدال خطوة داخل المسار")
      .setMessage("اكتب رقم الخطوة القديمة للاستبدال، أو اضغط إضافة خطوة بين الخطوات لإدراج خطوة جديدة بعد الرقم المحدد.")
      .setView(form).setNegativeButton("إلغاء",null).setPositiveButton("اختيار",null).create()
     stepNumberDialog=dialog
     dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
     dialog.setOnShowListener{dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
      val n=number.text.toString().trim()
       .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3')
       .replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7')
       .replace('٨','8').replace('٩','9').toIntOrNull()
      if(n==null||n !in 1..steps.length()){
       android.widget.Toast.makeText(this,"رقم الخطوة غير صحيح",android.widget.Toast.LENGTH_SHORT).show()
       return@setOnClickListener
      }
      prefs.edit().putInt("replaceStepIndex",n-1).putInt("insertStepIndex",-1).putBoolean("pendingReplacement",true)
       .putString("replaceSavedPath",prefs.getString("activeSavedPath","")?: "").apply()
      dialog.dismiss();setFloatingMenuVisible(true)
      android.widget.Toast.makeText(this,"وضع الاستبدال جاهز: اختر الآن أي خطوة من القائمة العائمة",android.widget.Toast.LENGTH_LONG).show()
     }}
     dialog.show()
    }
   })
  ))
  addTileRow(listOf(
   Triple("＋","تسجيل الخطوة التالية",{
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("pendingLongPress",false).putInt("pendingMultiTapCount",1).putLong("pendingMultiTapIntervalMs",1000L).apply()
     setFloatingMenuVisible(false)
      val pathPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
      val replacing=pathPrefs.getInt("replaceStepIndex",-1)>=0 || pathPrefs.getInt("insertStepIndex",-1)>=0
      getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putString("pendingReplacementGesture","tap").apply()
      sendBroadcast(Intent(AI_SELECT_TAP).setPackage(packageName).putExtra("prompt","اضغط على المكان لتسجيل النقرة").putExtra("replacement",replacing))
    }),
    Triple("⏱","تسجيل نقرة مطولة",{
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("pendingLongPress",true).putInt("pendingMultiTapCount",1).putLong("pendingMultiTapIntervalMs",1000L).apply()
     setFloatingMenuVisible(false)
      val pathPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
       val replacing=pathPrefs.getInt("replaceStepIndex",-1)>=0 || pathPrefs.getInt("insertStepIndex",-1)>=0
      getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putString("pendingReplacementGesture","long").apply()
      sendBroadcast(Intent(AI_SELECT_TAP).setPackage(packageName).putExtra("prompt","اضغط مطولاً لتسجيل الخطوة").putExtra("longPress",true).putExtra("replacement",replacing))
    }),
    Triple("↗","خطوة سحب يدوي",{
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
      .putBoolean("pendingLongPress",false).putBoolean("pendingReplacement",getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).let{it.getInt("replaceStepIndex",-1)>=0 || it.getInt("insertStepIndex",-1)>=0})
      .putBoolean("pendingManualSwipe",true).putString("pendingReplacementGesture","swipe")
      .putInt("pendingMultiTapCount",1).putLong("pendingMultiTapIntervalMs",1000L).apply()
     setFloatingMenuVisible(false)
     startAiTapSelection("اسحب إصبعك على الشاشة من نقطة البداية إلى نقطة النهاية لتسجيل خطوة السحب")
    }),
    Triple("📋","إضافة خطوة لصق من الكلمات المحفوظة أو عشوائي",{
     try{
      val chooser=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("إضافة خطوة لصق")
       .setItems(arrayOf("لصق كلمة من الكلمات المحفوظة","لصق نص عشوائي","استبدال محتوى خانة الكتابة بكلمة محفوظة أو نص آخر","لصق واستبدال من حافظة الهاتف")){_,which->
        try{
         if(which==3){
          savePhoneClipboardReplacePasteStep()
         }else if(which==2){
          val sourceDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
           .setTitle("مصدر النص البديل")
            .setItems(arrayOf("كتابة النص يدويًا","اختيار كلمة من الكلمات المحفوظة","توليد نص عشوائي")){_,source->
            when(source){
             0->{
              val newWord=android.widget.EditText(this).apply{hint="النص البديل";setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)}
              val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0);addView(newWord,LinearLayout.LayoutParams(-1,dp(54)))}
              val replaceDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("استبدال محتوى الخانة بالكامل").setMessage("سيتم استبدال كل ما هو مكتوب في الخانة بالنص الذي تدخله هنا.").setView(box).setNegativeButton("إلغاء",null).setPositiveButton("إضافة الخطوة",null).create()
              replaceDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
              replaceDialog.setOnShowListener{replaceDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
               val to=newWord.text.toString()
               if(to.isEmpty()){android.widget.Toast.makeText(this,"اكتب النص البديل",android.widget.Toast.LENGTH_LONG).show();return@setOnClickListener}
               saveReplacePasteStep(to)
               replaceDialog.dismiss()
              }}
              replaceDialog.show()
             }
             1->{
              val savedPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
              val saved=try{org.json.JSONArray(savedPrefs.getString("savedClipboardPhrases","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
              if(saved.length()==0)android.widget.Toast.makeText(this,"لا توجد كلمات محفوظة. أضف كلمات أولاً من زر الكلمات المحفوظة",android.widget.Toast.LENGTH_LONG).show()
              else{
               val labels=ArrayList<String>()
               for(i in 0 until saved.length())labels.add(saved.optString(i).replace("\\n"," ").take(60))
               val phraseDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("اختر الكلمة المحفوظة للاستبدال")
                .setItems(labels.toTypedArray()){_,index->
                 val exact=saved.optString(index)
                 if(exact.isNotEmpty())saveReplacePasteStep(exact)
                }.setNegativeButton("إلغاء",null).create()
               phraseDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
               phraseDialog.show()
              }
             }
             2->{
              val chars=android.widget.EditText(this).apply{setText("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789");hint="الحروف والأرقام"}
              val len=android.widget.EditText(this).apply{setText("12");inputType=android.text.InputType.TYPE_CLASS_NUMBER;hint="طول النص"}
              val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0);addView(chars);addView(len)}
              val randomDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("إعداد الاستبدال العشوائي").setMessage("سيتم توليد نص جديد واستبدال محتوى الخانة بالكامل به عند كل تشغيل للخطوة.").setView(box).setNegativeButton("إلغاء",null).setPositiveButton("إضافة",null).create()
              randomDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
              randomDialog.setOnShowListener{randomDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
               val alphabet=chars.text.toString()
               val unique=alphabet.toList().distinct()
               val length=(len.text.toString().toIntOrNull()?:12).coerceIn(1,128)
               if(unique.size<2||length>unique.size){android.widget.Toast.makeText(this,"تأكد من إدخال حرفين مختلفين على الأقل وأن الطول لا يتجاوز عدد الرموز المختلفة",android.widget.Toast.LENGTH_LONG).show();return@setOnClickListener}
               saveRandomReplacePasteStep(alphabet,length)
               randomDialog.dismiss()
              }}
              randomDialog.show()
             }
            }
           }.setNegativeButton("إلغاء",null).create()
          sourceDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
          sourceDialog.show()
         }else if(which==0){
          val savedPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
          val saved=try{org.json.JSONArray(savedPrefs.getString("savedClipboardPhrases","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
          if(saved.length()==0)android.widget.Toast.makeText(this,"لا توجد كلمات محفوظة. أضف كلمات أولاً من زر الكلمات المحفوظة",android.widget.Toast.LENGTH_LONG).show()
          else{
           val labels=ArrayList<String>()
           for(i in 0 until saved.length())labels.add(saved.optString(i).replace("\\n"," ").take(60))
           val phraseDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("اختر الكلمة لإضافتها للمسار")
            .setItems(labels.toTypedArray()){_,index->
             val exact=saved.optString(index)
             if(exact.isNotEmpty())savePasteStep(exact,"لصق كلمة محفوظة: "+exact.take(32))
            }.setNegativeButton("إلغاء",null).create()
           phraseDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
           phraseDialog.show()
          }
         }else if(which==1){
          val chars=android.widget.EditText(this).apply{setText("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789");hint="الحروف والأرقام"}
          val len=android.widget.EditText(this).apply{setText("12");inputType=android.text.InputType.TYPE_CLASS_NUMBER;hint="طول النص"}
          val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0);addView(chars);addView(len)}
          val randomDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("إعداد النص العشوائي").setView(box).setNegativeButton("إلغاء",null).setPositiveButton("إضافة",null).create()
          randomDialog.setOnShowListener{randomDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
           try{
            val alphabet=chars.text.toString().toList().distinct()
            if(alphabet.size<2){android.widget.Toast.makeText(this,"أدخل حرفين مختلفين على الأقل",android.widget.Toast.LENGTH_SHORT).show();return@setOnClickListener}
            val length=(len.text.toString().toIntOrNull()?:12).coerceIn(1,128)
            if(length>alphabet.size){android.widget.Toast.makeText(this,"عدد الخانات أكبر من عدد الحروف والأرقام المختلفة",android.widget.Toast.LENGTH_LONG).show();return@setOnClickListener}
            saveRandomPasteStep(chars.text.toString(),length)
            randomDialog.dismiss()
           }catch(e:Exception){android.widget.Toast.makeText(this,"تعذر إضافة النص العشوائي: "+(e.message?:"خطأ غير معروف"),android.widget.Toast.LENGTH_LONG).show()}
          }}
          randomDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
          randomDialog.show()
         }
        }catch(e:Exception){android.widget.Toast.makeText(this,"تعذر فتح إعداد اللصق: "+(e.message?:"خطأ غير معروف"),android.widget.Toast.LENGTH_LONG).show()}
       }.setNegativeButton("إلغاء",null).create()
      chooser.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
      chooser.show()
     }catch(e:Exception){android.widget.Toast.makeText(this,"تعذر فتح إضافة خطوة اللصق: ${e.message?: "خطأ غير معروف"}",android.widget.Toast.LENGTH_LONG).show()}
    }),
    Triple("⇅","إعداد تمرير للمسار",{
    val directions=arrayOf("للأسفل","للأعلى","لليمين","لليسار")
    val values=arrayOf("down","up","right","left")
    var selectedDirection=0
    val directionDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
     .setTitle("اتجاه التمرير")
     .setSingleChoiceItems(directions,0){_,which->selectedDirection=which}
     .setNegativeButton("إلغاء",null)
     .setPositiveButton("التالي",null)
     .create()
    directionDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    directionDialog.setOnShowListener{
     directionDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
      directionDialog.dismiss()
      val amountInput=android.widget.EditText(this).apply{
       setText("3");hint="عدد درجات التمرير"
       inputType=android.text.InputType.TYPE_CLASS_NUMBER
       setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
      }
        val form=LinearLayout(this).apply{
       orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),0)
       addView(amountInput,LinearLayout.LayoutParams(-1,dp(48)))
      }
      var toEnd=false
      val modeDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
       .setTitle("مقدار التمرير")
       .setSingleChoiceItems(arrayOf("حتى نهاية المحتوى","بمقدار درجات أحددها"),1){_,which->toEnd=which==0}
       .setView(form)
       .setNegativeButton("إلغاء",null)
       .setPositiveButton("حفظ الخطوة",null)
       .create()
      modeDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
      modeDialog.setOnShowListener{
       modeDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
        val amount=(amountInput.text.toString().toIntOrNull()?:3).coerceIn(1,100)
        val label="تمرير "+directions[selectedDirection]+if(toEnd)" حتى النهاية" else " "+amount+" درجات"
        val savedStep=commitPathStep(org.json.JSONObject().put("type","scroll").put("text",values[selectedDirection])
         .put("direction",values[selectedDirection]).put("toEnd",toEnd).put("amount",amount)
         .put("monitor",consumeNextStepMonitor()).put("recordedAt",System.currentTimeMillis()))
        statusLabel?.text=if(savedStep>0)"تم حفظ خطوة التمرير رقم $savedStep" else "تعذر حفظ خطوة التمرير؛ تم الحفاظ على المسار الحالي"
        android.widget.Toast.makeText(this,if(savedStep>0)"تمت إضافة "+label+" للمسار في الخطوة "+savedStep else "تعذر حفظ الخطوة؛ لم يتم تغيير المسار",android.widget.Toast.LENGTH_SHORT).show()
        modeDialog.dismiss()
       }
      }
      modeDialog.show()
     }
    }
    directionDialog.show()
   })
  ))
  addTileRow(listOf(
   Triple("⏭","إضافة تخطي داخل المسار",{
    val startInput=android.widget.EditText(this).apply{setText("2");hint="رقم أول خطوة يتم تخطيها";inputType=android.text.InputType.TYPE_CLASS_NUMBER;setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)}
    val countInput=android.widget.EditText(this).apply{setText("1");hint="عدد الخطوات المراد تخطيها";inputType=android.text.InputType.TYPE_CLASS_NUMBER;setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)}
    val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),0);addView(startInput,LinearLayout.LayoutParams(-1,dp(52)));addView(countInput,LinearLayout.LayoutParams(-1,dp(52)))}
    val d=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("إضافة تخطي دائم للمسار").setMessage("سيُحفظ التخطي كتعليمة داخل المسار، ويُنفّذ تلقائيًا في كل مرة يتكرر فيها المسار. رقم الخطوة حسب ترتيب الخطوات المحفوظة.").setView(box).setNegativeButton("إلغاء",null).setPositiveButton("إضافة",null).create()
    d.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    d.setOnShowListener{d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
     val start=startInput.text.toString().toIntOrNull()
     val count=countInput.text.toString().toIntOrNull()
     if(start==null||start<1||count==null||count<1||count>100){android.widget.Toast.makeText(this,"أدخل رقم بداية صحيحًا وعددًا من 1 إلى 100",android.widget.Toast.LENGTH_LONG).show();return@setOnClickListener}
     saveSkipRangeStep(start,count)
     d.dismiss()
    }}
    d.show()
   })
  ))
  addTileRow(listOf(
   Triple("⤿","إضافة نقرات متعددة للمسار",{
    val countInput=android.widget.EditText(this).apply{
     setText("2");inputType=android.text.InputType.TYPE_CLASS_NUMBER
     hint="عدد الضغطات (1 إلى 20)"
     setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
    }
    val form=LinearLayout(this).apply{
     orientation=LinearLayout.VERTICAL
     setPadding(dp(20),dp(8),dp(20),0)
     addView(countInput,LinearLayout.LayoutParams(-1,dp(48)))
    }
    val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
     .setTitle("إضافة نقرات متعددة")
     .setMessage("حدد عدد الضغطات، وسيتولى ClickNoor ضبط الفاصل بينها تلقائيًا.")
     .setView(form)
     .setNegativeButton("إلغاء",null)
     .setPositiveButton("اختيار المكان",null)
     .create()
    dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    dialog.setOnShowListener{
     dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
      val count=countInput.text.toString().toIntOrNull()?.coerceIn(1,20)?:2
      statusLabel?.text="حدد موضع "+count+" ضغطات"
      setFloatingMenuVisible(false)
      dialog.dismiss()
      val intent=Intent(AI_SELECT_TAP).setPackage(packageName)
       .putExtra("prompt","حدد موضع النقرات المتعددة على الشاشة")
       .putExtra("tapCount",count)
      sendBroadcast(intent)
     }
    }
    dialog.show()
   })
  ))
  addTileRow(listOf(
   Triple("⏭","تشغيل آخر خطوة",{
    val raw=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("steps","[]").orEmpty()
    val steps=try{org.json.JSONArray(raw)}catch(_:Exception){org.json.JSONArray()}
    if(steps.length()==0){
     statusLabel?.text="لا توجد خطوات"
     android.widget.Toast.makeText(this,"لا توجد خطوة لتشغيلها",android.widget.Toast.LENGTH_SHORT).show()
    }else{
     val one=org.json.JSONArray().put(steps.getJSONObject(steps.length()-1))
     statusLabel?.text="تشغيل آخر خطوة";executeAiPlan(one.toString(),1,preserveActiveRouteSnapshot=true)
    }
   }),
   Triple("▶","تشغيل المسار بالكامل",{
    val raw=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("steps","[]").orEmpty()
    val steps=try{org.json.JSONArray(raw)}catch(_:Exception){org.json.JSONArray()}
    if(steps.length()==0){
     statusLabel?.text="سجّل المسار أولاً"
     android.widget.Toast.makeText(this,"لا توجد خطوات لتشغيلها",android.widget.Toast.LENGTH_SHORT).show()
    }else{
     val cycles=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("repeatCount",1).coerceIn(1,100000)
     statusLabel?.text="تشغيل "+steps.length()+" خطوة × "+cycles
     executeAiPlan(steps.toString(),cycles)
    }
   })
  ))
  addTileRow(listOf(
   Triple("Ⅱ","إيقاف مؤقت / استئناف المسار",{
    if(!aiPlanRunning){
     if(!resumeInterruptedAiPlan()){
      android.widget.Toast.makeText(this,"لا يوجد مسار محفوظ لاستئنافه",android.widget.Toast.LENGTH_SHORT).show()
     }
    }else if(aiPlanPaused){
     val activeSteps=aiActiveSteps?:getSharedStepsForPlayback()
     val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
     val unconfirmed=prefs.getInt("lastUnconfirmedStepIndex",-1)
     if(unconfirmed>=0)showAiUnconfirmedDecision(activeSteps,unconfirmed)
     else{
      aiPlanPaused=false
      aiPlanPauseRequested=false
      statusLabel?.text="إعادة المحاولة من الخطوة "+(aiPausedAtIndex+1)
      android.widget.Toast.makeText(this,"إعادة محاولة نفس الخطوة دون تخطيها",android.widget.Toast.LENGTH_SHORT).show()
      runAiStep(activeSteps,aiPausedAtIndex)
     }
    }else{
     pauseAiPlanImmediately()
     android.widget.Toast.makeText(this,"تم إيقاف المسار مؤقتًا ورفع حاجز اللمس",android.widget.Toast.LENGTH_SHORT).show()
    }
   }),
   Triple("■","إيقاف التنفيذ",{
    val wasRunning=active || aiPlanRunning || playbackWaiting || recording || relayRecordingActive
    aiPlanPauseRequested=false
    aiPlanPaused=false
    aiManualTouchResumeRequired=false
    waitingForImage=false
    playbackWaiting=false
    getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
     .putBoolean("interruptedRunPending",false)
     .remove("lastUnconfirmedStepIndex")
     .remove("lastUnconfirmedReason")
     .apply()
    h.removeCallbacks(task)
    h.removeCallbacks(playbackTask)
    stopAiStepTouchGuard()
    releaseInternetWaitScreen()
    stop()
    statusLabel?.text="تم إيقاف التنفيذ بالكامل — حاجز اللمس مرفوع"
    android.widget.Toast.makeText(this,if(wasRunning)"تم إيقاف التنفيذ ورفع حاجز اللمس" else "لا يوجد تنفيذ نشط",android.widget.Toast.LENGTH_SHORT).show()
   })
  ))
  addTileRow(listOf(
   Triple("▶","تشغيل من الخطوة الحالية",{
    showRunFromStepDialog()
   })
  ))
  addTileRow(listOf(Triple("↻","تشغيل من التكرار رقم",{showRunFromCycleDialog()})))
  addTileRow(listOf(
   Triple("رصد","تشغيل/إيقاف رصد الخطوة التالية",{
    val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val next=!prefs.getBoolean("monitorNextStep",true)
    prefs.edit().putBoolean("monitorNextStep",next).apply()
    statusLabel?.text=if(next)"الرصد يعمل" else "الرصد متوقف"
    for(r in 0 until tileGrid.childCount){
     val row=tileGrid.getChildAt(r) as? LinearLayout ?: continue
     for(t in 0 until row.childCount){
      val monitorTile=row.getChildAt(t) as? LinearLayout ?: continue
      if(monitorTile.contentDescription=="تشغيل/إيقاف رصد الخطوة التالية"){
       monitorTile.background=GradientDrawable().apply{
        setColor(if(next)Color.rgb(40,116,105) else Color.rgb(145,91,54))
        cornerRadius=dp(7).toFloat();setStroke(dp(1),Color.argb(55,255,255,255))
       }
      }
     }
    }
    android.widget.Toast.makeText(this,if(next) "تم تشغيل الرصد" else "تم إيقاف الرصد",android.widget.Toast.LENGTH_SHORT).show()
   })
  ))

  addTileRow(listOf(
   Triple("Aa","توليد ولصق نص عشوائي أو مخصص",{
    val charsInput=android.widget.EditText(this).apply{
     setText("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")
     hint="الحروف والأرقام المسموح بها"
     setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
    }
    val lengthInput=android.widget.EditText(this).apply{
     setText("12");hint="طول النص العشوائي"
     inputType=android.text.InputType.TYPE_CLASS_NUMBER
     setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
    }
    val fixedInput=android.widget.EditText(this).apply{
     hint="كلمة مخصصة (اختياري) — اتركها فارغة للعشوائي"
     setSingleLine(false);minLines=2;maxLines=3
     setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
    }
    val form=LinearLayout(this).apply{
     orientation=LinearLayout.VERTICAL
     setPadding(dp(18),dp(8),dp(18),0)
     addView(charsInput,LinearLayout.LayoutParams(-1,dp(48)))
     addView(lengthInput,LinearLayout.LayoutParams(-1,dp(48)))
     addView(fixedInput,LinearLayout.LayoutParams(-1,dp(68)))
    }
    val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
     .setTitle("نص عشوائي أو كلمة مخصصة")
     .setMessage("اترك الكلمة المخصصة فارغة لتوليد رموز إنجليزية وأرقام فريدة. ركّز على خانة الإدخال قبل التأكيد.")
     .setView(form)
     .setNegativeButton("إلغاء",null)
     .setPositiveButton("لصق",null)
     .create()
    dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    dialog.setOnShowListener{
     dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
      val fixed=fixedInput.text.toString()
      val alphabet=charsInput.text.toString().toList().distinct()
      val length=(lengthInput.text.toString().toIntOrNull()?:12).coerceIn(1,128)
      if(fixed.isBlank() && alphabet.size<2){
       android.widget.Toast.makeText(this,"أدخل حرفين مختلفين على الأقل",android.widget.Toast.LENGTH_SHORT).show()
       return@setOnClickListener
      }
      val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
      val generated=if(fixed.isNotEmpty()) fixed else {
       val counter=try{
        java.math.BigInteger(prefs.getString("uniqueTokenCounter","0")?: "0").add(java.math.BigInteger.ONE)
       }catch(_:Exception){java.math.BigInteger.ONE}
       val base=java.math.BigInteger.valueOf(alphabet.size.toLong())
       var n=counter
       val suffix=StringBuilder()
       while(n>java.math.BigInteger.ZERO){
        val digit=n.mod(base).toInt()
        suffix.append(alphabet[digit])
        n=n.divide(base)
       }
       val uniqueSuffix=suffix.reverse().toString()
       val random=java.security.SecureRandom()
       val prefix=StringBuilder()
       repeat((length-uniqueSuffix.length).coerceAtLeast(0)){
        prefix.append(alphabet[random.nextInt(alphabet.size)])
       }
       prefs.edit().putString("uniqueTokenCounter",counter.toString()).apply()
       prefix.toString()+uniqueSuffix
      }
      dialog.dismiss()
      h.postDelayed({
       val rootNode=rootInActiveWindow
       var target:AccessibilityNodeInfo?=null
       try{
        target=rootNode?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if(target==null && rootNode!=null)target=findEditableNode(rootNode)
        if(target!=null){
         if(!target.isFocused)target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
         val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
         clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor",generated))
         val pasted=target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
         if(!pasted){
          val args=android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,generated)}
          target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)
         }
         statusLabel?.text="تم تجهيز النص ولصقه"
         android.widget.Toast.makeText(this,"تم لصق النص في خانة الإدخال",android.widget.Toast.LENGTH_SHORT).show()
        }else{
         statusLabel?.text="لم يتم العثور على خانة إدخال"
         android.widget.Toast.makeText(this,"افتح خانة الكتابة أولاً ثم جرّب مرة أخرى",android.widget.Toast.LENGTH_LONG).show()
        }
       }finally{
        target?.recycle()
        rootNode?.recycle()
       }
      },350L)
     }
    }
    dialog.show()
   })
  ))

  addTileRow(listOf(
   Triple("♀","لصق اسم بنت",{
    addUniqueNameStep(true,false)
   }),
   Triple("♂","لصق اسم ولد",{
    addUniqueNameStep(false,false)
   }),
   Triple("⇄","استبدال الاسم",{
    val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
     .setTitle("استبدال الاسم")
     .setItems(arrayOf("استبدال باسم بنت","استبدال باسم ولد")){_,which->addUniqueNameStep(which==0,true)}
     .setNegativeButton("إلغاء",null).create()
    dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    dialog.show()
   })
  ))
  addTileRow(listOf(
   Triple("▤","كلمات محفوظة للصق",{
    val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    fun loadPhrases():org.json.JSONArray = try{org.json.JSONArray(prefs.getString("savedClipboardPhrases","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    fun pastePhrase(value:String){
      // Record the exact selected clipboard phrase as its own path step.
      savePasteStep(value,"لصق كلمة محفوظة: "+value.take(32))
     val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
     clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor",value))
     h.postDelayed({
      val rootNode=rootInActiveWindow
      var target:AccessibilityNodeInfo?=null
      try{
       target=rootNode?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
       if(target==null && rootNode!=null)target=findEditableNode(rootNode)
       if(target!=null){
        if(!target.isFocused)target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val pasted=target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if(!pasted){
         val args=android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}
         target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)
        }
        statusLabel?.text="تم لصق الكلمة المحفوظة"
        android.widget.Toast.makeText(this,"تم اللصق",android.widget.Toast.LENGTH_SHORT).show()
       }else android.widget.Toast.makeText(this,"افتح خانة الكتابة أولاً ثم اختر الكلمة",android.widget.Toast.LENGTH_LONG).show()
      }finally{target?.recycle();rootNode?.recycle()}
     },300L)
    }
    fun showPhraseList(){
     val phrases=loadPhrases()
     val labels=ArrayList<String>()
     for(i in 0 until phrases.length())labels.add(phrases.optString(i).take(42))
     val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
      .setTitle("الكلمات المحفوظة")
      .setItems(labels.toTypedArray()){_,which->pastePhrase(phrases.optString(which))}
      .setPositiveButton("＋ إضافة كلمة",null)
      .setNegativeButton("إغلاق",null).create()
     dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
     dialog.setOnShowListener{
      dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
       val field=android.widget.EditText(this).apply{
        hint="اكتب الكلمة أو النص الذي تريد حفظه"
        setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY);minLines=2;maxLines=5
       }
       val addDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("حفظ كلمة جديدة").setView(field)
        .setNegativeButton("إلغاء",null).setPositiveButton("حفظ",null).create()
       addDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
       addDialog.setOnShowListener{
        addDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
         val value=field.text.toString().trim()
         if(value.isEmpty())android.widget.Toast.makeText(this,"اكتب نصاً أولاً",android.widget.Toast.LENGTH_SHORT).show()
         else{
          val updated=loadPhrases()
          if((0 until updated.length()).any{updated.optString(it)==value})android.widget.Toast.makeText(this,"هذه الكلمة محفوظة بالفعل",android.widget.Toast.LENGTH_SHORT).show()
          else{
           updated.put(value);prefs.edit().putString("savedClipboardPhrases",updated.toString()).apply()
           addDialog.dismiss();dialog.dismiss()
           android.widget.Toast.makeText(this,"تم حفظ النص",android.widget.Toast.LENGTH_SHORT).show()
           h.postDelayed({showPhraseList()},250L)
          }
         }
        }
       }
       addDialog.show()
      }
     }
     dialog.show()
    }
    showPhraseList()
   })
  ))
  addTileRow(listOf(
   Triple("⟲","بدء مسار جديد",{
     aiLearningMode=true
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
      .putString("steps","[]").putInt("stepCount",0).remove("activeSavedPath").remove("activeRouteIdentity").putInt("replaceStepIndex",-1).putInt("insertStepIndex",-1).remove("replaceSavedPath").putInt("pendingAirplaneStepIndex",-1).putBoolean("learning_active",true).putBoolean("path_capture_active",true).apply()
    statusLabel?.text="مسار جديد"
    android.widget.Toast.makeText(this,"بدأ مسار تعلم جديد",android.widget.Toast.LENGTH_SHORT).show()
   })
  ))
  addTileRow(listOf(
   Triple("▤","اختيار مسار محفوظ",{
    val prefs=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
    val all=try{org.json.JSONObject(prefs.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val repeatCounts=try{org.json.JSONObject(prefs.getString("pathRepeatCounts","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val names=ArrayList<String>();val keys=all.keys();while(keys.hasNext())names.add(keys.next());names.sort()
    if(names.isEmpty()){
     android.widget.Toast.makeText(this,"لا توجد مسارات محفوظة",android.widget.Toast.LENGTH_SHORT).show()
    }else{
     val chooser=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
      .setTitle("اختر مسارًا محفوظًا")
      .setItems(names.toTypedArray()){_,which->
       val name=names[which]
       val selected=all.optJSONArray(name)?:org.json.JSONArray()
       val pathCycles=repeatCounts.optInt(name,getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getInt("repeatCount",1)).coerceIn(1,100000)
       val actions=arrayOf("تحميل وتشغيل المسار","تحميل فقط","تغيير عدد التكرار","حذف هذا المسار")
       val actionDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
        .setTitle(name+" — "+selected.length()+" خطوة — "+pathCycles+" تكرار")
        .setItems(actions){_,action->
         when(action){
          0,1->{
           getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putString("steps",selected.toString()).putInt("stepCount",selected.length()).putString("activeSavedPath",name).putInt("repeatCount",pathCycles).apply()
           if(action==0)executeAiPlan(selected.toString(),pathCycles) else android.widget.Toast.makeText(this,"تم تحميل المسار: "+name+" — "+pathCycles+" تكرار",android.widget.Toast.LENGTH_SHORT).show()
          }
          2->{
           val countInput=android.widget.EditText(this).apply{setText(pathCycles.toString());inputType=android.text.InputType.TYPE_CLASS_NUMBER;setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY);selectAll()}
           val countDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("عدد تكرار المسار: "+name).setMessage("احفظ عددًا مستقلًا لهذا المسار من 1 إلى 100000.").setView(countInput).setNegativeButton("إلغاء",null).setPositiveButton("حفظ",null).create()
           countDialog.setOnShowListener{countDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val count=countInput.text.toString().toIntOrNull()
            if(count==null||count !in 1..100000){android.widget.Toast.makeText(this,"أدخل عددًا من 1 إلى 100000",android.widget.Toast.LENGTH_SHORT).show();return@setOnClickListener}
            repeatCounts.put(name,count);prefs.edit().putString("pathRepeatCounts",repeatCounts.toString()).apply();countDialog.dismiss()
            android.widget.Toast.makeText(this,"تم حفظ "+count+" تكرار للمسار "+name,android.widget.Toast.LENGTH_SHORT).show()
           }}
           countDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);countDialog.show()
          }
          3->{
           val deleteDialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("تأكيد حذف المسار").setMessage("حذف المسار «"+name+"» نهائيًا؟").setNegativeButton("إلغاء",null).setPositiveButton("حذف",null).create()
           deleteDialog.setOnShowListener{deleteDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val latest=try{org.json.JSONObject(prefs.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
            val latestRepeats=try{org.json.JSONObject(prefs.getString("pathRepeatCounts","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
            latest.remove(name);latestRepeats.remove(name);prefs.edit().putString("paths",latest.toString()).putString("pathRepeatCounts",latestRepeats.toString()).apply()
            val learning=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
            if(learning.getString("activeSavedPath","")==name)learning.edit().remove("activeSavedPath").putString("steps","[]").putInt("stepCount",0).apply()
            deleteDialog.dismiss();android.widget.Toast.makeText(this,"تم حذف المسار "+name,android.widget.Toast.LENGTH_SHORT).show()
           }}
           deleteDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);deleteDialog.show()
          }
         }
        }.setNegativeButton("رجوع",null).create()
       actionDialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);actionDialog.show()
      }.setNegativeButton("إغلاق",null).create()
     chooser.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);chooser.show()
    }
   })
  ))
  fun saveAndRunSystemAction(type:String,label:String,globalAction:Int){
   stopAiTapSelection()
   setFloatingMenuVisible(false)
   // Navigation actions are steps/controls, not a request to cancel the active route.
   // In particular, Android Recents must not terminate playback before a following
   // "Close all" step can run.
   saveLearnedSystemAction(type,label)
   if(type=="airplane_settings"){
    try{startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
    catch(_:Exception){
     try{startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
     catch(_:Exception){android.widget.Toast.makeText(this,"تعذر فتح إعدادات وضع الطيران",android.widget.Toast.LENGTH_SHORT).show()}
    }
    return
   }
   val ok=performGlobalAction(globalAction)
   if(!ok)android.widget.Toast.makeText(this,"تعذر تنفيذ الأمر: "+label,android.widget.Toast.LENGTH_SHORT).show()
   if(type=="recents"){
    // Android 12 may detach or cover accessibility overlays while opening Overview.
    // Reattach the compact floating control after the system transition without
    // changing the current route state or interfering with the next recorded step.
    h.postDelayed({
     if(floatingOverlayRequested && temporarilyRemovedFloatingOverlay==null &&
        !aiGestureDispatchInProgress){
      try{
       bubble?.let{overlayManager?.removeViewImmediate(it)}
      }catch(_:Exception){}
      bubble=null
      showControlPanel()
     }
    },850L)
   }
  }
  addTileRow(listOf(
   Triple("✦","أوامر المساعد الذكي",{
    setFloatingMenuVisible(false)
    try{
     startActivity(Intent(this,ClickNoorChatActivity::class.java)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      .putExtra("openCommandButtons",true))
    }catch(_:Exception){
     android.widget.Toast.makeText(this,"تعذر فتح أزرار أوامر المساعد",android.widget.Toast.LENGTH_SHORT).show()
    }
   })
  ))
  // Navigation keys stay together as three independent, primary system actions.
  // LTR grid order is reversed so Back is on the right, Home in the middle, Recents on the left.
  addTileRow(listOf(
   Triple("▣","التطبيقات الأخيرة",{
    saveAndRunSystemAction("recents","التطبيقات الأخيرة",GLOBAL_ACTION_RECENTS)
   }),
   Triple("⌂","الرئيسية",{
    saveAndRunSystemAction("home","الرئيسية",GLOBAL_ACTION_HOME)
   }),
   Triple("‹","رجوع",{
    saveAndRunSystemAction("back","رجوع",GLOBAL_ACTION_BACK)
   })
  ))
  addTileRow(listOf(
   Triple("▾","الإشعارات",{
    saveAndRunSystemAction("notifications","الإشعارات",GLOBAL_ACTION_NOTIFICATIONS)
   }),
   Triple("✈","وضع الطيران",{
    saveAndRunSystemAction("airplane_settings","وضع الطيران",-1)
   }),
   Triple("📱","فتح التطبيق",{
    setFloatingMenuVisible(false)
    val launch=packageManager.getLaunchIntentForPackage(packageName)
    if(launch!=null){launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP);startActivity(launch)}
    else android.widget.Toast.makeText(this,"تعذر فتح ClickNoor",android.widget.Toast.LENGTH_SHORT).show()
   })
  ))
  addTileRow(listOf(
   Triple("−","تصغير الأزرار",{resizeFloatingMenu(-1)}),
   Triple("+","تكبير الأزرار",{resizeFloatingMenu(1)})
  ))
  var downX=0f;var downY=0f;var startX=0;var startY=0;var dragged=false
  bubbleButton.setOnTouchListener{_,e->when(e.actionMasked){
   MotionEvent.ACTION_DOWN->{downX=e.rawX;downY=e.rawY;startX=params.x;startY=params.y;dragged=false;true}
   MotionEvent.ACTION_MOVE->{
    val dx=e.rawX-downX;val dy=e.rawY-downY
    if(kotlin.math.abs(dx)>dp(4)||kotlin.math.abs(dy)>dp(4))dragged=true
    if(dragged){params.x=(startX-dx).toInt().coerceAtLeast(0);params.y=(startY+dy).toInt().coerceAtLeast(0);try{wm.updateViewLayout(root,params)}catch(_:Exception){}}
    true
   }
   MotionEvent.ACTION_UP->{
    if(!dragged){
     if(menuMinimized){
      expandFloatingMenuFromSquare()
     }else{
      val opening=menu.visibility!=View.VISIBLE
      setFloatingMenuVisible(opening)
      menu.scaleX=1f;menu.scaleY=1f
      bubbleButton.layoutParams=if(opening)LinearLayout.LayoutParams(dp(30),dp(30)) else LinearLayout.LayoutParams(dp(18),dp(38))
      bubbleButton.text=if(opening)"✦" else "＋"
      bubbleButton.textSize=16f
      bubbleButton.contentDescription=if(opening)"فتح قائمة ClickNoor AI" else "المس لفتح قائمة ClickNoor"
     }
    }
    true
   }
      else->true
  }}
  // اجمع أدوات الخطوات والتحكم، واجمع خيارات فتح المسار/البدء من خطوة.
  val addNames=setOf(
   "استبدال خطوة برقم","تسجيل الخطوة التالية","تسجيل نقرة مطولة","خطوة سحب يدوي",
   "إضافة خطوة لصق من الكلمات المحفوظة أو عشوائي","إعداد تمرير للمسار",
   "إضافة تخطي داخل المسار","إضافة نقرات متعددة للمسار",
   "توليد ولصق نص عشوائي أو مخصص","كلمات محفوظة للصق","بدء مسار جديد",
   "لصق اسم بنت","لصق اسم ولد","استبدال الاسم"
  )
  val runNames=setOf("تشغيل/إيقاف رصد الخطوة التالية")
  val directRunItems=pendingTiles.filter{it.second in setOf("تشغيل آخر خطوة","تشغيل المسار بالكامل")}
  val addItems=pendingTiles.filter{it.second in addNames}
  val runItems=pendingTiles.filter{it.second in runNames}
  val pathNames=setOf("اختيار مسار محفوظ","تشغيل من الخطوة الحالية","تشغيل من التكرار رقم")
  val pathItems=pendingTiles.filter{it.second in pathNames}
  val grouped=pendingTiles.filterNot{it.second in addNames || it.second in runNames ||
   it.second in pathNames || it.second in directRunItems.map{item->item.second}.toSet()}
  val pauseItems=grouped.filter{it.second in setOf("استوب / إيقاف مؤقت واستئناف","إيقاف مؤقت / استئناف المسار","إيقاف المسار","إيقاف التنفيذ")}
  var floatingOrderNames:List<String> = emptyList()
  val orderPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val savedStepOrder=try{org.json.JSONArray(orderPrefs.getString("stepControlOrder","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val stepOrder=(0 until savedStepOrder.length()).map{savedStepOrder.optString(it)}
  val stepControlChildren=(addItems+runItems).sortedBy{val p=stepOrder.indexOf(it.second);if(p<0)Int.MAX_VALUE else p}
  val stepControlItems=ArrayList<Triple<String,String,()->Unit>>().apply{
   addAll(stepControlChildren)
   add(Triple("↕","ترتيب الأزرار",{
    showFloatingOrderSectionsDialog(floatingOrderNames,stepControlChildren.map{it.second})
   }))
  }
  val stepControlButton=Triple("☷","الخطوات والتحكم",{
   showFloatingTileChooser("الخطوات والتحكم",stepControlItems)
  })
  val openPathButton=Triple("↪","فتح من خطوة أو مسار",{
   showFloatingTileChooser("فتح من هذه الخطوة أو اختيار مسار",pathItems)
  })
  val navNames=setOf("التطبيقات الأخيرة","الرئيسية","رجوع")
  val systemNames=setOf("الإشعارات","وضع الطيران","فتح التطبيق","حماية IP وإعداد VPN")
  val nav=grouped.filter{it.second in navNames}
  val system=grouped.filter{it.second in systemNames}
  val assistantItem=pendingTiles.firstOrNull{it.second=="أوامر المساعد الذكي"}
  val savedOrder=try{org.json.JSONArray(orderPrefs.getString("floatingTileOrder","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val order=(0 until savedOrder.length()).map{savedOrder.optString(it)}
  val otherGrouped=grouped.filterNot{it.second in navNames || it.second in systemNames ||
   it.second in pauseItems.map{item->item.second}.toSet() ||
   it.second=="أوامر المساعد الذكي" ||
   it.second in setOf("تصغير الأزرار","تكبير الأزرار","ترتيب الأزرار يدويًا")}
  val resizeItems=grouped.filter{it.second in setOf("تصغير الأزرار","تكبير الأزرار")}
  val displayItems=ArrayList<Triple<String,String,()->Unit>>()
  // Required order: step/control chooser first, path/step chooser second,
  // then direct run actions, remaining controls, and system actions last.
  val movableItems=ArrayList<Triple<String,String,()->Unit>>().apply{
   add(stepControlButton);add(openPathButton);addAll(directRunItems);addAll(pauseItems)
   assistantItem?.let{add(it)};addAll(resizeItems);addAll(otherGrouped)
  }
  floatingOrderNames=movableItems.map{it.second}
  val orderedMovable=movableItems.sortedBy{val p=order.indexOf(it.second);if(p<0)Int.MAX_VALUE else p}
  displayItems.addAll(orderedMovable)
  // System actions follow the other controls; navigation gets its own row
  // so the three keys can never split across a four-column row boundary.
  displayItems.addAll(system)
  displayItems.chunked(3).forEach{renderTileRow(it)}
  if(nav.isNotEmpty())renderTileRow(nav)
  try{wm.addView(root,params);bubble=root}catch(_:Exception){}
 }
   private fun showFloatingTileChooser(title:String,items:List<Triple<String,String,()->Unit>>){
    if(items.isEmpty()){
     android.widget.Toast.makeText(this,"لا توجد أوامر متاحة في هذه المجموعة",android.widget.Toast.LENGTH_SHORT).show()
     return
    }
    val labels=items.map{it.second}.toTypedArray()
    val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
     .setTitle(title)
     .setItems(labels){d,which->
      d.dismiss()
      items.getOrNull(which)?.third?.invoke()
     }
     .setNegativeButton("إغلاق",null)
     .create()
    dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
    dialog.show()
   }
   private fun resizeFloatingMenu(delta:Int){
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val old=prefs.getInt("floatingTileSize",46).coerceIn(24,120)
   val newSize=(old+delta*6).coerceIn(24,120)
   prefs.edit().putInt("floatingTileSize",newSize).apply()

   // Resize the existing buttons in place; rebuilding the overlay would hide the menu.
   val menu=activeFloatingMenu
   // ابحث عن شبكة الأزرار بالوسم بدل الاعتماد على رقم ترتيبها داخل القائمة.
   // هذا يمنع إعادة إنشاء النافذة (واختفاء القائمة) عند تغيير الحجم.
   val tileGrid=(menu as? ViewGroup)?.findViewWithTag<LinearLayout>("clicknoor_floating_tile_grid")
   if(tileGrid==null){
    android.widget.Toast.makeText(this,"تعذر العثور على أزرار القائمة لتغيير حجمها",android.widget.Toast.LENGTH_SHORT).show()
    return
   }
   val wasMenuVisible=menu.visibility==View.VISIBLE
   for(rowIndex in 0 until tileGrid.childCount){
    val row=tileGrid.getChildAt(rowIndex) as? LinearLayout ?: continue
    for(tileIndex in 0 until row.childCount){
     val tile=row.getChildAt(tileIndex)
     val params=tile.layoutParams as? LinearLayout.LayoutParams ?: continue
     params.width=dp(newSize)
     params.height=dp(newSize)
     tile.layoutParams=params
     val glyph=(tile as? ViewGroup)?.getChildAt(0) as? TextView
     glyph?.textSize=(newSize*0.62f).coerceIn(14f,42f)
    }
   }
   val menuParams=menu.layoutParams as? LinearLayout.LayoutParams
   menuParams?.width=dp(newSize*3+8)
   if(menuParams!=null)menu.layoutParams=menuParams
   tileGrid.requestLayout()
   menu.requestLayout()
   // احتفظ بحالة ظهور القائمة كما هي، ولا تعِد بناء الـ overlay عند التصغير أو التكبير.
   menu.visibility=if(wasMenuVisible)View.VISIBLE else View.GONE
   val root=menu.parent as? View
   root?.requestLayout()
   if(root!=null){
    try{overlayManager?.updateViewLayout(root,overlayParams)}catch(_:Exception){}
   }
  }
  private fun showFloatingOrderSectionsDialog(floatingNames:List<String>,stepNames:List<String>){
   val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
    .setTitle("ترتيب الأزرار")
    .setItems(arrayOf("ترتيب القائمة العائمة","ترتيب الخطوات والتحكم")){_,which->
     if(which==0)showFloatingOrderEditor(floatingNames,"floatingTileOrder","ترتيب القائمة العائمة")
     else showFloatingOrderEditor(stepNames,"stepControlOrder","ترتيب الخطوات والتحكم")
    }
    .setNegativeButton("إغلاق",null).create()
   dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
   dialog.show()
   dialog.window?.setBackgroundDrawable(floatingMenuBackground("floating_dialogs"))
  }
  private fun showFloatingOrderEditor(names:List<String>,prefKey:String="floatingTileOrder",title:String="ترتيب الأزرار يدويًا"){
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val saved=try{org.json.JSONArray(prefs.getString(prefKey,"[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
   val order=ArrayList<String>()
   for(i in 0 until saved.length()){val n=saved.optString(i);if(n in names&&!order.contains(n))order.add(n)}
   names.forEach{if(!order.contains(it))order.add(it)}
   if(order.isEmpty()){
    android.widget.Toast.makeText(this,"لا توجد أزرار متاحة لإعادة الترتيب",android.widget.Toast.LENGTH_SHORT).show()
    return
   }
   var selected=0
   val labels=ArrayList<String>()
   fun refresh(){labels.clear();order.forEachIndexed{i,n->labels.add((i+1).toString()+". "+n)}}
   refresh()
   val list=android.widget.ListView(this).apply{choiceMode=android.widget.ListView.CHOICE_MODE_SINGLE;divider=android.graphics.drawable.ColorDrawable(Color.argb(70,255,255,255));dividerHeight=dp(1);setBackgroundColor(Color.TRANSPARENT)}
   val adapter=object:android.widget.ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,labels){
    override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View{
     val row=(convertView as? TextView)?:TextView(this@ClickAccessibilityService).apply{gravity=Gravity.CENTER_VERTICAL or Gravity.END;setPadding(dp(14),dp(12),dp(14),dp(12));textSize=16f}
     row.text=getItem(position);row.setTextColor(Color.WHITE)
     row.setBackgroundColor(if(position==selected)Color.argb(105,50,170,190) else Color.TRANSPARENT)
     return row
    }
   }
   list.adapter=adapter
   list.setOnItemClickListener{_,_,p,_->selected=p;list.setItemChecked(p,true);adapter.notifyDataSetChanged()}
   val d=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle(title).setView(list).setPositiveButton("↑",null).setNeutralButton("↓",null).setNegativeButton("حفظ",null).create()
   d.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
   d.setOnShowListener{
    d.getButton(-1).setOnClickListener{if(selected>0){val v=order.removeAt(selected);order.add(selected-1,v);selected--;refresh();adapter.notifyDataSetChanged();list.setItemChecked(selected,true)}}
    d.getButton(-3).setOnClickListener{if(selected<order.lastIndex){val v=order.removeAt(selected);order.add(selected+1,v);selected++;refresh();adapter.notifyDataSetChanged();list.setItemChecked(selected,true)}}
    d.getButton(-2).setOnClickListener{val j=org.json.JSONArray();order.forEach{j.put(it)};prefs.edit().putString(prefKey,j.toString()).apply();d.dismiss();showControlPanel()}
   }
   d.show()
   d.window?.setBackgroundDrawable(floatingMenuBackground("floating_dialogs"))
  }
 private fun commitPathStep(step:org.json.JSONObject, steps:org.json.JSONArray?=null):Int {
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
  val all=try{org.json.JSONObject(library.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  var list=steps?:try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val replaceIndex=prefs.getInt("replaceStepIndex",-1)
  val insertIndex=prefs.getInt("insertStepIndex",-1)
  val replacing=replaceIndex>=0
  val inserting=!replacing && insertIndex>=0
  val explicitEdit=replacing || inserting
  // A replacement/insertion may target only the path explicitly captured by its editor.
  // Ordinary recording must never inherit a stale replaceSavedPath (for example a VPN path).
  var savedPath=if(explicitEdit)
   prefs.getString("replaceSavedPath",null)?.takeIf{it.isNotBlank()}
    ?:prefs.getString("activeSavedPath",null)?.takeIf{it.isNotBlank()}
  else prefs.getString("activeSavedPath",null)?.takeIf{it.isNotBlank()}
  if(savedPath!=null && !explicitEdit){
   val persisted=all.optJSONArray(savedPath)
   if(persisted!=null){
    // Do not replace a non-empty live draft with an empty or unrelated saved route.
    val liveIds=HashSet<Long>()
    for(i in 0 until list.length()) list.optJSONObject(i)?.optLong("recordedAt",0L)?.takeIf{it>0L}?.let{liveIds.add(it)}
    var sharesIdentity=false
    for(i in 0 until persisted.length()){
     val stamp=persisted.optJSONObject(i)?.optLong("recordedAt",0L)?:0L
     if(stamp>0L && liveIds.contains(stamp)){sharesIdentity=true;break}
    }
    if(list.length()>0 && persisted.length()==0){
     savedPath=null
    }else if(list.length()>0 && persisted.length()>0 && !sharesIdentity){
     // The active name belongs to another route/session. Detach instead of overwriting it.
     savedPath=null
    }else if(persisted.length()>=list.length()){
     list=org.json.JSONArray(persisted.toString())
    }
   }else{
    savedPath=null
   }
  }
  val validReplace=replacing && replaceIndex in 0 until list.length()
  val validInsert=inserting && insertIndex in 0..list.length()
  if((replacing && !validReplace) || (inserting && !validInsert)){
   android.util.Log.w("ClickNoor","Rejected stale route edit index; preserving active route")
   return 0
  }
  val finalIndex=when{
   validReplace->{list.put(replaceIndex,step);replaceIndex}
   validInsert->{
    val updated=org.json.JSONArray()
    for(i in 0..list.length()){
     if(i==insertIndex)updated.put(step)
     if(i<list.length())updated.put(list.get(i))
    }
    list=updated
    insertIndex
   }
   else->{list.put(step);list.length()-1}
  }
  val pathName=savedPath?:run {
   var candidate="مسار ClickNoor";var suffix=2
   while(all.has(candidate)){candidate="مسار ClickNoor "+suffix;suffix++}
   candidate
  }
  all.put(pathName,list)
  val pathRepeatCounts=try{org.json.JSONObject(library.getString("pathRepeatCounts","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  if(!pathRepeatCounts.has(pathName))pathRepeatCounts.put(pathName,prefs.getInt("repeatCount",1).coerceIn(1,100000))
  library.edit().putString("paths",all.toString()).putString("pathRepeatCounts",pathRepeatCounts.toString()).apply()
  prefs.edit().putString("steps",list.toString()).putInt("stepCount",list.length())
   .putString("activeSavedPath",pathName).putInt("replaceStepIndex",-1).putInt("insertStepIndex",-1)
   .remove("replaceSavedPath").putBoolean("pendingReplacement",false)
   .putBoolean("pendingManualSwipe",false).apply()
  return finalIndex+1
 }
 private fun requestVisualCapturePermission(resumeIntent:Intent){
  visualPermissionPromptPending=false
  statusLabel?.text="التعرف بالصور متوقف — البحث باسم العنصر ونصه وإحداثياته"
  val steps=aiActiveSteps
  val index=aiCurrentStepIndex
  val step=steps?.optJSONObject(index)
  if(steps!=null && step!=null){
   step.remove("visualReferencePath")
   step.put("monitor",true).put("coordinateOnly",false)
   persistAiLearningSteps(steps)
   waitForAiTapTarget(steps,index,step,step.optString("targetLabel").ifBlank{step.optString("text")})
  }
 }
 private fun onVisualCapturePermissionFlowFinished(){
  visualPermissionPromptPending=false
 }
 private fun persistAiLearningSteps(steps:org.json.JSONArray){
  val runtimeVpnCopy=aiPlanRunning && (0 until steps.length()).any{index->
   val item=steps.optJSONObject(index)?:return@any false
   item.optBoolean("_vpnExecutionCopy",false)||item.optBoolean("vpnNavigationExpanded",false)||
    item.optBoolean("vpnNavigationReplayClone",false)||item.optBoolean("_vpnOpenGeneratedCheck",false)
  }
  val persistable:org.json.JSONArray
  if(runtimeVpnCopy){
   val baseline=aiRunEditableRouteSnapshot
   if(baseline==null){android.util.Log.w("ClickNoor","Skipped saving expanded VPN execution copy without original route snapshot");return}
   persistable=org.json.JSONArray(baseline.toString())
   for(index in 0 until steps.length()){
    val runtime=steps.optJSONObject(index)?:continue
    if(runtime.optBoolean("vpnNavigationReplayClone",false)||runtime.optBoolean("_vpnOpenGeneratedCheck",false)||runtime.optBoolean("_vpnSkippedByPreflight",false))continue
    val sourceIndex=runtime.optInt("_referenceSourceIndex",-1)
    if(sourceIndex !in 0 until persistable.length())continue
    val original=persistable.optJSONObject(sourceIndex)?:continue
    val clean=org.json.JSONObject(runtime.toString())
    listOf("_referenceSourceIndex","_vpnExecutionCopy","vpnNavigationExpanded","vpnNavigationReplayClone",
     "_vpnOpenGeneratedCheck","_vpnOpenCheckAfterType","_vpnOpenCheckAfterName","_vpnOpenCheckAfterSourceIndex",
     "_vpnSkippedByPreflight","_vpnTestUnitBoundary","_vpnTestUnitName","_vpnTestUnitCountry","_vpnTestUnitKey",
     "_vpnOpenVerificationPending","_vpnExpectedPackage","_vpnWasConnectedBeforeTap","_vpnRuntimeOpenTemplate",
     "_repeatDoneRuntime","_repeatCheckedAtNextIndex").forEach{clean.remove(it)}
    val runtimeKeys=ArrayList<String>();val iterator=clean.keys()
    while(iterator.hasNext())runtimeKeys.add(iterator.next())
    for(key in runtimeKeys)if(key.startsWith("vpn",true)||key.startsWith("_vpn",true)){
     if(original.has(key))clean.put(key,original.get(key))else clean.remove(key)
    }
    if(original.has("enabled"))clean.put("enabled",original.get("enabled"))else clean.remove("enabled")
    persistable.put(sourceIndex,clean)
   }
  }else persistable=steps
  for(ownerIndex in 0 until persistable.length()){
   val owner=persistable.optJSONObject(ownerIndex)?:continue
   for((key,kind) in listOf("fallbackSteps" to "missing_target_fallback","searchBranchFound" to "search_found","searchBranchMissing" to "search_missing")){
    val branch=owner.optJSONArray(key)?:continue
    for(branchIndex in 0 until branch.length()){
     val extra=branch.optJSONObject(branchIndex)?:continue
     extra.put("_isAdditionalStep",true).put("_stepRole","additional")
      .put("_additionalStepKind",kind).put("_additionalStepOwnerIndex",ownerIndex)
      .put("_additionalStepOrder",branchIndex);branch.put(branchIndex,extra)
    }
    owner.put(key,branch)
   }
   if(!owner.optBoolean("_isAdditionalStep",false))owner.put("_isAdditionalStep",false).put("_stepRole","primary")
   persistable.put(ownerIndex,owner)
  }
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val snapshot=persistable.toString()
  val activePath=prefs.getString("activeSavedPath","").orEmpty()
  val savedPath=if(runtimeVpnCopy)aiRunEditableRouteName.ifBlank{activePath}else activePath
  val updateEditorSnapshot=!runtimeVpnCopy||savedPath.isBlank()||savedPath==activePath
  val editor=prefs.edit()
  if(updateEditorSnapshot)editor.putString("steps",snapshot).putInt("stepCount",persistable.length())
   .putString("lastAutoSavedRouteSnapshot",snapshot).putLong("lastAutoSavedRouteAt",System.currentTimeMillis())
  editor.apply()
  if(savedPath.isNotBlank()){
   val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
   val all=try{org.json.JSONObject(library.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   all.put(savedPath,persistable);library.edit().putString("paths",all.toString()).apply()
  }
  if(runtimeVpnCopy)aiRunEditableRouteSnapshot=org.json.JSONArray(persistable.toString())
 }
 private fun attachAiVisualCaptureToStep(stepIndex:Int,eventId:String){
  if(stepIndex<0 || eventId.isBlank())return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val step=steps.optJSONObject(stepIndex)?:return
  step.put("visualCaptureId",eventId)
  val pending=try{org.json.JSONObject(prefs.getString("pendingAiVisualPaths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val readyPath=pending.optString(eventId,"")
  if(readyPath.isNotBlank()){
   step.put("visualReferencePath",readyPath).put("visualReferenceVersion",1)
   pending.remove(eventId)
   prefs.edit().putString("pendingAiVisualPaths",pending.toString()).apply()
  }
  persistAiLearningSteps(steps)
 }
 private fun updateAiStepVisualReference(eventId:String,path:String){
  if(eventId.isBlank() || path.isBlank())return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  var found=false
  for(index in 0 until steps.length()){
   val step=steps.optJSONObject(index)?:continue
   if(step.optString("visualCaptureId")==eventId){
    step.put("visualReferencePath",path).put("visualReferenceVersion",1)
    step.remove("visualCaptureId")
    found=true
    break
   }
  }
  if(found){
   persistAiLearningSteps(steps)
  }else{
   // Capture can finish before the gesture callback commits the route step.
   val pending=try{org.json.JSONObject(prefs.getString("pendingAiVisualPaths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   pending.put(eventId,path)
   prefs.edit().putString("pendingAiVisualPaths",pending.toString()).apply()
  }
 }
 private fun consumeNextStepMonitor():Boolean{
  // Monitoring remains in the selected state until the user toggles it again.
  return getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getBoolean("monitorNextStep",true)
 }
 private fun saveSkipRangeStep(startStep:Int,count:Int){
  val saved=commitPathStep(org.json.JSONObject().put("type","skip_range").put("skipStartStep",startStep).put("skipCount",count).put("text","تخطي من الخطوة "+startStep+" عدد "+count+" خطوة").put("monitor",false).put("recordedAt",System.currentTimeMillis()))
  statusLabel?.text="تم حفظ تعليمة التخطي في الخطوة "+saved
 }
 private fun builtInArabicNames(female:Boolean):List<String>{
  val base=if(female) listOf(
   "مريم","فاطمة","عائشة","خديجة","زينب","رقية","أسماء","حفصة","سارة","نور","ملك","ملاك","جنى","جنة","آية","هدى","سلمى","ليلى","لارا","لينا","مي","منة","منار","يارا","ياسمين","بسملة","روان","رنا","ريم","ريهام","رحمة","رؤى","رغد","رهف","رانيا","راندا","دينا","داليا","دعاء","درة","شهد","شروق","شيماء","شيرين","صفاء","سما","سماح","سندس","سهر","سيرين","تالا","تقى","تمارا","تسنيم","جوري","جوليا","جهاد","حبيبة","حنين","حور","حوراء","خلود","دانية","دارين","رزان","زينة","سجى","سدرة","سلاف","سلمى","سمايا","سناء","سوزان","سيرين","ضحى","طيبة","عبير","علا","غادة","فرح","فيروز","كارما","كريمة","لارين","لوجين","لورا","لمى","لمياء","ليان","ليانة","مادلين","ماريا","ماسة","مايا","مروة","مها","ميار","ميرال","نادين","نانسي","ناريمان","نرمين","نسمة","نهى","هالة","هبة","هنا","هند","وعد","وجدان","وردة","يارين","يسرا","إيمان","إسراء","إلهام","ابتسام","أروى","أمل","أميرة","أنغام","إنجي","بسنت","بسمة","بيسان","بيان","تغريد","جمانة","جميلة","حلا","حياة","داليا","رانيم","روان","زهراء","سارة","سيرين","شذى","شهد","صبا","عهد","غزل","فريدة","قمر","كندة","لانا","لورا","ليلى","ميرا","ناديا","نوران","هيا"
  ) else listOf(
   "محمد","أحمد","محمود","مصطفى","إبراهيم","يوسف","عمر","علي","حسن","حسين","عبدالله","عبدالرحمن","عبدالعزيز","عبدالملك","عبداللطيف","عبدالحميد","عبدالفتاح","عبدالمجيد","عبدالرؤوف","عبدالسلام","عبدالقادر","عبدالوهاب","عبدالحكيم","عبدالغني","عبدالمنعم","عبدالناصر","عبدالهادي","عبدالباسط","عبدالصمد","عبدالرحيم","عبدالودود","عبدالمؤمن","عبدالحق","عبدالرحمن","خالد","طارق","كريم","عمرو","ياسين","آدم","نوح","إياد","زياد","ريان","سليم","سيف","فارس","مالك","مازن","حمزة","أنس","بلال","باسم","باسل","تامر","تميم","جمال","جلال","حاتم","حازم","حسام","رامي","رائد","رامز","رضا","سامي","سامح","شادي","شريف","صالح","طارق","عادل","عاصم","عباس","عثمان","عمر","عماد","غيث","فادي","فؤاد","قاسم","لؤي","مجدي","مراد","مروان","مسلم","معاذ","منصور","مهند","نادر","ناصر","نبيل","نديم","هادي","هاني","وائل","وليد","يحيى","يونس","أيمن","أكرم","أمير","إسلام","بدر","براء","جابر","جاسر","جواد","حارث","حكيم","خليل","داوود","سراج","سلطان","سليمان","شهاب","صفوان","ضياء","عمار","غسان","فهد","قصي","كنان","ليث","معتز","محمود","مصعب","منذر","موسى","نائل","هشام","همام","يزن","يزيد"
  )
  val femaleSupplement=listOf(
   "آلاء","آمال","آمنة","أثير","أحلام","أروى","أريج","أزهار","أسيل","أفنان","أفراح","ألين","أمجاد","أمينة","أناهيد","أنيسة","إلهام","إيلاف","إيناس","إيناس","ابتهال","ابتهاج","ابتهال","أبرار","أثير","أصالة","أفكار","ألطاف","أماني","أميمة","أميرة","أميمة","أسماء","أسمهان","أشجان","أشرقت","أصايل","أطياب","أفراح","أفكار","أفنان","أميرة","أنفال","أنوار","باهرة","بتول","بثينة","بدور","بدرية","براءة","برلنتي","بريهان","بشرى","بلقيس","بنفسج","بهجة","بهية","بيلا","تالين","تالية","ترانيم","ترف","ثراء","ثريا","جالا","جليلة","جمان","جمانة","جورية","جوهرة","جيهان","جينا","حانية","حسناء","حليمة","حميدة","حنان","حنين","حور","حورية","خنساء","خيرية","دجى","دلال","دنيا","ديمة","ديانا","ديما","ذكرى","ذكية","رابية","راحيل","رافة","راوية","رباب","رتيل","رجاء","رحاب","رحيق","ردينة","رزان","رشا","رضوى","رغداء","رفيدة","رندا","رناد","رنيم","رواء","روان","روضة","روعة","رولا","روميساء","رونق","رؤيا","ريتال","ريتاج","ريما","ريماء","ريماس","ريناد","ريناس","ريهام","زاهية","زكية","زمرد","زهرة","زهور","زها","زين","زينة","ساجدة","سارية","سلافة","سالي","سامية","ساندي","سحر","سديم","سراب","سلاف","سماهر","سمر","سميرة","سميحة","سناء","سها","سهام","سهيلة","سوار","سوسن","سولين","سومية","سيرينا","شادن","شادية","شامة","شامة","شريفة","شفيقة","شمس","شمسية","شوق","شوقية","شهلاء","شهدان","شيماء","صباح","صبا","صفية","صوفيا","ضياء","طاهرة","طيبة","عابدة","عاتكة","عالية","عفاف","عفيفة","عهد","عواطف","عطر","غالية","غدير","غرام","غفران","غنوة","غيداء","فادية","فاتن","فايزة","فجر","فدوى","فريال","فريال","فوز","فوزية","فلك","فلة","فوزية","قوت","كارين","كاميليا","كنزي","كوثر","لارا","لارين","لاري","لبنى","لجين","لورا","لوسي","لوسين","لؤلؤة","ليال","ليلاس","ليلى","ليلى","ليليان","ليليا","لين","لينا","ليندا","مآثر","مادلين","مارلين","مارينا","مارية","ماسة","مايسة","مايا","مجد","مجدولين","محاسن","مروة","مروج","مزن","مزنة","مسك","مشاعل","مضاوي","معتزة","مها","مهرة","مياسة","ميادة","ميار","ميادة","ميثاء","ميس","ميساء","ميسون","ميلا","ميلاء","ميليا","مينا","نادرة","نادية","ناريمان","نازك","ناهد","نائلة","نبيلة","نجاة","نجوى","نجلاء","نداء","ندى","نرمين","نسرين","نسمة","نشوى","نضال","نعمة","نغم","نهال","نهلة","نوال","نور","نوران","نورهان","نوف","نوفة","نهاد","نيفين","هاجر","هادية","هايدي","هالة","هتون","هديل","هدى","هزار","هلا","هناء","هند","هنوف","هيا","هيام","هيفاء","وئام","وعد","وجدان","وداد","وردة","وسام","وسن","وصال","وفاء","ولاء","ياسمين","يارا","يمنى","يمن","يسمين","يُسر","يسرى","يقين","يوليا","يولاند","آسيا","أفروجة","أميرة","إشراق","إكرام","إقبال","إحسان","إخلاص","إشراقة","إكرام","إيمان","إينار","إيما","أروى","أريام","أريانا","أريج","أسمى","ألينور","أميرة النور","بيلسان","تيماء","جنى","جود","جوري","حلا","دارا","داليدا","رؤى","ريانة","سدن","سيراء","شامة","غنى","فاطمة","قمرية","كادي","كنانة","لمار","لميس","لورا","ليانة","ماري","ماريان","ماريا","ماريانا","مليكة","ميرا","ميرنا","ناردين","نيرمين","هيا"
  )
  val first=if(female) listOf("نور","آية","جنة","ملك","مريم","فاطمة","سارة","جنى","حور","رؤى","سما","شهد","ليلى","هنا","رنا","ريم","ياسمين","منة","فرح","زينب","تالا","لارا","ليان","ميرا","رغد","رحمة","شذى","قمر","ملاك","بيان")
   else listOf("محمد","أحمد","محمود","مصطفى","عمر","يوسف","علي","عبد","سيف","نور","ياسين","آدم","حمزة","كريم","مالك","زياد","ريان","أنس","فارس","حسن","حسين","خالد","طارق","إبراهيم","مروان","معاذ","ليث","بدر","سليم","يحيى")
  val second=if(female) listOf("الهدى","الإيمان","الإسلام","الرحمن","الله","الحق","البيان","الضياء","الحياة","الورود","الصفا","الوفا","النجاة","السكينة","الرحمة","الفرح","الضي","القمر","الشمس","الكرم")
   else listOf("الله","الرحمن","الرحيم","العزيز","الكريم","اللطيف","الحميد","المجيد","الفتاح","القادر","السلام","الهادي","المنعم","الرؤوف","الودود","الحكيم","الغني","الباسط","الصمد","الحق")
  val compound=first.flatMap{a->second.map{b->if(!female&&a=="عبد") "عبد$b" else "$a $b"}}
  val extra=if(female) listOf("نورهان","نورسين","نور الهدى","نور الإيمان","آية الله","جنة الخلد","ملكوت","حور العين","فاطمة الزهراء","زينب الكبرى","مريم نور","سارة نور","ليلى نور","جنى الرحمن","رحمة الله","منة الله","عطاء الله","نور الحياة","شمس الضحى","قمر الزمان")
   else listOf("محمد أحمد","محمد علي","محمد محمود","محمد حسن","محمد حسين","محمد إبراهيم","محمد مصطفى","أحمد محمد","أحمد علي","أحمد محمود","أحمد حسن","عبد الله","عبد الرحمن","عبد العزيز","عبد الملك","عبد الكريم","عبد الرحيم","عبد المجيد","عبد الحميد","عبد الفتاح","عبد الغفار","عبد القادر","عبد اللطيف","عبد الوهاب","عبد الحكيم","عبد السلام","عبد الرؤوف","عبد المنعم","عبد الناصر","عبد الهادي")
  return (base+(if(female)femaleSupplement else emptyList())+extra+compound).map{it.trim()}.filter{it.isNotBlank()}.distinct().take(500)
 }
 private fun addUniqueNameStep(female:Boolean,replace:Boolean){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val gender=if(female)"female" else "male"
  val route=prefs.getString("activeSavedPath","").orEmpty().trim().ifBlank{
   prefs.getString("activeRouteIdentity","").orEmpty().ifBlank{
    "draft_"+java.util.UUID.randomUUID().toString().also{prefs.edit().putString("activeRouteIdentity",it).apply()}
   }
  }
  // Store a dynamic name instruction, not a fixed name. Playback chooses one
  // name per route and gender for each new run and reuses it across that run's repeats.
  val step=org.json.JSONObject()
   .put("type","paste")
   .put("pasteMode","random_name")
   .put("nameGender",gender)
   .put("nameRouteKey",route)
   .put("replaceExistingWord",replace)
   .put("text",if(replace) "استبدال باسم ${if(female)"بنت" else "ولد"} عشوائي مع كل تشغيل" else "لصق اسم ${if(female)"بنت" else "ولد"} عشوائي مع كل تشغيل")
   .put("monitor",prefs.getBoolean("monitorNextStep",true))
   .put("recordedAt",System.currentTimeMillis())
  val saved=commitPathStep(step)
  android.widget.Toast.makeText(this,if(replace)"تمت إضافة استبدال الاسم العشوائي لهذا المسار" else "تمت إضافة لصق الاسم العشوائي لهذا المسار",android.widget.Toast.LENGTH_LONG).show()
  statusLabel?.text="تم حفظ خطوة الاسم العشوائي في "+saved
 }
 private fun savePasteStep(value:String,label:String){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  // Keep the selected saved phrase inside the step itself; playback must not
  // depend on whatever happens to be in Android's system clipboard later.
  val saved=commitPathStep(org.json.JSONObject().put("type","paste").put("content",value).put("savedPhrase",value).put("text",label).put("monitor",prefs.getBoolean("monitorNextStep",true)).put("recordedAt",System.currentTimeMillis()),steps)
  statusLabel?.text="تم حفظ خطوة اللصق في "+saved
 }
 private fun saveRandomPasteStep(alphabet:String,length:Int){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  commitPathStep(org.json.JSONObject().put("type","paste").put("pasteMode","random").put("alphabet",alphabet).put("length",length).put("text","لصق نص عشوائي جديد").put("monitor",prefs.getBoolean("monitorNextStep",true)).put("recordedAt",System.currentTimeMillis()),steps)
 }
 private fun saveRandomReplacePasteStep(alphabet:String,length:Int){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  commitPathStep(org.json.JSONObject().put("type","paste").put("replaceExistingWord",true).put("pasteMode","random").put("alphabet",alphabet).put("length",length).put("text","استبدال محتوى الخانة بنص عشوائي").put("monitor",prefs.getBoolean("monitorNextStep",true)).put("recordedAt",System.currentTimeMillis()),steps)
 }
 private fun saveReplacePasteStep(replacement:String){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  commitPathStep(org.json.JSONObject().put("type","paste").put("replaceExistingWord",true).put("content",replacement).put("text","استبدال محتوى خانة الكتابة بالكامل").put("monitor",prefs.getBoolean("monitorNextStep",true)).put("recordedAt",System.currentTimeMillis()),steps)
 }
 private fun savePhoneClipboardReplacePasteStep(){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  commitPathStep(
   org.json.JSONObject()
    .put("type","paste")
    .put("pasteMode","phone_clipboard")
    .put("replaceExistingWord",true)
    .put("text","لصق واستبدال من حافظة الهاتف")
    .put("monitor",prefs.getBoolean("monitorNextStep",true))
    .put("recordedAt",System.currentTimeMillis()),
   steps
  )
  android.widget.Toast.makeText(this,"أُضيفت خطوة استبدال النص بمحتوى حافظة الهاتف وقت التنفيذ",android.widget.Toast.LENGTH_LONG).show()
 }
 private val aiRunGeneratedNames=HashMap<String,String>()
 private fun randomArabicNameForRun(step:org.json.JSONObject):String{
  val gender=step.optString("nameGender","female")
  val route=step.optString("nameRouteKey","default")
  val key=route+":"+gender
  return aiRunGeneratedNames.getOrPut(key){
   val female=gender!="male"
   val pool=builtInArabicNames(female)
   pool[java.security.SecureRandom().nextInt(pool.size)]
  }
 }
 private fun createRandomPasteValue(alphabet:String,length:Int):String{
  val chars=alphabet.toList().distinct().toMutableList()
  java.util.Collections.shuffle(chars,java.security.SecureRandom())
  return chars.take(length.coerceIn(1,chars.size)).joinToString("")
 }
 private fun saveLearnedSystemAction(type:String,label:String){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  if(prefs.getInt("replaceStepIndex",-1)<0 && !aiLearningMode && !prefs.getBoolean("learning_active",false) && !prefs.getBoolean("path_capture_active",false))return
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val monitor=prefs.getBoolean("monitorNextStep",true)
  val saved=commitPathStep(org.json.JSONObject().put("type",type).put("text",label).put("systemAction",true).put("monitor",monitor).put("recordedAt",System.currentTimeMillis()),steps)
  statusLabel?.text="تم حفظ الأمر في الخطوة "+saved
  android.widget.Toast.makeText(this,"تم حفظ الأمر: "+label+" في الخطوة "+saved,android.widget.Toast.LENGTH_SHORT).show()
 }
 override fun onKeyEvent(event:android.view.KeyEvent):Boolean {
  // Observe Back while learning, but return false so Android performs its real Back action.
  if((aiLearningMode || getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("learning_active",false)) && event.action==android.view.KeyEvent.ACTION_UP && event.keyCode==android.view.KeyEvent.KEYCODE_BACK){
   saveLearnedSystemAction("back","رجوع")
  }
  return false
 }
 private fun updateStatus(){
  statusLabel?.text=when{active&&recording->"الحالة: نقر تلقائي + تسجيل";active->"الحالة: قيد التشغيل";recording->"الحالة: جاري التسجيل";else->"الحالة: متوقف"}
 }
 private fun setRelayOverlayTouchEnabled(enabled:Boolean){
  val root=relayWindow?:return
  val wm=relayManager?:return
  val params=relayParams?:return
  params.flags=if(enabled) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
   else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
  try{wm.updateViewLayout(root,params)}catch(_:Exception){}
 }
 private fun hideControlPanel(){floatingOverlayRequested=false;h.removeCallbacks(floatingOverlayWatch);try{bubble?.let{overlayManager?.removeView(it)}}catch(_:Exception){};bubble=null;statusLabel=null;setRelayOverlayTouchEnabled(true)}
 private fun startFromSavedSettings(){
  val p=getSharedPreferences("clicknoor_runtime",MODE_PRIVATE)
  targetImageUri=null
delay=p.getLong("delay",1000L).coerceIn(100,60000);tapDuration=p.getLong("tapDuration",120L).coerceIn(120,1000);maxCycles=p.getInt("cycles",0).coerceIn(0,100000);cycles=0;target=p.getString("target","").orEmpty()
  pts=p.getString("points","500,900").orEmpty().split(";").mapNotNull{v->val a=v.split(",");if(a.size<2)null else{val x=a[0].trim().toFloatOrNull();val y=a[1].trim().toFloatOrNull();if(x==null||y==null)null else x to y}}
  index=0;start()
 }
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun realScreenMetrics():android.util.DisplayMetrics{
  val metrics=android.util.DisplayMetrics()
  try{
   @Suppress("DEPRECATION")
   (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
  }catch(_:Exception){
   metrics.setTo(resources.displayMetrics)
  }
  if(metrics.widthPixels<=0 || metrics.heightPixels<=0)metrics.setTo(resources.displayMetrics)
  return metrics
 }
 // Older builds saved rawX/rawY together with app-window metrics. On the same
 // device those coordinates are already absolute screen coordinates and must
 // not be scaled a second time. New builds save real display dimensions.
 private fun recordedCoordinateScale(recordedWidth:Int,recordedHeight:Int):Pair<Float,Float>{
  val real=realScreenMetrics()
  val app=resources.displayMetrics
  val legacyAppMetrics=recordedWidth>0 && recordedHeight>0 &&
   kotlin.math.abs(recordedWidth-app.widthPixels)<=1 &&
   kotlin.math.abs(recordedHeight-app.heightPixels)<=1
  val sx=if(recordedWidth>0 && !legacyAppMetrics)real.widthPixels.toFloat()/recordedWidth else 1f
  val sy=if(recordedHeight>0 && !legacyAppMetrics)real.heightPixels.toFloat()/recordedHeight else 1f
  return sx to sy
 }

 private fun startRelayCapture(){
  if(relayWindow!=null || !recording) return
  try {
   val wm=getSystemService(WINDOW_SERVICE) as WindowManager
   val root=FrameLayout(this)
   val touchSurface=View(this).apply {
    isClickable=true
    setBackgroundColor(Color.TRANSPARENT)
    setOnTouchListener { _, event -> handleRelayTouch(event) }
   }
   root.addView(touchSurface,FrameLayout.LayoutParams(-1,-1))
   val stopButton=TextView(this).apply {
    text="■ إيقاف التسجيل"
    textSize=14f
    setTextColor(Color.WHITE)
    gravity=Gravity.CENTER
    setPadding(dp(18),dp(12),dp(18),dp(12))
    background=GradientDrawable().apply{setColor(Color.rgb(170,48,62));cornerRadius=dp(12).toFloat()}
    setOnClickListener {
     flushPendingScroll()
     recording=false
     stopRelayCapture()
     updateStatus()
     android.widget.Toast.makeText(this@ClickAccessibilityService,"تم إيقاف تسجيل اللمسات",android.widget.Toast.LENGTH_SHORT).show()
    }
   }
   val buttonParams=FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply{topMargin=dp(38)}
   root.addView(stopButton,buttonParams)
   val params=WindowManager.LayoutParams(
    -1,-1,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
    PixelFormat.TRANSLUCENT
   )
   relayManager=wm
   relayParams=params
   wm.addView(root,params)
   relayWindow=root
   relayRecordingActive=true
  } catch (_:Exception) {
   relayRecordingActive=false
   android.widget.Toast.makeText(this,"تعذر بدء التقاط اللمسات؛ تحقق من تفعيل خدمة ClickNoor",android.widget.Toast.LENGTH_LONG).show()
  }
 }

 private fun stopRelayCapture(){
  relayRecordingActive=false
  relayOverlayTemporarilyRemoved=false
  relayPoints.clear()
  relayDownAt=0L
  try{relayWindow?.let{relayManager?.removeView(it)}}catch(_:Exception){}
  relayWindow=null
  relayManager=null
  relayParams=null
 }

 private fun handleRelayTouch(event:MotionEvent):Boolean {
  if(!recording || !relayRecordingActive) return true
  when(event.actionMasked){
   MotionEvent.ACTION_DOWN -> {
    relayPoints.clear()
    relayDownAt=event.eventTime
    relayLastSampleAt=0L
    addRelayPoint(event.rawX,event.rawY,event.eventTime)
   }
   MotionEvent.ACTION_MOVE -> addRelayPoint(event.rawX,event.rawY,event.eventTime)
   MotionEvent.ACTION_UP -> {
    addRelayPoint(event.rawX,event.rawY,event.eventTime)
    val duration=(event.eventTime-relayDownAt).coerceIn(1L,60000L)
    val points=relayPoints.toList()
    if(points.isNotEmpty()) relayAndSaveTouch(points,duration,event.eventTime)
    relayPoints.clear()
    relayDownAt=0L
   }
   MotionEvent.ACTION_CANCEL -> {
    // Android cancelled this pointer stream (for example, interruption by system UI).
    // Never turn a cancelled gesture into a tap or a replay step.
    relayPoints.clear()
    relayDownAt=0L
    android.widget.Toast.makeText(this,"ألغى Android اللمسة أثناء التسجيل؛ لم تُحفظ كخطوة",android.widget.Toast.LENGTH_SHORT).show()
   }
  }
  return true
 }

 private fun addRelayPoint(x:Float,y:Float,time:Long){
  val last=relayPoints.lastOrNull()
  if(last==null || relayPoints.size<2 ||
   kotlin.math.abs(x-last.first)+kotlin.math.abs(y-last.second)>=3f ||
   time-relayLastSampleAt>=35L){
   if(relayPoints.size<120) relayPoints.add(x to y)
   else if(relayPoints.isNotEmpty()) relayPoints[relayPoints.lastIndex]=x to y
   relayLastSampleAt=time
  }
 }

 private fun relayAndSaveTouch(points:List<Pair<Float,Float>>,duration:Long,eventTime:Long){
  val path=Path().apply{
   moveTo(points.first().first,points.first().second)
   points.drop(1).forEach{lineTo(it.first,it.second)}
  }
  val safeDuration=duration.coerceIn(40L,60000L)
  val gesture=try{
   GestureDescription.Builder()
    .addStroke(GestureDescription.StrokeDescription(path,0L,safeDuration))
    .build()
  }catch(_:Exception){
   android.widget.Toast.makeText(this,"تعذر تجهيز اللمسة لإعادة تمريرها؛ لم تُحفظ كخطوة",android.widget.Toast.LENGTH_LONG).show()
   return
  }
  val eventId=java.util.UUID.randomUUID().toString()
  val encodedPoints=points.joinToString(";"){ "${it.first},${it.second}" }
  val centerX=points.map{it.first}.average().toInt()
  val centerY=points.map{it.second}.average().toInt()
  // Save an accessibility label for the gesture anchor when Android exposes one.
  // Replay relocates the complete path from this label; coordinates remain the fallback.
  val semanticLabel=labelAtScreenPoint(centerX.toFloat(),centerY.toFloat())
   .replace("|"," ").replace("\n"," ").take(160)
  // Save a coordinate fingerprint for controls with no accessible name.
  // Legacy playback still reads the original points; newer readers can use the anchor.
  val metrics=resources.displayMetrics
  val minX=points.minOf{it.first};val maxX=points.maxOf{it.first}
  val minY=points.minOf{it.second};val maxY=points.maxOf{it.second}
  val normalizedX=centerX.toFloat()/metrics.widthPixels.coerceAtLeast(1)
  val normalizedY=centerY.toFloat()/metrics.heightPixels.coerceAtLeast(1)
  val kind=if(safeDuration>=500L && points.size<=3) "hold" else if(points.size>3) "swipe_or_drag" else "tap"
  val fingerprint="anchor="+centerX+","+centerY+";norm="+String.format(java.util.Locale.US,"%.5f",normalizedX)+","+String.format(java.util.Locale.US,"%.5f",normalizedY)+";display="+metrics.widthPixels+","+metrics.heightPixels+";bounds="+minX.toInt()+","+minY.toInt()+","+maxX.toInt()+","+maxY.toInt()+";kind="+kind
  val recordedLine="TOUCH|$safeDuration|$encodedPoints|$eventId|"+(if(semanticLabel.isNotBlank())"semantic:$semanticLabel" else "coordinate_only")+"|$eventTime|$fingerprint"
  // Remove the full-screen accessibility overlay before injecting the gesture.
  // Persist the event only after Android confirms that the relayed touch completed;
  // cancelled/rejected gestures must never become phantom replay steps.
  val root=relayWindow
  val wm=relayManager
  val params=relayParams
  try{
   if(root!=null && wm!=null){ wm.removeView(root); relayOverlayTemporarilyRemoved=true }
  }catch(_:Exception){ relayOverlayTemporarilyRemoved=false }
  fun restoreTouchOverlay(){
   if(!relayOverlayTemporarilyRemoved) return
   relayOverlayTemporarilyRemoved=false
   if(recording && relayRecordingActive && root!=null && wm!=null && params!=null){
    try{ wm.addView(root,params) }catch(_:Exception){}
   }
  }
  val accepted=try{
   dispatchGesture(gesture,object:GestureResultCallback(){
    override fun onCompleted(gestureDescription:GestureDescription?){
     appendRecordedEvent(recordedLine)
     restoreTouchOverlay()
    }
    override fun onCancelled(gestureDescription:GestureDescription?){
     restoreTouchOverlay()
     h.post { android.widget.Toast.makeText(this@ClickAccessibilityService,"لم يؤكد Android تنفيذ اللمسة؛ لم تُضف إلى التسجيل",android.widget.Toast.LENGTH_SHORT).show() }
    }
   },h)
  }catch(_:Exception){false}
  if(!accepted){
   restoreTouchOverlay()
   android.widget.Toast.makeText(this,"تعذر تمرير اللمسة؛ لم تُحفظ كخطوة",android.widget.Toast.LENGTH_SHORT).show()
  }
 }

 private fun buildAiTouchPassage(path:Path?,point:Pair<Float,Float>?,width:Int,height:Int):Region?{
  if(path==null && point==null)return null
  val density=resources.displayMetrics.density
  val corridor=Path()
  if(path!=null){
   val bounds=android.graphics.RectF()
   path.computeBounds(bounds,true)
   if(bounds.width()<1f && bounds.height()<1f){
    val p=point ?: (bounds.centerX() to bounds.centerY())
    corridor.addCircle(p.first,p.second,72f*density,Path.Direction.CW)
   }else{
    val vertical=bounds.height()>=bounds.width()*1.15f
    val horizontal=bounds.width()>=bounds.height()*1.15f
    if(vertical){
     // A long top-to-bottom / bottom-to-top passage, wide enough for a natural swipe.
     val halfWidth=76f*density
     val endPadding=64f*density
     corridor.addRoundRect(
      android.graphics.RectF(bounds.centerX()-halfWidth,bounds.top-endPadding,
       bounds.centerX()+halfWidth,bounds.bottom+endPadding),
      halfWidth,halfWidth,Path.Direction.CW
     )
    }else if(horizontal){
     // A long left-to-right / right-to-left passage.
     val halfHeight=76f*density
     val endPadding=34f*density
     corridor.addRoundRect(
      android.graphics.RectF(bounds.left-endPadding,bounds.centerY()-halfHeight,
       bounds.right+endPadding,bounds.centerY()+halfHeight),
      halfHeight,halfHeight,Path.Direction.CW
     )
    }else{
     val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
      style=Paint.Style.STROKE
      strokeWidth=144f*density
      strokeCap=Paint.Cap.ROUND
      strokeJoin=Paint.Join.ROUND
     }
     paint.getFillPath(path,corridor)
    }
   }
  }else{
   // Give taps a small forgiving target while keeping the rest of the display blocked.
   corridor.addCircle(point!!.first,point.second,72f*density,Path.Direction.CW)
  }
  val clip=Region(0,0,width.coerceAtLeast(1),height.coerceAtLeast(1))
  val allowed=Region()
  allowed.setPath(corridor,clip)
  return if(allowed.isEmpty)null else allowed
 }
 private val aiStepTouchGuardPanels=ArrayList<FrameLayout>()
 private val aiStepTouchGuardPanelParams=ArrayList<WindowManager.LayoutParams>()
 private fun newAiTouchBlocker():FrameLayout=FrameLayout(this).apply{
  isClickable=true
  isFocusable=false
  setBackgroundColor(Color.TRANSPARENT)
  setOnTouchListener{_,_->true}
 }
 private fun updateAiStepTouchPassage(path:Path?,point:Pair<Float,Float>?){
  val wm=aiStepTouchGuardManager ?: return
  val width=realScreenMetrics().widthPixels.coerceAtLeast(1)
  val height=realScreenMetrics().heightPixels.coerceAtLeast(1)
  val allowed=buildAiTouchPassage(path,point,width,height)
  aiStepTouchGuardAllowedRegion=allowed
  val bounds=android.graphics.Rect()
  allowed?.getBounds(bounds)
  val hasPassage=allowed!=null && !bounds.isEmpty
  val rects=if(hasPassage) listOf(
   android.graphics.Rect(0,0,width,bounds.top.coerceIn(0,height)),
   android.graphics.Rect(0,bounds.bottom.coerceIn(0,height),width,height),
   android.graphics.Rect(0,bounds.top.coerceIn(0,height),bounds.left.coerceIn(0,width),bounds.bottom.coerceIn(0,height)),
   android.graphics.Rect(bounds.right.coerceIn(0,width),bounds.top.coerceIn(0,height),width,bounds.bottom.coerceIn(0,height))
  ).filter{it.width()>0 && it.height()>0} else listOf(android.graphics.Rect(0,0,width,height))
  try{
   while(aiStepTouchGuardPanels.size>rects.size){
    val view=aiStepTouchGuardPanels.removeAt(aiStepTouchGuardPanels.lastIndex)
    aiStepTouchGuardPanelParams.removeAt(aiStepTouchGuardPanelParams.lastIndex)
    if(view.isAttachedToWindow)wm.removeView(view)
   }
   rects.forEachIndexed{index,rect->
    if(index>=aiStepTouchGuardPanels.size){
     val view=newAiTouchBlocker()
     val lp=WindowManager.LayoutParams(rect.width(),rect.height(),WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT).apply{x=rect.left;y=rect.top}
     wm.addView(view,lp)
     aiStepTouchGuardPanels.add(view)
     aiStepTouchGuardPanelParams.add(lp)
    }else{
     val lp=aiStepTouchGuardPanelParams[index]
     lp.width=rect.width();lp.height=rect.height();lp.x=rect.left;lp.y=rect.top
     wm.updateViewLayout(aiStepTouchGuardPanels[index],lp)
    }
   }
   aiStepTouchGuard=aiStepTouchGuardPanels.firstOrNull()
   aiStepTouchGuardParams=aiStepTouchGuardPanelParams.firstOrNull()
  }catch(_:Exception){
   stopAiStepTouchGuard()
   statusLabel?.text="تعذر تحديث حاجز اللمس — تمت إزالته بأمان"
  }
 }
 private fun ensureAiStepTouchGuard(path:Path?=null,point:Pair<Float,Float>?=null){
  // Touch barrier permanently disabled: remove any legacy blocker windows.
  stopAiStepTouchGuard()
 }
 private fun stopAiStepTouchGuard(){
  val wm=aiStepTouchGuardManager
  aiStepTouchGuardPanels.toList().forEach{view->try{if(view.isAttachedToWindow)wm?.removeView(view)}catch(_:Exception){}}
  aiStepTouchGuardPanels.clear()
  aiStepTouchGuardPanelParams.clear()
  aiStepTouchGuard=null;aiStepTouchGuardParams=null;aiStepTouchGuardAllowedRegion=null
 }
 // Pause immediately and release the per-step touch blocker.
 // Delayed step callbacks check aiPlanPaused before executing.
 private fun persistAiResumeCheckpoint(index:Int,reason:String){
  if(!aiPlanRunning)return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val safeIndex=index.coerceAtLeast(0)
  val livePackage=currentForegroundPackageName()
  val packageName=if(reason=="مكالمة هاتفية" && aiLastForegroundPackageName.isNotBlank())aiLastForegroundPackageName else livePackage
  val signature=if(reason=="مكالمة هاتفية" && aiLastForegroundPageSignature.isNotBlank())aiLastForegroundPageSignature else try{aiWindowSignature()}catch(_:Exception){""}
  prefs.edit()
   .putString("interruptedRunSteps",(aiActiveSteps?:getSharedStepsForPlayback()).toString())
   .putInt("interruptedRunStepIndex",safeIndex)
   .putInt("interruptedRunCycles",aiPlanCycles)
   .putInt("interruptedRunCyclesDone",aiPlanCyclesDone)
   .putInt("interruptedRunStartIndex",aiPlanStartIndex)
   .putInt("interruptedRunLastCycle",aiPlanCyclesDone+1)
   .putString("interruptedRunPackage",packageName)
   .putString("interruptedRunPageSignature",signature)
   .putString("interruptedRunPauseReason",reason)
   .putLong("interruptedRunCheckpointAt",System.currentTimeMillis())
   .putBoolean("interruptedRunPending",true)
   .commit()
 }
 private fun reconcileResumeIndexWithScreen(steps:org.json.JSONArray,checkpointIndex:Int):Int{
  val safeCheckpoint=checkpointIndex.coerceIn(0,steps.length().coerceAtLeast(1)-1)
  val currentPackage=currentForegroundPackageName()
  val savedPackage=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getString("interruptedRunPackage","").orEmpty()
  // A VPN route may contain ordinary recorded tap steps (not only steps
  // carrying vpnServerSelectStep/vpnCountrySelectStep flags). In that case a
  // missing/changed Accessibility signature must not block the saved tap.
  // Stay in the same external VPN app and resume the exact checkpoint; never
  // infer a different route position or switch app/server from a weak profile.
  val sameExternalVpnApp=isVpnManagedRoute(steps) &&
   currentPackage.isNotBlank() && currentPackage!=packageName &&
   (savedPackage.isBlank() || savedPackage==currentPackage)
  if(sameExternalVpnApp){
   statusLabel?.text="مسار VPN — استكمال نفس الخطوة المحفوظة داخل تطبيق VPN الحالي دون اشتراط مرجع شاشة"
   return safeCheckpoint
  }
  val currentSignature=aiWindowSignature()
  if(currentPackage.isBlank() || currentSignature.isBlank())return -1
  data class ScreenCandidate(val resumeIndex:Int,val score:Float,val source:String)
  val candidates=ArrayList<ScreenCandidate>()
  val lastCompleted=safeCheckpoint.coerceAtMost(steps.length()-1)
  for(stepIndex in lastCompleted downTo 0){
   val reference=savedScreenProfileTransition(stepIndex)?:continue
   val expectedPackage=reference.optString("package").orEmpty()
   if(expectedPackage.isNotBlank() && expectedPackage!=currentPackage)continue
   val before=reference.optString("before").ifBlank{
    reference.optJSONObject("pageReference")?.optString("beforeSignature").orEmpty()
   }
   val after=reference.optString("after").ifBlank{
    reference.optJSONObject("pageReference")?.optString("afterSignature").orEmpty()
   }
   if(before.isNotBlank()){
    val score=screenProfileSimilarity(before,currentSignature)
    if(score>=0.72f)candidates.add(ScreenCandidate(stepIndex,score,"before"))
   }
   if(after.isNotBlank() && stepIndex+1<=safeCheckpoint){
    val score=screenProfileSimilarity(after,currentSignature)
    if(score>=0.72f)candidates.add(ScreenCandidate(stepIndex+1,score,"after"))
   }
  }
  if(candidates.isEmpty()){
   // A learned screen profile is a helper, not a prerequisite for replay.
   // If Android is still showing the same app that was foregrounded when the
   // checkpoint was saved, resume the exact saved step. The step's own live
   // target/coordinate strategy remains responsible for dispatch; never jump
   // to HOME or silently change the app, VPN country, or server.
   val sameSavedApp=currentPackage.isNotBlank() && savedPackage.isNotBlank() &&
    savedPackage==currentPackage
   val checkpointStep=steps.optJSONObject(safeCheckpoint)
   val isVpnNavigationStep=checkpointStep?.let{
    it.optBoolean("vpnServerMenuStep",false) ||
     it.optBoolean("vpnServerSelectStep",false) ||
     it.optBoolean("vpnCountrySelectStep",false) ||
     it.optBoolean("vpnOpenStep",false)
   }==true
   val knownVpnApp=isVpnNavigationStep && currentPackage.isNotBlank() &&
    (savedPackage.isBlank() || savedPackage==currentPackage)
   if(sameSavedApp || knownVpnApp){
    statusLabel?.text="مرجع الشاشة غير متاح — استكمال نفس الخطوة المحفوظة داخل التطبيق الحالي، والتعلّم من جديد بعد تأكيد نجاح التنفيذ"
    return safeCheckpoint
   }
   statusLabel?.text="لم يتطابق مرجع الشاشة ولا يمكن تأكيد بقاء التطبيق نفسه — إيقاف آمن دون تغيير التطبيق"
   return -1
  }
  val ranked=candidates.groupBy{it.resumeIndex}.map{entry->
   entry.value.maxByOrNull{it.score}!!
  }.sortedByDescending{it.score}
  val best=ranked.first()
  val second=ranked.getOrNull(1)
  if(second!=null && best.score-second.score<0.08f){
   statusLabel?.text="المراجع متشابهة ولا يمكن تحديد موضع آمن"
   return -1
  }
  statusLabel?.text="مرجع الشاشة طابق المسار عند الخطوة ${best.resumeIndex+1} — استكمال تلقائي من الموضع المطابق"
  return best.resumeIndex.coerceIn(0,safeCheckpoint)
 }
 private var aiReferenceRestartUsed=false
 private fun isVpnManagedRoute(steps:org.json.JSONArray):Boolean{
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   if(step.optBoolean("vpnOpenStep",false) ||
      step.optBoolean("vpnServerMenuStep",false) ||
      step.optBoolean("vpnServerSelectStep",false) ||
      step.optBoolean("vpnCountrySelectStep",false)) return true
  }
  return false
 }
 private fun restartLatestRepeatedRouteFromHome(steps:org.json.JSONArray){
  if(!aiPlanRunning || aiPlanPaused)return
  // VPN routes must never be sent to Android HOME as a screen-reference fallback.
  // A sparse/changed Accessibility tree is not proof that the VPN app or server
  // session should be abandoned. Keep the same app, server, cycle and step;
  // pause safely so the user can inspect/recover instead of silently restarting.
  if(isVpnManagedRoute(steps)){
   val first=aiPlanStartIndex.coerceIn(0,steps.length().coerceAtLeast(1)-1)
   resetAiStepRepeatRuntime(steps,first)
   aiCurrentStepIndex=first
   aiPausedAtIndex=first
   aiSkipThroughIndex=-1
   aiLastStepStartedAt=0L
   aiStepTimingKey=""
   aiStepStartedAtMs=0L
   recordAiCycleIssue(aiPlanCyclesDone+1,first,"تعذر مطابقة شاشة VPN",
    "لم يتم العثور على مرجع شاشة موثوق؛ تمت إعادة فتح الصفحة الرئيسية لتطبيق VPN الخارجي وإعادة تنفيذ المسار من بدايته دون استخدام HOME الهاتف.",
    steps.optJSONObject(first),"vpn_external_home_restart")
   if(returnToExternalVpnHomeAndContinue(steps,first,"screen_reference_mismatch_restart_same_vpn_route"))return
   return
  }
  val cycleNumber=aiPlanCyclesDone+1
  if(aiReferenceRestartUsed){
   val failedStep=aiPausedAtIndex.coerceIn(0,steps.length().coerceAtLeast(1)-1)
   val reason="فشلت مطابقة الشاشة بعد الرجوع للرئيسية وإعادة المسار من أوله؛ تم تسجيل التكرار رقم "+cycleNumber+" كخطأ والانتقال للتكرار التالي"
   recordAiCycleIssue(cycleNumber,failedStep,"فشل استعادة مرجع الشاشة",reason,null,"cycle_failed")
   if(!aiPlanFailedCycles.contains(cycleNumber))aiPlanFailedCycles.add(cycleNumber)
   aiPlanCyclesDone++
   getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
    .putInt("interruptedRunCyclesDone",aiPlanCyclesDone)
    .putInt("interruptedRunCycles",aiPlanCycles)
    .putInt("interruptedRunStartIndex",aiPlanStartIndex)
    .putInt("interruptedRunStepIndex",aiPlanStartIndex)
    .putString("interruptedRunSteps",steps.toString())
    .putBoolean("interruptedRunPending",aiPlanCyclesDone<aiPlanCycles).apply()
   aiReferenceRestartUsed=false
   if(aiPlanCyclesDone>=aiPlanCycles){
    aiPlanRunning=false
    stopAiRouteForeground()
    stopAiStepTouchGuard()
    finishAiRunTracking()
    aiPlanTimer?.let{h.removeCallbacks(it)}
    countdownLabel?.text="اكتمل: "+aiPlanCyclesDone+"/"+aiPlanCycles
    statusLabel?.text="انتهى المسار مع أخطاء في التكرارات: "+aiPlanFailedCycles.joinToString(", ")
    android.widget.Toast.makeText(this,"انتهى المسار. التكرارات التي بها أخطاء: "+aiPlanFailedCycles.joinToString(", "),android.widget.Toast.LENGTH_LONG).show()
    return
   }
   rotateGalleryImageThen{
    if(aiPlanRunning && !aiPlanPaused){
     aiCurrentStepIndex=aiPlanStartIndex
     aiPausedAtIndex=aiPlanStartIndex
     aiSkipThroughIndex=-1
     aiLastStepStartedAt=0L
     aiStepTimingKey=""
     aiStepStartedAtMs=0L
     aiRouteScreenObservations=org.json.JSONArray()
     // A failed real repetition keeps the same VPN app, country and server.
     // VPN rotation happens only after a successful repetition.
     resetAiStepRepeatRuntime(steps,aiPlanStartIndex)
     statusLabel?.text="تم تسجيل خطأ التكرار "+cycleNumber+" — إعادة التكرار التالي بنفس الدولة والسيرفر"
     h.postDelayed({if(aiPlanRunning && !aiPlanPaused)runAiStep(steps,aiPlanStartIndex)},700L)
    }
   }
   return
  }
  aiReferenceRestartUsed=true
  val first=aiPlanStartIndex.coerceIn(0,steps.length().coerceAtLeast(1)-1)
  resetAiStepRepeatRuntime(steps,first)
  aiCurrentStepIndex=first
  aiPausedAtIndex=first
  aiSkipThroughIndex=-1
  aiLastStepStartedAt=0L
  aiStepTimingKey=""
  aiStepStartedAtMs=0L
  persistAiResumeCheckpoint(first,"فشل المطابقة — الرجوع للرئيسية وإعادة نفس التكرار")
  statusLabel?.text="فشلت المطابقة؛ الرجوع للشاشة الرئيسية وإعادة نفس التكرار رقم "+cycleNumber+" من أوله"
  try{
   val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   startActivity(home)
  }catch(_:Exception){
   h.post{if(aiPlanRunning && !aiPlanPaused)restartLatestRepeatedRouteFromHome(steps)}
   return
  }
  h.postDelayed({if(aiPlanRunning && !aiPlanPaused)runAiStep(steps,first)},1200L)
 }
 private fun restoreCheckpointAppThenResume(steps:org.json.JSONArray,index:Int){
  if(!aiPlanRunning || aiPlanPaused)return
  markPreviousStepRepeatHandled(steps,index)
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val target=prefs.getString("interruptedRunPackage","").orEmpty()
  val current=currentForegroundPackageName()
  if(target.isBlank() || target==packageName || current==target){
   val matchedIndex=reconcileResumeIndexWithScreen(steps,index)
   if(matchedIndex<0){restartLatestRepeatedRouteFromHome(steps);return}
   aiReferenceRestartUsed=false
   aiCurrentStepIndex=matchedIndex
   aiPausedAtIndex=matchedIndex
   if(matchedIndex!=index)persistAiResumeCheckpoint(matchedIndex,"مطابقة مرجع الشاشة عند العودة")
   runAiStep(steps,matchedIndex);return
  }
  statusLabel?.text="إعادة فتح التطبيق الذي كان المسار يعمل داخله…"
  val launch=try{packageManager.getLaunchIntentForPackage(target)}catch(_:Exception){null}
  if(launch==null){
   statusLabel?.text="تعذر فتح التطبيق السابق — تجربة الاستعادة من الشاشة الرئيسية"
   restartLatestRepeatedRouteFromHome(steps)
   return
  }
  try{
   launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   startActivity(launch)
  }catch(_:Exception){
   statusLabel?.text="تعذر الرجوع للتطبيق السابق — تجربة الاستعادة من الشاشة الرئيسية"
   restartLatestRepeatedRouteFromHome(steps)
   return
  }
  lateinit var poll:Runnable
  val started=android.os.SystemClock.elapsedRealtime()
  poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiPlanPaused)return
    if(currentForegroundPackageName()==target){
     val matchedIndex=reconcileResumeIndexWithScreen(steps,index)
     if(matchedIndex<0){restartLatestRepeatedRouteFromHome(steps);return}
     aiReferenceRestartUsed=false
     aiCurrentStepIndex=matchedIndex
     aiPausedAtIndex=matchedIndex
     if(matchedIndex!=index)persistAiResumeCheckpoint(matchedIndex,"مطابقة مرجع الشاشة عند العودة")
     statusLabel?.text="عاد التطبيق السابق — تطابقت الشاشة مع الخطوة "+(matchedIndex+1)
     h.postDelayed({if(aiPlanRunning && !aiPlanPaused)runAiStep(steps,matchedIndex)},350L)
    }else if(android.os.SystemClock.elapsedRealtime()-started<18000L){
     h.postDelayed(this,450L)
    }else{
     restartLatestRepeatedRouteFromHome(steps)
    }
   }
  }
  h.postDelayed(poll,450L)
 }
 private fun pauseAiPlanImmediately(){
  if(!aiPlanRunning)return
  aiVpnNavigationDispatchInFlight.clear()
  aiPausedAtIndex=aiCurrentStepIndex
  persistAiResumeCheckpoint(aiPausedAtIndex,"توقف يدوي مؤقت")
  aiPlanPaused=true
  aiPlanPauseRequested=false
  stopAiStepTouchGuard()
  aiInternetWaitRunnable?.let{h.removeCallbacks(it)}
  aiInternetWaitRunnable=null
  releaseInternetWaitScreen()
  statusLabel?.text="المسار متوقف مؤقتًا — حاجز اللمس مرفوع"
 }
 // The route barrier must never be detached for an automated gesture.
 // Automated gestures use the currently configured passage while the blocker
 // remains attached; the blocker is removed only when the route pauses/stops.
 private fun temporarilyReleaseAiTouchBarrierForGesture():Boolean = false
 private fun restoreAiTouchBarrierAfterGesture(shouldRestore:Boolean,path:Path?=null,point:Pair<Float,Float>?=null){
  // Intentionally no-op: the barrier stayed attached for the entire gesture.
 }
 private fun dispatchAutomatedGesture(gesture:GestureDescription,point:Pair<Float,Float>?=null,path:Path?=null){
  if(aiPlanRunning)ensureAiStepTouchGuard(path=path,point=point)
  val hidden=temporarilyHideFloatingOverlayForTarget(-1f,-1f)
  val restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
  aiGestureDispatchInProgress=true
  val accepted=try{dispatchGesture(gesture,object:GestureResultCallback(){
   override fun onCompleted(gestureDescription:GestureDescription?){
    aiGestureDispatchInProgress=false
    if(hidden)restoreFloatingOverlayAfterTarget()
    restoreAiTouchBarrierAfterGesture(restoreBarrier,path,point)
   }
   override fun onCancelled(gestureDescription:GestureDescription?){
    aiGestureDispatchInProgress=false
    if(hidden)restoreFloatingOverlayAfterTarget()
    restoreAiTouchBarrierAfterGesture(restoreBarrier,path,point)
   }
  },h)}catch(_:Exception){false}
  if(!accepted){
   aiGestureDispatchInProgress=false
   if(hidden)restoreFloatingOverlayAfterTarget()
   restoreAiTouchBarrierAfterGesture(restoreBarrier,path,point)
  }
 }
 private fun tap(x:Float,y:Float){val path=Path().apply{moveTo(x,y)};val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,tapDuration)).build();dispatchAutomatedGesture(g,x to y)}
 private fun longTap(x:Float,y:Float,durationMs:Long=850L){val path=Path().apply{moveTo(x,y)};val g=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,durationMs.coerceIn(80L,60000L))).build();dispatchAutomatedGesture(g,x to y)}
 private fun longClickText(t:String):Boolean { val root=rootInActiveWindow?:return false; return try{ val found=root.findAccessibilityNodeInfosByText(t); val node=found?.firstOrNull{it.isVisibleToUser&&it.isEnabled}; val ok=node?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)==true; found?.forEach{it.recycle()}; ok }finally{root.recycle()} }
 private fun clickText(t:String,exactOnly:Boolean=false):Boolean {
  if(t.isBlank())return false
  val roots=ArrayList<AccessibilityNodeInfo>()
  return try{
   val active=rootInActiveWindow
   if(active!=null)roots.add(active)
   for(window in windows){
    val candidate=try{window.root}catch(_:Exception){null}
    if(candidate!=null && roots.none{it.windowId==candidate.windowId})roots.add(candidate) else candidate?.recycle()
   }
   var best:AccessibilityNodeInfo?=null
   var bestScore=-1
   var visited=0
   val nodeLimit=if(isDeviceUnderPressure())550 else 1100
   for(root in roots){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    while(queue.isNotEmpty() && visited<nodeLimit){
     val node=queue.removeFirst();visited++
     if(node.isVisibleToUser && node.isEnabled){
      val text=node.text?.toString().orEmpty().trim()
      val desc=node.contentDescription?.toString().orEmpty().trim()
      val id=node.viewIdResourceName?.substringAfterLast("/")?.substringAfterLast(":").orEmpty()
      val exact=targetLabelEquals(text,t)||targetLabelEquals(desc,t)||targetLabelEquals(id,t)
      val partial=targetLabelContains(text,t)||targetLabelContains(desc,t)||targetLabelContains(id,t)
      val score=when{exact&&node.isClickable->100;exact->90;!exactOnly&&partial&&node.isClickable->75;!exactOnly&&partial->60;else->-1}
      if(score>bestScore){best?.recycle();best=AccessibilityNodeInfo.obtain(node);bestScore=score}
     }
     for(i in 0 until node.childCount){node.getChild(i)?.let{queue.add(it)}}
     node.recycle()
     if(bestScore>=100){while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){};break}
    }
    while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){}
    if(bestScore>=100)break
   }
   var target=best
   while(target!=null && !target.isClickable){
    val parent=target.parent
    target.recycle();target=parent
   }
   val clicked=target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
   target?.recycle()
   clicked
  }catch(_:Exception){false}
  finally{roots.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun findAiVisualTargetCenter(label:String):Pair<Float,Float>? {
  val savedId=savedScreenProfileTransition(aiCurrentStepIndex)
   ?.optJSONObject("targetReference")?.optString("viewIdResourceName").orEmpty()
  return currentBoundsCenter(label,savedId)
 }

 private fun clickTextAcrossInteractiveWindows(t:String):Boolean{
  if(t.isBlank())return false
  fun clickInRoot(root:AccessibilityNodeInfo?):Boolean{
   if(root==null)return false
   val pending=java.util.ArrayDeque<AccessibilityNodeInfo>()
   pending.add(AccessibilityNodeInfo.obtain(root))
   try{
    while(pending.isNotEmpty()){
     val node=pending.removeFirst()
     val textValue=node.text?.toString().orEmpty()
     val description=node.contentDescription?.toString().orEmpty()
     val matches=node.isVisibleToUser && node.isEnabled &&
      (targetLabelEquals(textValue,t) || targetLabelEquals(description,t))
     if(matches){
      var target:AccessibilityNodeInfo?=AccessibilityNodeInfo.obtain(node)
      while(target!=null && !target.isClickable){
       val parent=target.parent
       target.recycle()
       target=parent
      }
      val clicked=target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
      target?.recycle()
      if(clicked){node.recycle();return true}
     }
     for(i in 0 until node.childCount)node.getChild(i)?.let{pending.add(it)}
     node.recycle()
    }
   }finally{while(pending.isNotEmpty())try{pending.removeFirst().recycle()}catch(_:Exception){}}
   return false
  }
  return try{
   for(window in windows){
    val root=try{window.root}catch(_:Exception){null}
    val clicked=clickInRoot(root)
    try{root?.recycle()}catch(_:Exception){}
    if(clicked)return true
   }
   false
  }catch(_:Exception){false}
 }
 // Re-resolve the intended control from the current accessibility tree on every attempt.
 // A labelled icon can therefore be clicked at its new bounds instead of stale coordinates.
  private fun handleCaptureSessionLost(){
  // Screen capture is disabled. No permission prompts or screenshot fallbacks.
 }
 private fun routeNeedsVisualCapture(steps:org.json.JSONArray):Boolean = false
 private var legacyVisualCaptureEventId=""
 private var legacyVisualCaptureTimeout:Runnable?=null
 private var legacyVisualCaptureIndex=-1
 private fun beginLegacyAiVisualCapture(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,description:String):Boolean = false
 private fun updateLegacyAiVisualReference(eventId:String,path:String){
  if(eventId.isBlank() || path.isBlank() || eventId!=legacyVisualCaptureEventId)return
  val index=legacyVisualCaptureIndex
  val steps=aiActiveSteps
  val step=steps?.optJSONObject(index)
  legacyVisualCaptureTimeout?.let{h.removeCallbacks(it)}
  legacyVisualCaptureTimeout=null;legacyVisualCaptureEventId="";legacyVisualCaptureIndex=-1
  if(!aiPlanRunning || steps==null || step==null)return
  step.put("visualReferencePath",path).put("visualReferenceVersion",1)
  step.remove("visualCaptureAttempted")
  step.remove("visualCaptureId")
  persistAiLearningSteps(steps)
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
   .putString("interruptedRunSteps",steps.toString()).apply()
  statusLabel?.text="تمت إضافة المرجع البصري تلقائيًا للخطوة القديمة "+(index+1)
  beginAiVisualTapMatch(steps,index,step,step.optString("text"),path)
 }
 private fun beginAiVisualTapMatch(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,description:String,path:String){
  // Migrate older image-reference steps to semantic matching; never read or capture an image.
  step.remove("visualReferencePath")
  step.put("monitor",true).put("coordinateOnly",false)
  persistAiLearningSteps(steps)
  val labels=listOf("targetLabel","text","contentDescription","recognizedImageName","imageLabel","visualLabel")
   .map{step.optString(it).trim()}.filter{it.isNotBlank() && it!="متعرف عليها"}.distinct()
  if(step.optString("type") in setOf("touch","swipe","drag")){
   val center=labels.mapNotNull{findAiVisualTargetCenter(it)}.firstOrNull()
   if(center!=null)dispatchAiVisualSwipeAt(steps,index,step,center,true,description)
   else skipFailedAiStep(steps,index,description,"المرجع الصوري القديم غير مدعوم؛ لم يُعثر على هدف نصي بديل")
  }else{
   waitForAiTapTarget(steps,index,step,description.ifBlank{labels.firstOrNull().orEmpty()})
  }
 }
 private fun captureAndMatchAccessibilityFrame(path:String,index:Int){
  // Intentionally disabled: ClickNoor never captures or analyzes screen images.
  if(aiPlanRunning){
   val steps=aiActiveSteps
   if(steps!=null && index in 0 until steps.length()){
    val step=steps.optJSONObject(index)
    if(step!=null){
     step.remove("visualReferencePath")
     waitForAiTapTarget(steps,index,step,step.optString("targetLabel").ifBlank{step.optString("text")})
    }
   }
  }
 }
 private fun completeAiVisualTapMatch(x:Float,y:Float,matched:Boolean){
  val index=aiVisualPendingIndex
  val steps=aiVisualPendingSteps
  val original=aiVisualPendingStep
  val description=aiVisualPendingText
  aiVisualPendingTimeout?.let{h.removeCallbacks(it)}
  aiVisualPendingTimeout=null
  aiVisualPendingIndex=-1
  aiVisualPendingPath=""
  aiVisualPendingSteps=null
  aiVisualPendingStep=null
  aiVisualPendingText=""
  if(!aiPlanRunning || steps==null || original==null || index<0)return
  val anchor=visualStepAnchor(original)
  val px=if(matched)x else anchor.first
  val py=if(matched)y else anchor.second
  if(px<0f || py<0f){
   skipFailedAiStep(steps,index,description,"تعذر تحديد موضع الهدف بصريًا ولا توجد إحداثيات احتياطية")
   return
  }
  statusLabel?.text=if(matched)"تم تحديد موضع الهدف بصريًا — تنفيذ الحركة المسجلة" else "التعرف البصري غير متاح — تنفيذ الإحداثيات الاحتياطية"
  if(original.optString("type") in setOf("touch","swipe","drag"))dispatchAiVisualSwipeAt(steps,index,original,px to py,matched,description)
  else {
   val resolved=org.json.JSONObject(original.toString())
    .put("x",px.toDouble()).put("y",py.toDouble())
    .put("coordinateOnly",true).put("monitor",false)
   if(matched){val screen=realScreenMetrics();resolved.put("screenWidth",screen.widthPixels).put("screenHeight",screen.heightPixels)}
   resolved.remove("visualReferencePath")
   dispatchAiVisualTapAt(steps,index,resolved,description)
  }
 }
 private fun visualStepAnchor(step:org.json.JSONObject):Pair<Float,Float>{
  val raw=ArrayList<Pair<Float,Float>>()
  val array=step.optJSONArray("points")
  if(array!=null){
   for(i in 0 until array.length()){
    val item=array.optJSONObject(i)
    if(item!=null){
     val x=item.optDouble("x",Double.NaN).toFloat();val y=item.optDouble("y",Double.NaN).toFloat()
     if(x.isFinite()&&y.isFinite())raw.add(x to y)
    }else{
     val xy=array.optString(i).split(",")
     if(xy.size>=2){val x=xy[0].toFloatOrNull();val y=xy[1].toFloatOrNull();if(x!=null&&y!=null)raw.add(x to y)}
    }
   }
  }else step.optString("points").split(";").forEach{pair->
   val xy=pair.split(",")
   if(xy.size>=2){val x=xy[0].toFloatOrNull();val y=xy[1].toFloatOrNull();if(x!=null&&y!=null)raw.add(x to y)}
  }
  if(raw.isEmpty())return step.optDouble("x",-1.0).toFloat() to step.optDouble("y",-1.0).toFloat()
  return raw.map{it.first}.average().toFloat() to raw.map{it.second}.average().toFloat()
 }
 private fun dispatchAiVisualSwipeAt(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,matchedCenter:Pair<Float,Float>,matched:Boolean,description:String){
  val raw=ArrayList<Pair<Float,Float>>()
  val array=step.optJSONArray("points")
  if(array!=null){
   for(i in 0 until array.length()){
    val item=array.optJSONObject(i)
    if(item!=null){
     val x=item.optDouble("x",Double.NaN).toFloat();val y=item.optDouble("y",Double.NaN).toFloat()
     if(x.isFinite()&&y.isFinite())raw.add(x to y)
    }else{
     val xy=array.optString(i).split(",")
     if(xy.size>=2){val x=xy[0].toFloatOrNull();val y=xy[1].toFloatOrNull();if(x!=null&&y!=null)raw.add(x to y)}
    }
   }
  }else step.optString("points").split(";").forEach{pair->
   val xy=pair.split(",")
   if(xy.size>=2){val x=xy[0].toFloatOrNull();val y=xy[1].toFloatOrNull();if(x!=null&&y!=null)raw.add(x to y)}
  }
  if(raw.isEmpty()){skipFailedAiStep(steps,index,description,"خطوة السحب لا تحتوي على مسار صالح");return}
  val width=step.optInt("screenWidth",0);val height=step.optInt("screenHeight",0)
  val (sx,sy)=recordedCoordinateScale(width,height)
  val points=raw.map{it.first*sx to it.second*sy}
  val centerX=points.map{it.first}.average().toFloat()
  val centerY=points.map{it.second}.average().toFloat()
  val dx=if(matched)matchedCenter.first-centerX else 0f
  val dy=if(matched)matchedCenter.second-centerY else 0f
  val moved=points.map{(it.first+dx) to (it.second+dy)}
  val path=Path().apply{moveTo(moved.first().first,moved.first().second);moved.drop(1).forEach{lineTo(it.first,it.second)}}
  val beforeGesture=aiWindowSignature()
  val duration=step.optLong("durationMs",step.optLong("duration",500L)).coerceIn(80L,60000L)
  ensureAiStepTouchGuard(path=path)
  val gesture=try{GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0L,duration)).build()}catch(_:Exception){null}
  if(gesture==null){skipFailedAiStep(steps,index,description,"تعذر إنشاء حركة السحب بعد المطابقة البصرية");return}
  val hidden=temporarilyHideFloatingOverlayForTarget(moved.first().first,moved.first().second)
  val restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
  if(!dispatchGesture(gesture,object:GestureResultCallback(){
   override fun onCompleted(g:GestureDescription?){
    if(hidden)restoreFloatingOverlayAfterTarget()
    restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
    if(aiPlanRunning)waitForUiSettled(beforeGesture,true,null,250L,{
     pauseAiStepForConfirmation(steps,index,description,"اكتمل السحب بعد المطابقة البصرية لكن لم يصل حدث يؤكد أثره")
    }){if(aiPlanRunning)runAiStep(steps,index+1)}
   }
   override fun onCancelled(g:GestureDescription?){
    if(hidden)restoreFloatingOverlayAfterTarget()
    restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
    skipFailedAiStep(steps,index,description,"تم إلغاء السحب بعد المطابقة البصرية")
   }
  },h)){
   if(hidden)restoreFloatingOverlayAfterTarget()
   restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
   skipFailedAiStep(steps,index,description,"تعذر بدء السحب بعد المطابقة البصرية")
  }
 }
 private fun dispatchAiVisualTapAt(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,description:String){
  aiStepEventBaseline=aiStepUiEventCount;aiStepLocalBaselineSignature=aiWindowLocalSignature()
  aiStepLastEventType=""
  aiStepLastEventText=""
  val before=aiWindowSignature()
  dispatchCoordinateTapSequence(steps,index,step){success->
   if(!aiPlanRunning)return@dispatchCoordinateTapSequence
   if(!success){skipFailedAiStep(steps,index,description,"تعذر تنفيذ النقرة بعد تحديد موضع الهدف");return@dispatchCoordinateTapSequence}
   waitForUiSettled(before,true,null,250L,{
    pauseAiStepForConfirmation(steps,index,description,"تم إرسال الحركة بعد التعرف البصري لكن لم يصل حدث يؤكد النتيجة")
   }){
    if(aiPlanRunning)runAiStep(steps,index+1)
   }
  }
 }
 private fun dispatchExactVpnCountryNodeClick(countryLabel:String):Boolean {
  if(!isReliableTargetLabel(countryLabel))return false
  data class CountryNode(val node:AccessibilityNodeInfo,val bounds:android.graphics.Rect)
  val matches=ArrayList<CountryNode>()
  var root:AccessibilityNodeInfo?=null
  try{
   // Resolve only inside the currently focused VPN app window. Enumerating
   // every accessibility window can collect stale or off-screen copies.
   root=rootInActiveWindow ?: run {
    ClickNoorDiagnostics.log(this,"vpn_navigation","country_active_window_missing",
     "country=$countryLabel; package=${currentForegroundPackageName()}")
    return false
   }
   val activePackage=root.packageName?.toString().orEmpty()
   val foreground=currentForegroundPackageName()
   if(activePackage.isBlank() || (foreground.isNotBlank() && activePackage!=foreground)){
    ClickNoorDiagnostics.log(this,"vpn_navigation","country_active_package_mismatch",
     "country=$countryLabel; active=$activePackage; foreground=$foreground")
    return false
   }
   val wanted=normalizeTargetLabel(countryLabel)
   val display=resources.displayMetrics
   val screen=android.graphics.Rect(0,0,display.widthPixels,display.heightPixels)
   fun addExactNode(node:AccessibilityNodeInfo){
    try{
     val textValue=node.text?.toString()?.trim().orEmpty()
     val desc=node.contentDescription?.toString()?.trim().orEmpty()
     val exact=node.isVisibleToUser && node.isEnabled &&
      ((textValue.isNotBlank() && normalizeTargetLabel(textValue)==wanted) ||
       (desc.isNotBlank() && normalizeTargetLabel(desc)==wanted))
     if(exact){
      val bounds=android.graphics.Rect()
      node.getBoundsInScreen(bounds)
      if(!bounds.isEmpty && android.graphics.Rect.intersects(screen,bounds) &&
         node.packageName?.toString()==activePackage){
       val duplicate=matches.any{it.bounds==bounds &&
        it.node.viewIdResourceName==node.viewIdResourceName &&
        it.node.packageName?.toString()==node.packageName?.toString()}
       if(!duplicate)matches.add(CountryNode(AccessibilityNodeInfo.obtain(node),android.graphics.Rect(bounds)))
      }
     }
    }catch(_:Exception){}
   }
   // Fast path: this VPN exposes a stable ID for each country title. Querying
   // that ID avoids walking hundreds/thousands of unrelated accessibility
   // nodes on every scroll frame.
   try{
    val titleNodes=root.findAccessibilityNodeInfosByViewId("$activePackage:id/countryRegionItemTitleTextView")
    titleNodes?.forEach{node->addExactNode(node);try{node.recycle()}catch(_:Exception){}}
   }catch(_:Exception){}
   // Compatibility fallback for other VPN apps or versions without that ID.
   // Stop as soon as the exact visible title is found; only collect additional
   // matches when the app exposes duplicate visible exact labels.
   var visited=0
   if(matches.isEmpty()){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    var visited=0
    while(queue.isNotEmpty() && visited++<2200){
     val node=queue.removeFirst()
     addExactNode(node)
     if(matches.isEmpty() || matches.size<2){
      for(i in 0 until node.childCount)node.getChild(i)?.let{queue.add(it)}
     }
     node.recycle()
     if(matches.size>=2)break
    }
    while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){}
   }
   if(matches.isEmpty()){
    ClickNoorDiagnostics.log(this,"vpn_navigation","country_exact_target_not_found",
     "country=$countryLabel; package=$activePackage; visited=$visited")
    return false
   }
   // Prefer the VPN app's country-title widget when it exposes a stable ID.
   // Other row children such as a flag or server count are not conflicts.
   val identified=matches.filter{it.node.viewIdResourceName?.endsWith("countryRegionItemTitleTextView")==true}
   val candidates=if(identified.isNotEmpty())identified else matches
   if(candidates.size!=1){
    val summary=candidates.take(8).joinToString(" || "){c->
     "bounds=${c.bounds.flattenToString()},class=${c.node.className},clickable=${c.node.isClickable},viewId=${c.node.viewIdResourceName}"
    }
    ClickNoorDiagnostics.log(this,"vpn_navigation","country_exact_match_ambiguous",
     "country=$countryLabel; matches=${candidates.size}; package=$activePackage; candidates=$summary")
    return false
   }
   val exact=candidates[0].node
   val targetBounds=candidates[0].bounds
   if(exact.isClickable){
    val sent=exact.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    ClickNoorDiagnostics.log(this,"vpn_navigation",
     if(sent)"country_exact_node_click_sent" else "country_exact_node_click_rejected",
     "country=$countryLabel; bounds=${targetBounds.flattenToString()}; package=$activePackage")
    return sent
   }
   // Country labels are often non-clickable TextViews inside clickable rows.
   // Use the nearest bounded clickable ancestor containing this exact label.
   var parent=try{exact.parent}catch(_:Exception){null}
   val maxRowHeight=(display.density*180f).toInt().coerceAtLeast(180)
   while(parent!=null){
    val parentBounds=android.graphics.Rect()
    parent.getBoundsInScreen(parentBounds)
    val containsTarget=parentBounds.contains(targetBounds)
    val plausibleRow=containsTarget && !parentBounds.isEmpty &&
     parentBounds.height()<=maxRowHeight &&
     parentBounds.width()<=display.widthPixels*1.05f
    if(parent.isVisibleToUser && parent.isEnabled && parent.isClickable && plausibleRow){
     val sent=parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
     ClickNoorDiagnostics.log(this,"vpn_navigation",
      if(sent)"country_exact_row_click_sent" else "country_exact_row_click_rejected",
      "country=$countryLabel; target=${targetBounds.flattenToString()}; row=${parentBounds.flattenToString()}; package=$activePackage")
     parent.recycle()
     return sent
    }
    val next=try{parent.parent}catch(_:Exception){null}
    parent.recycle()
    parent=next
   }
   // If the row exposes no clickable action, tap only the CURRENT bounds of
   // the uniquely matched semantic label, never a saved or guessed coordinate.
   val x=targetBounds.exactCenterX()
   val y=targetBounds.exactCenterY()
   val path=Path().apply{moveTo(x,y)}
   val gesture=try{
    GestureDescription.Builder()
     .addStroke(GestureDescription.StrokeDescription(path,0L,180L))
     .build()
   }catch(_:Exception){null}
   val dispatched=gesture?.let{dispatchGesture(it,null,h)}==true
   ClickNoorDiagnostics.log(this,"vpn_navigation",
    if(dispatched)"country_exact_live_bounds_gesture_sent" else "country_exact_match_not_clickable",
    "country=$countryLabel; bounds=${targetBounds.flattenToString()}; package=$activePackage; reason=no_clickable_row_ancestor")
   return dispatched
  }catch(_:Exception){
   ClickNoorDiagnostics.log(this,"vpn_navigation","country_accessibility_lookup_error",
    "country=$countryLabel; package=${currentForegroundPackageName()}")
   return false
  }finally{
   matches.forEach{try{it.node.recycle()}catch(_:Exception){}}
   try{root?.recycle()}catch(_:Exception){}
  }
 }
 private fun dispatchAiResolvedTargetTap(label:String,strategyKey:String=""):Boolean {
  // Resolve the element's CURRENT bounds on every attempt. This is a safe
  // coordinate fallback only after the named element has actually been found.
  val center=findAiVisualTargetCenter(label) ?: return false
  if(center.first<0f || center.second<0f)return false
  val hidden=temporarilyHideFloatingOverlayForTarget(center.first,center.second)
  val path=Path().apply{moveTo(center.first,center.second)}
  val gesture=try{
   GestureDescription.Builder()
    .addStroke(GestureDescription.StrokeDescription(path,0L,tapDuration.coerceIn(120L,1000L)))
    .build()
  }catch(_:Exception){
   if(hidden)restoreFloatingOverlayAfterTarget()
   return false
  }
  aiGestureDispatchInProgress=true
  val accepted=try{
   dispatchGesture(gesture,object:GestureResultCallback(){
    override fun onCompleted(gestureDescription:GestureDescription?){
     aiGestureDispatchInProgress=false
     if(hidden)restoreFloatingOverlayAfterTarget()
     statusLabel?.text="تم النقر بإحداثيات العنصر بعد العثور عليه بالاسم: $label"
    }
    override fun onCancelled(gestureDescription:GestureDescription?){
     aiGestureDispatchInProgress=false
     if(hidden)restoreFloatingOverlayAfterTarget()
     clearStepStrategy(strategyKey)
     statusLabel?.text="تم العثور على الهدف لكن أندرويد ألغى نقرة موضعه — ستُجرّب طريقة بديلة"
    }
   },h)
  }catch(_:Exception){false}
  if(!accepted){
   aiGestureDispatchInProgress=false
   if(hidden)restoreFloatingOverlayAfterTarget()
  }
  return accepted
 }
 private fun normalizeTargetLabel(value:String):String{
  return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
   .replace(Regex("[\\u064B-\\u065F\\u0670]"),"")
   .replace(Regex("[\\u0622\\u0623\\u0625]"),"ا")
   .replace('ى','ي').replace(Regex("\\s+")," ").trim().lowercase(java.util.Locale.ROOT)
 }
 private fun isReliableTargetLabel(raw:String):Boolean{
  val value=normalizeTargetLabel(raw)
  if(value.length<3 || value.length>100)return false
  if(value.matches(Regex("[0-9\\s.,:_/-]+")))return false
  val generic=setOf("متعرف عليها","غير معروف","زر","button","textview","imageview","view","click","tap","unknown","image","نقرة بدون نص","ضغط بدون نص","سحب مسجل","بدون نص","بدون اسم")
  if(value in generic)return false
  if(value.matches(Regex("(android\\.)?[a-z0-9_.$]+(layout|button|textview|imageview)")))return false
  return true
 }
 private fun targetLabelEquals(candidate:String,wanted:String):Boolean{
  if(!isReliableTargetLabel(wanted) || candidate.isBlank())return false
  return normalizeTargetLabel(candidate)==normalizeTargetLabel(wanted)
 }
 private fun targetLabelContains(candidate:String,wanted:String):Boolean{
  if(!isReliableTargetLabel(wanted) || normalizeTargetLabel(wanted).length<4 || candidate.isBlank())return false
  val candidateValue=normalizeTargetLabel(candidate)
  val wantedValue=normalizeTargetLabel(wanted)
  return candidateValue==wantedValue || candidateValue.startsWith("$wantedValue ") || candidateValue.endsWith(" $wantedValue") || candidateValue.contains(" $wantedValue ")
 }
 private fun isReferenceApprovedForActivePath():Boolean{
  // References are captured and saved automatically per route step. There is
  // intentionally no approval gate: a saved route identity is sufficient.
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val name=prefs.getString("activeReferenceRouteName","").orEmpty().ifBlank{
   prefs.getString("activeSavedPath","").orEmpty()
  }.trim()
  if(name.isBlank())return false
  val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
  val paths=try{org.json.JSONObject(library.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  return (paths.optJSONArray(name)?.length() ?: 0)>0
 }
 private fun targetLabelsForStep(step:org.json.JSONObject):List<String>{
  val isCountryStep=step.optBoolean("vpnCountrySelectStep",false)
  val isServerStep=step.optBoolean("vpnServerSelectStep",false)
  // VPN navigation is strict: stale generic text captured from an earlier screen
  // must never outrank the explicitly configured country/server name.
  val explicitVpnLabel=when{
   isCountryStep->step.optString("vpnCountryName").trim()
   isServerStep->step.optString("vpnServerName").trim()
   else->""
  }
  val readable=if(isCountryStep || isServerStep){
   listOf(explicitVpnLabel.ifBlank{
    listOf("targetLabel","text","contentDescription")
     .map{step.optString(it).trim()}.firstOrNull{it.isNotBlank()}.orEmpty()
   })
  }else{
   (if(step.optString("vpnCountryName").isNotBlank()) listOf(step.optString("vpnCountryName").trim()) else emptyList()) +
    listOf("targetLabel","text","contentDescription","recognizedImageName","imageLabel","visualLabel")
     .map{step.optString(it).trim()}
  }
  val ids=if(isCountryStep || isServerStep) emptyList() else listOf("viewIdResourceName","viewId")
   .map{step.optString(it).trim().substringAfterLast("/").substringAfterLast(":")}
  val dynamicMatch=step.optBoolean("dynamicTargetMatch",false) || step.optBoolean("captureNumericId",false)
  val stableAnchors=if(dynamicMatch && !isCountryStep && !isServerStep) readable.flatMap{raw->
   normalizeTargetLabel(raw).split(Regex("[^\\p{L}\\p{N}]+"))
    .filter{it.length>=3 && isReliableTargetLabel(it)}
  } else emptyList()
  // Only use generic server-menu aliases when no concrete server name was saved.
  // A visible menu label must not satisfy a named server-selection step.
  val vpnMenuAliases=if(isServerStep && explicitVpnLabel.isBlank())
   listOf("فتح لائحة التنقل","فتح قائمة التنقل","قائمة الخوادم","اختر خادم","Choose server","Open navigation drawer")
  else emptyList()
  return (readable+ids+stableAnchors+vpnMenuAliases).filter{isReliableTargetLabel(it)}.distinct()
 }
 private fun stepStrategyKey(step:org.json.JSONObject,index:Int):String{
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val path=prefs.getString("activeSavedPath","").orEmpty()
  val recorded=step.optLong("recordedAt",0L)
  val x=step.optDouble("x",-1.0).toLong()
  val y=step.optDouble("y",-1.0).toLong()
  val labelSource=if(step.optBoolean("numberedFileByCycle",false))
   step.optString("numberedFirstName")+"|"+step.optString("numberedLastName")
   else step.optString("targetLabel").ifBlank{step.optString("text")}
  val label=normalizeTargetLabel(labelSource).hashCode()
  return "$path|$index|$recorded|"+step.optString("type")+"|$x|$y|$label"
 }
 private fun preferredStepStrategy(key:String):String{
  if(key.isBlank())return ""
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val map=try{org.json.JSONObject(prefs.getString("stepExecutionStrategies","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  return map.optString(key,"")
 }
 private fun saveStepStrategy(key:String,strategy:String){
  if(key.isBlank() || strategy !in setOf("semantic","live_bounds","coordinates"))return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val map=try{org.json.JSONObject(prefs.getString("stepExecutionStrategies","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  map.put(key,strategy)
  while(map.length()>500){
   val iterator=map.keys()
   if(iterator.hasNext())map.remove(iterator.next()) else break
  }
  prefs.edit().putString("stepExecutionStrategies",map.toString()).apply()
 }
 private fun clearStepStrategy(key:String){
  if(key.isBlank())return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val map=try{org.json.JSONObject(prefs.getString("stepExecutionStrategies","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  map.remove(key)
  prefs.edit().putString("stepExecutionStrategies",map.toString()).apply()
 }
 private fun performAiTapWithStrategy(step:org.json.JSONObject,strategyKey:String=""):String?{
  // A VPN country must never use generic text-click scoring (which can climb
  // to a broad clickable parent) or a remembered coordinate strategy.
  if(step.optBoolean("vpnCountrySelectStep",false)){
   val country=step.optString("vpnCountryName").trim()
   if(country.isBlank())return null
   // Country selection is stricter than ordinary named taps: never dispatch a
   // coordinate gesture. Click only the exact accessible country node, or a
   // clickable row whose complete accessible subtree contains that country
   // label and no neighboring server labels.
   val exactCountryClick=dispatchExactVpnCountryNodeClick(country)
   if(exactCountryClick){saveStepStrategy(strategyKey,"semantic");return "semantic"}
   return null
  }
  val labels=targetLabelsForStep(step)
  val preferred=preferredStepStrategy(strategyKey)
  val ordered=if(preferred=="live_bounds") listOf("live_bounds","semantic")
   else listOf("semantic","live_bounds")
  for(strategy in ordered){
   for(label in labels){
    val succeeded=if(strategy=="semantic")clickText(label) else dispatchAiResolvedTargetTap(label,strategyKey)
    if(succeeded){
     saveStepStrategy(strategyKey,strategy)
     return strategy
    }
   }
  }
  return null
 }
 private fun performAiTap(step:org.json.JSONObject):Boolean{
  if(!step.optBoolean("monitor",true) && !step.optBoolean("waitForTarget",false)){
   val x=step.optDouble("x",-1.0).toFloat()
   val y=step.optDouble("y",-1.0).toFloat()
   if(x>=0f && y>=0f){tap(x,y);return true}
  }
  return performAiTapWithStrategy(step)!=null
 }

 private fun performAiTapWithHiddenMenu(step:org.json.JSONObject,strategyKey:String=""):Boolean{
  val hidden=temporarilyHideFloatingOverlayForTarget(
   step.optDouble("x",-1.0).toFloat(),step.optDouble("y",-1.0).toFloat()
  )
  val success=if(strategyKey.isBlank())performAiTap(step) else performAiTapWithStrategy(step,strategyKey)!=null
  if(hidden){
   if(success)h.postDelayed({restoreFloatingOverlayAfterTarget()},250L)
   else restoreFloatingOverlayAfterTarget()
  }
  return success
 }
 private fun buildNumberedFileStep(original:org.json.JSONObject,cycleNumber:Int):org.json.JSONObject{
  val copy=org.json.JSONObject(original.toString())
  val firstName=copy.optString("numberedFirstName")
  val lastName=copy.optString("numberedLastName")
  val hasStepRange=firstName.isNotBlank() && lastName.isNotBlank() &&
   copy.optInt("numberedStart",0)>0 && copy.optInt("numberedEnd",0)>=copy.optInt("numberedStart",0)
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val pathName=prefs.getString("activeSavedPath","").orEmpty()
  val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
  val config=try{org.json.JSONObject(library.getString("pathNumbering","{}").orEmpty()).optJSONObject(pathName)}catch(_:Exception){null}
  val start=if(hasStepRange)copy.optInt("numberedStart") else config?.optInt("start",1) ?: 1
  val end=if(hasStepRange)copy.optInt("numberedEnd") else config?.optInt("end",0) ?: 0
  val number=start+(cycleNumber-1)
  if(end>0 && number>end){
   statusLabel?.text="وصل ترقيم الملفات إلى آخر ملف محدد: "+lastName
   return copy.put("numberedRangeFinished",true)
  }
  val prefix=if(hasStepRange)copy.optString("numberedPrefix") else config?.optString("prefix").orEmpty()
  val suffix=if(hasStepRange)copy.optString("numberedSuffix") else config?.optString("suffix").orEmpty()
  val width=if(hasStepRange)copy.optInt("numberedWidth",1).coerceIn(1,12) else config?.optInt("width",1)?.coerceIn(1,12) ?: 1
  val updated=if(prefix.isNotEmpty() || suffix.isNotEmpty()) prefix+number.toString().padStart(width,'0')+suffix else {
   val source=copy.optString("targetLabel").ifBlank{copy.optString("text")}
   val match=Regex("(?<![0-9])([0-9]+)(?![0-9])").findAll(source).lastOrNull()
   if(match==null){statusLabel?.text="تعذر تحديد رقم الملف في اسم الهدف — الخطوة "+(aiCurrentStepIndex+1);return copy}
   source.substring(0,match.range.first)+number.toString().padStart(width,'0')+source.substring(match.range.last+1)
  }
  copy.put("targetLabel",updated).put("text",updated).put("numberedDesiredNumber",number)
   .put("numberedSearchPrefix",prefix).put("numberedSearchSuffix",suffix)
   .put("monitor",true).put("coordinateOnly",false)
  return copy
 }
 private fun visibleNumberedFileRange(step:org.json.JSONObject):Pair<Int,Int>?{
  val prefix=step.optString("numberedSearchPrefix")
  val suffix=step.optString("numberedSearchSuffix")
  if(prefix.isBlank() && suffix.isBlank())return null
  val root=rootInActiveWindow?:return null
  val numbers=ArrayList<Int>()
  fun visit(node:AccessibilityNodeInfo){
   val candidates=listOf(node.text?.toString().orEmpty(),node.contentDescription?.toString().orEmpty())
   for(value in candidates){
    val label=value.trim()
    if(label.startsWith(prefix) && label.endsWith(suffix)){
     val middle=label.substring(prefix.length,label.length-suffix.length)
     middle.toIntOrNull()?.let{numbers.add(it)}
    }
   }
   for(i in 0 until node.childCount){
    val child=node.getChild(i)?:continue
    try{visit(child)}finally{child.recycle()}
   }
  }
  try{visit(root)}catch(_:Exception){}finally{root.recycle()}
  // Preserve visual order: the first and last visible numbers reveal whether
  // this file manager currently sorts ascending or descending by filename.
  return if(numbers.isEmpty())null else numbers.first() to numbers.last()
 }
 private fun resolveInstalledAppPackage(label:String):String{
  val wanted=label.trim()
  if(wanted.isBlank())return ""
  return try{
   val apps=packageManager.getInstalledApplications(0)
   val exact=apps.filter{app->
    try{packageManager.getApplicationLabel(app).toString().trim().equals(wanted,true)}catch(_:Exception){false}
   }
   if(exact.size==1)exact.first().packageName else if(exact.size>1)"" else {
    val partial=apps.filter{app->
     try{packageManager.getApplicationLabel(app).toString().trim().equals(wanted,true) ||
      packageManager.getApplicationLabel(app).toString().trim().contains(wanted,true)}catch(_:Exception){false}
    }
    if(partial.size==1)partial.first().packageName else ""
   }
  }catch(_:Exception){""}
 }
 // Detect a failed launch from either the Android launcher OR an app-cloner
 // container. In cloners, the foreground package may remain the same while
 // the cloned app is displayed, so compare the accessible window signature too.
 private fun retryAppIconUntilStable(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,label:String,onDone:()->Unit):Boolean{
  val initialPackage=currentForegroundPackageName()
  if(initialPackage.isBlank() || label.isBlank())return false
  val baselineSignature=aiWindowSignature()
  if(baselineSignature.isBlank())return false
  var attempts=1
  var sawAppScreen=false
  var appScreenSince=0L
  var attemptStarted=android.os.SystemClock.elapsedRealtime()
  lateinit var poll:Runnable
  poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiCurrentStepIndex!=index)return
    if(aiPlanPaused || aiPlanPauseRequested || aiManualTouchActive){
     h.postDelayed(this,180L);return
    }
    val foreground=currentForegroundPackageName()
    val signature=aiWindowSignature()
    val now=android.os.SystemClock.elapsedRealtime()
    val iconVisible=findAiVisualTargetCenter(label)!=null
    val returnedToContainer=foreground==initialPackage && iconVisible &&
     (sawAppScreen || now-attemptStarted>=2800L)
    val openedSeparatePackage=foreground.isNotBlank() &&
     foreground!=initialPackage && foreground!=this@ClickAccessibilityService.packageName
    val openedInsideCloner=foreground==initialPackage && !iconVisible &&
     signature.isNotBlank() && signature!=baselineSignature

    if(openedSeparatePackage || openedInsideCloner){
     if(!sawAppScreen){sawAppScreen=true;appScreenSince=now}
     if(now-appScreenSince>=1400L){
      statusLabel?.text="تم فتح التطبيق داخل الناسخ/الحاوية واستقر — متابعة المسار"
      onDone()
      return
     }
     statusLabel?.text="التطبيق فتح — التحقق من استقراره"
     h.postDelayed(this,220L)
     return
    }

    if(returnedToContainer || (!sawAppScreen && now-attemptStarted>=2800L)){
     if(attempts>=3){
      pauseAiStepForConfirmation(steps,index,label,"عاد تطبيق الناسخ إلى شاشة الأيقونة بعد 3 محاولات لفتح التطبيق")
      return
     }
     // Never send a blind coordinate tap: confirm that the same named icon is
     // visible in the cloner's current accessibility tree before retrying it.
     if(findAiVisualTargetCenter(label)==null){
      statusLabel?.text="رجع لناسخ التطبيقات — انتظار ظهور أيقونة التطبيق المستنسخ"
      h.postDelayed(this,300L)
      return
     }
     attempts++
     sawAppScreen=false
     appScreenSince=0L
     attemptStarted=now
     statusLabel?.text="رجع لناسخ التطبيقات — إعادة النقر على نفس الأيقونة ("+attempts+"/3)"
     h.postDelayed({
      if(aiPlanRunning && aiCurrentStepIndex==index){
       if(performAiTapWithStrategy(step,stepStrategyKey(step,index))==null){
        statusLabel?.text="الأيقونة ظاهرة لكن تعذر إعادة النقر — إعادة الفحص"
       }
       h.postDelayed(poll,260L)
      }
     },260L)
     return
    }
    statusLabel?.text="انتظار استقرار التطبيق داخل ناسخ التطبيقات"
    h.postDelayed(this,220L)
   }
  }
  statusLabel?.text="تم الضغط على أيقونة التطبيق — التحقق من فتحه داخل الناسخ"
  h.postDelayed(poll,250L)
  return true
 }
 private fun isAndroidVpnTransportActive():Boolean{
  return try{
   val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
   val active=cm.activeNetwork ?: return false
   cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true
  }catch(_:Exception){false}
 }
 private fun isValidatedPhysicalDefaultNetwork():Boolean{
  return try{
   val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
   val active=cm.activeNetwork ?: return false
   val caps=cm.getNetworkCapabilities(active) ?: return false
   !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
     caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
  }catch(_:Exception){false}
 }
 private fun hasAndroidVpnConnectionForPackage(expectedPackage:String):Boolean{
  return expectedPackage.isNotBlank()&&isExternalVpnConnectedForPackage(expectedPackage)
 }
 // After Android reports a VPN tunnel, verify usable internet and measure
 // throughput on that exact VPN Network off the route/UI thread. When a country has
 // a server step, measure only the selected server; test the country itself only
 // when that country has no server step.
 private fun startVpnBackgroundPostOpenCheck(steps:org.json.JSONArray,index:Int,expectedPackage:String){
  var country=""
  var server=""
  for(i in 0..index.coerceAtMost(steps.length()-1)){
   val item=steps.optJSONObject(i)?:continue
   if(item.optBoolean("vpnCountrySelectStep",false))
    country=item.optString("vpnCountryName").ifBlank{item.optString("targetLabel")}.trim()
   if(item.optString("vpnCountryBoundary")=="start")
    country=item.optString("vpnCountryName").trim().ifBlank{country}
   if(item.optBoolean("vpnServerSelectStep",false))
    server=listOf("vpnServerName","targetLabel","text","contentDescription","label")
     .map{item.optString(it).trim()}.firstOrNull{it.isNotBlank()}.orEmpty()
  }
  val unitName=if(server.isNotBlank())server
   else country.ifBlank{"دولة بدون سيرفر"}
  // A country with a server is navigation metadata only, not a separate test unit.
  // Keep its name in the result for context, but key/display the measurement by server.
  val unitKey=if(server.isNotBlank())"$expectedPackage|server:$server|step:$index"
   else "$expectedPackage|$country|country-only|step:$index"
  Thread{
   val checkedAt=System.currentTimeMillis()
   var network:android.net.Network?=null
   var proof=org.json.JSONObject().put("exitCheckStatus","vpn_network_unavailable")
   var speed=org.json.JSONObject().put("speedStatus","skipped_no_verified_vpn")
   try{
    val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val deadline=android.os.SystemClock.elapsedRealtime()+2500L
    while(android.os.SystemClock.elapsedRealtime()<deadline&&network==null){
     network=cm.allNetworks.firstOrNull{n->
      val caps=cm.getNetworkCapabilities(n)
      caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)&&
       caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
     }
     if(network==null)try{Thread.sleep(60L)}catch(_:InterruptedException){Thread.currentThread().interrupt();break}
    }
    if(network!=null){
     proof=inspectVpnExit(network!!,fast=true)
     val realInternet=proof.optString("exitCheckStatus")=="verified"&&proof.optString("exitIp").isNotBlank()
     if(realInternet&&!aiVpnQuickRouteTestMode){
      val token=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("token","").orEmpty()
      speed=measureVpnThroughput(network!!,token,fast=true)
     }else if(realInternet){
      speed.put("speedStatus","skipped_by_quick_test")
     }
    }
   }catch(e:Exception){
    android.util.Log.w("ClickNoor","Background post-Open VPN check failed",e)
    proof.put("failure",e.javaClass.simpleName)
   }
   val passed=proof.optString("exitCheckStatus")=="verified"&&proof.optString("exitIp").isNotBlank()
   val down=speed.optDouble("downloadMbps",-1.0)
   val up=speed.optDouble("uploadMbps",-1.0)
   val grade=if(!passed)"غير مكتمل" else if(aiVpnQuickRouteTestMode)
    "اتصال حقيقي — قياس السرعة متجاوز في الاختبار السريع" else when{
    down>=10.0&&up>=2.0->"ممتاز"
    down>=5.0&&up>0.0->"قوي"
    down>=2.0&&up>0.0->"متوسط"
    down>0.0||up>0.0->"ضعيف"
    else->"اتصال حقيقي — قياس السرعة غير متاح"
   }
   val result=org.json.JSONObject().put("unit",unitName).put("unitKey",unitKey)
    .put("package",expectedPackage).put("country",country).put("server",server)
    .put("countryOnly",server.isBlank()).put("vpnConnected",network!=null)
    .put("internetValidated",passed).put("passed",passed).put("grade",grade)
    .put("measurement","background_post_open").put("checkedAt",checkedAt)
   val proofKeys=proof.keys();while(proofKeys.hasNext()){val k=proofKeys.next();result.put(k,proof.get(k))}
   val speedKeys=speed.keys();while(speedKeys.hasNext()){val k=speedKeys.next();result.put(k,speed.get(k))}
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val all=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}
    catch(_:Exception){org.json.JSONObject()}
   all.put(unitKey,result)
   prefs.edit().putString("externalVpnCountryPreflightResults",all.toString()).apply()
   if(passed)refreshExternalVpnCountryRanking(expectedPackage)
   h.post{
    if(aiPlanRunning&&aiVpnProfileIndex>=0&&aiCurrentStepIndex==index){
     statusLabel?.text=if(passed)
      "$unitName: تم تأكيد الإنترنت عبر VPN — فحص السرعة في الخلفية"
      else "$unitName: لم يثبت اتصال الإنترنت عبر VPN؛ لم يبدأ قياس السرعة"
    }
   }
  }.start()
 }

 // Verify Open using Android VPN transport state only. Real VPN exit/internet
 // validation belongs to the VPN test wait, which uses the user-configured timeout.
 // If retries are needed, allow exactly two additional attempts.
 private val vpnFixedTimingHandler by lazy {
  android.os.HandlerThread("ClickNoorVpnFixedTiming").apply{start()}.let{Handler(it.looper)}
 }
 private fun postVpnFixedDelay(delayMs:Long, action:()->Unit){
  // Dedicated timing looper: route speed/adaptive delays never scale these waits.
  vpnFixedTimingHandler.postDelayed({h.post{action()}},delayMs.coerceAtLeast(0L))
 }
 private var aiVpnOpenVerificationSequence=0L
 private var aiVpnOpenVerificationIndex=-1
 private var aiVpnOpenVerificationOwner=0L
 private fun verifyVpnOpenAfterTap(
  steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,expectedPackage:String,
  wasConnectedBefore:Boolean,onVerified:()->Unit,retryAttempt:Int=0,verificationOwner:Long=0L
 ){
  val owner=if(verificationOwner!=0L){
   if(aiVpnOpenVerificationIndex!=index||aiVpnOpenVerificationOwner!=verificationOwner)return
   verificationOwner
  }else{
   if(aiVpnOpenVerificationIndex==index){
    android.util.Log.w("ClickNoor","Ignored duplicate VPN Open verification for step ${index+1}")
    return
   }
   aiVpnOpenVerificationSequence++
   aiVpnOpenVerificationIndex=index
   aiVpnOpenVerificationOwner=aiVpnOpenVerificationSequence
   aiVpnOpenVerificationOwner
  }
  fun releaseVerificationLock(){
   if(aiVpnOpenVerificationOwner==owner){aiVpnOpenVerificationIndex=-1;aiVpnOpenVerificationOwner=0L}
  }
  val timeout=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getLong("externalVpnServerConnectTimeoutMs",30000L).coerceIn(5000L,120000L)
  // Re-sample Android transport after the Open tap. The pre-tap flag can be stale
  // by the time verification starts (for example, ClickNoor DNS VPN was revoked).
  val vpnTransportAtVerificationStart=isAndroidVpnTransportActive()
  ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_verification_started",
   "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; wasConnectedBefore=$wasConnectedBefore; vpnTransportBefore="+vpnTransportAtVerificationStart+"; packageConnectedBefore="+hasAndroidVpnConnectionForPackage(expectedPackage)+"; timeoutMs=$timeout; foreground="+currentForegroundPackageName())
  // Pause the slower quality monitor while Open intentionally toggles the VPN.
  stopAiVpnBackgroundMonitor()
  aiVpnExternalTunnelVerified=false
  val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
  var phaseStarted=android.os.SystemClock.elapsedRealtime()
  // Each selected server gets exactly the timeout configured in VPN Manager.
  // For an already-connected tunnel, start its connection deadline only after
  // the reconnect tap is sent (the initial Open tap is the disconnect toggle).
  var connectionDeadlineAt=if(wasConnectedBefore && vpnTransportAtVerificationStart)0L else phaseStarted+timeout
  var disconnectConfirmedPolls=0
  var reconnectTapSent=false
  var reconnectTapInFlight=false
  var handoffPending=false
  var finished=false
  vpnAdditionalTapsCancelled=!getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("vpnAdditionalReconnectTapsEnabled",true)
  vpnAdditionalTapCancellationAvailable=true
  var phase=if(wasConnectedBefore)"disconnect" else "verify"
  var networkCallback:ConnectivityManager.NetworkCallback?=null
  var poll:Runnable?=null
  fun unregisterNetworkWatcher(){
   val callback=networkCallback
   networkCallback=null
   if(callback!=null)try{cm.unregisterNetworkCallback(callback)}catch(_:Exception){}
  }
  fun saveResult(passed:Boolean,failure:String=""){
   val result=org.json.JSONObject().put("package",expectedPackage)
    .put("passed",passed).put("wasConnectedBefore",wasConnectedBefore)
    .put("forcedDisconnect",wasConnectedBefore).put("reconnected",reconnectTapSent)
    .put("checkedAt",System.currentTimeMillis())
   if(failure.isNotBlank())result.put("failure",failure)
   getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
    .putString("externalVpnOpenVerificationLastResult",result.toString()).apply()
  }
  fun retrySameOpen(reason:String){
   if(finished)return
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_connection_failed",
    "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; reason=$reason; phase=$phase; elapsedMs="+(android.os.SystemClock.elapsedRealtime()-phaseStarted)+"; timeoutMs=$timeout; vpnTransport="+isAndroidVpnTransportActive()+"; packageConnection="+hasAndroidVpnConnectionForPackage(expectedPackage)+"; foreground="+currentForegroundPackageName()+"; currentStep="+aiCurrentStepIndex+"; paused=$aiPlanPaused")
   // Never send another Open toggle after the bounded verification attempts.
   // A failed server must be recorded and the next saved server tried in the
   // same repeat; the ClickNoor DNS tunnel remains suppressed after Open.
   finished=true
   vpnAdditionalTapCancellationAvailable=false
   unregisterNetworkWatcher()
   releaseVerificationLock()
   saveResult(false,reason+"_no_extra_open_taps")
   val failedLabel=step.optString("vpnServerName").trim()
    .ifBlank{step.optString("targetLabel").trim()}
    .ifBlank{step.optString("text").trim()}
    .ifBlank{"خادم VPN في الخطوة "+(index+1)}
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_server_connection_failed",
    "server=$failedLabel; package=$expectedPackage; reason=$reason; action=try_next_saved_server_in_same_repeat")
   recordAiCycleIssue(aiPlanCyclesDone+1,index,failedLabel,
    "فشل اتصال VPN بالخادم «$failedLabel» بعد انتهاء مهلة التحقق: $reason؛ سيتم تجربة الخادم البديل داخل نفس التكرار",
    step,"vpn_server_connection_failed")
   statusLabel?.text="فشل الاتصال بالخادم «"+failedLabel+"» — إيقاف الحجب وتجهيز الخادم البديل"
   stopDnsFilterAfterExternalVpnOpen{
    if(!aiPlanRunning)return@stopDnsFilterAfterExternalVpnOpen
    val moved=prepareVpnServerFallbackFromExternalHome(
     steps,index,failedLabel,"server_connection_failed_after_timeout:$reason")
    if(moved)return@stopDnsFilterAfterExternalVpnOpen
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_server_no_alternative_available",
     "server=$failedLabel; package=$expectedPackage; reason=$reason; action=pause_without_claiming_connection")
    statusLabel?.text="فشل الاتصال بالخادم «"+failedLabel+"» — لا يوجد خادم بديل محفوظ بعده؛ المسار متوقف"
    pauseAiStepForConfirmation(steps,index,"Open",
     "فشل الاتصال بالخادم «$failedLabel» بعد انتهاء مهلة التحقق، ولم يوجد خادم بديل محفوظ بعده. لم يتم اعتبار الاتصال ناجحًا ولم يتم الانتقال إلى المسار العادي.")
   }
  }
  fun finishVerified(){
   if(finished||handoffPending)return
   // Keep the original build-2249 verification path for VPN test and inspection.
   // The post-DNS external-owner handoff below is exclusive to repeated route execution.
   if(aiVpnProfileTestMode||aiVpnQuickRouteTestMode||aiVpnSpeedInspectionMode){
    if(!isAndroidVpnTransportActive()){
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_false_confirmation_blocked",
      "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=$phase; reason=android_vpn_transport_not_active")
     return
    }
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_connection_confirmed",
     "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=$phase; reconnectTapSent=$reconnectTapSent; vpnTransport="+isAndroidVpnTransportActive()+"; packageConnection="+hasAndroidVpnConnectionForPackage(expectedPackage))
    finished=true
    vpnAdditionalTapCancellationAvailable=false
    unregisterNetworkWatcher()
    releaseVerificationLock()
    saveResult(true)
    if(aiVpnQuickRouteTestMode)aiVpnQuickVerifiedOpenCount++
    if(aiPlanRunning&&!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&aiVpnProfileIndex>=0)aiVpnExternalTunnelVerified=true
    statusLabel?.text=if(wasConnectedBefore)
     "تم تأكيد فصل اتصال VPN القديم وإعادة تشغيله — إيقاف حجب ClickNoor لهذا التكرار"
     else "تم تأكيد نفق VPN بعد Open — إيقاف حجب ClickNoor لهذا التكرار"
    stopDnsFilterAfterExternalVpnOpen{onVerified()}
    return
   }
   // Android exposes a VPN transport for ClickNoor's DNS tunnel too. A generic
   // TRANSPORT_VPN signal while that tunnel is running is not proof of the
   // selected external VPN. Stop the DNS tunnel first, then verify ownership.
   if(!isAndroidVpnTransportActive()){
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_false_confirmation_blocked",
     "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=$phase; reason=android_vpn_transport_not_active")
    return
   }
   handoffPending=true
   // A previously-connected VPN deliberately has no deadline while the old
   // tunnel is being disconnected. Start a fresh server-owner verification
   // budget at the actual DNS-to-external-VPN handoff, otherwise deadline=0
   // lets owner polling continue forever across repeats.
   phase="post_dns_handoff"
   phaseStarted=android.os.SystemClock.elapsedRealtime()
   connectionDeadlineAt=phaseStarted+timeout
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_owner_handoff_deadline_started",
    "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; timeoutMs=$timeout; deadlineStartedAt=$phaseStarted; vpnTransport="+isAndroidVpnTransportActive()+"; foreground="+currentForegroundPackageName())
   statusLabel?.text="تم رصد نفق VPN — إيقاف نفق ClickNoor والتحقق من مالك الاتصال الخارجي…"
   stopDnsFilterAfterExternalVpnOpen{
    h.postDelayed({
     if(finished)return@postDelayed
     // Owner attribution can lag behind Android's VPN transport handoff.
     // Wait for the configured timeout before declaring the connection failed.
     val ownerCheck=object:Runnable{
      override fun run(){
       if(finished||!aiPlanRunning||aiCurrentStepIndex!=index)return
       val transport=isAndroidVpnTransportActive()
       val dnsStillRunning=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getBoolean("clickNoorDnsVpnRunning",false)
       val packageOwner=transport&&hasAndroidVpnConnectionForPackage(expectedPackage)
       val foregroundPackage=currentForegroundPackageName()
       // Only the normal route's pre-repeat handoff may use foreground + VPN
       // transport after ClickNoor DNS has stopped. Dedicated VPN test modes
       // retain strict package-owner verification unchanged.
       val routeHandoffEligible=aiPlanRunning&&!aiVpnQuickRouteTestMode&&!aiVpnProfileTestMode
       // Android's active VPN transport plus the selected VPN app actually in
       // foreground, after ClickNoor DNS has stopped, is the reliable handoff
       // evidence on devices where VpnService owner attribution is unavailable.
       val normalRouteHandoff=routeHandoffEligible&&transport&&!dnsStillRunning&&
        expectedPackage.isNotBlank()&&foregroundPackage==expectedPackage
       val now=android.os.SystemClock.elapsedRealtime()
       ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","vpn_open_external_owner_checked",
        "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; dnsRunning=$dnsStillRunning; vpnTransport=$transport; packageConnection=$packageOwner; foreground=$foregroundPackage; normalRouteHandoff=$normalRouteHandoff; routeHandoffEligible=$routeHandoffEligible; quickRouteTest=$aiVpnQuickRouteTestMode; profileTest=$aiVpnProfileTestMode; deadlineRemainingMs="+(connectionDeadlineAt-now).coerceAtLeast(0L)+"; elapsedMs="+(now-phaseStarted)+"; timeoutMs=$timeout")
       if(transport&&(packageOwner||normalRouteHandoff)){
        finished=true
        handoffPending=false
        vpnAdditionalTapCancellationAvailable=false
        unregisterNetworkWatcher()
        releaseVerificationLock()
        saveResult(true)
        if(aiVpnQuickRouteTestMode)aiVpnQuickVerifiedOpenCount++
        if(aiPlanRunning&&!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&aiVpnProfileIndex>=0)aiVpnExternalTunnelVerified=true
        ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","vpn_open_connection_confirmed",
         "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=post_dns_handoff; reconnectTapSent=$reconnectTapSent; vpnTransport=$transport; packageConnection=$packageOwner; waitedMs="+(now-phaseStarted))
        statusLabel?.text=if(wasConnectedBefore)
         "تم تأكيد اتصال VPN الخارجي بعد فصل حجب ClickNoor"
         else "تم تأكيد نفق VPN الخارجي بعد Open"
        onVerified()
        return
       }
       if(connectionDeadlineAt>0L&&now>=connectionDeadlineAt){
        handoffPending=false
        retrySameOpen(if(!transport)"external_vpn_not_active_after_timeout_"+timeout+"ms" else "vpn_owner_unverified_after_timeout_"+timeout+"ms")
        return
       }
       statusLabel?.text="تم رصد نفق VPN — جارٍ انتظار تأكيد التطبيق المالك ضمن المهلة المحددة…"
       h.postDelayed(this,250L)
      }
     }
     ownerCheck.run()
    },300L)
   }
  }
  fun tapOpenAgain(onComplete:(Boolean)->Unit){
   // Replay the same dispatch mode as the saved Open step. Coordinate-only
   // Open steps must go through the guarded coordinate dispatcher; routing
   // them through semantic matching loses their recorded tap and can search
   // for an unrelated label (for example, the selected country "Berlin").
   // VPN Open is a toggle and must always be one physical tap per attempt,
   // regardless of a multi-tap count accidentally saved on the route step.
   val openStep=org.json.JSONObject(step.toString()).put("tapCount",1).put("_vpnOpenSingleDispatch",true)
   val labels=targetLabelsForStep(openStep)
   val coordinateDispatch=openStep.optBoolean("coordinateOnly",false) ||
    !openStep.optBoolean("monitor",true) || labels.isEmpty()
   if(coordinateDispatch){
    dispatchCoordinateTapSequence(steps,index,openStep){sent->onComplete(sent)}
   }else{
    onComplete(performAiTapWithHiddenMenu(openStep,stepStrategyKey(openStep,index)))
   }
  }
  fun sendAdditionalReconnectTap(attempt:Int){
   if(finished||!aiPlanRunning||aiCurrentStepIndex!=index)return
   if(vpnAdditionalTapsCancelled){
    retrySameOpen("new_vpn_tunnel_not_detected")
    return
   }
   if(isAndroidVpnTransportActive()){
    finishVerified()
    return
   }
   if(attempt>2){
    retrySameOpen("new_vpn_tunnel_not_detected_after_two_additional_taps")
    return
   }
   phase="additional_tap"
   phaseStarted=android.os.SystemClock.elapsedRealtime()
   tapOpenAgain{sent->
    if(finished||!aiPlanRunning||aiCurrentStepIndex!=index)return@tapOpenAgain
    if(!sent){retrySameOpen("additional_reconnect_tap_${attempt}_failed");return@tapOpenAgain}
    statusLabel?.text="تم تنفيذ النقرة الإضافية ${attempt} — انتظار 3 ثوانٍ للتحقق"
    phase="additional_settling"
    phaseStarted=android.os.SystemClock.elapsedRealtime()
    postVpnFixedDelay(3000L){
     if(finished||!aiPlanRunning||aiCurrentStepIndex!=index||aiPlanPaused||aiPlanPauseRequested)return@postVpnFixedDelay
     if(isAndroidVpnTransportActive()){
      phase="verify"
      phaseStarted=android.os.SystemClock.elapsedRealtime()
      finishVerified()
     }else if(attempt<2){
      sendAdditionalReconnectTap(attempt+1)
     }else{
      retrySameOpen("new_vpn_tunnel_not_detected_after_two_additional_taps")
     }
    }
   }
  }
  fun startReconnectImmediately(alreadyConfirmed:Boolean=false){
   if(finished||phase!="disconnect"||reconnectTapInFlight||reconnectTapSent)return
   if(!aiPlanRunning||aiCurrentStepIndex!=index||aiPlanPaused||aiPlanPauseRequested)return
   // Android's VPN loss event is the primary trigger. This state check also
   // catches a disconnect that happened just before callback registration.
   if(!alreadyConfirmed && isAndroidVpnTransportActive())return
   // Keep a fixed 3-second gap after confirmed disconnect, independent
   // of route speed or adaptive step timing.
   phase="settling"
   phaseStarted=android.os.SystemClock.elapsedRealtime()
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_disconnect_confirmed",
    "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; action=reconnect_after_3000ms")
   statusLabel?.text="تم تأكيد فصل VPN — انتظار 3 ثوانٍ قبل نقرة التشغيل الأساسية"
   postVpnFixedDelay(3000L){
    if(finished||!aiPlanRunning||aiCurrentStepIndex!=index||aiPlanPaused||aiPlanPauseRequested)return@postVpnFixedDelay
    if(isAndroidVpnTransportActive()){
     phase="verify"
     phaseStarted=android.os.SystemClock.elapsedRealtime()
     finishVerified()
     return@postVpnFixedDelay
    }
    reconnectTapInFlight=true
    phase="reconnect"
    phaseStarted=android.os.SystemClock.elapsedRealtime()
    tapOpenAgain{sent->
     if(finished||!aiPlanRunning||aiCurrentStepIndex!=index)return@tapOpenAgain
     reconnectTapInFlight=false
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_reconnect_tap_result",
      "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; sent=$sent; phase=$phase")
     if(!sent){retrySameOpen("reconnect_tap_failed");return@tapOpenAgain}
     reconnectTapSent=true
     connectionDeadlineAt=android.os.SystemClock.elapsedRealtime()+timeout
     phase="post_reconnect_settling"
     phaseStarted=android.os.SystemClock.elapsedRealtime()
     statusLabel?.text="تم إرسال نقرة التشغيل الأساسية — انتظار 3 ثوانٍ للتحقق"
     phase="post_reconnect_settling"
     postVpnFixedDelay(3000L){
      if(finished||!aiPlanRunning||aiCurrentStepIndex!=index)return@postVpnFixedDelay
      if(isAndroidVpnTransportActive()){
       phase="verify"
       phaseStarted=android.os.SystemClock.elapsedRealtime()
       finishVerified()
      }else if(!vpnAdditionalTapsCancelled){
       sendAdditionalReconnectTap(1)
      }else{
       retrySameOpen("new_vpn_tunnel_not_detected")
      }
     }
    }
   }
  }
  poll=object:Runnable{
   override fun run(){
    if(finished)return
    if(!aiPlanRunning||aiCurrentStepIndex!=index){finished=true;unregisterNetworkWatcher();return}
    if(aiManualTouchActive){statusLabel?.text="لمستك اليدوية — انتظار رفع الإصبع قبل تنفيذ الخطوة";h.postDelayed(this,120L);return}
    if(aiPlanPauseRequested||aiPlanPaused){
     aiPlanPaused=true;stopAiStepTouchGuard()
     aiPlanPauseRequested=false
     aiPausedAtIndex=index
     statusLabel?.text="متوقف أثناء التحقق من اتصال VPN — الخطوة "+(index+1)
     h.postDelayed(this,120L)
     return
    }
    val connected=isAndroidVpnTransportActive()
    val now=android.os.SystemClock.elapsedRealtime()
    val elapsed=now-phaseStarted
    // The VPN Manager timeout is the total connection budget for this server,
    // including the optional extra taps and their settling windows. Never fail
    // early just because the bounded extra-tap sequence ended.
    if(!connected&&connectionDeadlineAt>0L&&now>=connectionDeadlineAt){
     retrySameOpen("vpn_manager_connection_timeout_"+timeout+"ms")
     return
    }
    // Do not let the normal route poll complete Open early during either fixed 3-second window.
    if(phase=="settling"||phase=="post_reconnect_settling"||phase=="additional_tap"||phase=="additional_settling"){
     h.postDelayed(this,250L)
     return
    }
    if(phase=="disconnect"){
     if(!connected){
      disconnectConfirmedPolls++
      if(disconnectConfirmedPolls>=1){startReconnectImmediately();return}
     }else disconnectConfirmedPolls=0
     if(elapsed>=timeout)retrySameOpen("old_vpn_tunnel_did_not_disconnect")
     else h.postDelayed(this,250L)
     return
    }
    if(phase=="reconnect"){
     // The second Open tap is in progress. Never issue another toggle tap.
     h.postDelayed(this,250L)
     return
    }
    if(connected){finishVerified();return}
    if(connectionDeadlineAt>0L&&now>=connectionDeadlineAt)retrySameOpen("vpn_manager_connection_timeout_"+timeout+"ms")
    else h.postDelayed(this,250L)
   }
  }
  // Poll at 250ms instead of 10ms: the network callback below handles immediate state changes,
  // while bounded polling avoids 100 main-handler checks per second during VPN startup.
  // Android's VPN transport callback runs independently of route delays:
  // onLost triggers the next Open immediately; onAvailable completes early.
  try{
   val request=android.net.NetworkRequest.Builder()
    .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build()
   val callback=object:ConnectivityManager.NetworkCallback(){
    override fun onLost(network:android.net.Network){
     h.post{
      ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","vpn_open_android_network_lost",
       "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=$phase; vpnTransport="+isAndroidVpnTransportActive())
      if(!finished&&phase=="disconnect"&&cm.activeNetwork?.let{cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true}!=true)startReconnectImmediately()
     }
    }
    override fun onAvailable(network:android.net.Network){
     h.post{
      ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","vpn_open_android_network_available",
       "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; phase=$phase; vpnTransport="+(cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true))
      if(!finished&&!aiPlanPaused&&!aiPlanPauseRequested&&phase=="verify"&&cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true)finishVerified()
     }
    }
   }
   networkCallback=callback
   cm.registerNetworkCallback(request,callback)
  }catch(e:Exception){
   android.util.Log.w("ClickNoor","Unable to register immediate VPN state callback",e)
  }
  statusLabel?.text=if(wasConnectedBefore)
   "تم الضغط على Open — مراقبة حالة VPN في أندرويد وإعادة التشغيل بعد 100ms من تأكيد الفصل"
   else "تم الضغط على Open — مراقبة اتصال VPN في أندرويد مباشرة"
  if(phase=="disconnect" && !vpnTransportAtVerificationStart){
   // Open already caused the old VPN transport to disappear before this
   // verifier was attached. Treat that as confirmed disconnect and preserve
   // the normal fixed 3-second settling window instead of waiting the full timeout.
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_disconnect_already_confirmed_at_verification_start",
    "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; wasConnectedBefore=$wasConnectedBefore; vpnTransportBefore=false; action=reconnect_after_3000ms")
   startReconnectImmediately(alreadyConfirmed=true)
  }else{
   poll?.run()
  }
 }

private var pendingPlaybackEvent: String? = null
 private var aiVisualPendingIndex:Int = -1
 private var aiVisualPendingPath:String = ""
 private var aiVisualPendingSteps:org.json.JSONArray? = null
 private var aiVisualPendingStep:org.json.JSONObject? = null
 private var aiVisualPendingText:String = ""
 private var aiVisualPendingTimeout:Runnable? = null
 private val playbackTimeout: Runnable = Runnable {
  if(playbackWaiting){
   playbackWaiting=false
   waitingForImage=false
   pendingPlaybackEvent?.let { playbackFallback(it) }
   pendingPlaybackEvent=null
   h.postDelayed(playbackTask,delay)
  }
 }
 private fun playbackTouch(parts:List<String>, matchedCenter:Pair<Float,Float>?=null){
  if(parts.size<4) return
  val duration=parts[1].toLongOrNull()?.coerceIn(40L,60000L)?:60L
  val points=parts[2].split(";").mapNotNull{pair->
   val xy=pair.split(",")
   if(xy.size<2)null else {
    val x=xy[0].toFloatOrNull(); val y=xy[1].toFloatOrNull()
    if(x==null||y==null)null else x to y
   }
  }
  if(points.isEmpty()) return
  // The recorded image is cropped around the gesture's centroid. Translate the
  // entire path by the difference between the old and newly detected centroids.
  val oldCenterX=points.map{it.first}.average().toFloat()
  val oldCenterY=points.map{it.second}.average().toFloat()
  val dx=matchedCenter?.first?.minus(oldCenterX)?:0f
  val dy=matchedCenter?.second?.minus(oldCenterY)?:0f
  val path=Path().apply{
   moveTo(points.first().first+dx,points.first().second+dy)
   points.drop(1).forEach{lineTo(it.first+dx,it.second+dy)}
  }
  try{
   val gesture=GestureDescription.Builder()
    .addStroke(GestureDescription.StrokeDescription(path,0L,duration))
    .build()
   dispatchAutomatedGesture(gesture,path=path)
  }catch(_:Exception){}
 }

 private fun playbackFallback(line:String){
  val parts=line.split("|")
  if(parts.size<3)return
  val isLong=parts[0]=="LONG_CLICK"
  val label=parts[2]
  // Re-resolve the accessible control at its current position first.
  val acted=if(label.isNotBlank()){
   if(isLong) longClickText(label) else clickText(label)
  }else false
  if(acted)return

  // Legacy image-path fields are ignored: screenshot matching is disabled.
  // Older recordings always retain their original coordinates as a safe fallback.
  if(parts.size>=5){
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
  if(parts.size>=3){
   if(parts[0]=="TOUCH"){
    // New recordings carry a semantic anchor when the accessibility tree exposes
    // one. Resolve its current center and translate the full tap/long-press/swipe path.
    // If the label is missing or the target moved beyond recognition, replay saved coordinates.
    val reference=parts.getOrNull(4).orEmpty()
    val semanticLabel=reference.takeIf{it.startsWith("semantic:")}?.removePrefix("semantic:")?.trim().orEmpty()
    val matchedCenter=if(semanticLabel.isNotBlank())findAiVisualTargetCenter(semanticLabel)else null
    playbackTouch(parts,matchedCenter)
   }
   if(parts[0]=="CLICK" || parts[0]=="LONG_CLICK"){
    playbackFallback(playbackEvents[playbackIndex-1])
   }
   if(parts[0]=="SCROLL"){ if(parts.getOrNull(1)=="BACKWARD") scrollBackward() else scrollForward() }
  }
  if(playbackIndex<playbackEvents.size) h.postDelayed(this,playbackGap(playbackEvents.getOrNull(playbackIndex-1), playbackEvents.getOrNull(playbackIndex))) else h.postDelayed({stop()},250)
 } }
 private fun playbackGap(current:String?, next:String?):Long {
  val currentTime=current?.split("|")?.lastOrNull()?.toLongOrNull()
  val nextTime=next?.split("|")?.lastOrNull()?.toLongOrNull()
  if(currentTime==null || nextTime==null) return delay
  return ((nextTime-currentTime)/userPlaybackSpeedFactor()).toLong().coerceIn(80L,60000L)
 }
 private fun startPlayback(interval:Long){
  val raw=getSharedPreferences("clicknoor_recording",MODE_PRIVATE).getString("events","").orEmpty()
  playbackEvents=raw.lineSequence().filter{it.isNotBlank()}.toList()
  if(playbackEvents.isEmpty()) return
  flushPendingScroll(); recording=false; stopRelayCapture(); delay=interval; playbackIndex=0; playbackWaiting=false; active=true; h.removeCallbacks(task); h.removeCallbacks(playbackTask); showControlPanel(); updateStatus(); h.post(playbackTask)
 }
 private fun findEditableNode(node:AccessibilityNodeInfo):AccessibilityNodeInfo?{
  if(node.isVisibleToUser && node.isEnabled && node.isEditable)return AccessibilityNodeInfo.obtain(node)
  for(i in 0 until node.childCount){
   val child=node.getChild(i)?:continue
   val found=try{findEditableNode(child)}finally{child.recycle()}
   if(found!=null)return found
  }
  return null
 }
 private fun findTextActionNode(node:AccessibilityNodeInfo,labels:Set<String>):AccessibilityNodeInfo?{
  val label=(node.text?.toString()?:node.contentDescription?.toString()).orEmpty().trim().lowercase()
  if(node.isVisibleToUser && node.isEnabled && node.isClickable && label in labels)return AccessibilityNodeInfo.obtain(node)
  for(i in 0 until node.childCount){
   val child=node.getChild(i)?:continue
   val found=try{findTextActionNode(child,labels)}finally{child.recycle()}
   if(found!=null)return found
  }
  return null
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

 private var aiSelectionOverlay:FrameLayout?=null
 private fun startAiTapSelection(prompt:String){
  if(aiSelectionOverlay!=null)return
  try{
   val root=FrameLayout(this).apply{setBackgroundColor(Color.TRANSPARENT)}
   val touch=View(this).apply{
    var pressStartedAt=0L
    val capturedPoints=ArrayList<Pair<Float,Float>>()
   setOnTouchListener{_,event->
     if(event.actionMasked==MotionEvent.ACTION_DOWN){
      pressStartedAt=android.os.SystemClock.uptimeMillis()
      capturedPoints.clear();capturedPoints.add(event.rawX to event.rawY)
     }
     if(event.actionMasked==MotionEvent.ACTION_MOVE){
      if(capturedPoints.size<120)capturedPoints.add(event.rawX to event.rawY)
     }
     if(event.actionMasked==MotionEvent.ACTION_UP){
      if(capturedPoints.isEmpty() || kotlin.math.abs(capturedPoints.last().first-event.rawX)+kotlin.math.abs(capturedPoints.last().second-event.rawY)>2f)capturedPoints.add(event.rawX to event.rawY)
      val heldMs=(android.os.SystemClock.uptimeMillis()-pressStartedAt).coerceIn(80L,5000L)
      val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
      val longPress=prefs.getBoolean("pendingLongPress",false)
      val replacement=prefs.getBoolean("pendingReplacement",false)
      val manualSwipe=prefs.getBoolean("pendingManualSwipe",false)
      val gestureType=prefs.getString("pendingReplacementGesture","tap").orEmpty()
      val x=event.rawX;val y=event.rawY
      val targetLabel=labelAtScreenPoint(x,y)
      val isSwipe=(replacement || manualSwipe) && gestureType=="swipe" && capturedPoints.size>2
      val duration=if(isSwipe)heldMs.coerceIn(80L,60000L) else if(longPress)heldMs else 90L
      // Store semantic target label and exact gesture path; no screenshot is requested.
       val path=Path().apply{
       val pts=if(isSwipe)capturedPoints else listOf(x to y)
       moveTo(pts.first().first,pts.first().second)
       pts.drop(1).forEach{lineTo(it.first,it.second)}
      }
      stopAiTapSelection()
      val gesture=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,duration)).build()
      dispatchGesture(gesture,object:GestureResultCallback(){
       override fun onCompleted(g:GestureDescription?){
        val requestedCount=prefs.getInt("pendingMultiTapCount",1).coerceIn(1,20)
        val requestedInterval=prefs.getLong("pendingMultiTapIntervalMs",1000L).coerceIn(100L,60000L)
        val replacementIndex=prefs.getInt("replaceStepIndex",-1)
        val savedPath=prefs.getString("replaceSavedPath",prefs.getString("activeSavedPath","")).orEmpty()
        val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
        val newStep=if(isSwipe){
         org.json.JSONObject().put("type","touch").put("durationMs",duration)
          .put("points",capturedPoints.joinToString(";"){"${it.first},${it.second}"})
          .put("screenWidth",realScreenMetrics().widthPixels)
          .put("screenHeight",realScreenMetrics().heightPixels)
          .put("text",if(targetLabel.isNotBlank())targetLabel else "سحب مسجل")
          .put("targetLabel",targetLabel)
          .put("monitor",prefs.getBoolean("monitorNextStep",true))
          .put("coordinateOnly",!prefs.getBoolean("monitorNextStep",true))
          .put("recordedAt",System.currentTimeMillis())
        }else {
         val monitor=consumeNextStepMonitor()
         org.json.JSONObject().put("type","tap").put("monitor",monitor).put("coordinateOnly",!monitor)
          .put("x",x.toDouble()).put("y",y.toDouble())
           .put("screenWidth",realScreenMetrics().widthPixels).put("screenHeight",realScreenMetrics().heightPixels)
          .put("text",targetLabel).put("targetLabel",targetLabel)
          .put("tapCount",if(replacement)1 else requestedCount).put("tapIntervalMs",requestedInterval)
          .put("longPressMs",if(longPress)heldMs else 0L).put("recordedAt",System.currentTimeMillis())
        }
        val branchCaptureIndex=prefs.getInt("searchBranchCaptureIndex",-1)
        val branchCaptureMode=prefs.getString("searchBranchCaptureMode","").orEmpty()
        if(branchCaptureIndex in 0 until steps.length() && branchCaptureMode in setOf("found","missing")){
         val searchStep=steps.optJSONObject(branchCaptureIndex)
         if(searchStep!=null){
          val key=if(branchCaptureMode=="found") "searchBranchFound" else "searchBranchMissing"
          val branchSteps=searchStep.optJSONArray(key)?:org.json.JSONArray()
          newStep.put("_isAdditionalStep",true).put("_stepRole","additional")
           .put("_additionalStepKind",if(branchCaptureMode=="found") "search_found" else "search_missing")
           .put("_additionalStepOwnerIndex",branchCaptureIndex)
           .put("_additionalStepOrder",branchSteps.length())
          branchSteps.put(newStep)
          searchStep.put(key,branchSteps)
          steps.put(branchCaptureIndex,searchStep)
          persistAiLearningSteps(steps)
         }
         prefs.edit().remove("searchBranchCaptureIndex").remove("searchBranchCaptureMode")
          .putBoolean("pendingLongPress",false).putBoolean("pendingManualSwipe",false)
          .putBoolean("pendingReplacement",false).putString("pendingReplacementGesture","tap").apply()
         val branchName=if(branchCaptureMode=="found") "ظهور الهدف" else "عدم ظهور الهدف"
         sendBroadcast(Intent(AI_TAP_RESULT).setPackage(packageName).putExtra("message","تمت إضافة الخطوة إلى فرع "+branchName+" فقط"))
         android.widget.Toast.makeText(this@ClickAccessibilityService,"تم حفظ الخطوة داخل الفرع الشرطي فقط، ولن تعمل في المسار الأساسي",android.widget.Toast.LENGTH_LONG).show()
         return
        }
        val manualAlternativeIndex=prefs.getInt("pendingManualAlternativeStepIndex",-1)
        if(prefs.getBoolean("pendingManualAlternativeCapture",false) && manualAlternativeIndex in 0 until steps.length()){
         prefs.edit().putString("pendingManualAlternativeData",newStep.toString())
          .putBoolean("pendingManualAlternativeCapture",false)
          .putBoolean("pendingLongPress",false).putBoolean("pendingManualSwipe",false)
          .putBoolean("pendingReplacement",false).putString("pendingReplacementGesture","tap").apply()
         confirmManualAlternativeCapture(steps,manualAlternativeIndex,newStep)
         return
        }
        val inserting=prefs.getInt("insertStepIndex",-1)>=0
        val stepCount=if(replacement || longPress || isSwipe){
         commitPathStep(newStep,steps)
        }else appendAiLearnedStep(x,y,targetLabel,requestedCount,requestedInterval)
        prefs.edit().putInt("pendingMultiTapCount",1).putLong("pendingMultiTapIntervalMs",1000L)
         .putBoolean("pendingLongPress",false).putBoolean("pendingReplacement",false).putBoolean("pendingManualSwipe",false).putString("pendingReplacementGesture","tap").apply()
        val message=if(inserting) "تمت إضافة خطوة جديدة بعد الخطوة المحددة في نفس ترتيب المسار"
         else if(replacement) "تم استبدال الخطوة القديمة بخطوة جديدة في نفس الترتيب"
         else if(isSwipe) "تم تسجيل خطوة السحب رقم "+stepCount
         else if(longPress) "تم تسجيل نقرة مطولة لمدة "+heldMs+" مللي ثانية في الخطوة "+stepCount
         else if(requestedCount>1) "تمت إضافة "+requestedCount+" ضغطات في الخطوة "+stepCount+" بالفاصل "+(requestedInterval/1000f)+" ثانية."
         else "تم تسجيل الخطوة "+stepCount+" وتنفيذ النقرة عند "+x.toInt()+", "+y.toInt()+". اضغط الزر العائم لتسجيل الخطوة التالية."
        getSharedPreferences("clicknoor_ai",MODE_PRIVATE).edit().putString("lastInteractiveResult",message).apply()
        sendBroadcast(Intent(AI_TAP_RESULT).setPackage(packageName).putExtra("message",message))
        android.widget.Toast.makeText(this@ClickAccessibilityService,"تم تنفيذ النقرة. ما الخطوة التالية؟",android.widget.Toast.LENGTH_LONG).show()
       }
       override fun onCancelled(g:GestureDescription?){
        val manualIndex=prefs.getInt("pendingManualAlternativeStepIndex",-1)
        if(prefs.getBoolean("pendingManualAlternativeCapture",false) && manualIndex>=0){
         val currentSteps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
         prefs.edit().putBoolean("pendingManualAlternativeCapture",false).apply()
         requestManualAlternative(currentSteps,manualIndex,"الخطوة "+(manualIndex+1),"تعذر تنفيذ البديل الذي حددته")
        }
        val message="تعذر تنفيذ النقرة. حاول تحديد المكان مرة أخرى."
        getSharedPreferences("clicknoor_ai",MODE_PRIVATE).edit().putString("lastInteractiveResult",message).apply()
        sendBroadcast(Intent(AI_TAP_RESULT).setPackage(packageName).putExtra("message",message))
       }
      },h)
     }
     true
    }
   }
   root.addView(touch,FrameLayout.LayoutParams(-1,-1))
   val hint=TextView(this).apply{text="＋";textSize=13f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE);gravity=Gravity.CENTER;contentDescription=prompt.ifBlank{"تحديد موضع الخطوة"};background=GradientDrawable().apply{setColor(Color.rgb(18,110,105));shape=GradientDrawable.OVAL;setStroke(dp(1),Color.WHITE)}}
   val hintParams=FrameLayout.LayoutParams(dp(28),dp(28),Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply{topMargin=dp(8)}
   root.addView(hint,hintParams)
   val wm=getSystemService(WINDOW_SERVICE) as WindowManager
   val params=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT)
   wm.addView(root,params);aiSelectionOverlay=root
   // Keep the floating ClickNoor panel above the transparent selector so its own
   // buttons receive touches and execute semantic actions instead of coordinate taps.
   try{
    val panel=bubble
    val panelParams=overlayParams
    if(panel!=null && panelParams!=null){
     try{overlayManager?.removeView(panel)}catch(_:Exception){}
     overlayManager?.addView(panel,panelParams)
    }
   }catch(_:Exception){}
  }catch(e:Exception){aiSelectionOverlay=null;android.widget.Toast.makeText(this,"تعذر فتح وضع تحديد مكان النقرة",android.widget.Toast.LENGTH_LONG).show()}
 }
 private fun stopAiTapSelection(){try{aiSelectionOverlay?.let{(getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)}}catch(_:Exception){};aiSelectionOverlay=null}

 private fun labelAtScreenPoint(x:Float,y:Float):String {
  // The capture relay/overlay belongs to ClickNoor and may hold focus.
  // Resolve the app window underneath it by screen bounds and window layer,
  // but never inspect launcher/system windows as a fallback.
  try{
   val candidates=windows.mapNotNull { window ->
    if(window.type!=AccessibilityWindowInfo.TYPE_APPLICATION)return@mapNotNull null
    val bounds=android.graphics.Rect()
    window.getBoundsInScreen(bounds)
    if(!bounds.contains(x.toInt(),y.toInt()))return@mapNotNull null
    val root=try{window.root}catch(_:Exception){null}?:return@mapNotNull null
    val pkg=try{root.packageName?.toString().orEmpty()}catch(_:Exception){""}
    if(pkg.isBlank() || pkg==packageName){root.recycle();return@mapNotNull null}
    Triple(window,root,pkg)
   }.sortedByDescending { it.first.layer }
   for((window,root,pkg) in candidates){
    val found=try{findLabelAtPoint(root,x.toInt(),y.toInt())}finally{root.recycle()}
    if(!found.isNullOrBlank())return found.replace("|"," ").replace("\n"," ").take(160)
   }
  }catch(_:Exception){}
  return ""
 }
 private fun findLabelAtPoint(node:AccessibilityNodeInfo,x:Int,y:Int,insideActionable:Boolean=false):String? {
  val bounds=android.graphics.Rect()
  node.getBoundsInScreen(bounds)
  if(!bounds.contains(x,y)) return null
  // Ignore full-screen/root and full-width navigation containers: they often
  // expose the app/activity title rather than the control under the finger.
  val screen=realScreenMetrics()
  val screenArea=(screen.widthPixels.toLong()*screen.heightPixels.toLong()).coerceAtLeast(1L)
  val nodeArea=(bounds.width().toLong()*bounds.height().toLong()).coerceAtLeast(0L)
  val boundedActionable=(node.isClickable || node.isLongClickable) &&
   nodeArea<=screenArea*30L/100L &&
   bounds.width()<=screen.widthPixels*0.82f &&
   bounds.height()<=screen.heightPixels*0.45f
  val actionable=insideActionable || boundedActionable
  // Prefer the deepest label inside the smallest actionable control. A
  // screen-sized clickable parent must not lend its identity to all children.
  for(i in node.childCount-1 downTo 0){
   val child=node.getChild(i)?:continue
   val found=try{findLabelAtPoint(child,x,y,actionable)}finally{child.recycle()}
   if(!found.isNullOrBlank()) return found
  }
  val label=node.text?.toString().orEmpty().ifBlank{node.contentDescription?.toString().orEmpty()}.trim()
  return if(actionable && isReliableTargetLabel(label)) label else null
 }
private fun waitForAiTapTarget(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,description:String){
   val monitor=step.optBoolean("monitor",true)
   val semanticLabels=targetLabelsForStep(step)
   val hasSemanticLabel=semanticLabels.isNotEmpty()
   val openVpnStep=step.optBoolean("vpnOpenStep",false)
   val vpnSelectionStep=step.optBoolean("vpnCountrySelectStep",false) || step.optBoolean("vpnServerSelectStep",false)
   // Older saved routes can contain the server-menu tap without its newer
   // vpnServerMenuStep flag. Recognize that explicit menu label as well.
   val vpnServerMenuTarget=semanticLabels.any{raw->
    val label=normalizeTargetLabel(raw)
    label.contains("اختر الخادم") || label.contains("اختيار الخادم") ||
     label.contains("اختر السيرفر") || label.contains("اختيار السيرفر") ||
     label.contains("choose server") || label.contains("select server") ||
     label.contains("server menu") || label.contains("server list")
   }
   // Do not require aiVpnProfileIndex here: the normal route can be resumed
   // while the external VPN is foregrounded even when the profile index was
   // not restored. Test/inspection modes remain explicitly excluded.
   val vpnNavigationDispatchGuard=!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&
    hasSemanticLabel&&(vpnSelectionStep||step.optBoolean("vpnServerMenuStep",false)||vpnServerMenuTarget)
   val vpnNavigationDispatchStepId=step.optString("diagnosticStepId").ifBlank{
    "sig:"+listOf(step.optString("type"),step.optString("targetLabel"),step.optString("text"),step.optString("x"),step.optString("y")).joinToString("|").hashCode().toUInt().toString(16)
   }
   val vpnNavigationDispatchKey="$diagnosticRouteStartedAt:$aiPlanCyclesDone:$index:${(aiCycleRetryAttempts[index] ?: 0)+1}:$vpnNavigationDispatchStepId"
   fun claimVpnNavigationDispatch():Boolean{
    if(!vpnNavigationDispatchGuard)return true
    if(aiVpnNavigationDispatchInFlight.add(vpnNavigationDispatchKey))return true
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_navigation_dispatch_duplicate_suppressed",
     "executionId=$diagnosticRouteStartedAt; cycle=${aiPlanCyclesDone+1}; step=${index+1}; stepId=$vpnNavigationDispatchStepId; attempt=${(aiCycleRetryAttempts[index] ?: 0)+1}")
    return false
   }
   fun releaseVpnNavigationDispatch(){if(vpnNavigationDispatchGuard)aiVpnNavigationDispatchInFlight.remove(vpnNavigationDispatchKey)}
   // A named VPN country/server must always be resolved by its saved name,
   // even when an older editor version left coordinateOnly/monitor flags behind.
   // Any named step must use its live text/reference, regardless of legacy
   // coordinateOnly/monitor flags. Coordinates are reserved for truly unnamed steps.
   val forceRecordedCoordinates=(step.optBoolean("coordinateOnly",false) || !monitor) &&
    !hasSemanticLabel
   val recordedX=step.optDouble("x",-1.0)
   val recordedY=step.optDouble("y",-1.0)
   // Coordinate-only steps still require the recorded page to be recognized and stable.
   // They skip element-name matching, but never skip page readiness validation.

   val waitForTarget=step.optBoolean("waitForTarget",false)
   val strategyKey=stepStrategyKey(step,index)
   val preferredStrategy=preferredStepStrategy(strategyKey)
   // Coordinate-only disables target-name matching, never page-load readiness checks.
   val started=android.os.SystemClock.elapsedRealtime()
   val beforeTap=aiWindowSignature()
   if(openVpnStep) step.put("tapCount",1).put("_vpnOpenSingleDispatch",true)
   val vpnProfiles=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
   val profilePackage=vpnProfiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty()
   val openVpnPackage=profilePackage.ifBlank{
    currentForegroundPackageName().takeIf{it.isNotBlank()&&it!=packageName}
     ?:aiVpnOpenObservedPackage.takeIf{it.isNotBlank()&&it!=packageName}
     ?:aiLastForegroundPackageName.takeIf{it.isNotBlank()&&it!=packageName}
     ?:aiVpnTestPackage
   }
   val runtimeOpenTemplate=step.optJSONObject("_vpnRuntimeOpenTemplate")
   val openVpnWasConnectedBefore=(openVpnStep||runtimeOpenTemplate!=null)&&isAndroidVpnTransportActive()
   val markDiagnosticStepCompleted:()->Unit={
    val completedRoute=aiRunEditableRouteName.ifBlank{getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()}
    val completedType=step.optString("type")
    val completedId=step.optString("diagnosticStepId").ifBlank{"sig:"+listOf(completedType,step.optString("targetLabel"),step.optString("text"),step.optString("x"),step.optString("y")).joinToString("|").hashCode().toUInt().toString(16)}
    ClickNoorDiagnostics.log(this,"route_step","step_completed","executionId=$diagnosticRouteStartedAt; mode=${currentRouteDiagnosticMode()}; route=$completedRoute; step=${index+1}; stepId=$completedId; type=$completedType; result=success_callback_confirmed")
   }
   val advanceAfterSuccessfulTap:()->Unit={
    if(openVpnStep){
     if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&aiVpnProfileIndex>=0){
      dispatchNormalExternalVpnOpen(steps,index,step,openVpnPackage,openVpnWasConnectedBefore){
       markDiagnosticStepCompleted()
       continueAfterExternalVpnOpen(steps,index,false)
      }
     }else{
      verifyVpnOpenAfterTap(steps,index,step,openVpnPackage,openVpnWasConnectedBefore,onVerified={
       markDiagnosticStepCompleted();continueAfterExternalVpnOpen(steps,index,true)
      })
     }
    }else if(runtimeOpenTemplate!=null){
     val openPolicy=runtimeOpenTemplate.optInt("vpnOpenPolicy",0)
     if(openPolicy==1 && isAndroidVpnTransportActive()){
      val skippedRoute=aiRunEditableRouteName.ifBlank{getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()}
      val skippedId=step.optString("diagnosticStepId").ifBlank{"sig:"+listOf(step.optString("type"),step.optString("targetLabel"),step.optString("text"),step.optString("x"),step.optString("y")).joinToString("|").hashCode().toUInt().toString(16)}
      ClickNoorDiagnostics.log(this,"route_step","step_skipped","executionId=$diagnosticRouteStartedAt; mode=${currentRouteDiagnosticMode()}; route=$skippedRoute; step=${index+1}; stepId=$skippedId; type=${step.optString("type")}; reason=open_already_connected_policy")
      statusLabel?.text="اتصال VPN قائم بالفعل — تخطي نقرة Open حسب الوضع الذكي والعودة للرئيسية"
      if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&aiVpnProfileIndex>=0){
       stopDnsFilterAfterExternalVpnOpen{
        continueAfterExternalVpnOpen(steps,index,false)
       }
      }else runAiStep(steps,index+1)
     }else{
     val runtimeOpen=org.json.JSONObject(runtimeOpenTemplate.toString()).put("tapCount",1).put("_vpnOpenSingleDispatch",true)
     val onRuntimeOpenTapped:(Boolean)->Unit={sent->
      ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_tap_dispatch_result",
       "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$openVpnPackage; sent=$sent; wasConnectedBefore=$openVpnWasConnectedBefore; foreground="+currentForegroundPackageName())
      if(sent){
       if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&aiVpnProfileIndex>=0){
        dispatchNormalExternalVpnOpen(steps,index,runtimeOpen,openVpnPackage,openVpnWasConnectedBefore){
         markDiagnosticStepCompleted()
         continueAfterExternalVpnOpen(steps,index,false)
        }
       }else verifyVpnOpenAfterTap(steps,index,runtimeOpen,openVpnPackage,openVpnWasConnectedBefore,onVerified={
        continueAfterExternalVpnOpen(steps,index,true)
       })
      }else pauseAiStepForConfirmation(steps,index,"Open","تعذر تنفيذ أمر Open الداخلي بعد اختيار الدولة/السيرفر؛ لم يتم إنشاء خطوة جديدة أو الانتقال للسيرفر التالي.")
     }
     val dispatchRuntimeOpen=object:Runnable{
      override fun run(){
       if(!aiPlanRunning || aiCurrentStepIndex!=index)return
       if(aiPlanPaused || aiPlanPauseRequested){
        h.postDelayed(this,250L)
        return
       }
       if(runtimeOpen.optBoolean("coordinateOnly",false)||!runtimeOpen.optBoolean("monitor",true)||targetLabelsForStep(runtimeOpen).isEmpty())dispatchCoordinateTapSequence(steps,index,runtimeOpen,onRuntimeOpenTapped)
       else onRuntimeOpenTapped(performAiTapWithHiddenMenu(runtimeOpen,stepStrategyKey(runtimeOpen,index)))
      }
     }
     if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&aiVpnProfileIndex>=0){
      statusLabel?.text="تم اختيار خادم واحد — إرسال Open مباشرة دون انتظار اتصال"
      dispatchRuntimeOpen.run()
     }else{
      // Dedicated VPN tests keep their original fixed settling window.
      statusLabel?.text="تم اختيار السيرفر — انتظار 3 ثوانٍ قبل نقرة الفصل/فتح VPN"
      postVpnFixedDelay(3000L){dispatchRuntimeOpen.run()}
     }
     }
    }else if(step.optBoolean("vpnCountrySelectStep",false)){
     val countryRoute=aiRunEditableRouteName.ifBlank{getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()}
     val countryStepId=step.optString("diagnosticStepId").ifBlank{"sig:"+listOf(step.optString("type"),step.optString("targetLabel"),step.optString("text"),step.optString("x"),step.optString("y")).joinToString("|").hashCode().toUInt().toString(16)}
     ClickNoorDiagnostics.log(this,"route_step","step_started","executionId=$diagnosticRouteStartedAt; mode=${currentRouteDiagnosticMode()}; route=$countryRoute; step=${index+1}; stepId=$countryStepId; type=${step.optString("type")}; target=${step.optString("vpnCountryName")}; result=country_tap_sent_waiting_for_server_list")
     // Do not advance to the server step until its exact name is visible in the
     // newly opened list. This prevents a country tap that returned to VPN home
     // from being mistaken for a successful navigation.
     val nextServer=steps.optJSONObject(index+1)
     val serverStep=nextServer?.takeIf{it.optBoolean("vpnServerSelectStep",false)}
     val expectedServer=serverStep?.optString("vpnServerName").orEmpty().trim()
     if(serverStep==null || expectedServer.isBlank()){
      ClickNoorDiagnostics.log(this,"vpn_navigation","country_selected_no_server_target","index=$index; country="+step.optString("vpnCountryName"))
      ClickNoorDiagnostics.log(this,"route_step","step_completed","executionId=$diagnosticRouteStartedAt; mode=${currentRouteDiagnosticMode()}; route=$countryRoute; step=${index+1}; stepId=$countryStepId; type=${step.optString("type")}; result=country_selection_completed_without_server_step")
      runAiStep(steps,index+1)
     }else{
      ClickNoorDiagnostics.log(this,"vpn_navigation","country_click_dispatched","index=$index; country="+step.optString("vpnCountryName")+"; expectedServer=$expectedServer")
      statusLabel?.text="تم اختيار الدولة — التحقق من ظهور قائمة سيرفرات الدولة قبل أي نقرة أخرى"
      var confirmAttempts=0
      val confirmServerList=object:Runnable{
       override fun run(){
        if(!aiPlanRunning || aiCurrentStepIndex!=index)return
        val serverVisible=currentBoundsCenter(expectedServer,
         serverStep.optString("viewIdResourceName").ifBlank{serverStep.optString("viewId")})!=null
        if(serverVisible){
         ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","server_list_confirmed","index=$index; country="+step.optString("vpnCountryName")+"; server=$expectedServer; attempts=$confirmAttempts")
         ClickNoorDiagnostics.log(this@ClickAccessibilityService,"route_step","step_completed","executionId=$diagnosticRouteStartedAt; mode=${currentRouteDiagnosticMode()}; route=$countryRoute; step=${index+1}; stepId=$countryStepId; type=${step.optString("type")}; result=country_and_server_list_confirmed")
         statusLabel?.text="قائمة سيرفرات الدولة ظهرت — البحث عن السيرفر بالاسم المطابق"
         runAiStep(steps,index+1)
         return
        }
        confirmAttempts++
        if(confirmAttempts<36){
         if(confirmAttempts%8==0){
          val direction=if(confirmAttempts%16==0)"down" else "up"
          runScrollGestures(direction,1,760,0.22f,500L){if(aiPlanRunning && aiCurrentStepIndex==index)h.post(this)}
         }else h.postDelayed(this,180L)
        }else{
         ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","server_list_not_confirmed","index=$index; country="+step.optString("vpnCountryName")+"; expectedServer=$expectedServer; attempts=$confirmAttempts; reason=exact_server_label_not_visible")
         skipMissingTargetCycle(steps,index,description,"تم إرسال نقرة الدولة لكن لم تظهر قائمة سيرفراتها أو اسم السيرفر «"+expectedServer+"»؛ أوقفت الاختيار لمنع نقرة عشوائية")
        }
       }
      }
      h.postDelayed(confirmServerList,350L)
     }
    }else runAiStep(steps,index+1)
   }
   val numberedFileSearch=step.optBoolean("numberedFileByCycle",false)
   // Keep semantic retries short when a captured label (often an app name) cannot be resolved; the original recorded point remains the fallback.
   val coordinatePageGate=(forceRecordedCoordinates || !hasSemanticLabel ||
    (preferredStrategy=="coordinates" && !(vpnSelectionStep && hasSemanticLabel))) &&
    step.optDouble("x",-1.0)>=0.0 && step.optDouble("y",-1.0)>=0.0
   // Never time out into a blind coordinate tap: wait until the saved page profile
   // matches, or until the current page has loaded and remained stable.
   val targetWaitTimeout=if(numberedFileSearch)120000L else if(hasSemanticLabel || waitForTarget || coordinatePageGate)Long.MAX_VALUE else 3500L
   var lastNumberedScrollAt=0L
   var lastNumberedSignature=""
   var unchangedNumberedPolls=0
   var lastVpnSelectionScrollAt=0L
   var lastVpnSelectionSignature=""
   var unchangedVpnSelectionPolls=0
   var vpnSelectionScrollReversed=true
   var vpnSelectionScrollAttempts=0
   var vpnServerSearchPass=0
   var vpnServerCountryReopenAttempted=false
   var vpnCountryFastClickSent=false
   var numberedScrollForward=true
   var numberedDirectionReversed=false
   // Named steps are always resolved by their saved text/image reference.
   // Recorded coordinates are reserved for steps that have no name/reference,
   // or are explicitly marked coordinate-only by the user.
   val coordinateFallback=!hasSemanticLabel &&
    step.optDouble("x",-1.0)>=0.0 && step.optDouble("y",-1.0)>=0.0
   val learnedTransition=savedScreenProfileTransition(index)
   val learnedBeforeSignature=learnedTransition?.optString("before").orEmpty()
   val learnedBeforePackage=learnedTransition?.optString("package").orEmpty()
   var coordinateAttempted=false
   var previousPageSignature=beforeTap
   var stablePagePolls=0
   var pageTextSeen=false
   val coverLabel=semanticLabels.firstOrNull().orEmpty()
   val coverWaitEnabled=!forceRecordedCoordinates && step.optBoolean("waitForCoverToPass",false)
   val poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiCurrentStepIndex!=index)return
    // Keep the barrier active while waiting for a named or coordinate target.
    ensureAiStepTouchGuard()
    if(aiManualTouchActive){statusLabel?.text="لمستك اليدوية — انتظار رفع الإصبع قبل تنفيذ الخطوة";h.postDelayed(this,120L);return}
    if(aiPlanPauseRequested || aiPlanPaused){
     aiPlanPaused=true;stopAiStepTouchGuard()
     aiPlanPauseRequested=false
     aiPausedAtIndex=index
     statusLabel?.text="متوقف عند انتظار ظهور الهدف — الخطوة "+(index+1)
     return
    }
    // Semantic references remain pending until the matching element appears.
    // Never convert a slow page load into a missing-target failure or stale-coordinate tap.
    if(android.os.SystemClock.elapsedRealtime()-started>=targetWaitTimeout){
     val savedX=step.optDouble("x",-1.0).toFloat()
     val savedY=step.optDouble("y",-1.0).toFloat()
     if(coverWaitEnabled && !isTargetUncoveredByHigherWindow(coverLabel,savedX,savedY)){
      statusLabel?.text="الشريط أو الطبقة ما زالت تغطي «"+coverLabel+"» — لن أستخدم الإحداثيات القديمة، أنتظر انكشاف المرجع"
      h.postDelayed(this,35L)
      return
     }
     // Explicit wait-for-target means defer this step and continue the route.
     // Never fire stale coordinates just because the target did not appear yet.
     if(waitForTarget && !numberedFileSearch && coverLabel.isNotBlank()){
      deferMissingAiTarget(steps,index,step,coverLabel,description)
      return
     }
     // A coordinate-only step must never fall through to its stored point before page validation.
     if(!coordinatePageGate && !coordinateAttempted && savedX>=0f && savedY>=0f){
      val savedViewId=step.optString("viewIdResourceName").ifBlank{step.optString("viewId")}
       .ifBlank{savedScreenProfileTransition(index)?.optJSONObject("targetReference")?.optString("viewIdResourceName").orEmpty()}
      val liveTargetCenter=if(semanticLabels.isNotEmpty())semanticLabels.mapNotNull{currentBoundsCenter(it,savedViewId)}.firstOrNull() else null
      if(semanticLabels.isNotEmpty() && liveTargetCenter==null){
       statusLabel?.text="المرجع «"+coverLabel+"» لم يظهر بعد — لن أستخدم موضعًا قديمًا، أواصل البحث عن الكلمة نفسها"
       h.postDelayed(this,100L)
       return
      }
      coordinateAttempted=true
      statusLabel?.text="طريقة النقر المباشر لم تنجح — تجربة لمسة إحداثية على موضع المرجع الحالي"
      val coordinateStep=org.json.JSONObject(step.toString()).put("coordinateOnly",true).put("monitor",false)
      if(liveTargetCenter!=null)coordinateStep.put("x",liveTargetCenter.first.toDouble()).put("y",liveTargetCenter.second.toDouble())
      dispatchCoordinateTapSequence(steps,index,coordinateStep){success->
       if(!aiPlanRunning)return@dispatchCoordinateTapSequence
       if(success){
        saveStepStrategy(strategyKey,"coordinates")
        statusLabel?.text="نجحت الإحداثيات الاحتياطية — حفظها لهذه الخطوة في التكرارات القادمة"
        if(openVpnStep)advanceAfterSuccessfulTap()
        else waitForUiSettled(beforeTap,true,null,350L,{
         clearStepStrategy(strategyKey)
         pauseAiStepForConfirmation(steps,index,description,"تم تنفيذ الإحداثيات الاحتياطية لكن لم يصل حدث يؤكد نتيجة الشاشة؛ ستُجرّب طريقة بديلة في التكرار التالي")
        }){advanceAfterSuccessfulTap()}
       }else{
        clearStepStrategy(strategyKey)
        // Third safe method: hit-test the CURRENT matched element bounds and ask its
        // clickable accessibility node to perform the action. Never use the old point.
        val exactNodeRetry=liveTargetCenter!=null &&
         isTargetUncoveredByHigherWindow(coverLabel,liveTargetCenter.first,liveTargetCenter.second) &&
         performCoordinateNodeClick(liveTargetCenter.first,liveTargetCenter.second)
        if(exactNodeRetry){
         statusLabel?.text="نجح بديل النقر الثالث على العنصر المطابق نفسه — باستخدام معرّف العنصر وموضعه الحالي"
         waitForUiSettled(beforeTap,true,null,350L,{
          pauseAiStepForConfirmation(steps,index,description,"تم إرسال النقر عبر عقدة العنصر لكن لم يظهر تأكيد النتيجة")
         }){advanceAfterSuccessfulTap()}
         return@dispatchCoordinateTapSequence
        }
        // Last distinct fallback: if coordinate gestures and the exact-point
        // node action failed, retry a single monitored tap through ACTION_CLICK
        // using the saved label. Never turn long-press or multi-tap into one click.
        val semanticRetry=step.optLong("longPressMs",0L)==0L &&
         step.optInt("tapCount",1)==1 && semanticLabels.any{label->clickText(label)}
        if(semanticRetry){
         statusLabel?.text="نجحت طريقة النقر البديلة باسم العنصر بعد تجربة الإحداثيات"
         waitForUiSettled(beforeTap,true,null,350L,{
          pauseAiStepForConfirmation(steps,index,description,"تم إرسال النقر البديل لكن لم يظهر تأكيد للنتيجة")
         }){advanceAfterSuccessfulTap()}
        }else if(waitForTarget && !numberedFileSearch && coverLabel.isNotBlank())
         deferMissingAiTarget(steps,index,step,coverLabel,description)
        else skipMissingTargetCycle(steps,index,description,coverLabel.ifBlank{description})
       }
      }
      return
     }
     if(waitForTarget && !numberedFileSearch && coverLabel.isNotBlank()){
      deferMissingAiTarget(steps,index,step,coverLabel,description)
      return
     }
     skipMissingTargetCycle(steps,index,description,coverLabel.ifBlank{description})
     return
    }
    if(numberedFileSearch){
     val now=android.os.SystemClock.elapsedRealtime()
     if(now-lastNumberedScrollAt>=75L){
      val visibleRange=visibleNumberedFileRange(step)
      val signature=visibleRange?.let{"${it.first}:${it.second}"} ?: aiWindowSignature()
      if(signature==lastNumberedSignature)unchangedNumberedPolls++ else {unchangedNumberedPolls=0;lastNumberedSignature=signature}
      if(unchangedNumberedPolls==12 && !numberedDirectionReversed){
       numberedScrollForward=!numberedScrollForward
       numberedDirectionReversed=true
      }
      val desired=step.optInt("numberedDesiredNumber",0)
      val forward=when{
       visibleRange==null->numberedScrollForward
       else->{
        val low=minOf(visibleRange.first,visibleRange.second)
        val high=maxOf(visibleRange.first,visibleRange.second)
        val ascending=visibleRange.first<=visibleRange.second
        when{
         desired>high->ascending
         desired<low->!ascending
         else->numberedScrollForward
        }
       }
      }
      val root=rootInActiveWindow
      var scrollNode:AccessibilityNodeInfo?=null
      val scrolled=try{
       if(root!=null){scrollNode=findScrollable(root);scrollNode?.performAction(if(forward)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)==true}else false
      }catch(_:Exception){false}
      finally{scrollNode?.recycle();root?.recycle()}
      if(scrolled){
       lastNumberedScrollAt=now
       numberedScrollForward=forward
       statusLabel?.text="أبحث عن الملف "+description+" — تمرير تلقائي "+(if(forward)"للأسفل" else "للأعلى")+" حتى يظهر"
       h.postDelayed(this,55L)
       return
      }else if(unchangedNumberedPolls>=24){
       skipMissingTargetCycle(steps,index,description,"لم أجد اسم الملف في عناصر مدير الملفات بعد البحث والتمرير في الاتجاهين؛ لم يتم النقر عشوائيًا")
       return
      }
     }
    }
    if(handleTransientOverlay(steps,index))return
    // VPN country/server items may be outside the visible list. Search by the
    // saved semantic label first; while absent, scroll the current list in both
    // directions. The normal target matcher remains the only code allowed to tap.
    if(vpnSelectionStep && semanticLabels.isNotEmpty()){
     // A country may already be visible at the moment its step begins.
     // Resolve and click it immediately BEFORE any scrolling/search cycle.
     if(step.optBoolean("vpnCountrySelectStep",false) && !vpnCountryFastClickSent){
      val country=step.optString("vpnCountryName").trim()
      if(country.isNotBlank() && dispatchExactVpnCountryNodeClick(country)){
       vpnCountryFastClickSent=true
       ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","country_fast_visible_click",
        "index=$index; country=$country; reason=exact_visible_row_before_scroll")
       val nextServer=steps.optJSONObject(index+1)?.takeIf{it.optBoolean("vpnServerSelectStep",false)}
       val expectedServer=nextServer?.optString("vpnServerName").orEmpty().trim()
       if(nextServer==null || expectedServer.isBlank()){
        runAiStep(steps,index+1)
        return
       }
       var fastConfirmAttempts=0
       val confirmFastCountry=object:Runnable{
        override fun run(){
         if(!aiPlanRunning || aiCurrentStepIndex!=index)return
         if(currentBoundsCenter(expectedServer,
            nextServer.optString("viewIdResourceName").ifBlank{nextServer.optString("viewId")})!=null){
          ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","server_list_confirmed",
           "index=$index; country=$country; server=$expectedServer; attempts=$fastConfirmAttempts; path=fast_visible_country")
          runAiStep(steps,index+1)
          return
         }
         fastConfirmAttempts++
         if(fastConfirmAttempts<36)h.postDelayed(this,100L)
         else{
          ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation","server_list_not_confirmed",
           "index=$index; country=$country; expectedServer=$expectedServer; attempts=$fastConfirmAttempts; path=fast_visible_country")
          skipMissingTargetCycle(steps,index,description,
           "تم النقر على الدولة الظاهرة مباشرة لكن لم تظهر قائمة السيرفر أو السيرفر المطلوب «$expectedServer»")
         }
        }
       }
       h.postDelayed(confirmFastCountry,120L)
       return
      }
     }
     val wantedVisible=semanticLabels.any{currentBoundsCenter(it,step.optString("viewIdResourceName").ifBlank{step.optString("viewId")})!=null}
     // Country steps are intentionally stricter than ordinary named taps:
     // only a unique exact leaf-node match may be tapped. If it is not present,
     // keep searching vertically; never promote a clickable ancestor or old point.
     val scrollNow=android.os.SystemClock.elapsedRealtime()
     // A VPN app may keep changing its accessibility signature while scrolling,
     // so the unchanged-signature detector is not sufficient to finish a scan.
     // Enforce the same two-pass recovery when the bounded gesture count is hit.
     if(!wantedVisible && step.optBoolean("vpnServerSelectStep",false) && vpnSelectionScrollAttempts>=80){
      if(!vpnServerCountryReopenAttempted){
       var countryName=step.optString("vpnServerCountryName").trim()
       if(countryName.isBlank()){
        for(countryIndex in index-1 downTo 0){
         val previous=steps.optJSONObject(countryIndex)?:continue
         if(previous.optBoolean("vpnCountrySelectStep",false)){
          countryName=previous.optString("vpnCountryName").trim()
           .ifBlank{previous.optString("targetLabel").trim()}
           .ifBlank{previous.optString("text").trim()}
          if(countryName.isNotBlank())break
         }
        }
       }
       vpnServerCountryReopenAttempted=true
       if(countryName.isNotBlank()){
         val reopened=dispatchExactVpnCountryNodeClick(countryName)
         ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_navigation",
          if(reopened)"server_country_reopen_exact_click_sent" else "server_country_reopen_exact_click_skipped",
          "country=$countryName; reason=server_not_found_after_first_scroll_pass; exact_unique_visible_country_row_required")
        }
       vpnServerSearchPass=1
       vpnSelectionScrollReversed=true
       vpnSelectionScrollAttempts=0
       unchangedVpnSelectionPolls=0
       lastVpnSelectionSignature=""
       lastVpnSelectionScrollAt=scrollNow
       statusLabel?.text="انتهى حد التمرير في البحث الأول — أعيد فتح الدولة «"+countryName+"» وأبدأ البحث الثاني عن السيرفر"
       h.postDelayed(this,550L)
       return
      }else{
       skipMissingTargetCycle(steps,index,description,"لم يظهر السيرفر «"+semanticLabels.first()+"» بعد إعادة فتح الدولة وإكمال البحث الثاني")
       return
      }
     }
     if(!wantedVisible && scrollNow-lastVpnSelectionScrollAt>=110L && vpnSelectionScrollAttempts<80){
      val signature=aiWindowSignature()
      if(signature==lastVpnSelectionSignature)unchangedVpnSelectionPolls++ else {unchangedVpnSelectionPolls=0;lastVpnSelectionSignature=signature}
      if(unchangedVpnSelectionPolls>=7 && vpnSelectionScrollReversed){
       // First scan is bottom-to-top. Once the top is reached, reverse
       // direction and perform the second scan from top to bottom.
       vpnSelectionScrollReversed=false
       unchangedVpnSelectionPolls=0
       lastVpnSelectionSignature=""
      }else if(unchangedVpnSelectionPolls>=7 && !vpnSelectionScrollReversed && step.optBoolean("vpnServerSelectStep",false)){
       // A complete down+up scan did not reveal the server. Re-tap the
       // explicitly associated country once (some VPN apps close the server
       // list when returning to the screen), then perform one full second scan.
       if(!vpnServerCountryReopenAttempted){
        var countryName=step.optString("vpnServerCountryName").trim()
        if(countryName.isBlank()){
         for(countryIndex in index-1 downTo 0){
          val previous=steps.optJSONObject(countryIndex)?:continue
          if(previous.optBoolean("vpnCountrySelectStep",false)){
           countryName=previous.optString("vpnCountryName").trim()
            .ifBlank{previous.optString("targetLabel").trim()}
            .ifBlank{previous.optString("text").trim()}
           if(countryName.isNotBlank())break
          }
         }
        }
        vpnServerCountryReopenAttempted=true
        if(countryName.isNotBlank() && dispatchExactVpnCountryNodeClick(countryName)){
         vpnServerSearchPass=1
         vpnSelectionScrollReversed=true
         vpnSelectionScrollAttempts=0
         unchangedVpnSelectionPolls=0
         lastVpnSelectionSignature=""
         lastVpnSelectionScrollAt=scrollNow
         statusLabel?.text="لم يظهر السيرفر بعد البحث الأول — أعدت النقر على الدولة «"+countryName+"» وأبدأ البحث الثاني"
         h.postDelayed(this,650L)
         return
        }
        statusLabel?.text="لم أتمكن من إعادة فتح قائمة الدولة — سأجري محاولة البحث الثانية دون نقر عشوائي"
        vpnServerSearchPass=1
        vpnSelectionScrollReversed=true
        vpnSelectionScrollAttempts=0
        unchangedVpnSelectionPolls=0
        lastVpnSelectionSignature=""
        lastVpnSelectionScrollAt=scrollNow
        h.postDelayed(this,450L)
        return
       }else{
        skipMissingTargetCycle(steps,index,description,"لم يظهر السيرفر «"+semanticLabels.first()+"» بعد محاولتي بحث رأسي كاملتين"+if(vpnServerCountryReopenAttempted)" وإعادة فتح الدولة مرة واحدة" else "")
        return
       }
      }
      // VPN country/server search must move vertically only. Do not use
      // ACTION_SCROLL on an arbitrary scrollable node: some VPN apps expose
      // horizontal carousels first, which sends the search sideways.
      lastVpnSelectionScrollAt=scrollNow
      vpnSelectionScrollAttempts++
      val verticalDirection=if(vpnSelectionScrollReversed)"up" else "down"
      statusLabel?.text="أبحث عن "+(if(step.optBoolean("vpnCountrySelectStep",false))"الدولة " else "السيرفر ")+semanticLabels.first()+" — محاولة "+(vpnServerSearchPass+1)+"، تمرير رأسي "+(if(verticalDirection=="down")"للأسفل" else "للأعلى")
      runScrollGestures(verticalDirection,1,760,0.22f,500L){
       if(aiPlanRunning && aiCurrentStepIndex==index)h.post(this)
      }
      return
     }
    }
    // Last-millisecond cover check: do not send the tap if another banner appeared
    // after the initial wait. Poll quickly so the tap follows the banner's disappearance.
    if(coverWaitEnabled &&
       !isTargetUncoveredByHigherWindow(coverLabel,step.optDouble("x",-1.0).toFloat(),step.optDouble("y",-1.0).toFloat())){
     statusLabel?.text="الهدف «"+coverLabel+"» لم يصبح مكشوفًا بالكامل بعد — انتظار مرور الشريط ثم النقر على نفس المرجع"
     h.postDelayed(this,25L)
     return
    }
    if(coordinateFallback && !coordinateAttempted){
     // Full-page text/signature checks are only for coordinate-only steps.
     // A semantic reference is matched directly by its current element bounds.
     val currentPageSignature=aiWindowSignature()
     if(hasLoadedPageText())pageTextSeen=true
     if(pageTextSeen && currentPageSignature.isNotBlank() && currentPageSignature==previousPageSignature) stablePagePolls++
     else {stablePagePolls=0;previousPageSignature=currentPageSignature}
     // A saved route profile replaces the old fixed page-stability delay:
     // tap as soon as the learned pre-step page is recognized.
     val pageAge=android.os.SystemClock.elapsedRealtime()-started
     val pageChanged=currentPageSignature.isNotBlank() && currentPageSignature!=beforeTap
     val learnedBeforeReady=learnedBeforeSignature.isNotBlank() &&
      (learnedBeforePackage.isBlank() || learnedBeforePackage==currentForegroundPackageName()) &&
      screenProfileSimilarity(learnedBeforeSignature,currentPageSignature)>=0.60f
     val pageReady=if(learnedBeforeSignature.isNotBlank()) learnedBeforeReady
      else (pageTextSeen || pageChanged) && stablePagePolls>=3 && pageAge>=650L
     val stableExistingPage=learnedBeforeSignature.isBlank() && !pageTextSeen && !pageChanged &&
      currentPageSignature.isNotBlank() && stablePagePolls>=5 && pageAge>=1200L
     if(!pageReady && !stableExistingPage){
      statusLabel?.text=when{
       !pageTextSeen && !pageChanged->"انتظار تحميل الصفحة وظهور محتواها قبل النقر بالإحداثيات"
       else->"الصفحة ظهرت — قياس ثباتها قبل النقر بالإحداثيات"
      }
      h.postDelayed(this,(90L/getAiSpeedFactor()).toLong().coerceAtLeast(if(isDeviceUnderPressure())120L else 45L))
      return
     }
     coordinateAttempted=true
     val coordinateStep=org.json.JSONObject(step.toString()).put("coordinateOnly",true).put("monitor",false)
     statusLabel?.text="تنفيذ الإحداثيات المسجلة — الاسم غير موثوق أو الطريقة المحفوظة هي الإحداثيات"
     dispatchCoordinateTapSequence(steps,index,coordinateStep){success->
      if(!aiPlanRunning)return@dispatchCoordinateTapSequence
      if(success){
       saveStepStrategy(strategyKey,"coordinates")
       statusLabel?.text="نجحت الإحداثيات — حفظ الطريقة لهذه الخطوة في التكرارات القادمة"
       val retryCoordinateTap:()->Unit={
        val retryBefore=aiWindowSignature()
        statusLabel?.text="لم تظهر نتيجة النقرة — إعادة المحاولة مرة واحدة"
        dispatchCoordinateTapSequence(steps,index,coordinateStep){retried->
         if(!aiPlanRunning)return@dispatchCoordinateTapSequence
         if(retried)waitForUiSettled(retryBefore,true,null,120L,{
          clearStepStrategy(strategyKey)
          pauseAiStepForConfirmation(steps,index,description,"بعد إعادة النقرة لم تظهر النتيجة المطلوبة؛ راجع الخطوة")
         }){advanceAfterSuccessfulTap()}
         else pauseAiStepForConfirmation(steps,index,description,"فشلت إعادة النقرة بالإحداثيات")
        }
       }
       waitForUiSettled(currentPageSignature,true,retryCoordinateTap,120L,{
        clearStepStrategy(strategyKey)
        pauseAiStepForConfirmation(steps,index,description,"تم تنفيذ الإحداثيات لكن لم تظهر نتيجة الصفحة المحفوظة بعد إعادة المحاولة")
       }){advanceAfterSuccessfulTap()}
      }else{
       clearStepStrategy(strategyKey)
       if(semanticLabels.isNotEmpty()){
        statusLabel?.text="الإحداثيات لم تنجح — العودة لتجربة التعرف على العنصر باسمه"
        h.post{if(aiPlanRunning)waitForAiTapTarget(steps,index,step,description)}
       }else{
        skipFailedAiStep(steps,index,description,"فشل تنفيذ الإحداثيات المسجلة ولم يوجد اسم موثوق لتجربة بديل آخر")
       }
      }
     }
     return
    }
    if(!claimVpnNavigationDispatch())return
    val dispatchDiagnosticMode = when {
     aiVpnQuickRouteTestMode -> "quick_test"
     aiVpnSpeedInspectionMode -> "instant_check"
     aiVpnProfileTestMode -> "vpn_profile_test"
     else -> "normal_route"
    }
    val dispatchStepType = step.optString("type")
    val dispatchRouteName=aiRunEditableRouteName.ifBlank{getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()}
    val dispatchStepId=step.optString("diagnosticStepId").ifBlank{"sig:"+listOf(dispatchStepType,step.optString("targetLabel"),step.optString("text"),step.optString("x"),step.optString("y")).joinToString("|").hashCode().toUInt().toString(16)}
    ClickNoorDiagnostics.log(this@ClickAccessibilityService,"route_execution","step_conditions_passed_dispatching",
     "executionId=$diagnosticRouteStartedAt; mode=$dispatchDiagnosticMode; route=$dispatchRouteName; step=${index+1}; stepId=$dispatchStepId; attempt=${(aiCycleRetryAttempts[index] ?: 0)+1}; type=$dispatchStepType; enabled=true")
    ClickNoorDiagnostics.log(this@ClickAccessibilityService,"route_step","step_started",
     "executionId=$diagnosticRouteStartedAt; mode=$dispatchDiagnosticMode; route=$dispatchRouteName; step=${index+1}; stepId=$dispatchStepId; attempt=${(aiCycleRetryAttempts[index] ?: 0)+1}; type=$dispatchStepType; target=${step.optString("targetLabel").ifBlank{step.optString("text")}.take(100)}; result=dispatch_entered")
  aiStepEventBaseline=aiStepUiEventCount;aiStepLocalBaselineSignature=aiWindowLocalSignature()
    aiStepLastEventType=""
    aiStepLastEventText=""
    if(numberedFileSearch){
     val currentCenter=findAiVisualTargetCenter(coverLabel)
     if(currentCenter==null){
      statusLabel?.text="اسم الملف لم يظهر بعد — متابعة البحث دون نقر"
      h.postDelayed(this,(100L/getAiSpeedFactor()).toLong().coerceAtLeast(60L))
      return
     }
     // Move the saved touch to the file's CURRENT bounds while preserving
     // its original tap/long-press duration and multi-tap settings.
     step.put("x",currentCenter.first.toDouble()).put("y",currentCenter.second.toDouble())
      .put("coordinateOnly",true).put("monitor",false)
     statusLabel?.text="تم العثور على الملف — تنفيذ نفس نوع اللمسة المسجلة"
     dispatchCoordinateTapSequence(steps,index,step){success->
      if(!aiPlanRunning)return@dispatchCoordinateTapSequence
      if(!success){skipFailedAiStep(steps,index,description,"ظهر الملف لكن تعذر تنفيذ اللمسة المسجلة");return@dispatchCoordinateTapSequence}
      waitForUiSettled(beforeTap,true,null,250L,{
       pauseAiStepForConfirmation(steps,index,description,"تم الضغط على الملف لكن لم يصل حدث يؤكد نتيجة الشاشة")
      }){advanceAfterSuccessfulTap()}
     }
     return
    }
    // Resolve the reference's CURRENT on-screen bounds, then replay the exact
    // recorded gesture at that position. No page-stability wait is inserted here:
    // the next step performs its own reference match and waits only if it is absent.
    val recordedScreenScale=recordedCoordinateScale(step.optInt("screenWidth",step.optInt("screenWidthPx",0)),step.optInt("screenHeight",step.optInt("screenHeightPx",0)))
    val referenceX=(step.optDouble("x",-1.0)*recordedScreenScale.first).toFloat()
    val referenceY=(step.optDouble("y",-1.0)*recordedScreenScale.second).toFloat()
    val liveReferenceCenter=semanticLabels.asSequence()
     .mapNotNull{label->currentBoundsCenter(label,step.optString("viewIdResourceName").ifBlank{step.optString("viewId")},referenceX,referenceY)}
     .firstOrNull()
    if(liveReferenceCenter!=null){
     val resolvedGesture=org.json.JSONObject(step.toString())
      .put("x",liveReferenceCenter.first.toDouble()).put("y",liveReferenceCenter.second.toDouble())
      .put("coordinateOnly",true).put("monitor",false)
     statusLabel?.text="تطابق المرجع في موضعه الحالي — تنفيذ اللمسة المسجلة فورًا"
     dispatchCoordinateTapSequence(steps,index,resolvedGesture){success->
      if(!aiPlanRunning || aiCurrentStepIndex!=index)return@dispatchCoordinateTapSequence
      if(success){
       saveStepStrategy(strategyKey,"live_bounds")
       statusLabel?.text="تم تنفيذ اللمسة على موضع المرجع المطابق"
       advanceAfterSuccessfulTap()
      }else{
       releaseVpnNavigationDispatch()
       statusLabel?.text="المرجع ما زال ظاهرًا — إعادة محاولة اللمسة على موضعه الحالي"
       h.postDelayed(this,(45L/getAiSpeedFactor()).toLong().coerceAtLeast(25L))
      }
     }
     return
    }
    val usedStrategy=performAiTapWithStrategy(step,strategyKey)
    if(usedStrategy!=null){
     statusLabel?.text=when(usedStrategy){
      "semantic"->"تم التعرف على الزر باسمه الحقيقي — حفظ طريقة التنفيذ لهذه الخطوة"
      "live_bounds"->"تم العثور على موضع الزر الحالي — حفظ طريقة النقر لهذه الخطوة"
      else->"تم تنفيذ الخطوة بالطريقة المحفوظة"
     }
     val appIconLabel=listOf("targetLabel","text","contentDescription","recognizedImageName","imageLabel","visualLabel")
      .map{step.optString(it).trim()}.firstOrNull{isReliableTargetLabel(it)}.orEmpty()
     val continueAfterTap:()->Unit={advanceAfterSuccessfulTap()}
     if(step.optBoolean("verifyAppExit",false) && appIconLabel.isNotBlank()){
      if(!retryAppIconUntilStable(steps,index,step,appIconLabel,continueAfterTap))continueAfterTap()
     }else{
      // App-exit verification is opt-in per edited step; never apply it globally.
      continueAfterTap()
     }
    }else{
     releaseVpnNavigationDispatch()
     statusLabel?.text=if(semanticLabels.isEmpty())"لا يوجد اسم موثوق للهدف — سيتم الاعتماد على الإحداثيات المسجلة" else "أبحث عن الهدف بالاسم الحقيقي قبل تجربة الإحداثيات: "+description
     // AI target recognition keeps its normal cadence; speed applies to actions only.
     val aiFactor=getAiSpeedFactor()
      val retryDelay=if(step.optBoolean("waitForCoverToPass",false))20L else (aiAdaptiveDelayMs.coerceIn(100L,420L)/aiFactor).toLong().coerceAtLeast(55L)
     h.postDelayed(this,retryDelay)
    }
   }
  }
  statusLabel?.text=if(waitForTarget) "انتظار الهدف المحدد لهذه الخطوة دون مهلة: "+description else "انتظار ظهور الهدف قبل النقر: "+description
  // Give the VPN app a short settling window before the very first Open tap
  // when Open is being used to disconnect an already-active VPN tunnel.
  if(openVpnStep) h.postDelayed(poll,100L) else h.post(poll)
 }
 private fun appendAiLearnedStep(x:Float,y:Float,label:String,tapCount:Int=1,tapIntervalMs:Long=1000L):Int {
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val monitor=prefs.getBoolean("monitorNextStep",true)
  val count=tapCount.coerceIn(1,20)
  val interval=aiAdaptiveDelayMs.coerceIn(220L,1600L)
  // Every physical tap is a distinct route step. Never merge nearby taps into
  // tapCount: doing so hides recorded clicks from the step editor and breaks
  // route boundaries when users tap the same control repeatedly.
  return commitPathStep(org.json.JSONObject().put("type","tap").put("monitor",monitor).put("coordinateOnly",!monitor)
   .put("x",x.toDouble()).put("y",y.toDouble())
   .put("screenWidth",realScreenMetrics().widthPixels).put("screenHeight",realScreenMetrics().heightPixels)
   .put("text",label).put("targetLabel",label).put("tapCount",count).put("tapIntervalMs",interval)
   .put("recordedAt",System.currentTimeMillis()),steps)
 }
 private fun broadcastAiContext(){
  val root=rootInActiveWindow
  val lines=StringBuilder()
  try{
   if(root!=null) collectAiNodes(root,lines,0)
  }finally{root?.recycle()}
  sendBroadcast(Intent(AI_CONTEXT_RESULT).setPackage(packageName).putExtra("context",lines.toString().take(12000)))
 }
 private fun collectAiNodes(node:AccessibilityNodeInfo,out:StringBuilder,depth:Int){
  if(depth>12 || out.length>12000)return
  if(node.isVisibleToUser){
   val label=(node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
   if(label.isNotBlank() || node.isClickable || node.isEditable){
    val b=android.graphics.Rect();node.getBoundsInScreen(b)
    out.append("  ".repeat(depth.coerceAtMost(8)))
     .append(if(node.isClickable)"[BUTTON] " else if(node.isEditable)"[INPUT] " else "")
     .append(label.take(140))
     .append(" {").append(b.centerX()).append(",").append(b.centerY()).append("}")
     .append("\\n")
   }
  }
  for(index in 0 until node.childCount){
   val child=node.getChild(index)?:continue
   try{collectAiNodes(child,out,depth+1)}finally{child.recycle()}
   if(out.length>12000)break
  }
 }
 private fun editableFieldContainsWord(word:String):Boolean{
  val wanted=word.trim()
  if(wanted.isBlank())return true
  val root=rootInActiveWindow?:return false
  fun containsInEditable(node:AccessibilityNodeInfo,depth:Int):Boolean{
   if(depth>24)return false
   if(node.isVisibleToUser && node.isEditable){
    val value=node.text?.toString().orEmpty()
    if(normalizeTargetLabel(value).contains(normalizeTargetLabel(wanted),ignoreCase=true))return true
   }
   for(i in 0 until node.childCount){
    val child=node.getChild(i)?:continue
    val found=try{containsInEditable(child,depth+1)}finally{child.recycle()}
    if(found)return true
   }
   return false
  }
  return try{
   containsInEditable(root,0)
  }finally{root.recycle()}
 }
private fun isPageLoadingOverlayVisible():Boolean{
   val root=try{rootInActiveWindow}catch(_:Exception){null}?:return false
   fun scan(node:AccessibilityNodeInfo,depth:Int):Boolean{
    if(depth>18 || !node.isVisibleToUser)return false
    val cls=node.className?.toString().orEmpty()
    val text=(node.contentDescription?.toString().orEmpty()+" "+node.text?.toString().orEmpty())
     .trim().lowercase(java.util.Locale.ROOT)
    val bounds=android.graphics.Rect()
    node.getBoundsInScreen(bounds)
    val explicitLoading=listOf("loading","please wait","جار التحميل","جاري التحميل","يرجى الانتظار")
     .any{textValue->text==textValue || text.startsWith(textValue+" ") || text.startsWith(textValue+"...")}
    val isSeekBar=cls.contains("SeekBar",true)
    val isProgress= !isSeekBar && (
     cls.contains("CircularProgressIndicator",true) ||
     (cls.contains("ProgressBar",true) && node.rangeInfo==null)
    )
    // Only genuine loading indicators in the active app window count.
    if(!bounds.isEmpty && bounds.width()>=dp(16) && bounds.height()>=dp(16) &&
       (explicitLoading || isProgress))return true
    for(i in 0 until node.childCount){
     val child=node.getChild(i)?:continue
     val found=try{scan(child,depth+1)}finally{child.recycle()}
     if(found)return true
    }
    return false
   }
   return try{scan(root,0)}finally{root.recycle()}
  }
  private fun hasLoadedPageText():Boolean{
  val loadingWords=listOf("loading","please wait","جار التحميل","جاري التحميل","يرجى الانتظار","تحميل...")
  val root=rootInActiveWindow?:return false
  fun scan(node:AccessibilityNodeInfo,depth:Int):Boolean{
   if(depth>20)return false
   if(node.isVisibleToUser){
    val value=listOf(node.text?.toString(),node.contentDescription?.toString())
     .filterNotNull().joinToString(" ").trim()
    if(value.length>=2 && loadingWords.none{value.contains(it,true)})return true
   }
   for(i in 0 until node.childCount){
    val child=node.getChild(i)?:continue
    val found=try{scan(child,depth+1)}finally{child.recycle()}
    if(found)return true
   }
   return false
  }
  return try{scan(root,0)}finally{root.recycle()}
 }
 private fun stopAiRouteForWordSearch(reason:String){
  if(!aiPlanRunning)return
  aiPlanRunning=false
  aiPlanPaused=false
  aiPlanPauseRequested=false
  aiWaitingForInternet=false
  aiInternetWaitRunnable?.let{h.removeCallbacks(it)}
  aiInternetWaitRunnable=null
  aiPlanTimer?.let{h.removeCallbacks(it)}
  aiPlanTimer=null
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
   .putBoolean("interruptedRunPending",false)
   .remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason")
   .apply()
  stopAiRouteForeground()
  stopAiStepTouchGuard()
  releaseInternetWaitScreen()
  finishAiRunTracking("stopped_by_search")
  statusLabel?.text=reason+" — تم إيقاف باقي الخطوات"
  countdownLabel?.text="انتهى المسار بقرار البحث عن كلمة"
  h.postDelayed({
   try{performGlobalAction(GLOBAL_ACTION_HOME)}catch(_:Exception){}
   restoreFloatingMenuAfterRun()
  },220L)
 }
 private fun runWordSearchStep(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,word:String){
  fun continueWithSearchBranch(found:Boolean){
   val branch=step.optJSONArray(if(found) "searchBranchFound" else "searchBranchMissing")?:org.json.JSONArray()
   if(branch.length()==0){h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},250L);return}
   val expanded=org.json.JSONArray()
   for(i in 0..index)expanded.put(steps.get(i))
   for(i in 0 until branch.length())expanded.put(org.json.JSONObject(branch.getJSONObject(i).toString()).put("_searchBranchOwnerIndex",index))
   for(i in index+1 until steps.length()){
    val existing=steps.optJSONObject(i)
    if(existing?.optInt("_searchBranchOwnerIndex",-1)!=index)expanded.put(steps.get(i))
   }
   aiActiveSteps=expanded
   statusLabel?.text=if(found) "تم العثور على الهدف — تنفيذ فرعه الشرطي" else "لم يظهر الهدف — تنفيذ فرعه الشرطي"
   h.postDelayed({if(aiPlanRunning)runAiStep(expanded,index+1)},180L)
  }
  val started=android.os.SystemClock.elapsedRealtime()
  val maxSearchMs=120000L
  val configuredInterval=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getInt("aiSearchIntervalMs",180).coerceIn(60,2000)
  val pollInterval:()->Long={
   // Search the current accessibility tree more frequently while the device is responsive.
   // Slow down under memory/thermal pressure; this never shortens the overall search timeout.
   (configuredInterval.toLong()/getAiSpeedFactor()).toLong()
    .coerceIn(if(isDeviceUnderPressure())110L else 40L, if(isDeviceUnderPressure())180L else 90L)
  }
  fun targetFound():Boolean{
   return if(step.optString("searchMode","word")=="element")
    currentBoundsCenter(word)!=null
   else screenContainsWord(word)
  }
  var phase="to_top"
  var previousSignature=""
  var unchangedCount=0
  var lastScrollAt=0L
  statusLabel?.text="البحث عن «"+word+"» — فحص الشاشة والتمرير التلقائي"
  lateinit var poll:Runnable
  poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiCurrentStepIndex!=index)return
    if(aiPlanPaused || aiPlanPauseRequested || aiManualTouchActive){
     h.postDelayed(this,pollInterval())
     return
    }
    if(android.os.SystemClock.elapsedRealtime()-started>=maxSearchMs){
     stopAiRouteForWordSearch("تعذر التأكد من وجود الكلمة «"+word+"» بعد البحث لمدة دقيقتين")
     return
    }
    val root=rootInActiveWindow
    if(root==null){
     statusLabel?.text="انتظار ظهور واجهة يمكن فحص نصوصها — البحث لم يتوقف"
     h.postDelayed(this,pollInterval())
     return
    }
    root.recycle()
     val stopMode=step.optString("searchStopMode").ifBlank {
      if(step.optBoolean("stopWhenFound",true)) "found" else "missing"
     }
     if(targetFound()){
      statusLabel?.text="تم العثور على «"+word+"»"
      if(step.optJSONArray("searchBranchFound")?.length()?.let{it>0}==true){
       continueWithSearchBranch(true)
      }else if(stopMode=="found"){
       stopAiRouteForWordSearch("الكلمة «"+word+"» موجودة — العودة للرئيسية")
      }else{
       continueWithSearchBranch(true)
      }
      return
     }
    val now=android.os.SystemClock.elapsedRealtime()
    if(now-lastScrollAt<pollInterval()){
     h.postDelayed(this,pollInterval())
     return
    }
    val signature=aiWindowSignature()
    if(signature.isNotBlank() && signature==previousSignature)unchangedCount++
    else{
     unchangedCount=0
     previousSignature=signature
    }
    if(phase=="to_top"){
     if(unchangedCount>=2){
      phase="scan_forward"
      unchangedCount=0
      previousSignature=""
      statusLabel?.text="وصلنا لبداية القائمة — فحصها بالتمرير التلقائي"
      h.postDelayed(this,pollInterval())
      return
     }
     val moved=scrollBackward()
     lastScrollAt=now
     if(!moved){
      phase="scan_forward"
      unchangedCount=0
      previousSignature=""
     }
     h.postDelayed(this,pollInterval())
     return
    }
    // At the bottom, two unchanged tree signatures confirm that forward
    // scrolling no longer reveals new content. Only then can absence be judged.
    if(unchangedCount>=2){
     statusLabel?.text="انتهى فحص القائمة — لم يتم العثور على «"+word+"»"
     if(step.optJSONArray("searchBranchMissing")?.length()?.let{it>0}==true){
      continueWithSearchBranch(false)
     }else if(stopMode=="missing"){
      stopAiRouteForWordSearch("الكلمة «"+word+"» غير موجودة — العودة للرئيسية")
     }else{
      continueWithSearchBranch(false)
     }
     return
    }
    val moved=scrollForward()
    lastScrollAt=now
    if(!moved){
     if(step.optJSONArray("searchBranchMissing")?.length()?.let{it>0}==true){
      continueWithSearchBranch(false)
     }else if(stopMode=="missing"){
      stopAiRouteForWordSearch("الكلمة «"+word+"» غير موجودة — العودة للرئيسية")
     }else{
      statusLabel?.text="الكلمة غير موجودة — استكمال باقي الخطوات"
      continueWithSearchBranch(false)
     }
     return
    }
    statusLabel?.text="البحث عن «"+word+"» — تمرير تلقائي وفحص مستمر"
    h.postDelayed(this,pollInterval())
   }
  }
  h.post(poll)
 }
 private fun screenContainsWord(word:String):Boolean{
  val wanted=word.trim()
  if(wanted.isBlank())return true
  fun normalizeOcr(value:String):String{
   return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
    .replace(Regex("[\\u064B-\\u065F\\u0670]"),"")
    .replace(Regex("[\\u0622\\u0623\\u0625]"),"ا")
    .replace('ى','ي').replace(Regex("\\s+")," ").trim()
  }
  val root=rootInActiveWindow?:return false
  fun search(node:AccessibilityNodeInfo,depth:Int):Boolean{
   if(depth>22)return false
   if(node.isVisibleToUser){
    val value=listOf(node.text?.toString(),node.contentDescription?.toString()).filterNotNull().joinToString(" ")
    if(value.contains(wanted,ignoreCase=true))return true
   }
   for(i in 0 until node.childCount){
    val child=node.getChild(i)?:continue
    val found=try{search(child,depth+1)}finally{child.recycle()}
    if(found)return true
   }
   return false
  }
  return try{search(root,0)}finally{root.recycle()}
 }
 private fun getSharedStepsForPlayback():org.json.JSONArray{
  return try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
 }
 private fun showRunFromStepDialog(){
  if(aiPlanRunning && !aiPlanPaused){
   android.widget.Toast.makeText(this,"أوقف المسار مؤقتًا أولاً، ثم اختر رقم الخطوة",android.widget.Toast.LENGTH_LONG).show()
   return
  }
  val steps=aiActiveSteps?:getSharedStepsForPlayback()
  if(steps.length()==0){
   android.widget.Toast.makeText(this,"لا توجد خطوات محفوظة لتشغيلها",android.widget.Toast.LENGTH_SHORT).show()
   return
  }
  val current=aiCurrentStepIndex.coerceIn(0,steps.length()-1)
  val number=android.widget.EditText(this).apply{
   setText((current+1).toString())
   inputType=android.text.InputType.TYPE_CLASS_NUMBER
   setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)
   selectAll()
  }
  val box=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   setPadding(dp(20),dp(8),dp(20),0)
   addView(android.widget.TextView(this@ClickAccessibilityService).apply{
    text="الخطوة الحالية: "+(current+1)+" من "+steps.length()
    setTextColor(Color.WHITE);textSize=14f
   })
   addView(android.widget.TextView(this@ClickAccessibilityService).apply{
    text="اكتب رقم الخطوة التي تريد بدء التشغيل منها"
    setTextColor(Color.LTGRAY);textSize=12f
   })
   addView(number,LinearLayout.LayoutParams(-1,dp(52)))
  }
  val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
   .setTitle("تشغيل من الخطوة رقم")
   .setView(box).setNegativeButton("إلغاء",null)
   .setPositiveButton("تشغيل",null).create()
  dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
  dialog.setOnShowListener{
   dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    val normalized=number.text.toString().trim()
     .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3')
     .replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7')
     .replace('٨','8').replace('٩','9')
    val requested=normalized.toIntOrNull()
    if(requested==null || requested !in 1..steps.length()){
     android.widget.Toast.makeText(this,"أدخل رقمًا من 1 إلى "+steps.length(),android.widget.Toast.LENGTH_LONG).show()
     return@setOnClickListener
    }
    val startAt=requested-1
    aiPlanStartIndex=startAt
    aiPlanRunning=true;aiPlanPaused=false;aiPlanPauseRequested=false
    beginAiRunTracking()
    hideFloatingMenuAfterRun()
    aiPausedAtIndex=startAt;aiCurrentStepIndex=startAt;aiActiveSteps=steps
    aiSkipThroughIndex=-1;aiLastStepStartedAt=0L
    getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putInt("currentStepNumber",requested).apply()
    statusLabel?.text="بدء التشغيل من الخطوة "+requested
    if(aiPlanTimer==null)startAiPlanCountdown(steps,aiPlanCycles)
    dialog.dismiss()
    resetAiStepRepeatRuntime(steps,startAt)
    runAiStep(steps,startAt)
   }
  }
  dialog.show()
 }

 private fun showRunFromCycleDialog(){
  if(aiPlanRunning && !aiPlanPaused){
   android.widget.Toast.makeText(this,"أوقف المسار مؤقتًا أولاً، ثم اختر رقم التكرار",android.widget.Toast.LENGTH_LONG).show()
   return
  }
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=aiActiveSteps?:getSharedStepsForPlayback()
  if(steps.length()==0){android.widget.Toast.makeText(this,"لا توجد خطوات محفوظة لتشغيلها",android.widget.Toast.LENGTH_SHORT).show();return}
  val total=(if(prefs.getBoolean("interruptedRunPending",false)) prefs.getInt("interruptedRunCycles",prefs.getInt("repeatCount",1)) else prefs.getInt("repeatCount",aiPlanCycles.coerceAtLeast(1))).coerceIn(1,100000)
  val suggested=(if(prefs.getBoolean("interruptedRunPending",false)) prefs.getInt("interruptedRunCyclesDone",0)+1 else 1).coerceIn(1,total)
  val number=android.widget.EditText(this).apply{setText(suggested.toString());inputType=android.text.InputType.TYPE_CLASS_NUMBER;setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY);selectAll()}
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),0);addView(android.widget.TextView(this@ClickAccessibilityService).apply{text="آخر تكرار مكتمل: "+prefs.getInt("interruptedRunCyclesDone",0)+" — إجمالي التكرارات: "+total;setTextColor(Color.WHITE);textSize=14f});addView(android.widget.TextView(this@ClickAccessibilityService).apply{text="اكتب رقم التكرار الذي تريد بدء المسار منه. يمكنك تغيير الرقم.";setTextColor(Color.LTGRAY);textSize=12f});addView(number,LinearLayout.LayoutParams(-1,dp(52)))}
  val dialog=ThemedFloatingAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("تشغيل من التكرار رقم").setView(box).setNegativeButton("إلغاء",null).setPositiveButton("تشغيل",null).create()
  dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
  dialog.setOnShowListener{dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   val normalized=number.text.toString().trim().replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9')
   val requested=normalized.toIntOrNull()
   if(requested==null || requested !in 1..total){android.widget.Toast.makeText(this,"أدخل رقمًا من 1 إلى "+total,android.widget.Toast.LENGTH_LONG).show();return@setOnClickListener}
   aiPlanCycles=total;aiPlanCyclesDone=requested-1;aiPlanFreshRun=(prefs.getInt("interruptedRunStartIndex",0)==0 && requested==1);aiPlanFailedCycles.clear();aiCycleFailureKey=""
   aiPlanStartIndex=prefs.getInt("interruptedRunStartIndex",0).coerceIn(0,steps.length()-1)
   resetAiStepRepeatRuntime(steps,aiPlanStartIndex)
   aiPlanRunning=true;aiPlanPaused=false;aiPlanPauseRequested=false;aiWaitingForInternet=false;aiInternetAppInPath=false;aiActiveSteps=steps
     beginAiRunTracking()
    hideFloatingMenuAfterRun()
   aiCurrentStepIndex=aiPlanStartIndex;aiPausedAtIndex=aiPlanStartIndex;aiSkipThroughIndex=-1;aiLastStepStartedAt=0L;aiStepTimingKey="";aiStepStartedAtMs=0L;aiPreDelayAppliedKey=""
   prefs.edit().putInt("interruptedRunCyclesDone",aiPlanCyclesDone).putInt("interruptedRunCycles",total).putInt("interruptedRunStartIndex",aiPlanStartIndex).putInt("interruptedRunStepIndex",aiPlanStartIndex).putString("interruptedRunSteps",steps.toString()).putBoolean("interruptedRunPending",true).remove("lastFailedStepIndex").remove("lastFailedReason").apply()
   statusLabel?.text="بدء التكرار رقم "+requested+" من "+total;aiPlanTimer?.let{h.removeCallbacks(it)};startAiPlanCountdown(steps,(total-aiPlanCyclesDone).coerceAtLeast(1));dialog.dismiss();runAiStep(steps,aiPlanStartIndex)
  }}
  dialog.show()
 }
 private fun resumeInterruptedAiPlan():Boolean{
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  if(!prefs.getBoolean("interruptedRunPending",false))return false
  val steps=try{org.json.JSONArray(prefs.getString("interruptedRunSteps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  if(steps.length()==0){prefs.edit().putBoolean("interruptedRunPending",false).apply();return false}
  // Restart the main-route checkpoint; the saved reconnect route is retried only after grace period.
  if(prefs.getBoolean("vpnRecoveryActive",false))prefs.edit().putBoolean("vpnRecoveryActive",false).apply()
  aiVpnRecoveryActive=false;aiVpnRecoveryMainSteps=null
  aiPlanCycles=prefs.getInt("interruptedRunCycles",1).coerceIn(1,100000)
  aiPlanCyclesDone=prefs.getInt("interruptedRunCyclesDone",0).coerceIn(0,aiPlanCycles)
  if(aiPlanCyclesDone>=aiPlanCycles){prefs.edit().putBoolean("interruptedRunPending",false).apply();return false}
  aiPlanStartIndex=prefs.getInt("interruptedRunStartIndex",0).coerceIn(0,steps.length()-1)
  val resumeAt=prefs.getInt("interruptedRunStepIndex",aiPlanStartIndex).coerceIn(0,steps.length()-1)
  markPreviousStepRepeatHandled(steps,resumeAt)
  aiPlanFreshRun=false
  aiPlanFailedCycles.clear()
  aiPlanRunning=true
  hideFloatingMenuAfterRun()
  startAiRouteForeground()
  beginAiRunTracking(true)
  aiPlanPaused=false
  aiPlanPauseRequested=false
  aiWaitingForInternet=false
  aiInternetAppInPath=false
  aiActiveSteps=steps
  aiCurrentStepIndex=resumeAt
  aiPausedAtIndex=resumeAt
  aiSkipThroughIndex=-1
  aiLastStepStartedAt=0L
  startAiPlanCountdown(steps,(aiPlanCycles-aiPlanCyclesDone).coerceAtLeast(1))
  statusLabel?.text="استعادة المسار المحفوظ من الخطوة "+(resumeAt+1)
  android.widget.Toast.makeText(this,"تم استرجاع المسار من آخر خطوة محفوظة",android.widget.Toast.LENGTH_LONG).show()
  val unconfirmed=prefs.getInt("lastUnconfirmedStepIndex",-1)
  if(unconfirmed>=0){
   aiPlanPaused=true;stopAiStepTouchGuard()
   showAiUnconfirmedDecision(steps,unconfirmed.coerceIn(0,steps.length()-1))
  }else{
   // A process interruption can happen after the action was sent but before its result was saved.
   // Never repeat a potentially sensitive action automatically after a crash/restart.
   prefs.edit().putInt("lastUnconfirmedStepIndex",resumeAt)
    .putString("lastUnconfirmedReason","توقف التطبيق أثناء تنفيذ هذه الخطوة؛ يلزم تأكيد هل تمت قبل إعادة المحاولة").apply()
   aiPlanPaused=true;stopAiStepTouchGuard()
   showAiUnconfirmedDecision(steps,resumeAt)
  }
  return true
 }
 private fun showAiUnconfirmedDecision(steps:org.json.JSONArray,stepIndex:Int){
  val step=steps.optJSONObject(stepIndex)
  val description=step?.optString("text").orEmpty().ifBlank{"الخطوة "+(stepIndex+1)}
  val dialog=ThemedFloatingAlertBuilder(this)
   .setTitle("نتيجة الخطوة غير مؤكدة")
   .setMessage("ClickNoor أرسل الإجراء، لكن لم يحصل على دليل كافٍ أن الشاشة نفذته.\n\n"+description+"\n\nهل لاحظت أن الخطوة تمت بالفعل؟")
   .setPositiveButton("نعم، تابع للخطوة التالية"){_,_->
    getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").apply()
    aiPlanPaused=false
    aiPlanPauseRequested=false
    statusLabel?.text="تأكيدك: الخطوة تمت — استعادة التطبيق ثم المتابعة"
    restoreCheckpointAppThenResume(steps,stepIndex+1)
   }
   .setNegativeButton("لا، أعد تنفيذها"){_,_->
    getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").apply()
    aiPlanPaused=false
    aiPlanPauseRequested=false
    statusLabel?.text="إعادة تنفيذ نفس الخطوة بعد استعادة التطبيق"
    restoreCheckpointAppThenResume(steps,stepIndex)
   }
   .setNeutralButton("اترك المسار متوقفًا",null)
   .create()
  try{dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)}catch(_:Exception){}
  dialog.show()
 }
  private fun startMissingTargetFallback(steps:org.json.JSONArray,stepIndex:Int,step:org.json.JSONObject?,description:String,reason:String):Boolean{
  if(step==null || aiFallbackExecutionSteps!=null || !step.optBoolean("fallbackEnabled",false))return false
  val approved=step.optJSONArray("alwaysApprovedFallbackSteps")
  val configured=if(approved!=null && approved.length()>0 &&
   step.optString("alwaysApprovedFallbackType",step.optString("type"))==step.optString("type")) approved
   else step.optJSONArray("fallbackSteps")?:return false
  if(configured.length()==0)return false
  recordAiCycleIssue(aiPlanCyclesDone+1,stepIndex,description.ifBlank{"الخطوة "+(stepIndex+1)},
   reason+"؛ تم تسجيل فشل الهدف وبدء الخطوات الإضافية المحددة",step,"failed_with_fallback")
  val branch=org.json.JSONArray()
  for(i in 0 until configured.length()){
   val original=configured.optJSONObject(i)?:continue
   val copy=org.json.JSONObject(original.toString())
   copy.remove("_sourceStepIndex")
   copy.remove("fallbackSteps")
   copy.remove("fallbackEnabled")
   copy.remove("fallbackOnly")
   copy.remove("conditionalOnly")
   copy.remove("_conditionalOwnerIndex")
   copy.remove("_conditionalBranch")
   branch.put(copy)
  }
  if(branch.length()==0)return false
  branch.put(org.json.JSONObject()
   .put("type","fallback_resume").put("text","العودة إلى المسار الأساسي")
   .put("parentStepIndex",stepIndex)
   .put("parentStepLabel",description.ifBlank{"الخطوة "+(stepIndex+1)})
   .put("restartCycleOnSuccess",step.optBoolean("fallbackRestartCycleOnSuccess",false)))
  aiFallbackParentSteps=steps
  aiFallbackExecutionSteps=branch
  aiFallbackResumeIndex=stepIndex+1
  aiFallbackFailedIndexes.clear()
  aiFallbackLastStartedIndex=-1
  aiActiveSteps=branch
  aiLastStepStartedAt=0L
  statusLabel?.text="الهدف الأصلي لم يظهر — تنفيذ "+(branch.length()-1)+" خطوة إضافية"
  countdownLabel?.text="بعد البدائل سيكمل المسار الأساسي من الخطوة "+(stepIndex+2)
  runAiStep(branch,0)
  return true
 }
 private fun finishMissingTargetFallbackIfNeeded(steps:org.json.JSONArray,index:Int):Boolean{
  if(aiFallbackExecutionSteps!==steps || index !in 0 until steps.length())return false
  val previous=aiFallbackLastStartedIndex
  if(previous>=0 && index>previous && !aiFallbackFailedIndexes.contains(previous)){
   val completed=steps.optJSONObject(previous)
   val label=completed?.optString("targetLabel").orEmpty().ifBlank{completed?.optString("text").orEmpty()}.ifBlank{"الخطوة البديلة "+(previous+1)}
   recordAiCycleIssue(aiPlanCyclesDone+1,previous,label,"تم تنفيذ الخطوة الإضافية بنجاح",null,"fallback_succeeded")
  }
  val current=steps.optJSONObject(index)
  if(current?.optString("type")!="fallback_resume"){
   aiFallbackLastStartedIndex=index
   return false
  }
  val parent=aiFallbackParentSteps
  val resume=aiFallbackResumeIndex
  val failed=aiFallbackFailedIndexes.size
  val total=(steps.length()-1).coerceAtLeast(0)
  val cycle=aiPlanCyclesDone+1
  val parentStepIndex=current.optInt("parentStepIndex",-1).coerceAtLeast(0)
  val parentStepLabel=current.optString("parentStepLabel").ifBlank{"الخطوة "+(parentStepIndex+1)}
  val restartOnSuccess=current.optBoolean("restartCycleOnSuccess",true)
  aiFallbackExecutionSteps=null
  aiFallbackParentSteps=null
  aiFallbackResumeIndex=-1
  aiFallbackFailedIndexes.clear()
  aiFallbackLastStartedIndex=-1
  aiActiveSteps=parent
  aiLastStepStartedAt=0L
  if(parent==null)return true
  if(failed>0){
   statusLabel?.text="فشلت "+failed+" من الخطوات الإضافية — معالجة فشل التكرار"
   advanceAiPastFailedCycle(parent,parentStepIndex,parentStepLabel,
    "فشلت "+failed+" من أصل "+total+" خطوة إضافية بعد غياب الهدف الأصلي")
   return true
  }
  if(restartOnSuccess && aiFallbackRestartedCycles.add(cycle)){
   recordAiCycleIssue(cycle,parentStepIndex,parentStepLabel,
    "نجحت جميع الخطوات الإضافية؛ إعادة نفس التكرار من أوله مع الاحتفاظ برقم الملف الحالي",
    parent.optJSONObject(parentStepIndex),"fallback_restart")
   statusLabel?.text="نجحت الخطوات الإضافية — إعادة التكرار رقم "+cycle+" من أوله بنفس رقم الملف"
   countdownLabel?.text="إعادة نفس التكرار دون زيادة رقم الملف"
   aiStepTimingKey=""
   aiPreDelayAppliedKey=""
   aiGenericTargetWaitKey=""
   aiSkipThroughIndex=-1
   performGlobalAction(GLOBAL_ACTION_HOME)
   h.postDelayed({if(aiPlanRunning)runAiStep(parent,aiPlanStartIndex)},950L)
   return true
  }
  statusLabel?.text="نجحت الخطوات الإضافية: "+total+" — استكمال المسار الأساسي"
  countdownLabel?.text="متابعة الخطوة "+(resume+1)
  h.postDelayed({if(aiPlanRunning)runAiStep(parent,resume)},250L)
  return true
 }
private fun deferMissingAiTarget(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,label:String,description:String){
  aiDeferredTargetSteps=steps
  aiDeferredTargetStep=try{org.json.JSONObject(step.toString())}catch(_:Exception){step}
  aiDeferredTargetIndex=index
  aiDeferredTargetReady=false
  statusLabel?.text="الهدف لم يظهر خلال المهلة — تخطي مؤقت للخطوة "+(index+1)+" ومتابعة المسار، مع استمرار البحث عنه"
  startDeferredAiTargetWatcher(steps,label.ifBlank{description})
  h.post{if(aiPlanRunning)runAiStep(steps,index+1)}
 }
 private fun startDeferredAiTargetWatcher(steps:org.json.JSONArray,label:String){
  aiDeferredTargetWatcher?.let{h.removeCallbacks(it)}
  val watcher=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiDeferredTargetSteps!==steps || aiDeferredTargetStep==null)return
    if(aiManualTouchActive || aiPlanPaused || aiPlanPauseRequested){h.postDelayed(this,300L);return}
    if(isPageLoadingOverlayVisible()){
     statusLabel?.text="يوجد مؤشر تحميل فعلي — انتظار اختفائه قبل تنفيذ النقرة المؤجلة"
     h.postDelayed(this,350L)
     return
    }
    val deferred=aiDeferredTargetStep
    val savedViewId=deferred?.optString("viewIdResourceName").orEmpty()
     .ifBlank{deferred?.optString("viewId").orEmpty()}
    if(currentBoundsCenter(label,savedViewId)!=null){
     aiDeferredTargetReady=true
     statusLabel?.text="الهدف المؤجل ظهر — سيتم النقر عليه عند أول نقطة آمنة ثم متابعة المسار"
     if(aiCurrentStepIndex>=steps.length()){
      h.post{if(aiPlanRunning && aiDeferredTargetReady)runAiStep(steps,steps.length())}
     }
     return
    }
    h.postDelayed(this,350L)
   }
  }
  aiDeferredTargetWatcher=watcher
  h.postDelayed(watcher,350L)
 }
private fun clearDeferredAiTarget(){
  aiDeferredTargetWatcher?.let{h.removeCallbacks(it)}
  aiDeferredTargetWatcher=null
  aiDeferredTargetSteps=null
  aiDeferredTargetStep=null
  aiDeferredTargetIndex=-1
  aiDeferredTargetReady=false
 }
private fun returnToExternalVpnHomeAndContinue(
  steps:org.json.JSONArray,
  resumeIndex:Int,
  reason:String
 ):Boolean{
  if(!aiPlanRunning)return false
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val profiles=try{org.json.JSONArray(prefs.getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val profilePackage=profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty().trim()
  // Resolve only from the selected/tested external VPN profile first.
  // Never mistake Android's launcher or HOME package for the VPN application.
  val candidates=listOf(aiVpnTestPackage,profilePackage).map{it.trim()}
   .filter{it.isNotBlank()&&it!=packageName}.distinct()
  val vpnPackage=candidates.firstOrNull{packageManager.getLaunchIntentForPackage(it)!=null}
  if(vpnPackage.isNullOrBlank()){
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_failed",
    "reason=$reason; candidates="+candidates.joinToString(",")+"; cause=external_vpn_launcher_not_found")
   aiPausedAtIndex=resumeIndex.coerceIn(0,(steps.length()-1).coerceAtLeast(0))
   aiCurrentStepIndex=aiPausedAtIndex
   aiPlanPaused=true;aiPlanPauseRequested=false;stopAiStepTouchGuard()
   statusLabel?.text="تعذر فتح الصفحة الرئيسية لتطبيق VPN الخارجي؛ تم إيقاف المسار بأمان دون فتح الصفحة الرئيسية للهاتف"
   return false
  }
  var executionSteps=steps
  var safeResume=resumeIndex.coerceIn(0,steps.length())
  val next=steps.optJSONObject(safeResume)
  if(next!=null&&!next.optBoolean("vpnServerMenuStep",false)){
   val menuTemplate=(0 until steps.length()).firstNotNullOfOrNull{idx->
    steps.optJSONObject(idx)?.takeIf{it.optBoolean("vpnServerMenuStep",false)}
   }
   if(menuTemplate!=null){
    val rebuilt=org.json.JSONArray()
    for(i in 0 until steps.length()){
     if(i==safeResume){
      val recoveryMenu=org.json.JSONObject(menuTemplate.toString()).apply{
       put("vpnServerMenuStep",true).put("vpnNavigationReplayClone",true)
       put("vpnFailureRecoveryMenu",true).put("enabled",true).put("repeatStepCount",1)
       remove("_vpnSkippedByPreflight")
      }
      rebuilt.put(recoveryMenu)
     }
     rebuilt.put(org.json.JSONObject(steps.optJSONObject(i).toString()))
    }
    if(safeResume>=steps.length()){
     val recoveryMenu=org.json.JSONObject(menuTemplate.toString()).apply{
      put("vpnServerMenuStep",true).put("vpnNavigationReplayClone",true)
      put("vpnFailureRecoveryMenu",true).put("enabled",true).put("repeatStepCount",1)
      remove("_vpnSkippedByPreflight")
     }
     rebuilt.put(recoveryMenu)
    }
    executionSteps=rebuilt
    aiActiveSteps=executionSteps
    prefs.edit().putString("interruptedRunSteps",executionSteps.toString()).apply()
   }
  }
  ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_requested",
   "package=$vpnPackage; resumeIndex=$safeResume; reason=$reason; destination=external_vpn_launcher_not_android_home")
  aiPlanPaused=false;aiPlanPauseRequested=false;aiWaitingForInternet=false
  aiLastStepStartedAt=0L;aiStepTimingKey="";aiStepStartedAtMs=0L
  aiSkipThroughIndex=-1
  aiCurrentStepIndex=safeResume
  aiPausedAtIndex=safeResume
  persistAiResumeCheckpoint(safeResume,"الرجوع إلى الصفحة الرئيسية لتطبيق VPN الخارجي ثم متابعة البديل: $reason")
  return try{
   val launch=packageManager.getLaunchIntentForPackage(vpnPackage)
    ?:throw IllegalStateException("VPN launcher intent unavailable")
   launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
   startActivity(launch)
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_sent",
    "package=$vpnPackage; destination=external_vpn_home; resumeIndex=$safeResume")
   var homeChecks=0
   lateinit var verifyExternalHome:Runnable
   verifyExternalHome=Runnable{
    if(!aiPlanRunning||aiPlanPaused)return@Runnable
    val foreground=currentForegroundPackageName()
    if(foreground==vpnPackage){
     aiCurrentStepIndex=safeResume
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_resumed",
      "package=$vpnPackage; foreground=$foreground; resumeIndex=$safeResume; reason=$reason")
     runAiStep(executionSteps,safeResume)
    }else if(++homeChecks<16){
     h.postDelayed(verifyExternalHome,250L)
    }else{
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_not_confirmed",
      "package=$vpnPackage; foreground=$foreground; resumeIndex=$safeResume; checks=$homeChecks; reason=$reason")
     aiPausedAtIndex=safeResume;aiCurrentStepIndex=safeResume
     aiPlanPaused=true;aiPlanPauseRequested=false;persistAiResumeCheckpoint(safeResume,"تعذر تأكيد الصفحة الرئيسية لتطبيق VPN الخارجي")
     statusLabel?.text="لم يتم تأكيد الصفحة الرئيسية لتطبيق VPN الخارجي — تم إيقاف التنفيذ الآمن"
    }
   }
   h.postDelayed(verifyExternalHome,250L)
   true
  }catch(e:Exception){
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_external_home_return_failed",
    "package=$vpnPackage; reason=$reason; cause="+e.javaClass.simpleName)
   aiPausedAtIndex=safeResume;aiCurrentStepIndex=safeResume
   aiPlanPaused=true;aiPlanPauseRequested=false;stopAiStepTouchGuard()
   statusLabel?.text="تعذر الرجوع إلى الصفحة الرئيسية لتطبيق VPN الخارجي؛ تم حفظ الخطوة دون فتح الصفحة الرئيسية للهاتف"
   false
  }
 }

 private fun prepareVpnServerFallbackFromExternalHome(steps:org.json.JSONArray,failedIndex:Int,failedLabel:String,failureReason:String="server_not_found_after_two_searches"):Boolean{
  if(aiVpnProfileTestMode || aiVpnQuickRouteTestMode || aiVpnSpeedInspectionMode)return false
  val nextServerIndex=(failedIndex+1 until steps.length()).firstOrNull{idx->
   val candidate=steps.optJSONObject(idx)
   candidate?.optBoolean("vpnServerSelectStep",false)==true && candidate.optBoolean("enabled",true)
  }?:return false
  val server=steps.optJSONObject(nextServerIndex)?:return false
  val countryName=server.optString("vpnServerCountryName").trim().ifBlank{
   var found=""
   for(i in nextServerIndex-1 downTo 0){
    val candidate=steps.optJSONObject(i)?:continue
    if(candidate.optBoolean("vpnCountrySelectStep",false)){
     found=candidate.optString("vpnCountryName").trim().ifBlank{candidate.optString("targetLabel").trim()}.ifBlank{candidate.optString("text").trim()}
     if(found.isNotBlank())break
    }
   }
   found
  }
  var countryTemplate:org.json.JSONObject?=null
  var hasMenuTemplate=false
  for(i in 0 until steps.length()){
   val candidate=steps.optJSONObject(i)?:continue
   if(candidate.optBoolean("vpnServerMenuStep",false))hasMenuTemplate=true
   if(candidate.optBoolean("vpnCountrySelectStep",false)){
    val name=candidate.optString("vpnCountryName").trim().ifBlank{candidate.optString("targetLabel").trim()}.ifBlank{candidate.optString("text").trim()}
    if(countryTemplate==null && countryName.isNotBlank() && normalizeTargetLabel(name)==normalizeTargetLabel(countryName)){
     countryTemplate=org.json.JSONObject(candidate.toString())
    }
   }
  }
  val previousCountryName=(failedIndex-1 downTo 0).firstNotNullOfOrNull{idx->
   val candidate=steps.optJSONObject(idx)
   if(candidate?.optBoolean("vpnCountrySelectStep",false)==true)
    candidate.optString("vpnCountryName").trim().ifBlank{candidate.optString("targetLabel").trim()}.ifBlank{candidate.optString("text").trim()}
   else null
  }.orEmpty()
  val sameCountry=countryName.isNotBlank() && normalizeTargetLabel(previousCountryName)==normalizeTargetLabel(countryName)
  val onceOnlyForCountry=(countryTemplate?.optBoolean("vpnCountryOnceForServers",false)==true) ||
   server.optBoolean("vpnCountryOnceForServers",false)
  val shouldTapCountry=!(sameCountry && onceOnlyForCountry)
  val existingCountryIndex=(failedIndex+1 until nextServerIndex).firstOrNull{idx->
   val candidate=steps.optJSONObject(idx)?:return@firstOrNull false
   if(!candidate.optBoolean("vpnCountrySelectStep",false) || !candidate.optBoolean("enabled",true))return@firstOrNull false
   val name=candidate.optString("vpnCountryName").trim().ifBlank{candidate.optString("targetLabel").trim()}.ifBlank{candidate.optString("text").trim()}
   normalizeTargetLabel(name)==normalizeTargetLabel(countryName)
  }
  val rawMenuIndex=(failedIndex+1 until nextServerIndex).firstOrNull{idx->
   steps.optJSONObject(idx)?.optBoolean("vpnServerMenuStep",false)==true
  }
  val existingMenuIndex=rawMenuIndex?.takeIf{existingCountryIndex==null || it<existingCountryIndex}
  val lateDuplicateMenuIndex=rawMenuIndex?.takeIf{shouldTapCountry && existingCountryIndex!=null && it>existingCountryIndex}
  if(countryName.isBlank() || !hasMenuTemplate ||
     (shouldTapCountry && existingCountryIndex==null && countryTemplate==null)){
   val why=if(countryName.isBlank())"next_server_country_missing" else if(!hasMenuTemplate)"choose_server_menu_template_missing" else "country_template_missing"
   ClickNoorDiagnostics.log(this,"vpn_navigation","server_fallback_home_skipped","failedServer="+failedLabel+"; nextServer="+server.optString("vpnServerName")+"; country="+countryName+"; sameCountry="+sameCountry+"; onceOnly="+onceOnlyForCountry+"; reason="+why)
   aiPausedAtIndex=failedIndex;aiCurrentStepIndex=failedIndex;aiPlanPaused=true;aiPlanPauseRequested=false
   persistAiResumeCheckpoint(failedIndex,"تعذر تجهيز دورة بديلة آمنة من الصفحة الرئيسية لتطبيق VPN")
   statusLabel?.text="تعذر تجهيز قائمة «اختار خادم» أو الدولة البديلة — تم إيقاف المسار بأمان"
   return true
  }
  val country=if(shouldTapCountry && existingCountryIndex==null)countryTemplate!!.apply{
   put("vpnCountrySelectStep",true).put("vpnServerSelectStep",false).put("vpnServerMenuStep",false)
   put("enabled",true).put("vpnNavigationReplayClone",false).put("repeatStepCount",1)
   remove("_vpnSkippedByPreflight");remove("_vpnRuntimeOpenTemplate")
  }else null
  val resumeBeforeIndex=when{
   existingMenuIndex!=null->existingMenuIndex
   !shouldTapCountry && rawMenuIndex!=null->rawMenuIndex
   shouldTapCountry && existingCountryIndex!=null->existingCountryIndex
   else->nextServerIndex
  }
  val rebuilt=org.json.JSONArray()
  var fallbackStart=-1
  for(i in 0 until steps.length()){
   if(i==resumeBeforeIndex && fallbackStart<0)fallbackStart=rebuilt.length()
   if(i==nextServerIndex && country!=null){
    if(fallbackStart<0)fallbackStart=rebuilt.length()
    rebuilt.put(org.json.JSONObject(country.toString()))
   }
   val originalStep=org.json.JSONObject(steps.optJSONObject(i)?.toString()?: "{}")
   if(i==existingCountryIndex && !shouldTapCountry){
    originalStep.put("enabled",false).put("_vpnRecoveryCountryTapSkipped",true)
    ClickNoorDiagnostics.log(this,"vpn_navigation","server_fallback_country_skipped_once_policy","country="+countryName+"; server="+server.optString("vpnServerName")+"; reason=same_country_once_only")
   }
   if(i==lateDuplicateMenuIndex){
    originalStep.put("enabled",false).put("_vpnRecoveryDuplicateMenuSkipped",true)
    ClickNoorDiagnostics.log(this,"vpn_navigation","server_fallback_duplicate_menu_skipped","country="+countryName+"; reason=recovery_menu_was_inserted_before_country")
   }
   rebuilt.put(originalStep)
  }
  if(resumeBeforeIndex>=steps.length() && fallbackStart<0)fallbackStart=rebuilt.length()
  while(steps.length()>0)steps.remove(steps.length()-1)
  for(i in 0 until rebuilt.length())steps.put(rebuilt.opt(i))
  if(fallbackStart<0)return false
  val nextServerName=server.optString("vpnServerName").ifBlank{server.optString("targetLabel")}
  val countryInserted=shouldTapCountry && existingCountryIndex==null
  val countryTapAction=when{!shouldTapCountry->"skip_same_country_once_policy";existingCountryIndex!=null->"reuse_next_country_step_once";else->"insert_country_once"}
  val reason=failureReason+"; failedServer="+failedLabel+"; nextServer="+nextServerName+"; country="+countryName+"; restart_from_external_vpn_home"
  ClickNoorDiagnostics.log(this,"vpn_navigation","server_fallback_cycle_prepared",reason+"; sameCountry="+sameCountry+"; onceOnly="+onceOnlyForCountry+"; countryTap="+countryTapAction+"; countryInserted="+countryInserted+"; chooseServerMenu=required; menuAlreadyQueued="+(existingMenuIndex!=null))
  returnToExternalVpnHomeAndContinue(steps,fallbackStart,reason)
  return true
 }
 private fun skipMissingTargetCycle(steps:org.json.JSONArray,stepIndex:Int,description:String,targetName:String){
  val reason="لم يظهر الهدف خلال البحث النصي والتمرير وإعادة فتح الدولة مرة واحدة"
  val missingStep=steps.optJSONObject(stepIndex)
  if(missingStep?.optBoolean("vpnCountrySelectStep",false)==true){
   // A country tap is not a completed candidate when its associated server
   // list never appears. Skip that server candidate and rebuild from the next
   // saved server, rather than restarting the same first candidate.
   val failedServerIndex=(stepIndex+1 until steps.length()).firstOrNull{idx->
    val candidate=steps.optJSONObject(idx)
    candidate?.optBoolean("vpnServerSelectStep",false)==true && candidate.optBoolean("enabled",true)
   }
   if(failedServerIndex!=null){
    val failedServer=steps.optJSONObject(failedServerIndex)
    val failedServerName=failedServer?.optString("vpnServerName").orEmpty()
     .ifBlank{failedServer?.optString("targetLabel").orEmpty()}.ifBlank{"سيرفر VPN"}
    val failedCountry=missingStep.optString("vpnCountryName")
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_country_server_list_missing_candidate_skipped",
     "country=$failedCountry; server=$failedServerName; countryStep=$stepIndex; serverStep=$failedServerIndex; nextAction=try_next_saved_server")
    recordAiCycleIssue(aiPlanCyclesDone+1,failedServerIndex,failedServerName,
     "تم اختيار الدولة لكن قائمة السيرفر أو السيرفر المطلوب لم يظهر؛ تخطي هذا المرشح والانتقال إلى السيرفر التالي",
     failedServer,"vpn_server_list_missing")
    recordAiStepVerification("failed","لم تظهر قائمة سيرفرات الدولة — تم استبعاد المرشح الحالي وتجهيز المرشح التالي")
    if(prepareVpnServerFallbackFromExternalHome(steps,failedServerIndex,failedServerName,"country_server_list_not_confirmed"))return
   }
  }
  if(missingStep?.optBoolean("vpnServerSelectStep",false)==true){
   val label=targetName.ifBlank{description}.ifBlank{"سيرفر VPN"}
   val serverName=missingStep.optString("vpnServerName").ifBlank{label}
   val countryName=missingStep.optString("vpnServerCountryName")
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_server_final_not_found","country="+countryName+"; server="+serverName+"; searchPasses=2; countryReopenPolicy=single_reopen_between_searches; action=record_failure_then_try_next_server_or_country")
   recordAiCycleIssue(aiPlanCyclesDone+1,stepIndex,label,reason,missingStep,"vpn_server_missing")
   recordAiStepVerification("failed","فشل العثور على السيرفر «"+label+"» بعد محاولتي البحث؛ تم تسجيل الفشل النهائي والبحث عن البديل")
   if(prepareVpnServerFallbackFromExternalHome(steps,stepIndex,label))return
   val nextIndex=stepIndex+1
   // If no saved server candidate remains, return to the VPN app home before continuing.
   if(aiVpnProfileIndex>=0&&!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode){
    returnToExternalVpnHomeAndContinue(steps,nextIndex,"vpn_server_not_found_no_remaining_candidate:"+label)
    return
   }
   statusLabel?.text="تعذر العثور على السيرفر «"+label+"» بعد محاولتين — تم تسجيل الفشل والانتقال للبديل التالي"
   h.post{if(aiPlanRunning && aiCurrentStepIndex==stepIndex)runAiStep(steps,nextIndex)}
   return
  }
  if(startMissingTargetFallback(steps,stepIndex,missingStep,description.ifBlank{targetName},reason))return
  skipFailedAiStep(steps,stepIndex,targetName.ifBlank{description},reason)
 }
  private fun advanceAiPastFailedCycle(steps:org.json.JSONArray,stepIndex:Int,labelInput:String,reason:String){
   if(!aiPlanRunning)return
   if(aiVpnRecoveryActive){
    aiPausedAtIndex=stepIndex;aiPlanPaused=true;aiPlanPauseRequested=false;stopAiStepTouchGuard()
    // Preserve the already committed main-route checkpoint; do not replace it with the temporary VPN route.
    statusLabel?.text="تعطلت خطوة إعادة اتصال VPN — تم إيقاف المسار دون تخطيها أو الانتقال لاتصال غير محمي"
    return
   }
   // Recover UI failures in the selected VPN app without invoking Android HOME.
   val failedStep=steps.optJSONObject(stepIndex)
   val recoveryProfiles=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
   val selectedVpnPackage=recoveryProfiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty().trim()
   val foregroundForRecovery=currentForegroundPackageName()
   val isVpnNavigationStep=failedStep?.let{
    it.optBoolean("vpnCountrySelectStep",false)||it.optBoolean("vpnServerMenuStep",false)||
     it.optBoolean("vpnServerSelectStep",false)||it.optBoolean("vpnOpenStep",false)
   }==true
   val failedInsideSelectedVpn=selectedVpnPackage.isNotBlank()&&foregroundForRecovery==selectedVpnPackage
   if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&aiVpnProfileIndex>=0&&(isVpnNavigationStep||failedInsideSelectedVpn)){
    val recoveryPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val recoveryKey="vpnUiHomeRecovery_"+(aiPlanCyclesDone+1)+"_"+stepIndex+"_"+selectedVpnPackage
    val recoveryCount=recoveryPrefs.getInt(recoveryKey,0)
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_ui_failure_recovery_requested",
     "repeat="+(aiPlanCyclesDone+1)+"; step="+(stepIndex+1)+"; package=$selectedVpnPackage; foreground=$foregroundForRecovery; recoveryCount=$recoveryCount; reason=$reason")
    if(recoveryCount<1){
     recoveryPrefs.edit().putInt(recoveryKey,recoveryCount+1).apply()
     returnToExternalVpnHomeAndContinue(steps,stepIndex,"vpn_ui_step_failure:$reason")
    }else{
     aiPausedAtIndex=stepIndex;aiCurrentStepIndex=stepIndex;aiPlanPaused=true;aiPlanPauseRequested=false
     persistAiResumeCheckpoint(stepIndex,"تكرر تعثر واجهة تطبيق VPN بعد الرجوع إلى صفحته الرئيسية: $reason")
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_ui_failure_recovery_exhausted",
      "repeat="+(aiPlanCyclesDone+1)+"; step="+(stepIndex+1)+"; package=$selectedVpnPackage; action=pause_inside_vpn_without_android_home")
     statusLabel?.text="واجهة VPN ما زالت متعثرة بعد محاولة الرجوع لرئيسية التطبيق — أوقفت المسار داخل VPN دون الرجوع لرئيسية الهاتف"
    }
    return
   }
   val cycleNumber=aiPlanCyclesDone+1
   val label=labelInput.ifBlank{"الخطوة "+(stepIndex+1)}.take(180)
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val retryCount=aiCycleRetryAttempts[cycleNumber]?:0
   if(retryCount<1){
    aiCycleRetryAttempts[cycleNumber]=retryCount+1
    val firstStep=steps.optJSONObject(stepIndex)
    val firstDetails="المحاولة الأولى: الخطوة رقم "+(stepIndex+1)+" («"+label+"»)، النوع="+firstStep?.optString("type").orEmpty().ifBlank{"غير محدد"}+
     "، الهدف="+firstStep?.optString("targetLabel").orEmpty().ifBlank{firstStep?.optString("text").orEmpty()}.ifBlank{"غير مسمى"}+
     "، الإحداثيات="+firstStep?.optString("x").orEmpty()+","+firstStep?.optString("y").orEmpty()+
     "، السبب="+reason+"، الوقت="+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date())
    aiCycleFirstFailureDetails[cycleNumber]=firstDetails
    val retryReason="فشل التكرار المكرر رقم "+cycleNumber+" عند الخطوة «"+label+"»: "+reason+"؛ "+firstDetails+"؛ تمت إعادة نفس التكرار من أوله للمحاولة الثانية مع الحفاظ على رقم الملف الحالي"
    recordAiCycleIssue(cycleNumber,stepIndex,label,retryReason,steps.optJSONObject(stepIndex),"retrying")
    aiCycleFailureKey=""
    aiFallbackExecutionSteps=null
    aiFallbackParentSteps=null
    aiFallbackResumeIndex=-1
    aiFallbackFailedIndexes.clear()
    aiFallbackLastStartedIndex=-1
    aiActiveSteps=steps
    aiPlanPauseRequested=false;aiPlanPaused=false;aiWaitingForInternet=false
    aiLastStepStartedAt=0L;aiStepTimingKey="";aiStepStartedAtMs=0L
    aiPreDelayAppliedKey="";aiGenericTargetWaitKey="";aiSkipThroughIndex=-1
    aiConditionalSkipWord="";aiConditionalSkipCount=0;aiConditionalSkipStartStep=1
    statusLabel?.text="فشلت الخطوة «"+label+"» في التكرار "+cycleNumber+" — إعادة التكرار نفسه مرة ثانية"
    countdownLabel?.text="المحاولة الثانية للتكرار "+cycleNumber+"/"+aiPlanCycles+" بنفس رقم الملف"
    prefs.edit().remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason")
     .putInt("interruptedRunCyclesDone",aiPlanCyclesDone)
     .putInt("interruptedRunStepIndex",aiPlanStartIndex)
     .putInt("interruptedRunStartIndex",aiPlanStartIndex)
     .putInt("interruptedRunCycles",aiPlanCycles)
     .putString("interruptedRunSteps",steps.toString())
     .putBoolean("interruptedRunPending",true).apply()
    performGlobalAction(GLOBAL_ACTION_HOME)
    h.postDelayed({if(aiPlanRunning)runAiStep(steps,aiPlanStartIndex)},1000L)
    return
   }
   val failureKey=cycleNumber.toString()+":"+stepIndex+":"+retryCount
   if(aiCycleFailureKey==failureKey)return
   aiCycleFailureKey=failureKey
   val secondStep=steps.optJSONObject(stepIndex)
   val secondDetails="المحاولة الثانية: الخطوة رقم "+(stepIndex+1)+" («"+label+"»)، النوع="+secondStep?.optString("type").orEmpty().ifBlank{"غير محدد"}+
    "، الهدف="+secondStep?.optString("targetLabel").orEmpty().ifBlank{secondStep?.optString("text").orEmpty()}.ifBlank{"غير مسمى"}+
    "، الإحداثيات="+secondStep?.optString("x").orEmpty()+","+secondStep?.optString("y").orEmpty()+
    "، السبب="+reason+"، الوقت="+java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date())
   val completeFailureReport=if(retryCount>0){
    "فشل نهائي بعد محاولتين. "+(aiCycleFirstFailureDetails[cycleNumber]?: "تفاصيل المحاولة الأولى غير متاحة")+
     "؛ "+secondDetails+"؛ لم تنجح إعادة المسار من أوله؛ تم الرجوع إلى الشاشة الرئيسية وتجاوز التكرار رقم "+cycleNumber+
     "؛ رقم الملف المرقّم لم يتغير أثناء المحاولة؛ الإجراء التالي: "+if(cycleNumber<aiPlanCycles)"بدء التكرار التالي" else "انتهاء المسار لأنه آخر تكرار"
   }else reason
   recordAiCycleIssue(cycleNumber,stepIndex,label,completeFailureReport,secondStep,
    if(retryCount>0)"second_attempt_failed" else "failed")
   aiCycleFirstFailureDetails.remove(cycleNumber)
   if(aiVpnProfileTestMode){
    val testPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val tested=try{org.json.JSONObject(testPrefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    if(aiVpnTestPackage.isNotBlank())tested.put(aiVpnTestPackage,false)
    val results=try{org.json.JSONObject(testPrefs.getString("externalVpnPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    if(aiVpnTestPackage.isNotBlank())results.put(aiVpnTestPackage,org.json.JSONObject()
     .put("passed",false).put("vpnConnected",isExternalVpnConnected())
     .put("internetValidated",hasValidatedInternet()).put("checkedAt",System.currentTimeMillis())
     .put("failure","One or more recorded VPN route steps failed"))
    testPrefs.edit().putString("externalVpnTestedProfiles",tested.toString())
     .putString("externalVpnPreflightResults",results.toString())
     .putBoolean("externalVpnTestPending",false).putBoolean("externalVpnTestPassed",false).apply()
    aiVpnProfileTestMode=false
    aiVpnSpeedInspectionMode=false
    aiVpnTestPackage=""
    aiVpnTestCountry=""
    android.widget.Toast.makeText(this,"فشل اختبار خطوات VPN؛ لن يُستخدم هذا التطبيق في التدوير",android.widget.Toast.LENGTH_LONG).show()
    scheduleNextExternalVpnPreflight()
   }
   aiPlanFailedCycles.add(cycleNumber);aiPlanCyclesDone++;aiCurrentStepIndex=aiPlanStartIndex
   aiPlanPauseRequested=false;aiPlanPaused=false;aiWaitingForInternet=false;aiLastStepStartedAt=0L
   statusLabel?.text="المشكلة «"+label+"» — تخطي التكرار رقم "+cycleNumber+" والانتقال للتالي"
   prefs.edit()
    .remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").remove("lastFailedStepIndex").remove("lastFailedReason")
    .putInt("interruptedRunCyclesDone",aiPlanCyclesDone).putInt("interruptedRunStepIndex",aiPlanStartIndex)
    .putInt("interruptedRunStartIndex",aiPlanStartIndex).putInt("interruptedRunCycles",aiPlanCycles)
    .putString("interruptedRunSteps",steps.toString()).putBoolean("interruptedRunPending",aiPlanCyclesDone<aiPlanCycles).apply()
   performGlobalAction(GLOBAL_ACTION_HOME)
   if(aiPlanCyclesDone>=aiPlanCycles){
    aiPlanRunning=false;stopAiRouteForeground();stopAiStepTouchGuard();finishAiRunTracking(if(aiPlanFailedCycles.isEmpty())"completed" else "completed_with_failures");aiPlanTimer?.let{h.removeCallbacks(it)}
    countdownLabel?.text="اكتمل: "+aiPlanCyclesDone+"/"+aiPlanCycles
    statusLabel?.text="انتهت التكرارات مع "+aiPlanFailedCycles.size+" تكرار به مشكلة"
    android.widget.Toast.makeText(this,"انتهت التكرارات. تم تسجيل أسماء الخطوات وأرقام التكرارات المتعثرة في سجل الأخطاء.",android.widget.Toast.LENGTH_LONG).show()
    return
   }
   rotateGalleryImageThen{
    if(aiPlanRunning){
     statusLabel?.text="العودة للرئيسية — إعادة التكرار بنفس تطبيق VPN والدولة والسيرفر"
     // A failed real repetition must not advance the VPN rotation.
     resetAiStepRepeatRuntime(steps,aiPlanStartIndex)
     h.postDelayed({if(aiPlanRunning)runAiStep(steps,aiPlanStartIndex)},1100L)
    }
   }
  }

 // Apply cached per-server test grades only to the temporary playback copy.
 // Good/medium servers remain immediately eligible; weak/failed servers and
 // their matching connection trigger are skipped without a new connection wait.
 private fun applyVpnPreflightFastSelection(source:org.json.JSONArray,pkg:String):org.json.JSONArray{
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val results=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val allowWeak=prefs.getBoolean("externalVpnAllowWeakServers",false)
  val route=org.json.JSONArray(source.toString())
  if(pkg.isBlank()||results.length()==0)return route
  var country=""
  var skipped=0
  for(i in 0 until route.length()){
   val step=route.optJSONObject(i)?:continue
   if(step.optString("vpnCountryBoundary")=="start")country=step.optString("vpnCountryName").trim()
   if(step.optBoolean("vpnCountrySelectStep",false)){
    val selectedCountry=step.optString("vpnCountryName").ifBlank{step.optString("targetLabel")}.trim()
    val countryStart=(i until route.length()).firstOrNull{j->route.optJSONObject(j)?.optString("vpnCountryBoundary")=="start"&&route.optJSONObject(j)?.optString("vpnCountryName")==selectedCountry}?:-1
    val countryEnd=if(countryStart>=0)(countryStart+1 until route.length()).firstOrNull{j->route.optJSONObject(j)?.optString("vpnCountryBoundary")=="end"&&route.optJSONObject(j)?.optString("vpnCountryName")==selectedCountry}?:-1 else -1
    val hasServers=if(countryStart>=0&&countryEnd>countryStart)(countryStart..countryEnd).any{j->route.optJSONObject(j)?.optBoolean("vpnServerSelectStep",false)==true}else false
    if(!hasServers){
     val countryResult=results.optJSONObject("$pkg|$selectedCountry|country-only")
     val countryGrade=countryResult?.optString("grade").orEmpty()
     val countryPassed=countryResult?.optBoolean("passed",false)==true
     val countryEligible=countryPassed && (countryGrade in listOf("ممتاز","قوي","متوسط") || (allowWeak && countryGrade=="ضعيف"))
     if(countryResult!=null && !countryEligible){
      step.put("enabled",false).put("_vpnSkippedByPreflight",true);route.put(i,step);skipped++
      val exclusion=if(!countryPassed)"connection_failed" else if(countryGrade=="ضعيف"&&!allowWeak)"weak_server_toggle_disabled" else "grade_not_eligible"
      ClickNoorDiagnostics.log(this,"vpn_speed","vpn_country_excluded_by_preflight","package="+pkg+"; country="+selectedCountry+"; passed="+countryPassed+"; grade="+countryGrade+"; weakAllowed="+allowWeak+"; reason="+exclusion)
     }else if(countryResult!=null && countryGrade=="ضعيف"){
      ClickNoorDiagnostics.log(this,"vpn_speed","vpn_weak_country_eligible_by_preflight","package="+pkg+"; country="+selectedCountry+"; passed=true; grade=ضعيف; weakAllowed=true")
     }
    }
   }
   if(step.optBoolean("vpnServerSelectStep",false)){
    val key="$pkg|$country|server:$i"
    val result=results.optJSONObject(key)?:continue
    val grade=result.optString("grade").trim()
    val passed=result.optBoolean("passed",false)
    val eligible=passed && (grade in listOf("ممتاز","قوي","متوسط") || (allowWeak && grade=="ضعيف"))
    val serverName=step.optString("vpnServerName").ifBlank{step.optString("targetLabel")}
    if(eligible){
     ClickNoorDiagnostics.log(this,"vpn_speed","vpn_server_eligible_by_preflight","package="+pkg+"; country="+country+"; server="+serverName+"; passed=true; grade="+grade+"; weakAllowed="+allowWeak)
     continue
    }
    step.put("enabled",false).put("_vpnSkippedByPreflight",true)
    route.put(i,step)
    var trigger=-1
    for(j in i+1 until route.length()){
     val next=route.optJSONObject(j)?:continue
     if(next.optBoolean("vpnServerSelectStep",false)||next.optBoolean("vpnCountrySelectStep",false))break
     if(next.optBoolean("vpnOpenStep",false)){trigger=j;break}
    }
    if(trigger>=0){
     val open=route.optJSONObject(trigger)?:continue
     open.put("enabled",false).put("_vpnSkippedByPreflight",true)
     route.put(trigger,open)
    }
    val exclusion=when{
     !passed->"connection_failed"
     grade=="ضعيف" && !allowWeak->"weak_server_toggle_disabled"
     else->"grade_not_eligible"
    }
    ClickNoorDiagnostics.log(this,"vpn_speed","vpn_server_excluded_by_preflight","package="+pkg+"; country="+country+"; server="+serverName+"; passed="+passed+"; grade="+grade+"; weakAllowed="+allowWeak+"; reason="+exclusion)
    skipped++
   }
  }
  if(skipped>0)statusLabel?.text="ترشيح VPN: تم استبعاد "+skipped+" سيرفر/دولة غير مؤهل حسب نتيجة الاتصال والسرعة"
  return route
 }

 private fun applyVpnCandidateCursor(source:org.json.JSONArray,cursor:Int):Pair<org.json.JSONArray,Int>{
  val route=org.json.JSONArray(source.toString())
  val firstSelection=(0 until route.length()).firstOrNull{idx->
   val step=route.optJSONObject(idx)?:return@firstOrNull false
   step.optBoolean("vpnServerMenuStep",false)||step.optBoolean("vpnCountrySelectStep",false)||step.optBoolean("vpnServerSelectStep",false)
  }?:return route to 0
  var groupStart=firstSelection
  var candidateOrder=0
  for(i in firstSelection until route.length()){
   val candidate=route.optJSONObject(i)?:continue
   val isServer=candidate.optBoolean("vpnServerSelectStep",false)
   val isCountryOnly=candidate.optBoolean("vpnCountrySelectStep",false)&&candidate.optBoolean("vpnCountryOnlySelection",false)
   if((!isServer&&!isCountryOnly)||!candidate.optBoolean("enabled",true))continue
   candidate.put("_vpnRotationCandidateOrdinal",candidateOrder)
   if(candidateOrder<cursor){
    for(j in groupStart..i){
     val consumed=route.optJSONObject(j)?:continue
     consumed.put("enabled",false).put("_vpnRotationCandidateConsumed",true)
     route.put(j,consumed)
    }
   }
   route.put(i,candidate)
   candidateOrder++
   groupStart=i+1
  }
  // Country taps are already scoped to their server group by the expansion
  // pipeline. The consumed range above disables the country only when it
  // belongs to the candidate being skipped. Do not globally disable every
  // country: a later candidate may belong to a different country.
  return route to candidateOrder
 }

 private fun prepareNextExternalVpnCycle(
  base:org.json.JSONArray,
  afterIndex:Int,
  baseStartIndex:Int=0,
  skipCurrentProfile:Boolean=false,
  forceRestartFromFirst:Boolean=false
 ):Triple<org.json.JSONArray,String,Int>?{
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  aiVpnSetupStepsCount=0
  if(!prefs.getBoolean("vpnManagerEnabled",true))return null
  val profiles=try{org.json.JSONArray(prefs.getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  if(profiles.length()==0)return null
  // Consume the one-shot reset either at the next successful repeat boundary
  // or when a fresh real run starts after a route test (afterIndex == -1).
  val resetRotationNow=(forceRestartFromFirst||afterIndex<0)&&
   prefs.getBoolean("externalVpnResetRotationOnNextCycle",false)
  val rotationAfterIndex=if(resetRotationNow)-1 else afterIndex
  if(resetRotationNow){
   // Apply the user's one-shot reset only at a normal repeat boundary.
   // Reset every selected app's country/server candidate cursor together.
   prefs.edit().putString("externalVpnProfileCandidateCursors","{}")
    .remove("externalVpnResetRotationOnNextCycle").apply()
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_rotation_reset_to_first_requested",
    "nextCycle=true; firstProfile=true; candidateCursor=0")
  }
  val assignments=try{org.json.JSONObject(prefs.getString("externalVpnPathAssignments","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val tested=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val paths=try{org.json.JSONObject(getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE).getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  var cursors=try{org.json.JSONObject(prefs.getString("externalVpnProfileCandidateCursors","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  fun buildProfile(index:Int,ignoreTested:Boolean=false):Triple<org.json.JSONArray,String,Int>?{
   val profile=profiles.optJSONObject(index)?:return null
   val pkg=profile.optString("package").trim()
   if(pkg.isBlank())return null
   if(!ignoreTested&&tested.has(pkg)&&!tested.optBoolean(pkg,false))return null
   val routeName=assignments.optString(pkg,"").trim()
   val stored=paths.optJSONArray(routeName)?:return null
   val savedRoute=sanitizeVpnRouteForStorage(stored)
   if(savedRoute.length()==0)return null
   // Keep the user's ordinary route snapshot/name isolated from this temporary
   // VPN-profile execution array. The assigned VPN path is runtime-only here.
   val routeWithFreshCountryGroups=org.json.JSONArray(savedRoute.toString())
   autoMarkVpnCountrySegments(routeWithFreshCountryGroups)
   autoMarkVpnOpenSteps(routeWithFreshCountryGroups)
   autoMarkVpnChangeOpenControls(routeWithFreshCountryGroups)
   // A country is selected once for its server group. Later repeats keep the
   // country context and select only their own server candidate.
   for(i in 0 until routeWithFreshCountryGroups.length()){
    val item=routeWithFreshCountryGroups.optJSONObject(i)?:continue
    if(item.optBoolean("vpnCountrySelectStep",false)||item.optBoolean("vpnServerSelectStep",false)){
     item.put("vpnCountryOnceForServers",true)
     routeWithFreshCountryGroups.put(i,item)
    }
   }
   // Match the exact navigation expansion used by the VPN profile test and
   // quick/instant checks. The only repeat-specific difference is that the
   // candidate cursor below leaves one server (or one country-only choice)
   // enabled for this cycle; do not force extra menu/Open taps here.
   // Every eligible candidate must carry its own Open action. The cursor
   // enables one candidate per repeat, so Open is dispatched exactly once for
   // the selected server even when the saved global policy was "first only".
   val expanded=positionVpnOpenChecksAfterSelections(
    expandVpnServerNavigationSteps(routeWithFreshCountryGroups),forceOpenEverySelection=true)
   val eligible=applyVpnPreflightFastSelection(expanded,pkg)
   // Count candidates independently, then wrap the cursor. With two servers
   // and five repetitions the sequence is server 1, server 2, server 1, ...
   val candidateCount=applyVpnCandidateCursor(eligible,0).second
   if(candidateCount<=0)return null
   val rawCursor=cursors.optInt(pkg,0).coerceAtLeast(0)
   val cursor=rawCursor%candidateCount
   val rotated=applyVpnCandidateCursor(eligible,cursor)
   for(stepIndex in 0 until rotated.first.length()){
    val candidate=rotated.first.optJSONObject(stepIndex)?:continue
    if(candidate.has("_vpnRotationCandidateOrdinal")){
     candidate.put("_vpnRotationCandidateCount",candidateCount)
     rotated.first.put(stepIndex,candidate)
    }
   }
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_candidate_cursor_applied",
    "package=$pkg; rawCursor=$rawCursor; candidateCursor=$cursor; candidateCount=$candidateCount")
   // Advance when this selected candidate reaches its Open dispatch boundary.
   // Normal repeats deliberately do not wait for or claim connection verification.
   // Do not replace the active ordinary-route reference with the VPN profile path.
   // VPN profile navigation uses its own runtime array and explicit country/server labels.
   val chosen=(0 until rotated.first.length()).firstNotNullOfOrNull{stepIndex->
    val step=rotated.first.optJSONObject(stepIndex)?:return@firstNotNullOfOrNull null
    if(step.optBoolean("vpnServerSelectStep",false)&&step.optBoolean("enabled",true))step
    else if(step.optBoolean("vpnCountrySelectStep",false)&&step.optBoolean("vpnCountryOnlySelection",false)&&step.optBoolean("enabled",true))step
    else null
   }
   if(rotated.second>0&&chosen==null){
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_profile_has_no_eligible_repeat_candidate",
     "package=$pkg; route=$routeName; candidateCursor=$cursor; candidateCount="+rotated.second)
    return null
   }
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_repeat_candidate_selected",
    "package=$pkg; profileIndex=$index; candidate="+(cursor+1)+"; candidateCount=$candidateCount; country="+chosen?.optString("vpnCountryName").orEmpty()+
     "; server="+chosen?.optString("vpnServerName").orEmpty()+"; route=$routeName")
   return Triple(rotated.first,pkg,index)
  }
  if(skipCurrentProfile&&rotationAfterIndex in 0 until profiles.length()){
   val pkg=profiles.optJSONObject(rotationAfterIndex)?.optString("package").orEmpty()
   if(pkg.isNotBlank())cursors.put(pkg,Int.MAX_VALUE)
   prefs.edit().putString("externalVpnProfileCandidateCursors",cursors.toString()).apply()
  }
  // Continue with the next candidate in the same VPN app before changing apps.
  if(!skipCurrentProfile&&rotationAfterIndex in 0 until profiles.length()){
   val current=buildProfile(rotationAfterIndex)
   if(current!=null)return current
  }
  val count=profiles.length()
  for(pass in 0..1){
   if(pass==1){
    prefs.edit().remove("externalVpnLastAcceptedExitIp").apply()
    val refreshed=org.json.JSONObject(tested.toString())
    for(i in 0 until profiles.length()){
     val oldPkg=profiles.optJSONObject(i)?.optString("package").orEmpty()
     if(oldPkg.isNotBlank())refreshed.remove(oldPkg)
    }
    cursors=org.json.JSONObject()
    prefs.edit().putString("externalVpnTestedProfiles",refreshed.toString())
     .putString("externalVpnProfileCandidateCursors","{}").apply()
   }
   for(offset in 1..count){
    val index=if(rotationAfterIndex<0)(offset-1)else((rotationAfterIndex+offset)%count)
    if(pass==0&&rotationAfterIndex>=0&&index<=rotationAfterIndex)prefs.edit().remove("externalVpnLastAcceptedExitIp").apply()
    val next=buildProfile(index,ignoreTested=pass==1)
    if(next!=null)return next
   }
  }
  return null
 }

 private fun composeExternalVpnAndNormalRoute(setup:org.json.JSONArray,normal:org.json.JSONArray):org.json.JSONArray{
  // Keep VPN setup and the normal route as separate phases even if they use
  // the same saved route.
  val combined=org.json.JSONArray(setup.toString())
  combined.put(org.json.JSONObject()
   .put("type","vpn_return_home")
   .put("targetLabel","العودة إلى الرئيسية للهاتف قبل المسار العادي")
   .put("enabled",true)
   .put("_vpnReturnHomeBeforeNormalRoute",true))
  for(i in 0 until normal.length()){
   val step=normal.optJSONObject(i)?:continue
   combined.put(org.json.JSONObject(step.toString()))
  }
  return combined
 }

 private fun continueAfterExternalVpnOpen(steps:org.json.JSONArray,index:Int,connectionVerified:Boolean){
  ClickNoorDiagnostics.log(this,"vpn_navigation",
   if(connectionVerified)"vpn_open_connection_verified_continuation" else "vpn_open_dispatched_continuation",
   "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; packageIndex=$aiVpnProfileIndex; foreground="+currentForegroundPackageName()+"; steps="+steps.length()+"; connectionVerified=$connectionVerified")
  if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&aiVpnProfileIndex>=0){
   val boundary=(index+1 until steps.length()).firstOrNull{next->
    steps.optJSONObject(next)?.optBoolean("_vpnReturnHomeBeforeNormalRoute",false)==true
   }
   if(boundary!=null){
    val selectedStep=steps.optJSONObject(index)
    val selectedOrdinal=selectedStep?.optInt("_vpnRotationCandidateOrdinal",-1)?:-1
    val profiles=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    val pkg=profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty()
    if(pkg.isNotBlank()&&selectedOrdinal>=0){
     val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
     val cursors=try{org.json.JSONObject(prefs.getString("externalVpnProfileCandidateCursors","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
     val candidateCount=selectedStep?.optInt("_vpnRotationCandidateCount",0)?:0
     val nextCandidate=if(candidateCount>0)(selectedOrdinal+1)%candidateCount else selectedOrdinal+1
     cursors.put(pkg,nextCandidate)
     prefs.edit().putString("externalVpnProfileCandidateCursors",cursors.toString()).apply()
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_repeat_candidate_consumed",
      "package=$pkg; candidate="+(selectedOrdinal+1)+"; candidateCount=$candidateCount; nextCandidate="+(nextCandidate+1)+"; consumedOn=open_dispatch; connectionVerified=$connectionVerified")
    }
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_dispatch_skips_remaining_candidates",
     "repeat="+(aiPlanCyclesDone+1)+"; dispatchedStep="+(index+1)+"; homeBoundary="+(boundary+1)+"; connectionVerified=$connectionVerified")
    runAiStep(steps,boundary)
    return
   }
   aiPlanPaused=true;aiPausedAtIndex=index
   persistAiResumeCheckpoint(index,"تم تنفيذ Open لكن حد الرجوع للرئيسية قبل المسار العادي غير موجود")
   statusLabel?.text="تم تنفيذ Open لكن حد الرجوع للرئيسية غير موجود — أوقفت المسار بأمان"
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_home_boundary_missing_after_open","step="+(index+1)+"; action=pause_before_normal_route")
   return
  }
  runAiStep(steps,index+1)
 }

 private fun dispatchNormalExternalVpnOpen(
  steps:org.json.JSONArray,index:Int,openStep:org.json.JSONObject,expectedPackage:String,
  wasConnectedBefore:Boolean,onDispatched:()->Unit
 ){
  val finishDispatch={
   stopDnsFilterAfterExternalVpnOpen{
    if(aiPlanRunning&&aiCurrentStepIndex==index&&!aiPlanPaused&&!aiPlanPauseRequested)onDispatched()
   }
  }
  if(!wasConnectedBefore){
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_dispatched_without_connection_wait",
    "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; priorVpnTransport=false; connectionVerification=skipped")
   finishDispatch()
   return
  }
  // When a previous VPN tunnel is already active, the first Open tap is its
  // disconnect toggle. Send the matching reconnect tap after the same short
  // settling interval used by the VPN test, but never wait for connection.
  statusLabel?.text="تم إرسال Open مع وجود نفق سابق — إعادة إرسال Open بعد مهلة الفصل القصيرة دون انتظار اتصال"
  ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_reconnect_dispatch_scheduled",
   "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; delayMs=3000; connectionVerification=skipped")
  postVpnFixedDelay(3000L){
   if(!aiPlanRunning||aiCurrentStepIndex!=index||aiPlanPaused||aiPlanPauseRequested)return@postVpnFixedDelay
   val reconnect=org.json.JSONObject(openStep.toString()).put("tapCount",1).put("_vpnOpenSingleDispatch",true)
   val coordinateDispatch=reconnect.optBoolean("coordinateOnly",false)||
    !reconnect.optBoolean("monitor",true)||targetLabelsForStep(reconnect).isEmpty()
   val onReconnectSent:(Boolean)->Unit={sent->
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_reconnect_dispatch_result",
     "repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; package=$expectedPackage; sent=$sent; connectionVerified=false")
    if(sent)finishDispatch()
    else pauseAiStepForConfirmation(steps,index,"Open",
     "تعذر إرسال نقرة Open الثانية بعد فصل الاتصال السابق؛ لم يتم ادعاء نجاح الاتصال ولم يتم الانتقال للتكرار التالي.")
   }
   if(coordinateDispatch)dispatchCoordinateTapSequence(steps,index,reconnect,onReconnectSent)
   else onReconnectSent(performAiTapWithHiddenMenu(reconnect,stepStrategyKey(reconnect,index)))
  }
 }
 private fun stopDnsFilterAfterExternalVpnOpen(onStopped:()->Unit){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  prefs.edit().putBoolean("vpnDnsSuppressedUntilNextExternalCycle",true)
   .putBoolean("clickNoorDnsVpnEnabled",false)
   .putBoolean("vpnSwitchAdProtectionActive",false)
   .putBoolean("vpnExternalConnectPending",false).commit()
  ClickNoorDiagnostics.log(this,"vpn_protection","dns_disabled_after_open_for_cycle","repeat="+(aiPlanCyclesDone+1)+"; no_restart_until_next_repeat=true")
  ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_open_dns_handoff_started",
   "repeat="+(aiPlanCyclesDone+1)+"; step="+aiCurrentStepIndex+"; running="+prefs.getBoolean("clickNoorDnsVpnRunning",false))
  val wasRunning=prefs.getBoolean("clickNoorDnsVpnRunning",false)
  if(!wasRunning){
   ClickNoorDiagnostics.log(this,"vpn_protection","dns_stop_after_open_confirmed","running=false; already_stopped=true")
   onStopped()
   return
  }
  try{
   startService(Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))
  }catch(e:Exception){
   android.util.Log.e("ClickNoor","Unable to stop DNS filter after external VPN Open",e)
  }
  val deadline=android.os.SystemClock.elapsedRealtime()+8000L
  val waitStop=object:Runnable{
   override fun run(){
    if(!aiPlanRunning)return
    if(!prefs.getBoolean("clickNoorDnsVpnRunning",false)){
     ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","dns_stop_after_open_confirmed","running=false; repeat="+(aiPlanCyclesDone+1))
     statusLabel?.text="تم إيقاف الحجب بعد Open — لن يعمل مجددًا حتى التكرار التالي"
     onStopped()
    }else if(android.os.SystemClock.elapsedRealtime()>=deadline){
     aiPlanPaused=true;aiPausedAtIndex=aiCurrentStepIndex
     ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","dns_stop_after_open_timeout","repeat="+(aiPlanCyclesDone+1)+"; running=true")
     statusLabel?.text="لم يتأكد فصل الحجب بعد Open — أوقفت المسار لمنع إعادة تشغيله"
    }else h.postDelayed(this,150L)
   }
  }
  h.post(waitStop)
 }
 private fun stopDnsFilterBeforeExternalVpn(onStopped:()->Unit):Boolean{
  ClickNoorDiagnostics.log(this,"vpn_protection","dns_stop_requested","external VPN handoff")
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  if(!prefs.getBoolean("clickNoorDnsVpnEnabled",false))return false
  prefs.edit().putBoolean("clickNoorDnsVpnEnabled",false).apply()
  try{stopService(Intent(this,ClickNoorDnsVpnService::class.java))}
  catch(e:Exception){android.util.Log.w("ClickNoor","Unable to stop DNS filter before external VPN",e)}
  ClickNoorDiagnostics.log(this,"vpn_protection","dns_stop_sent","external VPN handoff")
  statusLabel?.text="إيقاف الحجب المدمج وتسليم اتصال VPN إلى التطبيق الخارجي…"
  h.postDelayed({if(aiPlanRunning)onStopped()},700L)
  return true
 }
 private fun runExternalVpnDnsCyclePreflight(pkg:String,steps:org.json.JSONArray){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val timeoutMs=10000L
  fun pause(reason:String,error:Exception?=null){
   if(error!=null)android.util.Log.e("ClickNoor",reason,error)
   prefs.edit().putBoolean("clickNoorDnsVpnEnabled",false)
    .putBoolean("vpnSwitchAdProtectionActive",false).apply()
   aiPlanPaused=true;aiPausedAtIndex=0
   ClickNoorDiagnostics.log(this,"vpn_protection","dns_cycle_preflight_failed","package=$pkg; reason=$reason")
   statusLabel?.text=reason+" — أُوقف المسار لمنع دخول VPN دون دورة حجب مؤكدة"
  }
  fun poll(expectedRunning:Boolean,stage:String,onReady:()->Unit){
   val deadline=android.os.SystemClock.elapsedRealtime()+timeoutMs
   val check=object:Runnable{
    override fun run(){
     if(!aiPlanRunning||aiPlanPaused)return
     val running=prefs.getBoolean("clickNoorDnsVpnRunning",false)
     if(running==expectedRunning){
      ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","dns_cycle_stage_confirmed","package=$pkg; stage=$stage; running=$running")
      onReady()
     }else if(android.os.SystemClock.elapsedRealtime()>=deadline){
      pause("لم يتأكد "+(if(expectedRunning)"تشغيل" else "فصل")+" الحجب في مرحلة "+stage)
     }else h.postDelayed(this,200L)
    }
   }
   h.post(check)
  }
  fun startStage(stage:String,onReady:()->Unit){
   try{
    prefs.edit().putBoolean("clickNoorDnsVpnEnabled",true)
     .putBoolean("vpnSwitchAdProtectionActive",true).commit()
    val start=Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
    if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
    statusLabel?.text="دورة الحجب قبل VPN: تشغيل "+stage
    poll(true,stage,onReady)
   }catch(e:Exception){pause("تعذر إرسال أمر تشغيل الحجب: "+stage,e)}
  }
  fun stopStage(onReady:()->Unit){
   try{
    prefs.edit().putBoolean("clickNoorDnsVpnEnabled",false)
     .putBoolean("vpnSwitchAdProtectionActive",false).commit()
    startService(Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))
    statusLabel?.text="دورة الحجب قبل VPN: فصل الحجب والتحقق من إغلاق النفق"
    poll(false,"stop_between_starts",onReady)
   }catch(e:Exception){pause("تعذر إرسال أمر فصل الحجب",e)}
  }
  ClickNoorDiagnostics.log(this,"vpn_protection","dns_cycle_preflight_started","package=$pkg; sequence=start_stop_start")
  startStage("الأول"){
   stopStage{
    startStage("الثاني"){
     if(!aiPlanRunning||aiPlanPaused)return@startStage
     prefs.edit().putBoolean("vpnExternalConnectPending",false).commit()
     ClickNoorDiagnostics.log(this,"vpn_protection","dns_cycle_preflight_completed","package=$pkg; sequence=start_stop_start")
     statusLabel?.text="اكتملت دورة تشغيل وفصل وتشغيل الحجب — فتح تطبيق VPN الخارجي"
     launchExternalVpnProfileNow(pkg,steps)
    }
   }
  }
 }
 private fun launchExternalVpnProfile(pkg:String,steps:org.json.JSONArray){
  if(pkg.isBlank()||!aiPlanRunning)return
  stopAiVpnBackgroundMonitor()
  aiVpnExternalTunnelVerified=false
  val vpnPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val appBlockPolicies=try{org.json.JSONObject(vpnPrefs.getString("externalVpnAdBlockByPackage","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val appBlockEnabled=appBlockPolicies.optBoolean(pkg,true)
  if(!appBlockEnabled&&(aiVpnQuickRouteTestMode||aiVpnProfileTestMode)){
   vpnPrefs.edit().putBoolean("vpnDnsSuppressedUntilNextExternalCycle",true)
    .putBoolean("clickNoorDnsVpnEnabled",false).putBoolean("vpnSwitchAdProtectionActive",false)
    .putBoolean("vpnExternalConnectPending",false).commit()
   if(vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
    try{startService(Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))}catch(_:Exception){}
   }
   statusLabel?.text="الحجب متوقف لهذا التطبيق حسب اختيارك — فتح تطبيق VPN دون تشغيل الحجب"
   launchExternalVpnProfileNow(pkg,steps)
   return
  }
  if(aiVpnQuickRouteTestMode||aiVpnProfileTestMode){
   val protectionConfirmed=vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false) &&
    vpnPrefs.getBoolean("vpnSwitchAdProtectionActive",false)
   if(protectionConfirmed){
    statusLabel?.text="تم تأكيد دورة الحجب — فتح تطبيق VPN الخارجي الآن"
    launchExternalVpnProfileNow(pkg,steps)
   }else{
    aiPlanPaused=true;aiPausedAtIndex=0
    statusLabel?.text="لم تكتمل دورة تشغيل وفصل وإعادة تشغيل الحجب — لن يُفتح VPN الخارجي"
    android.util.Log.e("ClickNoor","Blocked external VPN launch in test mode because the DNS protection cycle was not confirmed")
   }
   return
  }
  // Normal repeated runs hand Android's single VPN slot directly to the
  // selected external VPN. Do not start/restart ClickNoor DNS here: it would
  // compete with the external tunnel and create a false "connected" signal.
  vpnPrefs.edit().putBoolean("vpnDnsSuppressedUntilNextExternalCycle",true)
   .putBoolean("clickNoorDnsVpnEnabled",false)
   .putBoolean("vpnSwitchAdProtectionActive",false)
   .putBoolean("vpnExternalConnectPending",false).commit()
  val launchExternal={
   if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested){
    ClickNoorDiagnostics.log(this,"vpn_protection","normal_repeat_dns_preflight_skipped",
     "package=$pkg; reason=external_vpn_owns_android_vpn_slot; dnsSuppressed=true")
    launchExternalVpnProfileNow(pkg,steps)
   }
  }
  if(!vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
   launchExternal()
   return
  }
  try{
   startService(Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))
   statusLabel?.text="إيقاف نفق ClickNoor لتسليم اتصال Android إلى VPN الخارجي…"
   val deadline=android.os.SystemClock.elapsedRealtime()+8000L
   val waitForDnsStop=object:Runnable{
    override fun run(){
     if(!aiPlanRunning||aiPlanPaused)return
     if(!vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
      ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","normal_repeat_dns_stopped_before_external_launch",
       "package=$pkg; waitedMs="+(8000L-(deadline-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)))
      launchExternal()
     }else if(android.os.SystemClock.elapsedRealtime()>=deadline){
      aiPlanPaused=true;aiPausedAtIndex=aiCurrentStepIndex;stopAiStepTouchGuard()
      ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","normal_repeat_dns_stop_failed",
       "package=$pkg; running=true; action=pause_before_external_vpn_launch")
      statusLabel?.text="تعذر إيقاف نفق ClickNoor — لم أفتح VPN الخارجي ولم أبدأ التكرار"
     }else h.postDelayed(this,150L)
    }
   }
   h.post(waitForDnsStop)
  }catch(e:Exception){
   aiPlanPaused=true;aiPausedAtIndex=aiCurrentStepIndex;stopAiStepTouchGuard()
   ClickNoorDiagnostics.log(this,"vpn_protection","normal_repeat_dns_stop_failed",
    "package=$pkg; cause="+e.javaClass.simpleName)
   statusLabel?.text="تعذر إيقاف نفق ClickNoor — لم أفتح VPN الخارجي"
  }
 }
 private fun launchExternalVpnProfileNow(pkg:String,steps:org.json.JSONArray){
  if(pkg.isBlank()||!aiPlanRunning)return
  try{
   val launch=packageManager.getLaunchIntentForPackage(pkg)
   if(launch==null){
    statusLabel?.text="تطبيق VPN غير متاح — الانتقال للتطبيق التالي"
    val next=prepareNextExternalVpnCycle(aiVpnBaseRouteSteps?:steps,aiVpnProfileIndex,aiVpnBaseStartIndex,skipCurrentProfile=true)
    if(next!=null){
     aiVpnProfileIndex=next.third;aiActiveSteps=next.first;aiPlanStartIndex=0;aiCurrentStepIndex=0
     h.postDelayed({if(aiPlanRunning)launchExternalVpnProfile(next.second,next.first)},350L)
    }else h.postDelayed({if(aiPlanRunning)runAiStep(steps,aiPlanStartIndex)},350L)
    return
   }
   launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   startActivity(launch)
   statusLabel?.text="فتح تطبيق VPN بعد تفعيل الحجب المؤقت: "+pkg
   h.postDelayed({if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested)runAiStep(steps,0)},1300L)
  }catch(e:Exception){
   android.util.Log.w("ClickNoor","Unable to launch external VPN profile $pkg",e)
   statusLabel?.text="تعذر فتح تطبيق VPN — تجربة التطبيق التالي"
   val next=prepareNextExternalVpnCycle(aiVpnBaseRouteSteps?:steps,aiVpnProfileIndex,aiVpnBaseStartIndex,skipCurrentProfile=true)
   if(next!=null){
    aiVpnProfileIndex=next.third;aiActiveSteps=next.first;aiPlanStartIndex=0;aiCurrentStepIndex=0
    h.postDelayed({if(aiPlanRunning)launchExternalVpnProfile(next.second,next.first)},350L)
   }else h.postDelayed({if(aiPlanRunning)runAiStep(steps,aiPlanStartIndex)},350L)
  }
 }

 // Verify the public exit IP and country through the VPN network itself.
 // A failed lookup is unknown, never silently treated as a verified country.
 private fun inspectVpnExit(network:android.net.Network,fast:Boolean=false):org.json.JSONObject{
  val providers=if(fast)listOf("https://api.ipify.org?format=json") else listOf(
   "https://api.ipify.org?format=json",
   "https://ipwho.is/",
   "https://api64.ipify.org?format=json"
  )
  for(endpoint in providers){
   var connection:java.net.HttpURLConnection?=null
   try{
    connection=network.openConnection(java.net.URL(endpoint)) as java.net.HttpURLConnection
    connection.connectTimeout=if(fast)1800 else 4500
    connection.readTimeout=if(fast)1800 else 4500
    connection.useCaches=false
    connection.setRequestProperty("Accept","application/json")
    connection.setRequestProperty("Cache-Control","no-store")
    if(connection.responseCode !in 200..299)continue
    val body=connection.inputStream.bufferedReader(Charsets.UTF_8).use{it.readText().take(32768)}
    val json=try{org.json.JSONObject(body)}catch(_:Exception){org.json.JSONObject()}
    val ip=(json.optString("ip").takeIf{it.isNotBlank()&&it!="null"} ?: body.trim())
    if(ip.isBlank()||!ip.matches(Regex("[0-9a-fA-F:.]{3,64}")))continue
    val result=org.json.JSONObject().put("exitIp",ip).put("exitCheckStatus","verified")
     .put("exitProvider",endpoint)
    val country=json.optString("country").trim()
    val code=json.optString("country_code").trim().uppercase(java.util.Locale.ROOT)
    if(country.isNotBlank()&&country!="null")result.put("exitCountry",country)
    if(code.isNotBlank()&&code!="NULL")result.put("exitCountryCode",code)
    return result
   }catch(_:Exception){}finally{try{connection?.disconnect()}catch(_:Exception){}}
  }
  return org.json.JSONObject().put("exitCheckStatus","unavailable")
 }
 
 private fun normalizeVpnCountry(value:String):String{
  return java.text.Normalizer.normalize(value.trim().lowercase(java.util.Locale.ROOT),java.text.Normalizer.Form.NFD)
   .replace(Regex("\\p{M}+"),"").replace(Regex("[^a-z0-9]+")," ").trim()
 }

 // Build a per-VPN ranking from measured country results. This is deliberately
 // advisory: it never edits saved routes or marks an unmeasured country as passed.
 private fun measureVpnThroughput(network:android.net.Network,token:String,fast:Boolean=false):org.json.JSONObject{
  val result=org.json.JSONObject()
  if(token.isBlank())return result.put("speedStatus","login_token_missing")
  fun transfer(upload:Boolean,bytes:Int):Double{
   var connection:java.net.HttpURLConnection?=null
   try{
    val url=URL(if(upload)"https://clicknoor-accounts.bdw423058.workers.dev/v1/speedtest/up" else "https://clicknoor-accounts.bdw423058.workers.dev/v1/speedtest/down?bytes=$bytes")
    connection=network.openConnection(url) as java.net.HttpURLConnection
    connection.connectTimeout=if(fast)3500 else 9000
    connection.readTimeout=if(fast)4500 else 12000
    connection.useCaches=false
    connection.setRequestProperty("Authorization","Bearer $token")
    connection.setRequestProperty("Cache-Control","no-store")
    val started=android.os.SystemClock.elapsedRealtime()
    if(upload){
     val payload=ByteArray(bytes){i->((i*31+17) and 255).toByte()}
     connection.requestMethod="POST";connection.doOutput=true
     connection.setRequestProperty("Content-Type","application/octet-stream")
     connection.setFixedLengthStreamingMode(bytes)
     connection.outputStream.use{it.write(payload);it.flush()}
     if(connection.responseCode !in 200..299)return -1.0
     connection.inputStream.use{while(it.read()!=-1){}}
    }else{
     connection.requestMethod="GET"
     if(connection.responseCode !in 200..299)return -1.0
     var received=0
     connection.inputStream.use{input->val buffer=ByteArray(16384);while(true){val count=input.read(buffer);if(count<0)break;received+=count}}
     if(received!=bytes)return -1.0
    }
    val elapsed=(android.os.SystemClock.elapsedRealtime()-started).coerceAtLeast(1L)
    return bytes.toDouble()*8.0/(elapsed.toDouble()/1000.0)/1_000_000.0
   }catch(_:Exception){return -1.0}
   finally{try{connection?.disconnect()}catch(_:Exception){}}
  }
  val bytes=if(fast)262144 else 524288
  val sampleCount=if(fast)1 else 2
  val downSamples=List(sampleCount){transfer(false,bytes)}.filter{it>0}
  val upSamples=List(sampleCount){transfer(true,bytes)}.filter{it>0}
  val down=if(downSamples.isNotEmpty())downSamples.average() else -1.0
  val up=if(upSamples.isNotEmpty())upSamples.average() else -1.0
  if(down>0)result.put("downloadMbps",down).put("downloadSamples",downSamples.size)
  if(up>0)result.put("uploadMbps",up).put("uploadSamples",upSamples.size)
  result.put("speedBytesPerSamplePerDirection",bytes)
   .put("speedEndpoint","ClickNoor authenticated Worker; VPN-bound; "+sampleCount+" sample(s) per direction")
   .put("speedStatus",if(down>0&&up>0)"complete" else if(down>0||up>0)"partial" else "unavailable")
  return result
 }

  // Measure physical Wi-Fi/mobile directly, bypassing the active VPN tunnel.
  private fun measurePhysicalNetworkBaseline(token:String,fast:Boolean=false):org.json.JSONObject{
   val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
   val physical=cm.allNetworks.firstOrNull{network->
    val caps=cm.getNetworkCapabilities(network)
    caps!=null&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)&&
     !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)&&
     (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
   }?:return org.json.JSONObject().put("baselineStatus","physical_network_unavailable")
   val result=measureVpnThroughput(physical,token,fast)
   val caps=cm.getNetworkCapabilities(physical)
   result.put("baselineNetworkType",when{
    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true->"wifi"
    caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)==true->"cellular"
    else->"unknown"
   })
   return result
  }
  private fun getSavedExternalVpnPreflightBaseline(token:String,fast:Boolean=true):org.json.JSONObject{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val saved=prefs.getString("externalVpnPreflightPhysicalBaseline","").orEmpty()
   if(saved.isNotBlank())return try{org.json.JSONObject(saved)}catch(_:Exception){org.json.JSONObject()}
   val measured=measurePhysicalNetworkBaseline(token,fast)
   prefs.edit().putString("externalVpnPreflightPhysicalBaseline",measured.toString())
    .putLong("externalVpnPreflightPhysicalBaselineAt",System.currentTimeMillis()).apply()
   return measured
  }
  private fun vpnRelativeSpeedPercent(vpn:org.json.JSONObject,baseline:org.json.JSONObject):Double{
   val base=baseline.optDouble("downloadMbps",-1.0);val current=vpn.optDouble("downloadMbps",-1.0)
   return if(base>0.0&&current>0.0)(current/base*100.0).coerceAtMost(200.0) else -1.0
  }
  private fun adjustVpnGradeForBaseline(grade:String,relativePercent:Double,baseline:org.json.JSONObject=org.json.JSONObject()):String{
   val baseDownload=baseline.optDouble("downloadMbps",-1.0)
   if(relativePercent<0 && baseDownload<=0.0 && grade=="ضعيف")return "متوسط"
   // When the ordinary Wi-Fi/mobile connection is already slow, absolute Mbps
   // thresholds must not blame the VPN server for the underlying network.
   if(baseDownload>0.0 && baseDownload<2.0 && relativePercent>=70.0 && grade=="ضعيف")return "متوسط"
   return when{relativePercent<50.0->"ضعيف";relativePercent<70.0&&grade in listOf("ممتاز","قوي")->"متوسط";else->grade}
  }

  // Expand one-time recorded VPN navigation actions into the repeated
  // menu -> country -> server taps needed to visit every marked server.
  // The saved route remains compact; expansion is applied only to an execution copy.
   private fun sanitizeVpnRouteForStorage(source:org.json.JSONArray):org.json.JSONArray{
  val cleanRoute=org.json.JSONArray()
  for(i in 0 until source.length()){
   val original=source.optJSONObject(i)?:continue
   if(original.optBoolean("vpnNavigationReplayClone",false)||original.optBoolean("_vpnOpenGeneratedCheck",false))continue
   val clean=org.json.JSONObject(original.toString())
   if(clean.optBoolean("_vpnSkippedByPreflight",false))clean.put("enabled",true)
   listOf("_referenceSourceIndex","_vpnExecutionCopy","vpnNavigationExpanded","vpnNavigationReplayClone",
    "_vpnOpenGeneratedCheck","_vpnOpenCheckAfterType","_vpnOpenCheckAfterName","_vpnOpenCheckAfterSourceIndex",
    "_vpnSkippedByPreflight","_vpnTestUnitBoundary","_vpnTestUnitName","_vpnTestUnitCountry","_vpnTestUnitKey",
    "_vpnOpenVerificationPending","_vpnExpectedPackage","_vpnWasConnectedBeforeTap",
    "_repeatDoneRuntime","_repeatCheckedAtNextIndex").forEach{clean.remove(it)}
   cleanRoute.put(clean)
  }
  return cleanRoute
 }

private fun expandVpnServerNavigationSteps(source:org.json.JSONArray,forceMenuBeforeEachCandidate:Boolean=false):org.json.JSONArray{
    // Rebuild navigation from the saved templates on every run so newly added
    // countries/servers receive the same menu and country-selection rules.
    // Build an execution-only copy. A disabled country step disables that
    // country's selection and every server assigned to it; saved route data
    // remains untouched in the route editor/library.
    fun normalizeCountryKey(value:String)=value.trim().lowercase(java.util.Locale.ROOT).replace(Regex("\\s+")," ")
    val vpnPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val chooseServerPolicy=vpnPrefs.getInt("externalVpnChooseServerPolicy",2).coerceIn(0,4)
    val disabledCountries=HashSet<String>()
    // Do not deduplicate by server label: two distinct saved steps may
    // intentionally have the same visible name. Every enabled saved server
    // entry must be replayed in source order.
    for(i in 0 until source.length()){
     val item=source.optJSONObject(i)?:continue
     if(item.optBoolean("vpnCountrySelectStep",false) && !item.optBoolean("enabled",true)){
      val name=item.optString("vpnCountryName").trim()
       .ifBlank{item.optString("targetLabel").trim()}
       .ifBlank{item.optString("text").trim()}
      if(name.isNotBlank())disabledCountries.add(normalizeCountryKey(name))
     }
    }
    // Track source-order grouping as well as explicit server-country metadata.
    // A disabled country selector removes its servers even if their country
    // field is blank or stale, without touching the following country group.
    val base=org.json.JSONArray()
    var inheritedCountry=""
    var inheritedCountryDisabled=false
    for(i in 0 until source.length()){
     val original=source.optJSONObject(i)?:continue
     if(original.optBoolean("vpnNavigationReplayClone",false))continue
     val clean=org.json.JSONObject(original.toString())
     clean.remove("vpnNavigationExpanded")
     clean.put("_referenceSourceIndex",i).put("_vpnExecutionCopy",true)
     if(clean.optBoolean("vpnCountrySelectStep",false)){
      inheritedCountry=clean.optString("vpnCountryName").trim()
       .ifBlank{clean.optString("targetLabel").trim()}
       .ifBlank{clean.optString("text").trim()}
      inheritedCountryDisabled=!clean.optBoolean("enabled",true) ||
       (inheritedCountry.isNotBlank() && normalizeCountryKey(inheritedCountry) in disabledCountries)
      if(inheritedCountryDisabled)continue
     }else if(clean.optBoolean("vpnServerSelectStep",false)){
      val assigned=clean.optString("vpnServerCountryName").trim()
      // The saved route's positional country group is authoritative. Server
      // metadata can be stale after editing/reordering and must not pull a
      // later country's server back into an earlier (possibly disabled) group.
      val effectiveCountry=inheritedCountry.ifBlank{assigned}
      if(inheritedCountryDisabled ||
       (effectiveCountry.isNotBlank() && normalizeCountryKey(effectiveCountry) in disabledCountries))continue
     }
     base.put(clean)
    }

    // Keep the exact saved route order. Do not regroup/sort countries or
    // servers by metadata here: stale country labels or a disabled country
    // must never move the remaining countries away from their recorded order.
    fun isMenuStep(step:org.json.JSONObject):Boolean{
     if(step.optBoolean("vpnServerMenuStep",false))return true
     val label=listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel","visualLabel","name")
      .map{step.optString(it).orEmpty()}.filter{it.isNotBlank()}.joinToString(" ").lowercase(java.util.Locale.ROOT)
     return listOf("اختر خادم","اختيار خادم","اختر الخادم","اختيار الخادم","اختر السيرفر","اختيار السيرفر","اختر السيرفرات","اختيار السيرفرات","قائمة الخوادم","قائمة السيرفرات","choose server","select server","server list","servers list")
      .any{label.contains(it)}
    }
    // Required VPN order in the execution-only copy:
    // 1) saved "choose server" menu before the first country/server;
    // 2) country once (when its once-only option is enabled), then first server;
    // 3) after each server's runtime Open action, insert the saved menu again
    //    before the next server; reselect country only when once-only is OFF.
    // The saved menu is a reusable tap template, not a new persisted route step.
    // If no menu template was recorded, never invent a blind menu tap.
    val menuIndex=(0 until base.length()).firstOrNull{idx->base.optJSONObject(idx)?.let{isMenuStep(it)}==true}
    val menuTemplate=menuIndex?.let{org.json.JSONObject(base.optJSONObject(it)!!.toString()).put("vpnServerMenuStep",true)}
    val expanded=org.json.JSONArray()
    var menuWasAdded=false
    var menuAddedForCurrentCountry=false
    var currentCountryName=""
    var currentCountryStep:org.json.JSONObject?=null
    var serverCountInCountry=0
    var hasSelectedCountry=false
    val countryTemplates=LinkedHashMap<String,org.json.JSONObject>()
    val onceOnlyCountriesSeen=HashSet<String>()
    fun normalizeCountry(value:String):String=value.trim().lowercase(java.util.Locale.ROOT).replace(Regex("\\s+")," ")
    fun countryName(step:org.json.JSONObject):String=
     step.optString("vpnCountryName").trim().ifBlank{step.optString("targetLabel").trim()}.ifBlank{step.optString("text").trim()}
    fun cloneStep(step:org.json.JSONObject,asNavigationClone:Boolean=false):org.json.JSONObject{
     val copy=org.json.JSONObject(step.toString())
     if(asNavigationClone){
      copy.put("vpnServerMenuStep",isMenuStep(step)).put("vpnCountrySelectStep",false).put("vpnServerSelectStep",false)
       .put("vpnNavigationReplayClone",true).put("repeatStepCount",1)
     }
     copy.put("vpnNavigationExpanded",true)
     return copy
    }
    fun addMenu(){
     val template=menuTemplate?:return
     val previous=if(expanded.length()>0)expanded.optJSONObject(expanded.length()-1) else null
     if(previous!=null && isMenuStep(previous)){menuAddedForCurrentCountry=true;return}
     // The first menu tap is the saved step; all later copies exist only in
     // this execution array and cannot change the user's saved route.
     expanded.put(cloneStep(template,true))
     menuWasAdded=true
     menuAddedForCurrentCountry=true
    }
    fun addCountry(step:org.json.JSONObject,countryOnly:Boolean=false){
     // Open follows a country only when no enabled servers belong to it.
     expanded.put(cloneStep(step).put("vpnCountryOnlySelection",countryOnly))
    }
    for(i in 0 until base.length()){
     val step=base.optJSONObject(i)?:continue
     if(step.optBoolean("vpnCountrySelectStep",false)){
      val key=normalizeCountry(countryName(step))
      if(key.isNotBlank()&&!countryTemplates.containsKey(key))countryTemplates[key]=step
     }
    }
    for(i in 0 until base.length()){
     val original=base.optJSONObject(i)?:continue
     if(isMenuStep(original)){
      // This saved action supplies the template only. Its execution copies
      // are placed immediately before selection boundaries, not at this stale
      // editor position as an extra tap.
      continue
     }
     val isCountry=original.optBoolean("vpnCountrySelectStep",false)
     val isServer=original.optBoolean("vpnServerSelectStep",false)
     if(isCountry){
      val nextCountryName=countryName(original)
      val nextCountryKey=normalizeCountry(nextCountryName)
      var countryHasServers=false
      var lookAhead=i+1
      while(lookAhead<base.length()){
       val candidate=base.optJSONObject(lookAhead)
       if(candidate==null){lookAhead++;continue}
       if(candidate.optBoolean("vpnCountrySelectStep",false))break
       if(candidate.optBoolean("vpnServerSelectStep",false)&&candidate.optBoolean("enabled",true)){
        countryHasServers=true
        break
       }
       lookAhead++
      }
      // The picker policy is independent from country/server markers.
      // Mode 0 keeps only the initial menu; mode 1 opens it before each country;
      // mode 2 preserves the classic country + subsequent-server behavior;
      // mode 3 opens it before every country and every server; mode 4 before servers only.
      menuAddedForCurrentCountry=false
      if(forceMenuBeforeEachCandidate || chooseServerPolicy in 1..3 || (chooseServerPolicy==0 && !menuWasAdded))addMenu()
      val isRepeatedOnceCountry=
       nextCountryKey.isNotBlank() &&
       (nextCountryKey in onceOnlyCountriesSeen ||
        (currentCountryStep!=null &&
         nextCountryKey==normalizeCountry(currentCountryName) &&
         currentCountryStep!!.optBoolean("vpnCountryOnceForServers",false)))
      val onceForServers=original.optBoolean("vpnCountryOnceForServers",false)
      val routeForPolicy=aiRunEditableRouteName.ifBlank{
       getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()
      }
      if(isRepeatedOnceCountry){
       // This option controls duplicate country taps across servers; it does
       // not enable/disable the country-selection step itself.
       ClickNoorDiagnostics.log(this,"route_condition","country_once_policy_applied",
        "route=$routeForPolicy; target=$nextCountryName; option=vpnCountryOnceForServers; selected=true; decision=skip_duplicate_country_tap; reason=country_already_selected_for_server_group")
       continue
      }
      // Mark this actual country step; do not insert a duplicate selection.
      original.put("vpnCountryOnlySelection",!countryHasServers)
      currentCountryName=nextCountryName
      currentCountryStep=original
      if(nextCountryKey.isNotBlank()&&onceForServers){
       onceOnlyCountriesSeen.add(nextCountryKey)
       ClickNoorDiagnostics.log(this,"route_condition","country_once_policy_applied",
        "route=$routeForPolicy; target=$nextCountryName; option=vpnCountryOnceForServers; selected=true; decision=keep_first_country_tap; reason=first_country_occurrence_for_server_group")
      }else if(nextCountryKey.isNotBlank()){
       ClickNoorDiagnostics.log(this,"route_condition","country_once_policy_applied",
        "route=$routeForPolicy; target=$nextCountryName; option=vpnCountryOnceForServers; selected=false; decision=allow_country_reselection; reason=once_only_option_disabled")
      }
      serverCountInCountry=0
      hasSelectedCountry=true
     }else if(isServer){
      val assignedCountry=original.optString("vpnServerCountryName").trim()
      val wantedKey=normalizeCountry(assignedCountry)
      // Server metadata is only a fallback before any country is selected.
      // Never jump backwards from the current source-order group on stale metadata.
      if(currentCountryName.isBlank()&&wantedKey.isNotBlank()){
       val template=countryTemplates[wantedKey]
       if(template!=null){
        if(forceMenuBeforeEachCandidate)addMenu()
        addCountry(template,false)
        currentCountryName=assignedCountry
        currentCountryStep=template
        serverCountInCountry=0
        hasSelectedCountry=true
       }
      }
      var countryReselectedForThisServer=false
      if(serverCountInCountry>0){
       // The country-level once-only setting applies to every server in
       // that country group. A server card's default false must not cancel
       // an enabled country-level policy; an explicit true on the server also
       // enables the policy for that server.
       val countryStep=currentCountryStep
       val onceOnlyForThisServer=
        original.optBoolean("vpnCountryOnceForServers",false) ||
        (countryStep?.optBoolean("vpnCountryOnceForServers",false) == true)
       if(countryStep!=null&&!onceOnlyForThisServer){
        if(forceMenuBeforeEachCandidate || chooseServerPolicy==2 || chooseServerPolicy==3)addMenu()
        addCountry(countryStep,false)
        countryReselectedForThisServer=true
        ClickNoorDiagnostics.log(this,"route_condition","country_reselection_policy_applied",
         "route="+vpnPrefs.getString("activeSavedPath","").orEmpty()+
         "; target=$assignedCountry; server="+original.optString("vpnServerName").ifBlank{original.optString("targetLabel")}+
         "; option=vpnCountryOnceForServers; selected=false; decision=queue_country_tap_before_server; reason=server_step_overrides_once_only_policy")
       }else if(countryStep==null){
        ClickNoorDiagnostics.log(this,"route_condition","country_reselection_policy_applied",
         "route="+vpnPrefs.getString("activeSavedPath","").orEmpty()+
         "; target=$assignedCountry; option=vpnCountryOnceForServers; selected=false; decision=cannot_queue_country_tap; reason=country_selection_template_missing")
       }else{
        ClickNoorDiagnostics.log(this,"route_condition","country_reselection_policy_applied",
         "route="+vpnPrefs.getString("activeSavedPath","").orEmpty()+
         "; target=$assignedCountry; option=vpnCountryOnceForServers; selected=true; decision=skip_country_tap; reason=once_only_policy_enabled_for_server")
       }
      }
      // Menu before every server in modes 3/4. Mode 2 opens it before subsequent
      // servers only when the country itself is not being reselected.
      if((forceMenuBeforeEachCandidate && !menuAddedForCurrentCountry) || chooseServerPolicy==3 || chooseServerPolicy==4 ||
       (chooseServerPolicy==2 && serverCountInCountry>0 && !countryReselectedForThisServer) ||
       (chooseServerPolicy==0 && !menuWasAdded))addMenu()
     }
     expanded.put(cloneStep(original).put("_referenceSourceIndex",i))
     if(isServer&&original.optBoolean("enabled",true))serverCountInCountry++
    }
    var candidateOrder=0
    for(i in 0 until expanded.length()){
     val candidate=expanded.optJSONObject(i)?:continue
     if(!candidate.optBoolean("vpnServerSelectStep",false)||!candidate.optBoolean("enabled",true))continue
     candidateOrder++
     val candidateCountry=candidate.optString("vpnServerCountryName").ifBlank{currentCountryName}
     val candidateName=candidate.optString("vpnServerName").ifBlank{candidate.optString("targetLabel").ifBlank{candidate.optString("text")}}
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_server_candidate_ordered",
      "order=$candidateOrder; country=$candidateCountry; server=$candidateName; sourceIndex="+candidate.optInt("_referenceSourceIndex",-1))
    }
    return expanded
   }
 private fun positionVpnOpenChecksAfterSelections(source:org.json.JSONArray,forceOpenEverySelection:Boolean=false):org.json.JSONArray{
  // Keep the user's single recorded Open action as a runtime template. Attach
  // its data to the existing server/country selection step; never insert an
  // Open step (or a clone) into the route execution array.
  val route=org.json.JSONArray(source.toString())
  val openTemplateIndex=(0 until route.length()).firstOrNull{i->
   route.optJSONObject(i)?.optBoolean("vpnOpenStep",false)==true
  }
  if(openTemplateIndex==null){
   // No recorded Open action means selection-only navigation: keep the
   // explicitly selected country/server steps, and never synthesize a connect
   // action or wait for a connection that the user did not record.
   var selectionOnlyCount=0
   for(i in 0 until route.length()){
    val step=route.optJSONObject(i)?:continue
    if(step.optBoolean("vpnServerMenuStep",false) ||
       step.optBoolean("vpnCountrySelectStep",false) ||
       step.optBoolean("vpnServerSelectStep",false)){
     // A designated menu-opening step is navigation only when there is no
     // recorded Open action. Keep its tap, then select the requested country
     // or server; never synthesize Open or wait for VPN connection.
     step.put("_vpnSelectionOnlyNoOpen",true)
     step.put("_vpnNoOpenSelectionOnly",true)
     route.put(i,step)
     selectionOnlyCount++
    }
   }
   if(selectionOnlyCount>0){
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_selection_only_no_open",
     "selectionSteps=$selectionOnlyCount; openTemplate=false; action=select_country_or_server_only; no_synthetic_open=true")
   }
   return route
  }
  val template=org.json.JSONObject(route.optJSONObject(openTemplateIndex)!!.toString())
  val openPolicy=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getInt("externalVpnOpenPolicy",0).coerceIn(0,4)
  val hasSelection=(0 until route.length()).any{i->
   val step=route.optJSONObject(i)?:return@any false
   step.optBoolean("vpnServerSelectStep",false)||step.optBoolean("vpnCountrySelectStep",false)
  }
  if(!hasSelection)return route
  val positioned=org.json.JSONArray()
  var firstOpenAssigned=false
  for(i in 0 until route.length()){
   val original=route.optJSONObject(i)?:continue
   // The saved Open step is retained as a template only. Its recorded position
   // is not replayed; the runtime action is invoked after each eligible unit.
   if(original.optBoolean("vpnOpenStep",false))continue
   val step=org.json.JSONObject(original.toString())
   var trigger=false
   if(step.optBoolean("vpnServerSelectStep",false)){
    trigger=step.optBoolean("enabled",true)
   }else if(step.optBoolean("vpnCountrySelectStep",false)){
    // Country Open is reserved for countries with no enabled servers.
    trigger=step.optBoolean("enabled",true)&&step.optBoolean("vpnCountryOnlySelection",false)
   }
   if(trigger){
    val assignOpen=if(forceOpenEverySelection)true else when(openPolicy){
     2 -> !firstOpenAssigned
     3 -> step.optBoolean("vpnServerSelectStep",false)
     else -> true
    }
    if(assignOpen){
     val runtimeTemplate=org.json.JSONObject(template.toString())
     // Keep the original Open tap as a runtime-only template; never add it to
     // the saved route or alter its recorded position.
     runtimeTemplate.put("coordinateOnly",true).put("monitor",false)
     // Modes 1 and 4 are connection-aware: never toggle an already active tunnel.
     // Mode 3 deliberately runs only after server steps, not country-only steps.
     val runtimePolicy=if(forceOpenEverySelection)0 else when(openPolicy){1->1;4->if(firstOpenAssigned)1 else 0;else->0}
     runtimeTemplate.put("vpnOpenPolicy",runtimePolicy)
     step.put("_vpnRuntimeOpenTemplate",runtimeTemplate)
     firstOpenAssigned=true
    }
   }
   positioned.put(step)
  }
  return positioned
 }
 private fun routeOptionWasExplicitlyEdited(step:org.json.JSONObject, option:String):Boolean =
  step.optJSONObject("userSelectionOverrides")?.optBoolean(option,false)==true
 private fun routeStepWasExplicitlyDisabled(step:org.json.JSONObject):Boolean =
  !step.optBoolean("enabled",true)

 private fun autoMarkVpnCountrySegments(steps:org.json.JSONArray):Int{
  if(steps.length()<2)return 0
  // Boundary markers are positional; clear stale positions after route edits.
  for(i in 0 until steps.length()){
   val item=steps.optJSONObject(i)?:continue
   item.remove("vpnCountryBoundary")
   steps.put(i,item)
  }
  val hasVpnContext=(0 until steps.length()).any{i->
   val item=steps.optJSONObject(i)?:return@any false
   item.optBoolean("vpnServerMenuStep",false)||item.optBoolean("vpnServerSelectStep",false)||
    item.optBoolean("vpnCountrySelectStep",false)||
    listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel")
     .any{item.optString(it).contains("vpn",true)}
  }
  if(hasVpnContext){
   for(i in 0 until steps.length()){
    val item=steps.optJSONObject(i)?:continue
    if(item.optBoolean("vpnCountrySelectStep",false))continue
    if(routeOptionWasExplicitlyEdited(item,"vpnCountrySelectStep")){
     ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${i+1}; option=vpnCountrySelectStep; selected=false; source=country_label_heuristic")
     continue
    }
    val label=listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel","visualLabel")
     .map{item.optString(it).orEmpty()}.joinToString(" ").lowercase(java.util.Locale.ROOT)
    val countryPicker=listOf("choose country","select country","country selection","الدولة","اختار الدولة","اختر الدولة","اختيار الدولة")
     .any{label.contains(it)}
    if(countryPicker){
     item.put("vpnCountrySelectStep",true)
     if(!item.has("enabled"))item.put("enabled",true)
     steps.put(i,item)
    }
   }
  }
  // Explicit editor markers take precedence over name/image heuristics. The
  // marked tap itself selects the VPN country; following steps belong to it
  // until the next marked country-selection step.
  var hasExplicitBoundaries=false
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   if(step.optString("vpnCountryBoundary")=="start"||step.optString("vpnCountryBoundary")=="end")hasExplicitBoundaries=true
  }
  val explicitSelections=ArrayList<Pair<Int,String>>()
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   if(step.optBoolean("vpnNavigationReplayClone",false))continue
   if(!step.optBoolean("vpnCountrySelectStep",false))continue
   // Preserve the editor's enabled checkbox during automatic boundary detection.
   steps.put(i,step)
   val rawName=step.optString("vpnCountryName").trim()
    .ifBlank{step.optString("targetLabel").trim()}
    .ifBlank{step.optString("text").trim()}
   val fallback="VPN country ${explicitSelections.size+1}"
   val name=rawName.ifBlank{fallback}
   explicitSelections.add(i to name)
  }
  // Explicit country markers are authoritative, but they must not suppress
  // discovery of later country steps that were added without the editor marker.
  // Merge the explicit selections with country-name detection below, preserving
  // source order. Server-marked steps are excluded from inferred country matches.
  // Dynamic country discovery: newly added countries need not exist in the
  // built-in country-name list. The server's saved parent-country field is
  // authoritative: match it to the nearest preceding recorded country tap,
  // then mark that tap as a country selector before building country groups.
  fun countryKey(value:String)=value.trim().lowercase(java.util.Locale.ROOT)
   .replace(Regex("[\\p{Punct}\\s\\u200e\\u200f\\u061c]+"),"")
  val knownSelectionIndexes=explicitSelections.map{it.first}.toMutableSet()
  for(serverIndex in 0 until steps.length()){
   val serverStep=steps.optJSONObject(serverIndex)?:continue
   if(!serverStep.optBoolean("vpnServerSelectStep",false))continue
   val parentName=serverStep.optString("vpnServerCountryName").trim()
   if(parentName.isBlank())continue
   val wanted=countryKey(parentName)
   if(wanted.isBlank())continue
   val matched=(serverIndex-1 downTo 0).firstOrNull{candidateIndex->
    if(candidateIndex in knownSelectionIndexes)return@firstOrNull false
    val candidate=steps.optJSONObject(candidateIndex)?:return@firstOrNull false
    if(candidate.optBoolean("vpnServerSelectStep",false)||
       candidate.optBoolean("vpnServerMenuStep",false)||
       candidate.optBoolean("vpnOpenStep",false)||
       candidate.optBoolean("vpnNavigationReplayClone",false))return@firstOrNull false
    val label=listOf("vpnCountryName","targetLabel","text","contentDescription","label",
      "recognizedImageName","imageLabel","visualLabel","name")
     .map{candidate.optString(it).trim()}.firstOrNull{it.isNotBlank()}.orEmpty()
    countryKey(label)==wanted
   }
   if(matched!=null){
    val countryStep=steps.optJSONObject(matched)?:continue
    if(routeOptionWasExplicitlyEdited(countryStep,"vpnCountrySelectStep")){
     ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${matched+1}; option=vpnCountrySelectStep; selected=false; source=server_parent_country_match")
     continue
    }
    countryStep.put("vpnCountrySelectStep",true).put("vpnCountryName",parentName)
    if(!countryStep.has("enabled"))countryStep.put("enabled",true)
    steps.put(matched,countryStep)
    knownSelectionIndexes.add(matched)
    explicitSelections.add(matched to parentName)
   }
  }
  if(steps.length()<3 && explicitSelections.isEmpty())return 0
  val names="Afghanistan|Albania|Algeria|Andorra|Angola|Antigua and Barbuda|Argentina|Armenia|Australia|Austria|Azerbaijan|Bahamas|Bahrain|Bangladesh|Barbados|Belarus|Belgium|Belize|Benin|Bhutan|Bolivia|Bosnia and Herzegovina|Botswana|Brazil|Brunei|Bulgaria|Burkina Faso|Burundi|Cabo Verde|Cambodia|Cameroon|Canada|Central African Republic|Chad|Chile|China|Colombia|Comoros|Congo|Costa Rica|Côte d'Ivoire|Croatia|Cuba|Cyprus|Czechia|Democratic Republic of the Congo|Denmark|Djibouti|Dominica|Dominican Republic|Ecuador|Egypt|El Salvador|Equatorial Guinea|Eritrea|Estonia|Eswatini|Ethiopia|Fiji|Finland|France|Gabon|Gambia|Georgia|Germany|Ghana|Greece|Grenada|Guatemala|Guinea|Guinea-Bissau|Guyana|Haiti|Honduras|Hungary|Iceland|India|Indonesia|Iran|Iraq|Ireland|Israel|Italy|Jamaica|Japan|Jordan|Kazakhstan|Kenya|Kiribati|Kuwait|Kyrgyzstan|Laos|Latvia|Lebanon|Lesotho|Liberia|Libya|Liechtenstein|Lithuania|Luxembourg|Madagascar|Malawi|Malaysia|Maldives|Mali|Malta|Marshall Islands|Mauritania|Mauritius|Mexico|Micronesia|Moldova|Monaco|Mongolia|Montenegro|Morocco|Mozambique|Myanmar|Namibia|Nauru|Nepal|Netherlands|New Zealand|Nicaragua|Niger|Nigeria|North Korea|North Macedonia|Norway|Oman|Pakistan|Palau|Palestine|Panama|Papua New Guinea|Paraguay|Peru|Philippines|Poland|Portugal|Qatar|Romania|Russia|Rwanda|Saint Kitts and Nevis|Saint Lucia|Saint Vincent and the Grenadines|Samoa|San Marino|Sao Tome and Principe|Saudi Arabia|Senegal|Serbia|Seychelles|Sierra Leone|Singapore|Slovakia|Slovenia|Solomon Islands|Somalia|South Africa|South Korea|South Sudan|Spain|Sri Lanka|Sudan|Suriname|Sweden|Switzerland|Syria|Taiwan|Tajikistan|Tanzania|Thailand|Timor-Leste|Togo|Tonga|Trinidad and Tobago|Tunisia|Turkey|Turkmenistan|Tuvalu|Uganda|Ukraine|United Arab Emirates|United Kingdom|United States|Uruguay|Uzbekistan|Vanuatu|Vatican City|Venezuela|Vietnam|Yemen|Zambia|Zimbabwe".split("|")
  val arabic=listOf("الولايات المتحدة","المملكة المتحدة","الإمارات","السعودية","مصر","ألمانيا","فرنسا","هولندا","تركيا","كندا","أستراليا","اليابان","سنغافورة","الهند","البرازيل","إسبانيا","إيطاليا","السويد","النرويج","سويسرا","كوريا الجنوبية","هونغ كونغ","تايوان","إندونيسيا","ماليزيا","تايلاند","فيتنام","باكستان","جنوب أفريقيا","المكسيك","أيرلندا","البرتغال","اليونان","فنلندا","الدنمارك","النمسا","التشيك","نيوزيلندا","قطر","الكويت","البحرين")
  val selections=ArrayList<Pair<Int,String>>()
  selections.addAll(explicitSelections)
  val explicitSelectionIndexes=explicitSelections.map{it.first}.toHashSet()
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   if(i in explicitSelectionIndexes || step.optBoolean("vpnServerSelectStep",false) ||
      step.optBoolean("vpnServerMenuStep",false) || step.optBoolean("vpnOpenStep",false))continue
   val label=listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel","visualLabel","name")
    .map{step.optString(it).orEmpty()}.filter{it.isNotBlank()}.joinToString(" ").lowercase(java.util.Locale.ROOT)
   if(label.isBlank())continue
   val en=names.firstOrNull{Regex("(^|[^a-z])"+Regex.escape(it.lowercase(java.util.Locale.ROOT))+"([^a-z]|$)").containsMatchIn(label)}
   val ar=arabic.firstOrNull{label.contains(it)}
   val found=en?:when(ar){ "الولايات المتحدة"->"United States";"المملكة المتحدة"->"United Kingdom";"الإمارات"->"United Arab Emirates";"السعودية"->"Saudi Arabia";"مصر"->"Egypt";"ألمانيا"->"Germany";"فرنسا"->"France";"هولندا"->"Netherlands";"تركيا"->"Turkey";"كندا"->"Canada";"أستراليا"->"Australia";"اليابان"->"Japan";"سنغافورة"->"Singapore";"الهند"->"India";"البرازيل"->"Brazil";"إسبانيا"->"Spain";"إيطاليا"->"Italy";"السويد"->"Sweden";"النرويج"->"Norway";"سويسرا"->"Switzerland";"كوريا الجنوبية"->"South Korea";"هونغ كونغ"->"Hong Kong";"تايوان"->"Taiwan";"إندونيسيا"->"Indonesia";"ماليزيا"->"Malaysia";"تايلاند"->"Thailand";"فيتنام"->"Vietnam";"باكستان"->"Pakistan";"جنوب أفريقيا"->"South Africa";"المكسيك"->"Mexico";"أيرلندا"->"Ireland";"البرتغال"->"Portugal";"اليونان"->"Greece";"فنلندا"->"Finland";"الدنمارك"->"Denmark";"النمسا"->"Austria";"التشيك"->"Czechia";"نيوزيلندا"->"New Zealand";"قطر"->"Qatar";"الكويت"->"Kuwait";"البحرين"->"Bahrain";else->null}
   if(found!=null&&(selections.isEmpty()||!selections.last().second.equals(found,true)))selections.add(i to found)
  }
  if(selections.isEmpty())return 0
  for((selected,country) in selections){
   val countryStep=steps.optJSONObject(selected)?:continue
   if(routeOptionWasExplicitlyEdited(countryStep,"vpnCountrySelectStep")){
    ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${selected+1}; option=vpnCountrySelectStep; selected=false; source=country_name_detection")
    continue
   }
   countryStep.put("vpnCountrySelectStep",true).put("vpnCountryName",country)
   // Default the once-only policy only for legacy steps that never stored it.
   // Never overwrite an explicit user choice (especially false) during auto-detection.
   if(!countryStep.has("vpnCountryOnceForServers")){
    countryStep.put("vpnCountryOnceForServers",true)
    ClickNoorDiagnostics.log(this,"route_condition","country_once_policy_defaulted",
     "step=\${selected+1}; target=$country; option=vpnCountryOnceForServers; selected=true; reason=legacy_step_missing_saved_value")
   }else{
    ClickNoorDiagnostics.log(this,"route_condition","country_once_policy_preserved",
     "step=\${selected+1}; target=$country; option=vpnCountryOnceForServers; selected="+countryStep.optBoolean("vpnCountryOnceForServers",true)+
     "; reason=explicit_saved_user_value_not_overwritten")
   }
   // Preserve the editor checkbox. Only initialize enabled for legacy steps
   // that never stored this field; never re-enable a deliberately disabled country.
   if(!countryStep.has("enabled"))countryStep.put("enabled",true)
   steps.put(selected,countryStep)
  }
  if(hasExplicitBoundaries)return 0
  var marked=0
  for(n in selections.indices){
   val selected=selections[n].first
   val country=selections[n].second
   val start=(selected+1).coerceAtMost(steps.length()-1)
   val end=if(n+1<selections.size)selections[n+1].first-1 else steps.length()-1
   if(start>end)continue
   steps.optJSONObject(start)?.put("vpnCountryBoundary","start")?.put("vpnCountryName",country)
   steps.optJSONObject(end)?.put("vpnCountryBoundary","end")?.put("vpnCountryName",country)
   marked++
  }
  return marked
 }

 // Some VPN apps expose only two controls: Change and Open/Connect.
 // Treat Change as the server-rotation action and Open as the connect action.
 // The normal Open guard still skips Open whenever an external VPN is connected.
 private fun autoMarkVpnChangeOpenControls(steps:org.json.JSONArray):Int{
  val hasCountryOrServer=(0 until steps.length()).any{i->
   val st=steps.optJSONObject(i)?:return@any false
   st.optBoolean("vpnServerMenuStep",false)||st.optBoolean("vpnServerSelectStep",false)||
    st.optBoolean("vpnCountrySelectStep",false)||st.optString("vpnCountryBoundary").isNotBlank()
  }
  if(hasCountryOrServer)return 0
  fun label(st:org.json.JSONObject):String=
   listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel","visualLabel","name")
    .map{st.optString(it).orEmpty()}.filter{it.isNotBlank()}.joinToString(" ").trim().lowercase(java.util.Locale.ROOT)
  val changeWords=listOf("change","تغيير","تبديل","تغيير الخادم","تغيير السيرفر","خادم آخر","سيرفر آخر")
  val openWords=listOf("open","connect","start","اتصال","توصيل","تشغيل vpn","فتح الاتصال","ابدأ الاتصال")
  val changeIndexes=ArrayList<Int>()
  val openIndexes=ArrayList<Int>()
  for(i in 0 until steps.length()){
   val st=steps.optJSONObject(i)?:continue
   if(st.optBoolean("vpnNavigationReplayClone",false))continue
   val value=label(st)
   if(value.isBlank())continue
   if(changeWords.any{word->if(word.all{it.code<128})Regex("(^|[^a-z])"+Regex.escape(word)+"([^a-z]|$)").containsMatchIn(value) else value.contains(word)})changeIndexes.add(i)
   if(openWords.any{word->if(word.all{it.code<128})Regex("(^|[^a-z])"+Regex.escape(word)+"([^a-z]|$)").containsMatchIn(value) else value.contains(word)})openIndexes.add(i)
  }
  if(changeIndexes.isEmpty()||openIndexes.isEmpty())return 0
  var marked=0
  for(i in changeIndexes){
   val st=steps.optJSONObject(i)?:continue
   if(routeOptionWasExplicitlyEdited(st,"vpnServerSelectStep") || routeStepWasExplicitlyDisabled(st)){
    ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${i+1}; option=vpnServerSelectStep; selected=${st.optBoolean("vpnServerSelectStep",false)}; enabled=${st.optBoolean("enabled",true)}; source=change_open_heuristic")
    continue
   }
   st.put("vpnServerSelectStep",true).put("vpnServerName","تغيير تلقائي").put("vpnChangeOnlyMode",true)
   if(!st.has("enabled"))st.put("enabled",true)
   steps.put(i,st);marked++
  }
  for(i in openIndexes){
   val st=steps.optJSONObject(i)?:continue
   if(routeOptionWasExplicitlyEdited(st,"vpnOpenStep") || routeStepWasExplicitlyDisabled(st)){
    ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${i+1}; option=vpnOpenStep; selected=${st.optBoolean("vpnOpenStep",false)}; enabled=${st.optBoolean("enabled",true)}; source=change_open_heuristic")
    continue
   }
   st.put("vpnOpenStep",true).put("vpnOpenOncePerEntry",true)
   if(!st.has("enabled"))st.put("enabled",true)
   steps.put(i,st);marked++
  }
  return marked
 }

 private fun autoMarkVpnOpenSteps(steps:org.json.JSONArray):Int{
  val hasVpnCountryOrServer=(0 until steps.length()).any{i->
   val step=steps.optJSONObject(i)?:return@any false
   step.optBoolean("vpnServerMenuStep",false)||step.optBoolean("vpnServerSelectStep",false)||
    step.optBoolean("vpnCountrySelectStep",false)||step.optString("vpnCountryBoundary").isNotBlank()
  }
  if(!hasVpnCountryOrServer)return 0
  var marked=0
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   if(step.optBoolean("vpnOpenStep",false))continue
   if(routeOptionWasExplicitlyEdited(step,"vpnOpenStep") || routeStepWasExplicitlyDisabled(step)){
    ClickNoorDiagnostics.log(this,"route_condition","auto_mark_suppressed_by_user_override","step=${i+1}; option=vpnOpenStep; selected=${step.optBoolean("vpnOpenStep",false)}; enabled=${step.optBoolean("enabled",true)}; source=open_label_heuristic")
    continue
   }
   val label=listOf("targetLabel","text","contentDescription","label","recognizedImageName","imageLabel","visualLabel","name")
    .map{step.optString(it).orEmpty()}.filter{it.isNotBlank()}.joinToString(" ").trim().lowercase(java.util.Locale.ROOT)
   if(label.isBlank())continue
   val openWord=Regex("(^|[^a-z])(open|connect|start)([^a-z]|$)").containsMatchIn(label)
   val arabicOpen=listOf("اتصال","توصيل","تشغيل vpn","فتح الاتصال","ابدأ الاتصال").any{label.contains(it)}
   if(openWord||arabicOpen){
    step.put("vpnOpenStep",true).put("vpnOpenOncePerEntry",true).put("enabled",true)
    steps.put(i,step)
    marked++
   }
  }
  return marked
 }

 private fun refreshExternalVpnCountryRanking(pkg:String){
  if(pkg.isBlank())return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val results=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val ranked=ArrayList<Triple<String,Double,org.json.JSONObject>>()
  val keys=results.keys()
  while(keys.hasNext()){
   val key=keys.next()
   if(!key.startsWith("$pkg|"))continue
   val item=results.optJSONObject(key)?:continue
   if(!item.optBoolean("passed",false))continue
   val latency=item.optDouble("latencyAverageMs",Double.NaN)
   val jitter=item.optDouble("latencyJitterMs",Double.NaN)
   val stability=item.optDouble("probeSuccessPercent",0.0).coerceIn(0.0,100.0)
   if(latency.isNaN() || latency<0.0)continue
   // Lower latency and jitter are better; successful probe ratio is weighted
   // strongly. Scores are comparable only within this app's own measured set.
   val latencyScore=(100.0-latency.coerceIn(0.0,1500.0)/15.0).coerceIn(0.0,100.0)
   val jitterScore=if(jitter.isNaN()||jitter<0.0)0.0 else (100.0-jitter.coerceIn(0.0,1000.0)/10.0).coerceIn(0.0,100.0)
   val down=item.optDouble("downloadMbps",Double.NaN)
   val up=item.optDouble("uploadMbps",Double.NaN)
   val downScore=if(down.isNaN()||down<=0)0.0 else (kotlin.math.ln(1.0+down)/kotlin.math.ln(301.0)*100.0).coerceIn(0.0,100.0)
   val upScore=if(up.isNaN()||up<=0)0.0 else (kotlin.math.ln(1.0+up)/kotlin.math.ln(101.0)*100.0).coerceIn(0.0,100.0)
   val hasSpeed=down>0&&up>0
   val score=if(hasSpeed)(latencyScore*0.32)+(jitterScore*0.14)+(stability*0.24)+(((downScore+upScore)/2.0)*0.30) else (latencyScore*0.45)+(jitterScore*0.20)+(stability*0.35)
   item.put("qualityScore",score).put("qualityMeasured",true)
   ranked.add(Triple(item.optString("country",key.substringAfter("|")),score,item))
  }
  ranked.sortByDescending{it.second}
  val list=org.json.JSONArray()
  ranked.forEachIndexed{index,entry->
   entry.third.put("qualityRank",index+1)
   list.put(org.json.JSONObject().put("country",entry.first).put("score",entry.second)
    .put("latencyAverageMs",entry.third.opt("latencyAverageMs"))
    .put("latencyJitterMs",entry.third.opt("latencyJitterMs"))
    .put("probeSuccessPercent",entry.third.optInt("probeSuccessPercent",0)))
  }
  val rankings=try{org.json.JSONObject(prefs.getString("externalVpnCountryRanking","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  rankings.put(pkg,list)
  prefs.edit().putString("externalVpnCountryPreflightResults",results.toString())
   .putString("externalVpnCountryRanking",rankings.toString()).apply()
 }
 private fun finishExternalVpnProfileTest(){
  if(!aiVpnProfileTestMode)return
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  if(aiVpnTestPackage.isNotBlank())refreshExternalVpnCountryRanking(aiVpnTestPackage)
  val passed=isExternalVpnConnected() && hasValidatedInternet()
  ClickNoorDiagnostics.log(this,"vpn_test","route_test_finished","passed=$passed; vpnConnected=${isExternalVpnConnected()}; internetValidated=${hasValidatedInternet()}; speedInspection=$aiVpnSpeedInspectionMode")
  ClickNoorDiagnostics.log(this,"vpn_test","route_test_finished","passed=$passed; vpnConnected=${isExternalVpnConnected()}; internetValidated=${hasValidatedInternet()}; speedMeasurement=none")
  val tested=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  if(aiVpnTestPackage.isNotBlank())tested.put(aiVpnTestPackage,passed)
  val results=try{org.json.JSONObject(prefs.getString("externalVpnPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  if(aiVpnTestPackage.isNotBlank())results.put(aiVpnTestPackage,org.json.JSONObject()
   .put("passed",passed).put("vpnConnected",isExternalVpnConnected())
   .put("internetValidated",hasValidatedInternet()).put("checkedAt",System.currentTimeMillis())
   .put("countries",prefs.getString("externalVpnCountries","").orEmpty())
   .put("measurement",if(aiVpnSpeedInspectionMode)"VPN + validated internet + country/server speed inspection" else "VPN + validated internet only; no speed measurement in route test"))
  prefs.edit().putString("externalVpnTestedProfiles",tested.toString())
   .putString("externalVpnPreflightResults",results.toString())
   .putBoolean("externalVpnTestPending",false).putBoolean("externalVpnTestPassed",passed).apply()
  android.widget.Toast.makeText(this,
   if(passed)"نجح اختبار المسار الكامل وظهر اتصال VPN وإنترنت؛ أصبح التطبيق مؤهلًا للتدوير."
   else "انتهى المسار لكن اتصال VPN أو الإنترنت غير ظاهر؛ لن يُستخدم التطبيق في التدوير.",
   android.widget.Toast.LENGTH_LONG).show()
  aiVpnProfileTestMode=false
  aiVpnSpeedInspectionMode=false
  aiVpnTestPackage=""
  aiVpnTestCountry=""
  scheduleNextExternalVpnPreflight()
 }
 private fun scheduleNextExternalVpnPreflight(){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val queue=try{org.json.JSONArray(prefs.getString("externalVpnPreflightQueue","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  if(queue.length()==0)return
  val nextIndex=prefs.getInt("externalVpnPreflightIndex",0)+1
  if(nextIndex>=queue.length()){
   prefs.edit().remove("externalVpnPreflightQueue").remove("externalVpnPreflightIndex").apply()
   val results=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   var passed=0
   for(i in 0 until queue.length())if(results.optBoolean(queue.optString(i),false))passed++
   val failed=queue.length()-passed
   val countryResults=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   var countryPassed=0
   var countryFailed=0
   val countryKeys=countryResults.keys()
   while(countryKeys.hasNext()){
    val key=countryKeys.next()
    if(queue.toString().contains(key.substringBeforeLast("|"))){
     if(countryResults.optJSONObject(key)?.optBoolean("passed",false)==true)countryPassed++ else countryFailed++
    }
   }
   android.widget.Toast.makeText(this,"انتهى الفحص المسبق: التطبيقات نجحت $passed وفشلت $failed. مقاطع الدول والسيرفرات: نجح $countryPassed وفشل $countryFailed. تم قياس السرعة ومقارنتها بسرعة الإنترنت الأصلي.",android.widget.Toast.LENGTH_LONG).show()
   return
  }
  val pkg=queue.optString(nextIndex)
  prefs.edit().putInt("externalVpnPreflightIndex",nextIndex).apply()
  val assignments=try{org.json.JSONObject(prefs.getString("externalVpnPathAssignments","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val routeName=assignments.optString(pkg,"")
  if(routeName.isNotBlank())prefs.edit().putString("activeReferenceRouteName",routeName).apply()
  val paths=try{org.json.JSONObject(getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE).getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val route=paths.optJSONArray(routeName)
  if(pkg.isBlank() || route==null || route.length()==0){
   val tested=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   if(pkg.isNotBlank())tested.put(pkg,false)
   prefs.edit().putString("externalVpnTestedProfiles",tested.toString()).apply()
   h.postDelayed({scheduleNextExternalVpnPreflight()},400L)
   return
  }
  h.postDelayed({
   try{
    val launch=packageManager.getLaunchIntentForPackage(pkg)?:throw IllegalStateException("VPN app unavailable")
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(launch)
    h.postDelayed({
     sendBroadcast(Intent(AI_EXECUTE).setPackage(packageName)
      .putExtra("steps",route.toString()).putExtra("cycles",1).putExtra("startIndex",0)
      .putExtra("vpnProfileTest",true).putExtra("vpnTestPackage",pkg)
      .putExtra("vpnTestCountry","").putExtra("vpnTestNextApp",true).putExtra("vpnSpeedInspection",true))
    },2200L)
   }catch(_:Exception){
    val tested=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    tested.put(pkg,false)
    prefs.edit().putString("externalVpnTestedProfiles",tested.toString()).apply()
    h.postDelayed({scheduleNextExternalVpnPreflight()},500L)
   }
  },1500L)
 }

 private var diagnosticRouteStartedAt = 0L
 private var diagnosticRouteFeature = "route_playback"
 private fun currentRouteDiagnosticMode():String=when{aiVpnQuickRouteTestMode->"quick_test";aiVpnSpeedInspectionMode->"instant_check";aiVpnProfileTestMode->"vpn_profile_test";else->"normal_route"}

 private fun executeAiPlan(raw:String,repeatCount:Int,startIndex:Int=0,startCycle:Int=1,preserveActiveRouteSnapshot:Boolean=false){
  getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
   .putBoolean("vpnDnsSuppressedUntilNextExternalCycle",false)
   .putBoolean("vpnDnsCyclePreflightReady",false).apply()
  diagnosticRouteFeature = if(aiVpnProfileTestMode || aiVpnQuickRouteTestMode || aiVpnSpeedInspectionMode) "vpn_test" else "route_playback"
  diagnosticRouteStartedAt = ClickNoorDiagnostics.operationStarted(this, diagnosticRouteFeature, "executeAiPlan")
  ClickNoorDiagnostics.log(this,"route","run_started","repeatCount=$repeatCount; startIndex=$startIndex; startCycle=$startCycle; rawLength=${raw.length}")
  aiRunGeneratedNames.clear()
  try{
   ClickNoorDiagnostics.log(this,"vpn_test","mode_selected","profileTest=$aiVpnProfileTestMode; quickTest=$aiVpnQuickRouteTestMode; speedInspection=$aiVpnSpeedInspectionMode")
   val originalSteps=sanitizeVpnRouteForStorage(org.json.JSONArray(raw))
   aiRunEditableRouteSnapshot=org.json.JSONArray(originalSteps.toString())
   aiRunEditableRouteName=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()
   val detectedSource=org.json.JSONArray(originalSteps.toString())
   // Profile-wide VPN tests must use the same country/server detection pipeline
   // as normal external-VPN route rotation. Otherwise an unmarked recorded
   // country tap remains an ordinary tap and never enters vertical country search.
   autoMarkVpnCountrySegments(detectedSource)
   autoMarkVpnOpenSteps(detectedSource)
   autoMarkVpnChangeOpenControls(detectedSource)
   val expandedNavigation=expandVpnServerNavigationSteps(detectedSource)
   // Quick, instant speed-inspection, and full profile tests share per-country/server
   // boundaries. Instant Check must verify the first selected country before advancing.
   val baseSteps=positionVpnOpenChecksAfterSelections(expandedNavigation)
   if(aiVpnProfileTestMode || aiVpnSpeedInspectionMode || aiVpnQuickRouteTestMode){
    var country=""
    for(i in 0 until baseSteps.length()){
     val st=baseSteps.optJSONObject(i)?:continue
     if(st.optString("vpnCountryBoundary")=="start")country=st.optString("vpnCountryName").trim()
     if(st.optBoolean("vpnServerSelectStep",false)){
      // Prefer the country explicitly assigned to this server over the last country boundary.
      val assignedCountry=st.optString("vpnServerCountryName").trim()
      if(assignedCountry.isNotBlank())country=assignedCountry
      val server=listOf("vpnServerName","targetLabel","text","contentDescription","label").map{st.optString(it).trim()}.firstOrNull{it.isNotBlank()}?:("سيرفر "+(i+1))
      var trigger=i
      for(j in i+1 until baseSteps.length()){val n=baseSteps.optJSONObject(j)?:continue
       if(n.optBoolean("vpnServerSelectStep",false)||n.optBoolean("vpnCountrySelectStep",false))break
       if(n.optBoolean("vpnOpenStep",false)){trigger=j;break}}
      val t=baseSteps.optJSONObject(trigger)?:continue
      t.put("_vpnTestUnitBoundary",true).put("_vpnTestUnitName",if(country.isBlank())server else "$country / $server")
       .put("_vpnTestUnitCountry",country)
       .put("_vpnTestUnitKey","$aiVpnTestPackage|$country|server:$i");baseSteps.put(trigger,t)
     }
    }
    for(i in 0 until baseSteps.length()){val e=baseSteps.optJSONObject(i)?:continue
     if(e.optString("vpnCountryBoundary")=="end"){val cn=e.optString("vpnCountryName").trim()
      val st=(0 until i).lastOrNull{j->val x=baseSteps.optJSONObject(j);x?.optString("vpnCountryBoundary")=="start"&&x.optString("vpnCountryName")==cn}?:0
      if(!(st..i).any{j->baseSteps.optJSONObject(j)?.optBoolean("vpnServerSelectStep",false)==true}){
      val openCheck=(st+1 until i).firstOrNull{j->baseSteps.optJSONObject(j)?.let{it.optBoolean("vpnOpenStep",false)&&it.optString("_vpnOpenCheckAfterType")=="country"}==true}
      val boundary=if(openCheck!=null)baseSteps.optJSONObject(openCheck)?:e else e
      boundary.put("_vpnTestUnitBoundary",true).put("_vpnTestUnitName",cn).put("_vpnTestUnitKey","$aiVpnTestPackage|$cn|country-only")
      baseSteps.put(if(openCheck!=null)openCheck else i,boundary)
     }
     }}
   }
   if(baseSteps.length()==0){android.widget.Toast.makeText(this,"لم يتم العثور على خطوات قابلة للتنفيذ",android.widget.Toast.LENGTH_SHORT).show();return}
   val learningPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val originalActiveRoute=learningPrefs.getString("activeSavedPath","").orEmpty()
   val referenceRoute=if(aiVpnProfileTestMode){
    learningPrefs.getString("activeReferenceRouteName","").orEmpty()
     .ifBlank{learningPrefs.getString("externalVpnTestPath","").orEmpty()}
     .ifBlank{originalActiveRoute}
   }else originalActiveRoute
   learningPrefs.edit().putString("activeReferenceRouteName",referenceRoute).apply()
   aiVpnBaseRouteSteps=org.json.JSONArray(baseSteps.toString())
   aiVpnCountryCheckKeys.clear()
   // Keep previous VPN quality records. A new completed scan replaces only its own unit keys.
   aiVpnBaseStartIndex=startIndex.coerceIn(0,baseSteps.length())
   var selectedVpn:Triple<org.json.JSONArray,String,Int>?=null
   if(!aiVpnProfileTestMode && !aiVpnQuickRouteTestMode) selectedVpn=prepareNextExternalVpnCycle(baseSteps,-1,aiVpnBaseStartIndex)
   val steps=if(selectedVpn!=null)composeExternalVpnAndNormalRoute(selectedVpn!!.first,baseSteps)else baseSteps
   // Runtime counters must never leak between route cycles or saved executions.
   resetAiStepRepeatRuntime(steps,startIndex.coerceIn(0,steps.length()-1))
   aiVpnProfileIndex=selectedVpn?.third?:-1
   if(selectedVpn!=null){
    // Fail closed for every run assigned to an external VPN profile.
    learningPrefs.edit().putBoolean("vpnFailClosedEnabled",true)
     .putBoolean("protectionAndAdBlockEnabled",true).apply()
   }
   // Playback can use a temporary one-step or expanded array. Do not let it replace
   // the full editable route or change the active saved-path identity.
   if(!preserveActiveRouteSnapshot){
    learningPrefs.edit().putString("steps",originalSteps.toString()).putInt("stepCount",originalSteps.length()).apply()
    if(learningPrefs.getString("activeSavedPath","").orEmpty().isBlank()){
     val libraryPrefs=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
     val savedPaths=try{org.json.JSONObject(libraryPrefs.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
     val keys=savedPaths.keys()
     while(keys.hasNext()){
      val name=keys.next()
      if(savedPaths.optJSONArray(name)?.toString()==steps.toString()){
       learningPrefs.edit().putString("activeSavedPath",name).apply()
       break
      }
     }
    }
   }
   aiPlanStartIndex=startIndex.coerceIn(0,steps.length()-1)
    aiReferenceRestartUsed=false
   aiVpnExternalTunnelVerified=false
   aiVpnOpenObservedPackage=""; aiVpnOpenEntryGeneration=0L; aiVpnOpenExecutedEntries.clear(); aiVpnOpenPendingStepIndex=-1; aiVpnOpenPendingPackage=""; aiVpnOpenPendingGeneration=0L
   aiRouteScreenObservations=org.json.JSONArray()
   hideFloatingMenuAfterRun()
   aiLearningMode=false;getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("learning_active",false).putInt("currentStepNumber",aiPlanStartIndex+1).remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").remove("lastFailedStepIndex").remove("lastFailedReason").apply();aiPlanCycles=if(hasActivePaidSubscription())repeatCount.coerceIn(1,100000) else 1;aiPlanCyclesDone=if(hasActivePaidSubscription())(startCycle.coerceIn(1,aiPlanCycles)-1) else 0;aiPlanFreshRun=(aiPlanStartIndex==0 && startCycle<=1 && !aiVpnProfileTestMode && !aiVpnQuickRouteTestMode);aiPlanFailedCycles.clear();aiCycleFailureKey="";aiCycleRetryAttempts.clear();aiCycleFirstFailureDetails.clear();aiFallbackRestartedCycles.clear();getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putInt("interruptedRunCyclesDone",aiPlanCyclesDone).putInt("interruptedRunCycles",aiPlanCycles).putInt("interruptedRunStartIndex",aiPlanStartIndex).putString("interruptedRunSteps",steps.toString()).putBoolean("interruptedRunPending",true).apply();aiMovedButtonAlerts.clear();aiRecentsStepPending=false;releaseInternetWaitScreen();aiPlanRunning=true;startAiCapacityMonitor();startAiRouteForeground();beginAiRunTracking();aiWaitingForInternet=false;aiInternetAppInPath=false;aiPlanPauseRequested=false;aiPlanPaused=false;aiPausedAtIndex=aiPlanStartIndex;aiPlanStartedAtMs=android.os.SystemClock.elapsedRealtime();aiActiveSteps=steps
   aiCurrentStepIndex=aiPlanStartIndex;aiSkipThroughIndex=-1;aiLastStepStartedAt=0L;aiStepTimingKey="";aiStepStartedAtMs=0L;aiPreDelayAppliedKey=""
   aiEstimateAdaptiveMs=aiAdaptiveDelayMs.coerceIn(220L,2200L)
   aiEstimateUiMs=if(aiLastUiLatencyMs>0L)aiLastUiLatencyMs.coerceIn(180L,5000L) else aiEstimateAdaptiveMs
   startAiPlanCountdown(steps,(aiPlanCycles-aiPlanCyclesDone).coerceAtLeast(1))
   statusLabel?.text=if(aiVpnQuickRouteTestMode)"اختبار مسار VPN السريع: تنفيذ كل خطوات المسار والتحقق من ترتيبها دون فحص إنترنت أو IP أو سرعة" else if(selectedVpn!=null)"بدء المسار بعد تجهيز VPN: "+selectedVpn!!.second else "بدء تشغيل المسار"
   val beginRouteExecution={
    if(aiPlanRunning){
     if(selectedVpn!=null){
      aiPlanStartIndex=0;aiCurrentStepIndex=0
      launchExternalVpnProfile(selectedVpn!!.second,steps)
     }else if(aiVpnQuickRouteTestMode||aiVpnProfileTestMode){
      // Test-mode routes intentionally bypass normal repeat-based VPN rotation,
      // but they must still launch the selected external VPN app after the
      // protection preflight. Otherwise the saved route starts against the
      // ClickNoor screen and never enters the VPN app.
      val testPackage=aiVpnTestPackage.ifBlank{
       learningPrefs.getString("externalVpnTestPackage","").orEmpty()
      }
      if(testPackage.isNotBlank()){
       aiPlanStartIndex=0;aiCurrentStepIndex=0
       launchExternalVpnProfile(testPackage,steps)
      }else{
       aiPlanPaused=true;aiPausedAtIndex=0
       statusLabel?.text="تعذر فتح تطبيق VPN: لم يتم تحديد التطبيق المطلوب للاختبار"
      }
     }else runAiStep(steps,aiPlanStartIndex)
    }
   }
   if(aiVpnQuickRouteTestMode){
    val quickTestPackage=learningPrefs.getString("externalVpnTestPackage","").orEmpty()
    val quickAdBlockPolicies=try{org.json.JSONObject(learningPrefs.getString("externalVpnAdBlockByPackage","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val quickAdBlockEnabled=quickAdBlockPolicies.optBoolean(quickTestPackage,true)
    // Always perform the initial blocker cycle; this preference only affects VPN-app navigation.
     if(!quickAdBlockEnabled && !aiVpnQuickRouteTestMode){
     // Respect per-app opt-out: if DNS protection was left running from a
     // previous app/session, stop only ClickNoor's own VPN before launching
     // this external VPN app. Do not wait for Android's global VPN state,
     // because the external VPN may legitimately be connected.
     learningPrefs.edit()
      .putBoolean("clickNoorDnsVpnEnabled",false)
      .putBoolean("vpnSwitchAdProtectionActive",false).commit()
     val optOutPrefs=learningPrefs
     val continueWithoutBlocker={
      if(aiPlanRunning){
       statusLabel?.text="الحجب غير مفعل لهذا التطبيق — متابعة المسار مباشرة"
       beginRouteExecution()
      }
     }
     if(optOutPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
      try{
       val stop=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java)
        .setAction(ClickNoorDnsVpnService.ACTION_STOP)
       if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(stop) else startService(stop)
       val stopDeadline=android.os.SystemClock.elapsedRealtime()+5000L
       val waitStop=object:Runnable{
        override fun run(){
         if(!aiPlanRunning)return
         if(!optOutPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
          continueWithoutBlocker()
         }else if(android.os.SystemClock.elapsedRealtime()>=stopDeadline){
          aiPlanPaused=true;aiPausedAtIndex=0
          statusLabel?.text="تعذر إيقاف حجب ClickNoor السابق — لم يتم فتح تطبيق VPN"
         }else h.postDelayed(this,100L)
        }
       }
       h.post(waitStop)
      }catch(e:Exception){
       android.util.Log.e("ClickNoor","Unable to stop DNS protection for opted-out VPN app",e)
       aiPlanPaused=true;aiPausedAtIndex=0
       statusLabel?.text="تعذر إيقاف الحجب السابق — لم يتم فتح تطبيق VPN"
      }
     }else continueWithoutBlocker()
    }else{
    // Quick test is the same route engine as full VPN inspection, except all
    // speed checks are omitted. Cycle DNS protection once at entry to evict
    // any already-connected external VPN, then restore it for ad-free app
    // navigation. The shared Open-step handoff stops it immediately before
    // the external VPN connection is initiated.
    statusLabel?.text="تشغيل الحجب ثم فصله لتصفير أي VPN قديم..."
    val quickPrefs=learningPrefs
    var quickDeadline=android.os.SystemClock.elapsedRealtime()+15000L
    var quickProtectionStage=0
    var quickLastStartAt=0L
    var quickStartAttempts=0
    val failQuickProtection={reason:String,error:Exception? ->
     if(error!=null)android.util.Log.e("ClickNoor","Quick VPN protection handoff failed: "+reason,error)
     aiPlanPaused=true;aiPausedAtIndex=0
     statusLabel?.text=reason+" — الاختبار متوقف بأمان"
    }
    val quickProtectionFlow=object:Runnable{
     override fun run(){
      if(!aiPlanRunning)return
      val running=quickPrefs.getBoolean("clickNoorDnsVpnRunning",false)
      val externalOrAnyVpn=isAndroidVpnTransportActive()
      when(quickProtectionStage){
       0->{
        if(!running && quickStartAttempts==0){
         try{
          if(android.net.VpnService.prepare(this@ClickAccessibilityService)!=null){
           failQuickProtection("إذن VPN الخاص بحجب ClickNoor غير مفعّل من Android؛ افتح التطبيق ووافق على طلب اتصال VPN",null)
           return
          }
          quickStartAttempts=1
          quickPrefs.edit().remove("clickNoorDnsVpnLastError").putBoolean("clickNoorDnsVpnEnabled",true)
           .putBoolean("vpnSwitchAdProtectionActive",true).commit()
          val start=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
          if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
          quickPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true).putBoolean("vpnSwitchAdProtectionActive",true).commit()
          statusLabel?.text="تم إرسال طلب تشغيل الحجب مرة واحدة — انتظار تأكيد إنشاء نفق VPN..."
         }catch(e:Exception){failQuickProtection("تعذر إرسال طلب تشغيل الحجب الأولي لفصل VPN قديم",e);return}
        }
        if(quickPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
         quickProtectionStage=1
         quickDeadline=android.os.SystemClock.elapsedRealtime()+15000L
         quickPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",false).putBoolean("vpnSwitchAdProtectionActive",false).commit()
         try{startService(Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))}
         catch(e:Exception){failQuickProtection("تعذر فصل الحجب الأولي",e);return}
         statusLabel?.text="تم تشغيل الحجب — فصله الآن لإزالة أي VPN خارجي سابق..."
        }else{
         val startError=quickPrefs.getString("clickNoorDnsVpnLastError","").orEmpty()
         if(startError.isNotBlank()){
          failQuickProtection("فشل إنشاء نفق الحجب الأولي: $startError",null)
          return
         }
         if(android.os.SystemClock.elapsedRealtime()>=quickDeadline){
          failQuickProtection("لم يصل تأكيد إنشاء نفق الحجب الأولي خلال 15 ثانية؛ لم تُكرر أوامر التشغيل",null)
          return
         }
        }
       }
       1->{
        if(!running&&!externalOrAnyVpn){
         quickProtectionStage=2
         try{
          val start=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
          if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
          quickPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true).putBoolean("vpnSwitchAdProtectionActive",true).commit()
          statusLabel?.text="تم فصل VPN السابق — إعادة تشغيل الحجب لحماية تطبيق VPN من الإعلانات..."
         }catch(e:Exception){failQuickProtection("تعذر إعادة تشغيل الحجب قبل دخول تطبيق VPN",e);return}
        }else if(android.os.SystemClock.elapsedRealtime()>=quickDeadline){failQuickProtection("لم يتم تأكيد فصل VPN السابق بعد إيقاف الحجب",null);return}
       }
       2->{
        if(running){
         quickPrefs.edit().putBoolean("vpnExternalConnectPending",false).commit()
         if(quickAdBlockEnabled){
          statusLabel?.text="الحجب يعمل — بدء الاختبار السريع دون قياس سرعة"
          beginRouteExecution()
         }else{
          statusLabel?.text="اكتملت دورة تشغيل/فصل/تشغيل الحجب — إيقافه حسب إعداد هذا التطبيق قبل التنقل"
          if(!stopDnsFilterBeforeExternalVpn{if(aiPlanRunning)beginRouteExecution()})beginRouteExecution()
         }
         return
        }else if(android.os.SystemClock.elapsedRealtime()>=quickDeadline){failQuickProtection("لم يتأكد تشغيل الحجب مجددًا قبل دخول تطبيق VPN",null);return}
       }
      }
      h.postDelayed(this,250L)
     }
    }
    h.post(quickProtectionFlow)
    }
   }else if(aiVpnProfileTestMode){
    statusLabel?.text="فحص VPN الكامل: تجهيز اتصال الإنترنت الأصلي والتحقق منه قبل اختبار الدول والسيرفرات..."
    val vpnPrefs=learningPrefs
    val vpnTestPackage=vpnPrefs.getString("externalVpnTestPackage","").orEmpty()
    val vpnAdBlockPolicies=try{org.json.JSONObject(vpnPrefs.getString("externalVpnAdBlockByPackage","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val enableAdBlockForThisApp=vpnAdBlockPolicies.optBoolean(vpnTestPackage,true)
    if(!enableAdBlockForThisApp && !aiVpnProfileTestMode){
     // Respect per-app opt-out: if DNS protection was left running from a
     // previous app/session, stop only ClickNoor's own VPN before launching
     // this external VPN app. Do not wait for Android's global VPN state,
     // because the external VPN may legitimately be connected.
     vpnPrefs.edit()
      .putBoolean("clickNoorDnsVpnEnabled",false)
      .putBoolean("vpnSwitchAdProtectionActive",false).commit()
     val optOutPrefs=vpnPrefs
     val continueWithoutBlocker={
      if(aiPlanRunning){
       statusLabel?.text="الحجب غير مفعل لهذا التطبيق — متابعة المسار مباشرة"
       beginRouteExecution()
      }
     }
     if(optOutPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
      try{
       val stop=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java)
        .setAction(ClickNoorDnsVpnService.ACTION_STOP)
       if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(stop) else startService(stop)
       val stopDeadline=android.os.SystemClock.elapsedRealtime()+5000L
       val waitStop=object:Runnable{
        override fun run(){
         if(!aiPlanRunning)return
         if(!optOutPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
          continueWithoutBlocker()
         }else if(android.os.SystemClock.elapsedRealtime()>=stopDeadline){
          aiPlanPaused=true;aiPausedAtIndex=0
          statusLabel?.text="تعذر إيقاف حجب ClickNoor السابق — لم يتم فتح تطبيق VPN"
         }else h.postDelayed(this,100L)
        }
       }
       h.post(waitStop)
      }catch(e:Exception){
       android.util.Log.e("ClickNoor","Unable to stop DNS protection for opted-out VPN app",e)
       aiPlanPaused=true;aiPausedAtIndex=0
       statusLabel?.text="تعذر إيقاف الحجب السابق — لم يتم فتح تطبيق VPN"
      }
     }else continueWithoutBlocker()
    }else{
    val pausePreflight={ message:String ->
     aiPlanPaused=true;aiPausedAtIndex=0
     statusLabel?.text=message
    }
    val restoreProtectionIfSelected={ reason:String ->
     if(aiPlanRunning){
      if(!enableAdBlockForThisApp){
       vpnPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",false)
        .putBoolean("vpnSwitchAdProtectionActive",false).commit()
       try{startService(Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))}
       catch(e:Exception){android.util.Log.w("ClickNoor","Unable to stop DNS blocker after VPN preflight failure",e)}
       ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_protection","dns_left_off_for_app_policy",reason)
       pausePreflight(reason+" — الحجب متروك متوقفًا حسب اختيارك")
      }else{
       try{
        val restore=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
        if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(restore) else startService(restore)
        vpnPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true)
         .putBoolean("vpnSwitchAdProtectionActive",true).commit()
        val deadline=android.os.SystemClock.elapsedRealtime()+10000L
        val waitRestore=object:Runnable{
         override fun run(){
          if(!aiPlanRunning)return
          if(vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
           pausePreflight(reason+" — تم تأكيد إعادة تشغيل الحجب، والفحص متوقف")
          }else if(android.os.SystemClock.elapsedRealtime()>=deadline){
           pausePreflight(reason+" — لم يتأكد تشغيل الحجب، والفحص متوقف")
          }else h.postDelayed(this,250L)
         }
        }
        h.post(waitRestore)
       }catch(e:Exception){
        android.util.Log.e("ClickNoor","Unable to restore selected DNS protection",e)
        pausePreflight(reason+" — تعذر تشغيل الحجب، والفحص متوقف")
       }
      }
     }
    }
    val restartBlockerAndRunRoute={
     try{
      val restore=Intent(this@ClickAccessibilityService,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
      if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(restore) else startService(restore)
      vpnPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true).putBoolean("vpnSwitchAdProtectionActive",true).commit()
      statusLabel?.text="إعادة تشغيل الحجب بعد دورة التهيئة/قياس الإنترنت الأصلي..."
      val restoreDeadline=android.os.SystemClock.elapsedRealtime()+10000L
      val waitRestore=object:Runnable{
       override fun run(){
        if(!aiPlanRunning)return
        if(vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
         if(enableAdBlockForThisApp){
          vpnPrefs.edit().putBoolean("vpnDnsCyclePreflightReady",true).commit()
          statusLabel?.text="تم تأكيد تشغيل الحجب — بدء خطوات تطبيق VPN"
          beginRouteExecution()
         }else{
          statusLabel?.text="تمت إعادة تشغيل الحجب — إيقافه الآن حسب إعداد هذا التطبيق قبل التنقل"
          if(!stopDnsFilterBeforeExternalVpn{if(aiPlanRunning)beginRouteExecution()})beginRouteExecution()
         }
        }else if(android.os.SystemClock.elapsedRealtime()>=restoreDeadline){
         pausePreflight("لم يتأكد تشغيل الحجب بعد دورة التهيئة؛ الفحص متوقف")
        }else h.postDelayed(this,250L)
       }
      }
      h.post(waitRestore)
     }catch(e:Exception){
      android.util.Log.e("ClickNoor","Unable to restore DNS blocker after preflight",e)
      pausePreflight("تعذر إعادة تشغيل الحجب بعد دورة التهيئة؛ الفحص متوقف")
     }
    }
val measureAndRestore={
     h.postDelayed({
      if(!aiPlanRunning)return@postDelayed
      // Stop through the service command so stopTunnel() closes the TUN
      // immediately; stopService() alone is asynchronous and gave a false VPN state.
      vpnPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",false)
       .putBoolean("vpnSwitchAdProtectionActive",false).commit()
      try{
       startService(Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))
      }catch(e:Exception){
       android.util.Log.e("ClickNoor","Unable to stop DNS filter for physical speed test",e)
       restoreProtectionIfSelected("تعذر إيقاف الحجب قبل قياس السرعة")
       return@postDelayed
      }
      statusLabel?.text="إيقاف الحجب فعليًا — انتظار فصل نفق VPN وظهور شبكة الهاتف/Wi-Fi الأصلية..."
      val deadline=android.os.SystemClock.elapsedRealtime()+15000L
      val waitForPhysical=object:Runnable{
       override fun run(){
        if(!aiPlanRunning)return
        val filterStillRunning=vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)
        val vpnStillActive=isAndroidVpnTransportActive()
        val physicalReady=isValidatedPhysicalDefaultNetwork()
        if(!filterStillRunning&&!vpnStillActive&&physicalReady){
         if(!aiVpnSpeedInspectionMode){
          ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_test","physical_speed_skipped","full route test: connection validation only")
          statusLabel?.text="تم تأكيد فصل VPN وظهور الإنترنت الأصلي — الاختبار لا يقيس السرعة؛ إعادة تشغيل الحجب..."
          restartBlockerAndRunRoute()
          return
         }
         statusLabel?.text="تم تأكيد فصل VPN وظهور الإنترنت الأصلي — قياس السرعة الآن..."
         Thread{
          val token=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("token","").orEmpty()
          val baseline=measurePhysicalNetworkBaseline(token,fast=false)
          ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_speed","physical_baseline_measured","status=${baseline.optString("speedStatus")}; downloadMbps=${baseline.optDouble("downloadMbps",-1.0)}; uploadMbps=${baseline.optDouble("uploadMbps",-1.0)}")
          val baselineTrusted=baseline.optString("speedStatus")=="complete" &&
           baseline.optDouble("downloadMbps",-1.0)>0.0 &&
           baseline.optDouble("uploadMbps",-1.0)>0.0 &&
           baseline.optString("baselineNetworkType") in setOf("wifi","cellular")
          h.post{
           if(!aiPlanRunning)return@post
           if(!baselineTrusted){
            restoreProtectionIfSelected("قياس السرعة الأصلية غير موثوق أو غير مكتمل؛ تم إلغاء النتيجة")
            return@post
           }
           baseline.put("capturedBeforeVpnServerTests",true).put("capturedAt",System.currentTimeMillis())
           vpnPrefs.edit().putString("externalVpnPreflightPhysicalBaseline",baseline.toString())
            .putLong("externalVpnPreflightPhysicalBaselineAt",System.currentTimeMillis()).apply()
           restartBlockerAndRunRoute()
          }
         }.start()
         return
        }
        if(android.os.SystemClock.elapsedRealtime()>=deadline){
         restoreProtectionIfSelected("لم يتم تأكيد فصل VPN أو جاهزية الإنترنت الأصلي خلال المهلة؛ تم إلغاء قياس السرعة")
         return
        }
        h.postDelayed(this,250L)
       }
      }
      h.post(waitForPhysical)
     },300L)
    }
    // Match the permission guard already used by the quick test. A different VPN
    // app can revoke ClickNoor's grant, making Builder.establish() return null.
    if(android.net.VpnService.prepare(this@ClickAccessibilityService)!=null){
     ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_test","dns_vpn_consent_required",
      "full inspection: Android VPN consent is not currently granted to ClickNoor")
     pausePreflight("إذن VPN الخاص بحجب ClickNoor يحتاج إعادة تفعيل. افتح الحجب المدمج ووافق على طلب Android، ثم أعد الفحص الفوري.")
     return
    }
    ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_test","dns_vpn_consent_verified","full inspection")
    try{
     val start=Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
     if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
     vpnPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true)
      .putBoolean("vpnSwitchAdProtectionActive",true).commit()
     statusLabel?.text="تشغيل الحجب مؤقتًا لفصل أي VPN خارجي — انتظار تأكيد نفق Android..."
     val startDeadline=android.os.SystemClock.elapsedRealtime()+10000L
     val waitProtection=object:Runnable{
      override fun run(){
       if(!aiPlanRunning)return
       if(vpnPrefs.getBoolean("clickNoorDnsVpnRunning",false)){
        measureAndRestore()
       }else{
        val startError=vpnPrefs.getString("clickNoorDnsVpnLastError","").orEmpty()
        if(startError.isNotBlank()){
         ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_test","dns_preflight_start_failed","error=$startError")
         pausePreflight("فشل إنشاء نفق الحجب: $startError — أُلغي فحص السرعة دون بدء اختبار السيرفرات")
        }else if(android.os.SystemClock.elapsedRealtime()>=startDeadline){
         pausePreflight("لم تبدأ خدمة الحجب من Android خلال المهلة؛ أُلغي فحص السرعة")
        }else h.postDelayed(this,250L)
       }
      }
     }
     h.post(waitProtection)
    }catch(e:Exception){
     android.util.Log.e("ClickNoor","Unable to start DNS protection before physical speed test",e)
     pausePreflight("تعذر تشغيل الحجب مؤقتًا لفصل VPN الخارجي؛ أُلغي قياس السرعة")
    }
    }
   }else if(!preserveActiveRouteSnapshot && !aiVpnProfileTestMode && !aiVpnQuickRouteTestMode)rotateGalleryImageThen{beginRouteExecution()}
   else beginRouteExecution()
  }catch(_:Exception){
   aiPlanRunning=false
   stopAiRouteForeground()
   stopAiStepTouchGuard()
   android.widget.Toast.makeText(this,"تعذر قراءة خطة الذكاء الاصطناعي",android.widget.Toast.LENGTH_SHORT).show()
  }
 }
 private var aiRouteForegroundActive=false
 private fun startAiRouteForeground(){
  if(aiRouteForegroundActive)return
  try{
   val channelId="clicknoor_route_running"
   if(android.os.Build.VERSION.SDK_INT>=26){
    val manager=getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
    manager.createNotificationChannel(android.app.NotificationChannel(channelId,"تشغيل المسار في الخلفية",android.app.NotificationManager.IMPORTANCE_LOW))
   }
   val notification=android.app.Notification.Builder(this,channelId)
    .setSmallIcon(android.R.drawable.stat_notify_sync)
    .setContentTitle("ClickNoor AI يعمل")
    .setContentText("المسار يعمل في الخلفية — استخدم القائمة العائمة للإيقاف")
    .setOngoing(true)
    .setCategory(android.app.Notification.CATEGORY_SERVICE)
    .build()
   if(android.os.Build.VERSION.SDK_INT>=34){
    startForeground(9101,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
   }else{
    startForeground(9101,notification)
   }
   aiRouteForegroundActive=true
  }catch(_:Exception){
   // Keep route execution functional if the device rejects foreground promotion.
   aiRouteForegroundActive=false
  }
 }
 private fun stopAiRouteForeground(){
  if(!aiRouteForegroundActive)return
  try{
   if(android.os.Build.VERSION.SDK_INT>=24)stopForeground(STOP_FOREGROUND_REMOVE)
   else @Suppress("DEPRECATION") stopForeground(true)
  }catch(_:Exception){}
  aiRouteForegroundActive=false
 }
 private fun currentForegroundPackageName():String{
  val root=rootInActiveWindow?:return ""
  return try{root.packageName?.toString().orEmpty()}finally{root.recycle()}
 }
 private fun appAdaptiveDelay(packageName:String):Long{
  if(packageName.isBlank() || packageName==this.packageName)return aiAdaptiveDelayMs.coerceIn(220L,2200L)
  return try{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val learned=org.json.JSONObject(prefs.getString("adaptiveDelayByApp","{}").orEmpty())
   learned.optLong(packageName,aiAdaptiveDelayMs).coerceIn(220L,2200L)
  }catch(_:Exception){aiAdaptiveDelayMs.coerceIn(220L,2200L)}
 }
 private fun saveAppAdaptiveDelay(packageName:String,elapsedMs:Long){
  if(packageName.isBlank() || packageName==this.packageName)return
  try{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val learned=org.json.JSONObject(prefs.getString("adaptiveDelayByApp","{}").orEmpty())
   val old=learned.optLong(packageName,elapsedMs).coerceIn(220L,2200L)
   val updated=(old*0.65+elapsedMs.coerceIn(180L,5000L)*0.35).toLong().coerceIn(220L,2200L)
   learned.put(packageName,updated)
   val keys=learned.keys()
   val names=ArrayList<String>()
   while(keys.hasNext())names.add(keys.next())
   while(names.size>80)learned.remove(names.removeAt(0))
   prefs.edit().putString("adaptiveDelayByApp",learned.toString()).apply()
  }catch(_:Exception){}
 }
 private fun adaptiveExecutionGapMs():Long{
  // Learned per-app response time is the safety baseline; the single user slider is applied later.
  val learned=appAdaptiveDelay(currentForegroundPackageName()).coerceIn(220L,2200L)
  return if(isDeviceUnderPressure()) learned.coerceAtLeast(900L) else learned
 }
 private fun userPlaybackSpeedFactor():Float{
  val percent=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   .getInt("playbackSpeedPercent",100).coerceIn(50,400)
  // The slider is intentionally capped at a moderate 1.6x effective speed.
  return (percent/100f).coerceIn(0.5f,4.0f)
 }
 @Volatile private var aiAdaptiveQualityFactor=1.0f
 @Volatile private var aiAdaptiveSuccessStreak=0
 @Volatile private var aiAdaptiveFailureStreak=0
 private fun measureRuntimeCapacityFactor():Float{
  var factor=1.0f
  if(isDeviceUnderPressure())factor=minOf(factor,0.88f)
  try{
   val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
   val network=cm.activeNetwork
   val caps=if(network!=null)cm.getNetworkCapabilities(network) else null
   if(caps!=null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
    val kbps=caps.linkDownstreamBandwidthKbps
    factor=minOf(factor,when{kbps<=0->0.90f;kbps<256->0.82f;kbps<1000->0.88f;kbps<5000->0.94f;else->1.0f})
   }else if(isInternetDependentForeground()){
    // A required but unvalidated connection is a mild warning, not a reason
    // to freeze the route; the dedicated network-recovery gate handles outages.
    factor=minOf(factor,0.88f)
   }
  }catch(_:Exception){}
  return factor.coerceIn(0.80f,1.0f)
 }
 private fun recordAiAdaptiveResult(success:Boolean){
  if(success){
   aiAdaptiveFailureStreak=0
   aiAdaptiveSuccessStreak=(aiAdaptiveSuccessStreak+1).coerceAtMost(12)
   if(aiAdaptiveSuccessStreak>=3){
    aiAdaptiveQualityFactor=(aiAdaptiveQualityFactor+0.02f).coerceAtMost(1.0f)
    aiAdaptiveSuccessStreak=0
   }
  }else{
   aiAdaptiveSuccessStreak=0
   aiAdaptiveFailureStreak=(aiAdaptiveFailureStreak+1).coerceAtMost(5)
   aiAdaptiveQualityFactor=(aiAdaptiveQualityFactor-0.04f).coerceAtLeast(0.80f)
  }
 }
 private fun startAiCapacityMonitor(){
  aiCapacityMonitorThread?.interrupt()
  aiCapacityMonitorThread=Thread({
   while(aiPlanRunning && !Thread.currentThread().isInterrupted){
    val measured=measureRuntimeCapacityFactor()
    val target=(measured*aiAdaptiveQualityFactor).coerceIn(0.80f,1.0f)
    val current=aiCachedCapacityFactor
    // Gentle hysteresis: slow down in small steps; recover even more gently.
    val next=when{
     target<current->maxOf(target,current-0.04f)
     target>current->minOf(target,current+0.02f)
     else->current
    }
    aiCachedCapacityFactor=next.coerceIn(0.80f,1.0f)
    try{Thread.sleep(1800L)}catch(_:InterruptedException){break}
   }
  },"ClickNoor-CapacityMonitor").apply{isDaemon=true;start()}
 }
 private fun runtimeCapacityFactor():Float{
  return if(aiManualTouchActive || aiWaitingForInternet)1.0f else aiCachedCapacityFactor
 }
 private fun getStepSpeedFactor(step:org.json.JSONObject?):Float{
  // Applies to automatic action cadence only. Explicit user waits and physical
  // press/swipe durations remain exact; loading and network recovery stay protected.
  return (userPlaybackSpeedFactor()*runtimeCapacityFactor()).coerceIn(0.35f,4.0f)
 }
 private fun getAiSpeedFactor():Float{
  // The same master slider accelerates AI text/image/reference inspection too.
  // Device pressure and a slow/unavailable network automatically reduce its pace.
  if(aiManualTouchActive || aiWaitingForInternet)return 1.0f
  return (userPlaybackSpeedFactor()*runtimeCapacityFactor()).coerceIn(0.35f,4.0f)
 }
 private fun estimateAiStepDurationMs(step:org.json.JSONObject):Long{
  val taps=step.optInt("tapCount",1).coerceIn(1,20)
  // Freeze the learned baseline at route start so the displayed total does not
  // jump up and down while the AI keeps learning from individual screens.
  val measuredUi=aiEstimateUiMs.coerceIn(180L,5000L)
  val adaptive=aiEstimateAdaptiveMs.coerceIn(220L,2200L)
  val aiSpeed=getAiSpeedFactor()
  val stepSpeed=getStepSpeedFactor(step)
  val aiWork=(measuredUi/aiSpeed).toLong().coerceAtLeast(80L)
  val actionGap=(adaptive/stepSpeed).toLong().coerceAtLeast(60L)
  val base:Long=when(step.optString("type")){
   "tap"->(taps*(aiWork+(180L/stepSpeed).toLong()))+((taps-1)*actionGap)+step.optLong("longPressMs",0L).coerceIn(0L,60000L)
   "touch"->step.optLong("durationMs",500L).coerceIn(80L,60000L)+aiWork
   "scroll"->step.optInt("amount",1).coerceIn(1,100)*(actionGap+(180L/aiSpeed).toLong())
   "wait"->step.optLong("value",1000L).coerceIn(0L,120000L)
   "launch_app"->(2500L/stepSpeed).toLong()+(300L/aiSpeed).toLong()
   "back","home","recents","notifications","airplane_settings"->(1200L/stepSpeed).toLong()+(200L/aiSpeed).toLong()
   "paste","type"->(900L/stepSpeed).toLong()+aiWork
   "skip_range"->0L
   else->(1200L/stepSpeed).toLong()+aiWork
  }
  return (base+step.optLong("preDelayMs",0L).coerceIn(0L,120000L)).coerceAtMost(7L*24L*60L*60L*1000L)
 }
 private fun estimateAiRangeDurationMs(steps:org.json.JSONArray,from:Int,to:Int,speedFactor:Float,applyActiveSkips:Boolean):Long{
  var total=0L
  for(i in from.coerceAtLeast(0) until to.coerceAtMost(steps.length())){
   if(applyActiveSkips && i>=aiCurrentStepIndex && i<=aiSkipThroughIndex)continue
   val step=steps.optJSONObject(i)?:continue
   if(step.optString("type")=="skip_range")continue
   val persistentSkip=(0 until steps.length()).asSequence()
    .mapNotNull{steps.optJSONObject(it)}
    .filter{it.optString("type")=="skip_range"}
    .any{rule->
     val first=(rule.optInt("skipStartStep",1)-1).coerceAtLeast(0)
     val amount=rule.optInt("skipCount",1).coerceIn(1,100)
     i>=first && i<first+amount
    }
   if(persistentSkip)continue
   total=(total+estimateAiStepDurationMs(step)).coerceAtMost(7L*24L*60L*60L*1000L)
  }
  return total
 }
 private fun estimateAiRemainingDurationMs(steps:org.json.JSONArray):Long{
  if(steps.length()==0)return 0L
  val current=aiCurrentStepIndex.coerceIn(0,steps.length())
  var currentCycle=if(current>=steps.length())700L else estimateAiRangeDurationMs(steps,current,steps.length(),1.0f,true)
  if(current<steps.length() && !aiPlanPaused && !aiPlanPauseRequested){
   val active=steps.optJSONObject(current)
   val timingKey=aiPlanCyclesDone.toString()+":"+current
   if(active!=null && aiStepTimingKey==timingKey && aiStepStartedAtMs>0L){
    val elapsed=(android.os.SystemClock.elapsedRealtime()-aiStepStartedAtMs).coerceAtLeast(0L)
    currentCycle=(currentCycle-elapsed).coerceAtLeast(0L)
   }
  }
  val laterCycles=(aiPlanCycles-aiPlanCyclesDone-1).coerceAtLeast(0)
  val fullCycle=estimateAiRangeDurationMs(steps,aiPlanStartIndex,steps.length(),1.0f,false)
  val calculated=(currentCycle+fullCycle*laterCycles.toLong()).coerceAtMost(7L*24L*60L*60L*1000L)
  // Recalibrate the ETA from actual completed-step throughput.
  val completedInCycle=(current-aiPlanStartIndex).coerceAtLeast(0)
  val completedSteps=aiPlanCyclesDone.coerceAtLeast(0)*(steps.length()-aiPlanStartIndex).coerceAtLeast(0)+completedInCycle
  val estimatedCompleted=fullCycle*aiPlanCyclesDone.coerceAtLeast(0).toLong()+estimateAiRangeDurationMs(steps,aiPlanStartIndex,current,1.0f,false)
  val currentStepElapsed=if(current<steps.length() && aiStepStartedAtMs>0L && aiStepTimingKey==aiPlanCyclesDone.toString()+":"+current) (android.os.SystemClock.elapsedRealtime()-aiStepStartedAtMs).coerceAtLeast(0L) else 0L
  val actualCompleted=(android.os.SystemClock.elapsedRealtime()-aiPlanStartedAtMs-currentStepElapsed).coerceAtLeast(0L)
  val throughputFactor=if(completedSteps>=3 && estimatedCompleted>0L) (actualCompleted.toDouble()/estimatedCompleted.toDouble()).coerceIn(0.65,6.0) else 1.0
  val calibrated=(calculated*throughputFactor).toLong().coerceAtMost(7L*24L*60L*60L*1000L)
  return if(aiPlanDeadlineMs>0L){
   val cap=(aiPlanDeadlineMs-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
   calibrated.coerceAtMost(cap)
  }else calibrated
 }
 private fun startAiPlanCountdown(steps:org.json.JSONArray,cycles:Int){
  aiPlanTimer?.let{h.removeCallbacks(it)}
  val initial=estimateAiRangeDurationMs(steps,aiPlanStartIndex,steps.length(),1.0f,false)
  aiPlanDeadlineMs=android.os.SystemClock.elapsedRealtime()+initial+60L*60L*1000L
  val timer=object:Runnable{
   override fun run(){
    if(!aiPlanRunning){
     countdownLabel?.text=if(aiPlanCyclesDone>=aiPlanCycles)"اكتمل: "+aiPlanCyclesDone+"/"+aiPlanCycles else "المتبقي: متوقف"
     return
    }
    val remainingMs=estimateAiRemainingDurationMs(steps)
    if(aiWaitingForInternet){
     val waitRemaining=(remainingMs/1000L).coerceAtLeast(0L)
     countdownLabel?.text="انتظار الإنترنت | المتبقي التقريبي "+String.format(java.util.Locale.ROOT,"%02d:%02d:%02d",waitRemaining/3600L,(waitRemaining%3600L)/60L,waitRemaining%60L)+" | "+(aiPlanCyclesDone+1)+"/"+aiPlanCycles
     h.postDelayed(this,1000L)
     return
    }
    val remaining=(remainingMs/1000L).coerceAtLeast(0L)
    val hours=remaining/3600L
    val minutes=(remaining%3600L)/60L
    val seconds=remaining%60L
    val prefix=if(aiPlanPaused||aiPlanPauseRequested)"متوقف مؤقتًا | " else ""
    countdownLabel?.text=String.format(java.util.Locale.ROOT,
     prefix+"المتبقي التقريبي: %02d:%02d:%02d | %d/%d",
     hours,minutes,seconds,(aiPlanCyclesDone+1).coerceAtMost(aiPlanCycles),aiPlanCycles)
    h.postDelayed(this,1000L)
   }
  }
  aiPlanTimer=timer
  h.post(timer)
 }
 private fun beginAiRunTracking(preserveExisting:Boolean=false){
  val prefs=getSharedPreferences("clicknoor_run_history",MODE_PRIVATE)
  val existing=prefs.getLong("activeStartTime",0L)
  if(!preserveExisting || existing<=0L){
   prefs.edit().putLong("activeStartTime",System.currentTimeMillis())
    .putLong("activeElapsedRealtime",android.os.SystemClock.elapsedRealtime()).apply()
  }
 }
 private fun persistSuccessfulLearningSnapshot(steps:org.json.JSONArray){
  try{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val routeName=prefs.getString("activeSavedPath","").orEmpty().ifBlank{"المسار الحالي"}
   val runPrefs=getSharedPreferences("clicknoor_run_history",MODE_PRIVATE)
   val start=runPrefs.getLong("activeStartTime",System.currentTimeMillis())
   val now=System.currentTimeMillis()
   val snapshot=org.json.JSONObject()
    .put("id",java.util.UUID.randomUUID().toString())
    .put("routeName",routeName)
    .put("createdAt",now)
    .put("startedAt",start)
    .put("durationMs",(now-start).coerceAtLeast(0L))
    .put("cyclesCompleted",aiPlanCyclesDone)
    .put("plannedCycles",aiPlanCycles)
    .put("failedCycles",aiPlanFailedCycles.size)
    .put("startIndex",aiPlanStartIndex)
    .put("lastStepIndex",steps.length()-1)
    .put("completeFromStart",aiPlanFreshRun && aiPlanStartIndex==0 && aiPlanCyclesDone==aiPlanCycles && aiPlanFailedCycles.isEmpty())
    .put("cycleNumber",aiPlanCyclesDone.coerceAtLeast(1))
    .put("steps",org.json.JSONArray(steps.toString()))
    .put("transitions",org.json.JSONArray(aiRouteScreenObservations.toString()))
    .put("stepCount",steps.length())
    .put("adaptiveDelayMs",aiAdaptiveDelayMs)
    .put("uiLatencyMs",aiLastUiLatencyMs)
    .put("result","complete_success")
   // The review queue is intentionally a single slot: only the latest successful run is eligible for approval.
   val pending=org.json.JSONArray().put(snapshot)
   prefs.edit().putString("pendingLearningRuns",pending.toString()).apply()
  }catch(_:Exception){}
 }
 private fun finishAiRunTracking(status:String="completed"){
  if(diagnosticRouteStartedAt>0L){
   ClickNoorDiagnostics.operationFinished(this,diagnosticRouteFeature,"executeAiPlan",diagnosticRouteStartedAt,status=="completed","runStatus=$status")
   diagnosticRouteStartedAt=0L
  }
  clearAiRouteScreenshot()
  restoreFloatingMenuAfterRun()
  val prefs=getSharedPreferences("clicknoor_run_history",MODE_PRIVATE)
  val start=prefs.getLong("activeStartTime",0L)
  if(start<=0L)return
  val end=System.currentTimeMillis()
  val startElapsed=prefs.getLong("activeElapsedRealtime",0L)
  val currentElapsed=android.os.SystemClock.elapsedRealtime()
  val elapsed=if(startElapsed>0L && currentElapsed>=startElapsed)currentElapsed-startElapsed else (end-start).coerceAtLeast(0L)
  try{
   val history=org.json.JSONArray(prefs.getString("history","[]").orEmpty())
   val item=org.json.JSONObject()
    .put("start",start).put("end",end).put("duration",elapsed)
    .put("routeName",getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty())
    .put("cyclesCompleted",aiPlanCyclesDone)
    .put("failedCycles",aiPlanFailedCycles.size)
    .put("lastStepIndex",aiCurrentStepIndex)
    .put("status",status).put("label",when(status){"stopped"->"تشغيل متوقف يدويًا";"failed"->"تشغيل فاشل";"stopped_by_search"->"توقف بقرار البحث";"stopped_by_limit"->"توقف عند حد الخطة";"completed_with_failures"->"اكتمل مع تكرارات فاشلة";else->"تشغيل المسار"})
   history.put(item)
   val trimmed=org.json.JSONArray()
   for(i in (history.length()-100).coerceAtLeast(0) until history.length())trimmed.put(history.getJSONObject(i))
   prefs.edit().putString("history",trimmed.toString())
    .remove("activeStartTime").remove("activeElapsedRealtime").apply()
  }catch(_:Exception){
   prefs.edit().remove("activeStartTime").remove("activeElapsedRealtime").apply()
  }
 }
 private fun notifyAiCycleIssue(cycle:Int,step:Int,reason:String){
  val message="التكرار رقم $cycle به مشكلة عند الخطوة $step. تم تخطيه ومتابعة باقي التكرارات."
  android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
  try{
   val manager=getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
   val channelId="clicknoor_path_issues"
   if(android.os.Build.VERSION.SDK_INT>=26){
    val channel=android.app.NotificationChannel(channelId,"مشكلات المسارات",android.app.NotificationManager.IMPORTANCE_HIGH)
    manager.createNotificationChannel(channel)
   }
   val notification=android.app.Notification.Builder(this,channelId)
    .setSmallIcon(android.R.drawable.stat_notify_error)
    .setContentTitle("ClickNoor: تعثر في التكرار $cycle")
    .setContentText("الخطوة $step: $reason — تم تجاوز التكرار")
    .setStyle(android.app.Notification.BigTextStyle().bigText(message+"\n"+reason))
    .setAutoCancel(true).build()
   manager.notify(7300+cycle%1000,notification)
  }catch(_:Exception){}
 }
 private fun currentTargetBounds(label:String,preferredViewId:String="",preferredX:Float=-1f,preferredY:Float=-1f):android.graphics.Rect?{
  if(label.isBlank() && preferredViewId.isBlank())return null
  val roots=ArrayList<AccessibilityNodeInfo>()
  try{
   rootInActiveWindow?.let{roots.add(it)}
   for(window in windows){
    val candidate=try{window.root}catch(_:Exception){null}?:continue
    if(roots.none{it.windowId==candidate.windowId})roots.add(candidate) else candidate.recycle()
   }
   var best:android.graphics.Rect?=null
   var bestScore=-1
   var bestDistance=Float.MAX_VALUE
   var visited=0
   val nodeLimit=if(aiCachedCapacityFactor<0.90f)650 else 1250
   for(root in roots){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    while(queue.isNotEmpty() && visited<nodeLimit){
     val node=queue.removeFirst();visited++
     try{
      if(node.isVisibleToUser && node.isEnabled){
       val textValue=node.text?.toString()?.trim().orEmpty()
       val desc=node.contentDescription?.toString()?.trim().orEmpty()
       val id=node.viewIdResourceName?.substringAfterLast("/")?.substringAfterLast(":").orEmpty()
       val exact=targetLabelEquals(textValue,label)||targetLabelEquals(desc,label)||targetLabelEquals(id,label)
       val partial=targetLabelContains(textValue,label)||targetLabelContains(desc,label)||targetLabelContains(id,label)
       val idIdentityMatch=preferredViewId.isNotBlank() && node.viewIdResourceName==preferredViewId
       val idMatch=idIdentityMatch && (label.isBlank() || exact || partial)
       val score=when{
        idMatch&&node.isClickable->150
        idMatch->135
        exact&&node.isClickable->120
        exact->100
        partial&&node.isClickable->80
        partial->60
        else->-1
       }
       if(score>bestScore){
        val target=if(node.isClickable)AccessibilityNodeInfo.obtain(node) else {
         var parent=node.parent
         var depth=0
         while(parent!=null && !parent.isClickable && depth++<5){
          val next=parent.parent
          parent.recycle()
          parent=next
         }
         parent
        }
        val bounds=android.graphics.Rect()
        (target?:node).getBoundsInScreen(bounds)
        target?.recycle()
        if(!bounds.isEmpty){best=android.graphics.Rect(bounds);bestScore=score}
       }
      }
      for(i in 0 until node.childCount)node.getChild(i)?.let{queue.add(it)}
     }finally{node.recycle()}
     if(bestScore>=120 && (preferredX<0f || preferredY<0f)){while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){};break}
    }
    while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){}
    if(bestScore>=120 && (preferredX<0f || preferredY<0f))break
   }
   return best
  }catch(_:Exception){return null}
  finally{roots.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun isPointCoveredByProgressNode(targetBounds:android.graphics.Rect):Boolean{
  val roots=ArrayList<AccessibilityNodeInfo>()
  try{
   rootInActiveWindow?.let{roots.add(it)}
   for(window in windows){
    val candidate=try{window.root}catch(_:Exception){null}?:continue
    if(roots.none{it.windowId==candidate.windowId})roots.add(candidate) else candidate.recycle()
   }
   var covered=false
   for(root in roots){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    while(queue.isNotEmpty()){
     val node=queue.removeFirst()
     try{
      if(node.isVisibleToUser){
       val bounds=android.graphics.Rect()
       node.getBoundsInScreen(bounds)
       if(android.graphics.Rect.intersects(bounds,targetBounds)){
        val cls=node.className?.toString().orEmpty()
        val label=(node.text?.toString().orEmpty()+" "+node.contentDescription?.toString().orEmpty()).lowercase(java.util.Locale.ROOT)
        val progressClass=cls.contains("ProgressBar",true) ||
         cls.contains("ProgressIndicator",true) || cls.contains("Shimmer",true) ||
         cls.contains("Skeleton",true) || cls.contains("LoadingOverlay",true)
        val progressLabel=listOf("loading","please wait","جار التحميل","جاري التحميل","يرجى الانتظار")
         .any{label.contains(it)}
        if(progressClass || progressLabel){covered=true;break}
       }
      }
      for(i in 0 until node.childCount)node.getChild(i)?.let{queue.add(it)}
     }catch(_:Exception){}finally{node.recycle()}
    }
    while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){}
    if(covered)break
   }
   return covered
  }catch(_:Exception){return false}
  finally{roots.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun isTargetUncoveredByHigherWindow(label:String,x:Float=-1f,y:Float=-1f):Boolean{
  // Unknown accessibility/window geometry is NOT proof that the cover has passed.
  val savedReference=savedScreenProfileTransition(aiCurrentStepIndex)?.optJSONObject("targetReference")
  val savedId=savedReference?.optString("viewIdResourceName").orEmpty()
  val liveBounds=if(label.isNotBlank())currentTargetBounds(label,savedId) else null
  // Saved coordinates are used here only to test whether a cover blocks the recorded target;
  // they are never used as the click location while a named target is expected.
  val targetBounds=liveBounds?:if(x>=0f && y>=0f)android.graphics.Rect(x.toInt()-2,y.toInt()-2,x.toInt()+3,y.toInt()+3) else null
  if(targetBounds==null || targetBounds.isEmpty)return false
  val visibleWindows=try{getWindows()}catch(_:Exception){null}?:return false
  if(visibleWindows.isEmpty())return false
  try{
   val activeRoot=rootInActiveWindow
   try{
    val activeWindow=if(activeRoot!=null)visibleWindows.firstOrNull{it.id==activeRoot.windowId}
     else visibleWindows.firstOrNull{it.isActive}
    val fallbackWindow=activeWindow?:visibleWindows.minByOrNull{it.layer}
    val activeLayer=fallbackWindow?.layer?:return false
    val activeWindowId=activeWindow?.id?:fallbackWindow?.id?:-1
   val coveredByWindow=visibleWindows.any{window->
    if(window.id==activeWindowId || window.layer<=activeLayer)return@any false
    val bounds=android.graphics.Rect()
    window.getBoundsInScreen(bounds)
    !bounds.isEmpty && android.graphics.Rect.intersects(bounds,targetBounds)
   }
    if(coveredByWindow)return false
    if(isPointCoveredByProgressNode(targetBounds))return false
    return true
   }finally{try{activeRoot?.recycle()}catch(_:Exception){}}
  }finally{visibleWindows.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun waitForCoverToPass(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject){
  val label=listOf(step.optString("targetLabel"),step.optString("text"),step.optString("contentDescription"))
   .map{it.trim()}.firstOrNull{it.isNotBlank()}.orEmpty()
  val targetX=step.optDouble("x",-1.0).toFloat()
  val targetY=step.optDouble("y",-1.0).toFloat()
  if(label.isBlank() && (targetX<0f || targetY<0f)){
   pauseAiStepForConfirmation(steps,index,step.optString("text"),"لا يوجد وصف أو إحداثيات للهدف حتى أتحقق من زوال الغطاء؛ لم يتم النقر أو التخطي")
   return
  }
  statusLabel?.text="مراقبة ظهور الهدف بعد مرور الشريط: "+label
  val started=android.os.SystemClock.elapsedRealtime()
   val checker=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiCurrentStepIndex!=index)return
    if(aiPlanPauseRequested || aiPlanPaused){
     aiPlanPaused=true;stopAiStepTouchGuard()
     aiPlanPauseRequested=false
     aiPausedAtIndex=index
     statusLabel?.text="متوقف عند انتظار ظهور الهدف — الخطوة "+(index+1)
     return
    }
    if(isTargetUncoveredByHigherWindow(label,targetX,targetY)){
     statusLabel?.text="الغطاء اختفى — تنفيذ النقرة فورًا"
     aiCoverWaitStepIndex=index
     aiCoverWaitCycle=aiPlanCyclesDone
     // Resume this same step immediately; do not let the adaptive inter-step
     // pacing add another delay after the cover has already disappeared.
     aiLastStepStartedAt=0L
     runAiStep(steps,index)
     return
    }else{
     statusLabel?.text="الشريط يغطي الهدف — فحص متكرر سريع"
    }
    if(android.os.SystemClock.elapsedRealtime()-started>=20000L){
     statusLabel?.text="ما زال المرجع «"+label+"» تحت الغطاء — سيستمر الانتظار دون إسقاط الخطوة"
    }
    h.postDelayed(this,35L)
   }
  }
  h.post(checker)
 }
private fun currentBoundsCenter(label:String,preferredViewId:String="",preferredX:Float=-1f,preferredY:Float=-1f):Pair<Float,Float>?{
  // Resolve only an exact live text match. Saved coordinates and resource IDs
  // must not influence which item is selected after a list has been reordered.
  if(!isReliableTargetLabel(label))return null
  val roots=ArrayList<AccessibilityNodeInfo>()
  try{
   rootInActiveWindow?.let{roots.add(it)}
   for(window in windows){
    val candidate=try{window.root}catch(_:Exception){null}
    if(candidate!=null && roots.none{it.windowId==candidate.windowId})roots.add(candidate)
    else candidate?.recycle()
   }
   val wanted=normalizeTargetLabel(label)
   val matches=ArrayList<Pair<Float,Float>>()
   var visited=0
   val nodeLimit=if(aiCachedCapacityFactor<0.90f)650 else 1250
   for(root in roots){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    while(queue.isNotEmpty() && visited<nodeLimit){
     val node=queue.removeFirst();visited++
     if(node.isVisibleToUser && node.isEnabled){
      val textValue=node.text?.toString()?.trim().orEmpty()
      val desc=node.contentDescription?.toString()?.trim().orEmpty()
      val exact=(textValue.isNotBlank() && normalizeTargetLabel(textValue)==wanted) ||
       (desc.isNotBlank() && normalizeTargetLabel(desc)==wanted)
      // Prefer leaf text nodes so a large clickable parent row cannot redirect
      // the tap to an adjacent item. The tap is dispatched at this exact text.
      if(exact && node.childCount==0){
       val bounds=android.graphics.Rect()
       node.getBoundsInScreen(bounds)
       if(!bounds.isEmpty){
        val center=bounds.exactCenterX() to bounds.exactCenterY()
        if(matches.none{ kotlin.math.hypot((it.first-center.first).toDouble(),(it.second-center.second).toDouble())<4.0 })
         matches.add(center)
       }
      }
     }
     for(i in 0 until node.childCount)node.getChild(i)?.let{queue.add(it)}
     node.recycle()
    }
    while(queue.isNotEmpty())try{queue.removeFirst().recycle()}catch(_:Exception){}
   }
   // If the exact text appears in more than one distinct visible place, the
   // reference alone is ambiguous. Fail safely; never use the old position to guess.
   return if(matches.size==1)matches[0] else null
  }catch(_:Exception){return null}
  finally{roots.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun notifyMovedRepeatedPathButton(step:org.json.JSONObject,stepIndex:Int){
  val movedPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val selectedStep=movedPrefs.getInt("movedButtonStepNumber",0)
  if(!movedPrefs.getBoolean("movedButtonFeatureEnabled",true) ||
   (selectedStep>0 && selectedStep!=stepIndex+1))return
  if(!step.optBoolean("monitor",true) || step.optBoolean("coordinateOnly",false))return
  val label=listOf(step.optString("targetLabel"),step.optString("text"),step.optString("contentDescription"))
   .map{it.trim()}.firstOrNull{it.isNotBlank() && it!="متعرف عليها"}.orEmpty()
  if(label.isBlank())return
  val savedX=step.optDouble("x",-1.0).toFloat()
  val savedY=step.optDouble("y",-1.0).toFloat()
  if(savedX<0f || savedY<0f)return
  val savedViewId=step.optString("viewIdResourceName").ifBlank{step.optString("viewId")}
   .ifBlank{savedScreenProfileTransition(stepIndex)?.optJSONObject("targetReference")?.optString("viewIdResourceName").orEmpty()}
  val current=currentBoundsCenter(label,savedViewId)?:return
  val dx=current.first-savedX
  val dy=current.second-savedY
  val movedDistance=kotlin.math.sqrt(dx*dx+dy*dy)
  if(movedDistance<=dp(64).toFloat())return
  val cycle=aiPlanCyclesDone+1
  val key="$cycle:$stepIndex"
  if(!aiMovedButtonAlerts.add(key))return
  val message="المسار المكرر رقم $cycle: الزر «$label» منقول من مكانه."
  val reason="تم اكتشاف أن الزر «$label» انتقل من موضعه المسجل؛ سيُنفذ النقر على موضعه الحالي."
  recordAiCycleIssue(cycle,stepIndex,label,reason,step,"moved")
  statusLabel?.text=message
  android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
  try{
   val manager=getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
   val channelId="clicknoor_moved_buttons"
   if(android.os.Build.VERSION.SDK_INT>=26){
    manager.createNotificationChannel(android.app.NotificationChannel(channelId,"تنبيهات تحرك الأزرار",android.app.NotificationManager.IMPORTANCE_HIGH))
   }
   val notification=android.app.Notification.Builder(this,channelId)
    .setSmallIcon(android.R.drawable.stat_notify_more)
    .setContentTitle("ClickNoor: زر منقول في التكرار $cycle")
    .setContentText("الزر: $label")
    .setStyle(android.app.Notification.BigTextStyle().bigText(message+"\nسيحاول التطبيق التعامل مع موضع الزر الحالي اعتمادًا على اسمه."))
    .setAutoCancel(true).build()
   manager.notify(740000+(key.hashCode().and(0x7fffffff)%50000),notification)
  }catch(_:Exception){}
 }
 private fun performCoordinateNodeClick(x:Float,y:Float):Boolean{
  // Last-resort coordinate hit-test: use only the saved point, never a label or
  // guessed semantic match. This covers views that reject injected gestures but
  // still expose a clickable accessibility node at that exact screen position.
  val roots=ArrayList<AccessibilityNodeInfo>()
  var best:AccessibilityNodeInfo?=null
  try{
   rootInActiveWindow?.let{roots.add(it)}
   for(window in windows){
    val candidate=try{window.root}catch(_:Exception){null}
    if(candidate!=null && roots.none{it.windowId==candidate.windowId})roots.add(candidate)
    else candidate?.recycle()
   }
   var bestArea=Long.MAX_VALUE
   for(root in roots){
    val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(AccessibilityNodeInfo.obtain(root))
    while(queue.isNotEmpty()){
     val node=queue.removeFirst()
     try{
      if(node.isVisibleToUser && node.isEnabled){
       val bounds=android.graphics.Rect()
       node.getBoundsInScreen(bounds)
       if(bounds.contains(x.toInt(),y.toInt())){
        var clickable:AccessibilityNodeInfo?=AccessibilityNodeInfo.obtain(node)
        while(clickable!=null && !clickable.isClickable){
         val parent=try{clickable.parent}catch(_:Exception){null}
         clickable.recycle()
         clickable=parent
        }
        if(clickable!=null){
         val clickBounds=android.graphics.Rect()
         clickable.getBoundsInScreen(clickBounds)
         val area=clickBounds.width().toLong()*clickBounds.height().toLong()
         if(area>0L && area<bestArea){
          best?.recycle();best=clickable;bestArea=area
         }else clickable.recycle()
        }
       }
      }
      for(i in 0 until node.childCount){
       val child=try{node.getChild(i)}catch(_:Exception){null}
       if(child!=null)queue.add(child)
      }
     }catch(_:Exception){}finally{node.recycle()}
    }
   }
   val target=best?:return false
   best=null
   return try{target.performAction(AccessibilityNodeInfo.ACTION_CLICK)}catch(_:Exception){false}finally{target.recycle()}
  }catch(_:Exception){return false}
  finally{best?.recycle();roots.forEach{try{it.recycle()}catch(_:Exception){}}}
 }
 private fun dispatchCoordinateTapSequence(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject,onComplete:(Boolean)->Unit){
  val recordedWidth=step.optInt("screenWidth",step.optInt("screenWidthPx",0))
  val recordedHeight=step.optInt("screenHeight",step.optInt("screenHeightPx",0))
  val currentScreen=realScreenMetrics()
  val currentWidth=currentScreen.widthPixels
  val currentHeight=currentScreen.heightPixels
  val (scaleX,scaleY)=recordedCoordinateScale(recordedWidth,recordedHeight)
  val x=(step.optDouble("x",-1.0)*scaleX).toFloat()
  val y=(step.optDouble("y",-1.0)*scaleY).toFloat()
  val holdMs=step.optLong("longPressMs",0L).coerceIn(0L,60000L)
  val coordinateRetryPass=step.optInt("_coordinateRetryPass",0).coerceIn(0,2)
  val coordinateTapDuration=120L // Stable physical tap duration; master speed only changes the gap between taps.
  // When monitoring is disabled, replay the exact recorded screen coordinates.
  // Do not require a label, accessibility node, screenshot, or visual similarity.
  // Respect the saved coordinate-only flag even when a label was captured.
   // Otherwise replay silently switches to a text-node center and can press the wrong
   // control (or fail) instead of replaying the recorded long-press location.
   val allLabels=targetLabelsForStep(step)
  // A saved name/reference always wins over a stale coordinate-only flag.
  // Coordinates are used only when the step genuinely has no target name.
  val coordinateOnly=step.optBoolean("coordinateOnly",false) && allLabels.isEmpty()
  val strategyKey=stepStrategyKey(step,index)
  val preferredStrategy=preferredStepStrategy(strategyKey)
  val labels=if(coordinateOnly) emptyList() else allLabels
  val allowStrategyLearning=step.optBoolean("monitor",true) && !coordinateOnly
  if(x<0f || y<0f || x>=currentWidth.toFloat() || y>=currentHeight.toFloat()){
   statusLabel?.text="تعذر تنفيذ الإحداثيات: الموضع المحفوظ خارج حدود الشاشة ("+x.toInt()+","+y.toInt()+" من "+currentWidth+"×"+currentHeight+")"
   recordAiAdaptiveResult(false)
   onComplete(false);return
  }
  val count=step.optInt("tapCount",1).coerceIn(1,20)
  // VPN Open is a toggle: an Android-cancelled gesture may still have reached the app.
  // Never replay this physical toggle automatically; observe VPN state instead.
  val singleToggleAttempt=step.optBoolean("_vpnOpenSingleDispatch",false)||step.optBoolean("vpnOpenStep",false)
  val speedFactor=getStepSpeedFactor(step)
  val intervalMs=(aiAdaptiveDelayMs.coerceIn(180L,1600L)/speedFactor).toLong().coerceAtLeast(60L)
  val targetWaitStartedAt=android.os.SystemClock.elapsedRealtime()
  val targetWaitTimeout=if(labels.isNotEmpty() && !coordinateOnly)Long.MAX_VALUE else 7000L
  var completed=0
  var attempts=0
  var finished=false
  var fallbackStarted=false
  fun finishFailure(){
   if(fallbackStarted){
    recordAiAdaptiveResult(false)
    onComplete(false);return
   }
   // Keep the recorded screen point as a first-class fallback even when the
   // step has text/name/image metadata. Never replace it with a guessed point.
   val hasRecordedPoint=x>=0f && y>=0f
   val coordinateFallbackUsed=step.optBoolean("_coordinateFallbackAttempted",false)

   // A step with a saved semantic text reference must never fall back to its
   // old recorded coordinates. If the text target cannot be tapped, report the
   // failure and let the caller retry/search; tapping the stale point can hit
   // an unrelated country/server after list contents or scroll position change.
   if(!coordinateOnly && labels.isEmpty() && hasRecordedPoint && !coordinateFallbackUsed){
    fallbackStarted=true
    val retryStep=org.json.JSONObject(step.toString())
     .put("coordinateOnly",true)
     .put("monitor",false)
     .put("_coordinateFallbackAttempted",true)
    statusLabel?.text="فشلت النقرة بالاسم أو الصورة — تجربة الإحداثيات الأصلية المسجلة"
    dispatchCoordinateTapSequence(steps,index,retryStep){success->
     if(success)saveStepStrategy(strategyKey,"coordinates")
     onComplete(success)
    }
    return
   }
   // Last bounded retry: same original point, alternate tap durations only.
   if(coordinateOnly && hasRecordedPoint && coordinateRetryPass<2){
    fallbackStarted=true
    val retryStep=org.json.JSONObject(step.toString())
     .put("_coordinateRetryPass",coordinateRetryPass+1)
     .put("_coordinateFallbackAttempted",true)
    statusLabel?.text="إعادة المحاولة بالإحداثيات الأصلية مع مدة لمس بديلة"
    dispatchCoordinateTapSequence(steps,index,retryStep){success->onComplete(success)}
    return
   }
   // If Android rejected every injected touch, try the accessibility click
   // action on the smallest clickable node whose bounds contain the exact
   // recorded point. This remains coordinate-only and never searches by name.
   if(coordinateOnly && hasRecordedPoint && holdMs==0L && count==1 &&
      performCoordinateNodeClick(x,y)){
    statusLabel?.text="تم تنفيذ النقرة من الإحداثيات عبر عنصر الشاشة عند نفس النقطة"
    onComplete(true)
    return
   }
   onComplete(false)
  }
  lateinit var tap:Runnable
  tap=object:Runnable{
   override fun run(){
    if(finished || !aiPlanRunning)return
    // Keep this step's passage open during retries; the next step relocates it.
    if(aiManualTouchActive){
     statusLabel?.text="الشاشة محمية — النقر متوقف حتى رفع إصبعك"
     h.postDelayed(this,180L)
     return
    }
    if(aiPlanPauseRequested || aiPlanPaused){
     aiPlanPaused=true;stopAiStepTouchGuard()
     aiPlanPauseRequested=false
     aiPausedAtIndex=aiCurrentStepIndex
     statusLabel?.text="متوقف عند انتظار ظهور هدف النقرة"
     return
    }
    val recentsTarget=aiRecentsStepPending
    var restoreBarrier=false
    var pointForRestore:Pair<Float,Float>?=null
    try{
     // For a labelled Android Overview control (for example "Clear all"),
     // prefer the accessibility node action. It is a semantic system action,
     // so it does not need an input hole in the human-touch barrier.
     if(recentsTarget && holdMs==0L && count==1 && !coordinateOnly && labels.isNotEmpty()){
      val clickedByNode=labels.any{label->clickTextAcrossInteractiveWindows(label)}
      if(clickedByNode){
       aiRecentsStepPending=false
       finished=true
       if(allowStrategyLearning)saveStepStrategy(strategyKey,"semantic")
       recordAiAdaptiveResult(true)
       onComplete(true)
       return
      }
     }
     // A named target may disappear temporarily while a page animates or loads.
     // Keep the same step pending until its current accessible bounds return.
     val savedViewId=step.optString("viewIdResourceName").ifBlank{step.optString("viewId")}
      .ifBlank{savedScreenProfileTransition(index)?.optJSONObject("targetReference")?.optString("viewIdResourceName").orEmpty()}
     val refScale=recordedCoordinateScale(recordedWidth,recordedHeight)
     val refX=(step.optDouble("x",-1.0)*refScale.first).toFloat()
     val refY=(step.optDouble("y",-1.0)*refScale.second).toFloat()
     val liveCenter=if(!coordinateOnly && labels.isNotEmpty()) labels.mapNotNull{currentBoundsCenter(it,savedViewId,refX,refY)}.firstOrNull() else null
     if(!coordinateOnly && labels.isNotEmpty() && liveCenter==null){
      // A semantic reference is the readiness condition: wait without timing out,
      // then dispatch immediately when its live bounds match the saved identity/location.
      if(targetWaitTimeout!=Long.MAX_VALUE && android.os.SystemClock.elapsedRealtime()-targetWaitStartedAt>=targetWaitTimeout){
       val targetName=labels.firstOrNull().orEmpty()
       if(step.optBoolean("waitForTarget",false) && !coordinateOnly && targetName.isNotBlank()){
        // A user-enabled wait is a deferred action, not a blind coordinate fallback.
        // Continue the route now; when the named target appears, replay the original
        // tap/long-press/multi-tap settings at its current bounds.
        finished=true
        deferMissingAiTarget(steps,index,step,targetName,targetName)
        return
       }
       // Semantic reference failed: never tap the recorded point here.
       // Keep the search/retry flow safe and report a missing target instead.
       finished=true
       skipMissingTargetCycle(steps,index,targetName.ifBlank{"هدف غير معروف"},targetName)
       return
      }
      statusLabel?.text="المرجع غير ظاهر بعد — أراقب موضعه وأنتظر أول تطابق قبل اللمس"
      // Target re-detection is AI work, so do not accelerate it.
      h.postDelayed(this,(aiAdaptiveDelayMs.coerceIn(180L,700L)/getAiSpeedFactor()).toLong().coerceIn(35L,160L))
      return
     }
     val targetX=liveCenter?.first?:x
     val targetY=liveCenter?.second?:y
     pointForRestore=targetX to targetY
     val path=Path().apply{moveTo(targetX,targetY)}
     val gesture=GestureDescription.Builder()
      .addStroke(GestureDescription.StrokeDescription(path,0L,if(holdMs>0)holdMs else coordinateTapDuration)).build()
     // Keep the full-screen blocker attached. Open a narrow pass-through at
     // the exact current target before dispatching, including SystemUI buttons.
     // A human touch at this same target may pass during the gesture; all other
     // screen areas remain blocked and the floating controls stay exempt.
     ensureAiStepTouchGuard(point=targetX to targetY)
     val hiddenOverlay=temporarilyHideFloatingOverlayForTarget(targetX,targetY)
     restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
     aiGestureDispatchInProgress=true
     attempts++
     val retryDelay=(450L*(1L shl (attempts-1).coerceAtMost(3))).coerceAtMost(3600L)
     val accepted=dispatchGesture(gesture,object:GestureResultCallback(){
      override fun onCompleted(gesture:GestureDescription?){
       aiGestureDispatchInProgress=false
       if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
       if(recentsTarget)aiRecentsStepPending=false
       restoreAiTouchBarrierAfterGesture(restoreBarrier,point=targetX to targetY)
       completed++
       if(completed>=count){
        finished=true
        if(allowStrategyLearning)saveStepStrategy(strategyKey,if(liveCenter!=null)"live_bounds" else "coordinates")
        recordAiAdaptiveResult(true)
        onComplete(true)
       }else h.postDelayed(tap,intervalMs)
      }
      override fun onCancelled(gesture:GestureDescription?){
       aiGestureDispatchInProgress=false
       if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
       restoreAiTouchBarrierAfterGesture(restoreBarrier,point=targetX to targetY)
       if(!finished){
        if(singleToggleAttempt){
         finished=true
         recordAiAdaptiveResult(false)
         statusLabel?.text="لم يؤكد Android لمسة Open — لن أعيد نقرة التبديل، سأراقب حالة VPN فقط"
         onComplete(true)
        }else if(attempts<8){
         statusLabel?.text="تعذر إرسال اللمسة مؤقتًا — إعادة المحاولة على نفس الخطوة"
         h.postDelayed(tap,retryDelay)
        }else{finished=true;finishFailure()}
       }
      }
     },h)
     if(!accepted && !finished){
      aiGestureDispatchInProgress=false
      if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
      restoreAiTouchBarrierAfterGesture(restoreBarrier,point=pointForRestore)
      if(singleToggleAttempt){
       finished=true
       recordAiAdaptiveResult(false)
       statusLabel?.text="لم يقبل Android إيماءة Open — ممنوع تكرار نقرة التبديل، متابعة مراقبة VPN"
       onComplete(true)
      }else if(attempts<8)h.postDelayed(tap,retryDelay)
      else{finished=true;finishFailure()}
     }
    }catch(_:Exception){
     aiGestureDispatchInProgress=false
     if(!finished){
      // targetX/targetY are scoped to the try block; restore the full guard
      // safely if preparing or dispatching the Recents gesture throws.
      restoreAiTouchBarrierAfterGesture(restoreBarrier,point=pointForRestore)
      if(singleToggleAttempt){
       finished=true
       recordAiAdaptiveResult(false)
       statusLabel?.text="تعذر تجهيز لمسة Open — لن أكرر زر التبديل تلقائيًا"
       onComplete(true)
      }else if(attempts<8)h.postDelayed(tap,900L) else{finished=true;finishFailure()}
     }
    }
   }
  }
  h.post(tap)
 }
 private fun temporarilyHideFloatingOverlayForTarget(x:Float,y:Float):Boolean{
  // Keep the compact ClickNoor control attached while route gestures run.
  // The per-step touch guard already opens the exact target passage, and the
  // floating control is explicitly re-layered above that guard. Removing this
  // window for every tap can fail to reattach on some Android builds, making
  // the control disappear and appear as if ClickNoor stopped.
  return false
 }
 private fun restoreFloatingOverlayAfterTarget(){
  h.post{
   val overlay=temporarilyRemovedFloatingOverlay?:return@post
   temporarilyRemovedFloatingOverlay=null
   if(bubble!==overlay)return@post
   val wm=overlayManager?:return@post
   val params=overlayParams?:return@post
   try{wm.addView(overlay,params)}catch(_:Exception){}
  }
 }
 private fun hasActivePaidSubscription():Boolean{
  return try{
   val raw=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("subscription","").orEmpty()
   if(raw.isBlank())false else{
    val expires=org.json.JSONObject(raw).optString("expires_at","")
    val parser=java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",java.util.Locale.US)
    parser.timeZone=java.util.TimeZone.getTimeZone("UTC")
    val date=parser.parse(expires)
    date!=null && date.after(java.util.Date())
   }
  }catch(_:Exception){false}
 }
 private fun removeFreePlanSubscriptionCard(){
  try{freePlanCard?.let{freePlanCardManager?.removeView(it)}}catch(_:Exception){}
  freePlanCard=null
  freePlanCardManager=null
 }
 private fun showFreePlanSubscriptionCard(){
  if(hasActivePaidSubscription())return
  if(freePlanCard?.isAttachedToWindow==true)return
  val wm=getSystemService(WINDOW_SERVICE) as WindowManager
  val card=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   gravity=Gravity.CENTER
   setPadding(dp(14),dp(12),dp(14),dp(12))
   background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
    intArrayOf(Color.rgb(29,35,73),Color.rgb(18,105,124))).apply{
     cornerRadius=dp(16).toFloat()
     setStroke(dp(1),Color.rgb(100,215,230))
   }
   elevation=dp(12).toFloat()
  }
  val heading=TextView(this).apply{
   text="انتهت الخطوات المجانية"
   textSize=16f;typeface=android.graphics.Typeface.DEFAULT_BOLD
   setTextColor(Color.WHITE);gravity=Gravity.CENTER
  }
  val prices=TextView(this).apply{
   text="جارٍ تحميل أسعار الاشتراك..."
   textSize=13f;setTextColor(Color.WHITE);gravity=Gravity.CENTER
   setPadding(0,dp(7),0,dp(7))
  }
  val action=TextView(this).apply{
   text="انقر هنا للشحن والاشتراك"
   textSize=14f;typeface=android.graphics.Typeface.DEFAULT_BOLD
   setTextColor(Color.WHITE);gravity=Gravity.CENTER
   setPadding(dp(10),dp(9),dp(10),dp(9))
   background=GradientDrawable().apply{
    setColor(Color.rgb(104,70,190));cornerRadius=dp(10).toFloat()
   }
  }
  card.addView(heading,LinearLayout.LayoutParams(-1,dp(28)))
  card.addView(prices,LinearLayout.LayoutParams(-1,dp(42)))
  card.addView(action,LinearLayout.LayoutParams(-1,dp(42)))
  val openAccount={
   try{
    startActivity(Intent(this,AccountActivity::class.java)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
   }catch(_:Exception){}
  }
  card.setOnClickListener{openAccount()}
  action.setOnClickListener{openAccount()}
  val lp=WindowManager.LayoutParams(
   dp(292),WindowManager.LayoutParams.WRAP_CONTENT,
   WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
   PixelFormat.TRANSLUCENT
  ).apply{gravity=Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL;y=dp(82)}
  try{
   wm.addView(card,lp)
   freePlanCard=card
   freePlanCardManager=wm
  }catch(_:Exception){return}
  Thread{
   var monthly=""
   var yearly=""
   try{
    val connection=(URL("https://clicknoor-accounts.bdw423058.workers.dev/v1/config").openConnection() as HttpURLConnection).apply{
     requestMethod="GET";connectTimeout=4000;readTimeout=4000;useCaches=false
    }
    try{
     if(connection.responseCode in 200..299){
      val cfg=org.json.JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
      monthly=cfg.optString("monthlyPrice","").trim()
      yearly=cfg.optString("yearlyPrice","").trim()
     }
    }finally{connection.disconnect()}
   }catch(_:Exception){}
   h.post{
    if(freePlanCard===card){
     prices.text="الاشتراك الشهري: ${monthly.ifBlank{"غير محدد"}} جنيه\nالاشتراك السنوي: ${yearly.ifBlank{"غير محدد"}} جنيه"
    }
   }
  }.start()
 }
 private fun captureChangedNumericIdAfterStep(
  steps:org.json.JSONArray,index:Int,previousClip:String,onDone:()->Unit
 ){
  val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
  var checks=0
  val poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning){onDone();return}
    checks++
    val current=try{
     if(clipboard.hasPrimaryClip() && clipboard.primaryClip!=null)
      clipboard.primaryClip!!.getItemAt(0).coerceToText(this@ClickAccessibilityService)?.toString().orEmpty().trim()
     else ""
    }catch(_:Exception){""}
    val numeric=Regex("(?<![0-9])[0-9]{2,}(?![0-9])").find(current)?.value.orEmpty()
    if(numeric.isNotBlank() && current!=previousClip){
     val step=steps.optJSONObject(index)
     step?.put("lastCapturedNumericId",numeric)
      ?.put("lastCapturedNumericIdAt",System.currentTimeMillis())
     val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
     prefs.edit().putString("lastCapturedNumericId",numeric)
      .putInt("lastCapturedNumericIdStep",index+1).apply()
     persistAiLearningSteps(steps)
     statusLabel?.text="تم التقاط المعرّف الرقمي الجديد من الحافظة: "+numeric
     onDone()
    }else if(checks<8){
     h.postDelayed(this,180L)
    }else{
     statusLabel?.text="لم يتغير محتوى الحافظة إلى معرّف رقمي بعد هذه النقرة"
     onDone()
    }
   }
  }
  h.postDelayed(poll,120L)
 }
 private fun externalVpnNetwork(requireValidated:Boolean=true):android.net.Network?{
  return try{
   val cm=getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
   cm.allNetworks.firstOrNull { network ->
    val caps=cm.getNetworkCapabilities(network)
    caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
     caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
     (!requireValidated || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
   }
  }catch(_:Exception){null}
 }
 private fun isExternalVpnConnected():Boolean=isAndroidVpnTransportActive()
 // Confirm that the active VPN tunnel belongs to the VPN app whose Open
 // button is about to run. A different VPN app must never cause Open to skip.
 private fun isVpnAppUiConnected(expectedPackage:String):Boolean{
  if(expectedPackage.isBlank())return false
  val root=try{rootInActiveWindow}catch(_:Exception){null}?:return false
  try{
   if(root.packageName?.toString()!=expectedPackage)return false
   val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
   queue.add(root)
   var visited=0
   val negative= arrayOf("disconnecting","جارى قطع الاتصال","جاري قطع الاتصال","جار قطع الاتصال")
   val positive= arrayOf("connected","disconnect","vpn is on","protected","connecting","جاري الاتصال","جارى الاتصال","جار الاتصال","جاري التوصيل","متصل","قطع الاتصال","إيقاف الاتصال","ايقاف الاتصال","تم الاتصال","الحماية مفعلة","الحماية نشطة")
   while(queue.isNotEmpty()&&visited<1400){
    val node=queue.removeFirst();visited++
    val value=(node.text?.toString().orEmpty()+" "+node.contentDescription?.toString().orEmpty())
     .trim().lowercase(java.util.Locale.ROOT)
    if(value.isNotBlank()&&negative.any{value.contains(it)})continue
    if(value.isNotBlank()&&positive.any{value.contains(it)})return true
    for(i in 0 until node.childCount){node.getChild(i)?.let{queue.add(it)}}
   }
  }catch(e:Exception){
   android.util.Log.w("ClickNoor","Unable to inspect VPN app UI for $expectedPackage",e)
  }finally{try{root.recycle()}catch(_:Exception){}}
  return false
 }
 private fun isExternalVpnConnectedForPackage(expectedPackage:String):Boolean{
   if(expectedPackage.isBlank())return false
   return try{
    val cm=getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
    // Verify the VPN currently owning Android's default route. allNetworks
    // can retain stale ClickNoor DNS VPN entries during the handoff.
    val active=cm.activeNetwork ?: return false
    val caps=cm.getNetworkCapabilities(active) ?: return false
    if(!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))return false
    if(android.os.Build.VERSION.SDK_INT>=31){
     val ownerUid=caps.ownerUid
     if(ownerUid>=0){
      packageManager.getPackagesForUid(ownerUid)?.contains(expectedPackage)==true
     }else{
      // If Android does not expose ownerUid, require positive connected UI evidence.
      isVpnAppUiConnected(expectedPackage)
     }
    }else isVpnAppUiConnected(expectedPackage)
   }catch(e:Exception){
    android.util.Log.w("ClickNoor","Unable to verify active VPN owner for $expectedPackage",e);false
   }
  }
  private fun isExternalVpnReady():Boolean=isAndroidVpnTransportActive()
 private fun isVpnControlStep(step:org.json.JSONObject?):Boolean{
  if(step==null)return false
  // The user's semantic designation is authoritative even when the captured
  // label, text, resource id, or target name differs between VPN apps.
  return step.optBoolean("vpnServerMenuStep",false) ||
   step.optBoolean("vpnServerSelectStep",false) ||
   step.optBoolean("vpnCountrySelectStep",false) ||
   step.optBoolean("vpnOpenStep",false) ||
   step.optBoolean("vpnNavigationExpanded",false) ||
   step.optBoolean("vpnNavigationReplayClone",false) ||
   step.optString("vpnCountryBoundary").isNotBlank()
 }
 // Only the explicitly recorded Open action hands Android's VPN slot
 // from ClickNoor DNS filtering to the external VPN. Country/server taps are
 // navigation only and must never stop the filter.
 private fun isVpnConnectionTriggerStep(steps:org.json.JSONArray,index:Int):Boolean{
  val step=steps.optJSONObject(index)?:return false
  return step.optBoolean("vpnOpenStep",false)
 }
 private fun stopAiVpnBackgroundMonitor(){
  aiVpnBackgroundMonitor?.let{h.removeCallbacks(it)}
  aiVpnBackgroundMonitor=null
  aiVpnBackgroundBadSamples=0
  aiVpnBackgroundSpeedBadSamples=0
  aiVpnBackgroundLastSpeedCheckAt=0L
 }
 private fun ensureAiVpnBackgroundMonitor(fallbackSteps:org.json.JSONArray){
  if(!aiPlanRunning||aiVpnProfileTestMode||aiVpnQuickRouteTestMode||aiVpnRecoveryActive||!aiVpnExternalTunnelVerified||aiVpnProfileIndex<0)return
  if(aiVpnBackgroundMonitor!=null)return
  val monitor=object:Runnable{
   override fun run(){
    if(!aiPlanRunning||aiVpnProfileTestMode){stopAiVpnBackgroundMonitor();return}
    val monitorPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    if(monitorPrefs.getBoolean("vpnSwitchAdProtectionActive",false)||monitorPrefs.getBoolean("vpnExternalConnectPending",false)){
     h.postDelayed(this,12000L);return
    }
    if(aiPlanPaused||aiPlanPauseRequested||aiWaitingForInternet||aiManualTouchActive){
     h.postDelayed(this,12000L);return
    }
    val active=aiActiveSteps?:fallbackSteps
    val index=aiCurrentStepIndex.coerceIn(0,(active.length()-1).coerceAtLeast(0))
    var serverIndex=-1
    var country=""
    var serverName=""
    for(i in index downTo 0){
     val step=active.optJSONObject(i)?:continue
     if(serverIndex<0&&step.optBoolean("vpnServerSelectStep",false)){
      serverIndex=i
      serverName=step.optString("targetLabel").ifBlank{step.optString("text")}.trim()
      country=step.optString("vpnServerCountryName").trim()
     }
     if(country.isBlank()&&step.optBoolean("vpnCountrySelectStep",false)){
      country=step.optString("vpnCountryName").ifBlank{step.optString("targetLabel")}.trim()
     }
     if(serverIndex>=0&&country.isNotBlank())break
    }
    if(serverIndex<0 && country.isBlank()){h.postDelayed(this,12000L);return}
    val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val profiles=try{org.json.JSONArray(prefs.getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    val pkg=profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty().trim()
    if(pkg.isBlank()){h.postDelayed(this,12000L);return}
    val now=android.os.SystemClock.elapsedRealtime()
    val checkSpeed=now-aiVpnBackgroundLastSpeedCheckAt>=60000L
    if(checkSpeed)aiVpnBackgroundLastSpeedCheckAt=now
    Thread{
     var avg=-1.0
     var successes=0
     var speed=org.json.JSONObject()
     var physicalSpeed=org.json.JSONObject()
     var vpnReady=false
     try{
      vpnReady=aiVpnExternalTunnelVerified&&isExternalVpnReady()&&hasValidatedInternet()
      val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
      val net=cm.allNetworks.firstOrNull{n->val caps=cm.getNetworkCapabilities(n);caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)}
      if(vpnReady&&net!=null){
       val samples=ArrayList<Long>()
       repeat(3){
        var conn:java.net.HttpURLConnection?=null
        try{
         val started=android.os.SystemClock.elapsedRealtime()
         conn=net.openConnection(java.net.URL("https://connectivitycheck.gstatic.com/generate_204")) as java.net.HttpURLConnection
         conn.requestMethod="GET";conn.connectTimeout=2500;conn.readTimeout=2500;conn.useCaches=false
         if(conn.responseCode in 200..299)samples.add(android.os.SystemClock.elapsedRealtime()-started)
        }catch(_:Exception){}finally{try{conn?.disconnect()}catch(_:Exception){}}
       }
       successes=samples.size
       if(samples.isNotEmpty())avg=samples.average()
       if(checkSpeed){
        val token=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("token","").orEmpty()
        speed=measureVpnThroughput(net,token)
        physicalSpeed=measurePhysicalNetworkBaseline(token,fast=true)
       }
      }
     }catch(_:Exception){}
     val down=speed.optDouble("downloadMbps",-1.0)
     val up=speed.optDouble("uploadMbps",-1.0)
     val connectivitySevere=!vpnReady||successes==0||(avg>2200.0&&successes<3)
     val all=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
     val key=if(serverIndex>=0)"$pkg|$country|server:$serverIndex" else "$pkg|$country|country-only"
     val previous=all.optJSONObject(key)
     val previousDown=previous?.optDouble("downloadMbps",-1.0)?:-1.0
     val previousUp=previous?.optDouble("uploadMbps",-1.0)?:-1.0
     val previousBaselineDown=previous?.optDouble("baselineDownloadMbps",-1.0)?:-1.0
     val currentPhysicalDown=physicalSpeed.optDouble("downloadMbps",-1.0)
     val networkDegraded=previousBaselineDown>0.0&&currentPhysicalDown>0.0&&currentPhysicalDown<previousBaselineDown*0.55
     val directDrop=previousDown>0.0&&down>0.0&&down<previousDown*0.35&&
      (previousUp<=0.0||up<=0.0||up<previousUp*0.35)
     val ratioDrop=previousDown>0.0&&previousBaselineDown>0.0&&currentPhysicalDown>0.0&&down>0.0&&
      (down/currentPhysicalDown)<((previousDown/previousBaselineDown)*0.45)
     val speedSevere=checkSpeed&&previousBaselineDown>0.0&&currentPhysicalDown>0.0&&!networkDegraded&&(directDrop||ratioDrop)
     val speedDropPercent=if(previousDown>0.0&&down>0.0)down/previousDown*100.0 else 1000.0
     h.post{
      if(!aiPlanRunning||aiVpnRecoveryActive||aiWaitingForInternet)return@post
      if(checkSpeed)aiVpnBackgroundSpeedBadSamples=if(speedSevere)aiVpnBackgroundSpeedBadSamples+1 else 0
      val speedDropConfirmed=checkSpeed&&speedSevere&&(speedDropPercent<25.0||aiVpnBackgroundSpeedBadSamples>=2)
      val severe=connectivitySevere||speedDropConfirmed
      if(!severe){aiVpnBackgroundBadSamples=0;h.postDelayed(this,12000L);return@post}
      if(!speedDropConfirmed){
       aiVpnBackgroundBadSamples++
       if(aiVpnBackgroundBadSamples<2){statusLabel?.text="مراقبة VPN: ضعف اتصال — إعادة التحقق قبل التبديل";h.postDelayed(this,8000L);return@post}
      }
      val allLatest=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
      val old=allLatest.optJSONObject(key)?:org.json.JSONObject()
      old.put("unit",serverName.ifBlank{country.ifBlank{"دولة"}}).put("unitKey",key)
       .put("grade",if(!vpnReady)"فشل" else "ضعيف")
       .put("passed",vpnReady).put("vpnConnected",isExternalVpnConnected()).put("internetValidated",hasValidatedInternet())
       .put("backgroundMonitor",true).put("checkedAt",System.currentTimeMillis()).put("latencyAverageMs",if(avg>=0)avg else org.json.JSONObject.NULL)
       .put("probeSuccessPercent",successes*100/3).put("networkDegraded",networkDegraded)
       .put("runtimeDropPercent",if(speedDropPercent<1000.0)speedDropPercent else org.json.JSONObject.NULL)
      val sk=speed.keys();while(sk.hasNext()){val k=sk.next();old.put(k,speed.get(k))}
      val pk=physicalSpeed.keys();while(pk.hasNext()){val k=pk.next();old.put("runtimePhysical"+k.replaceFirstChar{it.uppercase()},physicalSpeed.get(k))}
      allLatest.put(key,old);prefs.edit().putString("externalVpnCountryPreflightResults",allLatest.toString()).apply()
      refreshExternalVpnCountryRanking(pkg)
      aiVpnBackgroundBadSamples=0
      stopAiVpnBackgroundMonitor()
      statusLabel?.text=if(serverName.isNotBlank())"ضعف مفاجئ في $serverName — إيقاف مؤقت وتجهيز بديل" else "ضعف مفاجئ في $country — تجهيز دولة بديلة"
      if(!startRecordedVpnRecovery(active,index,forceReconnect=speedDropConfirmed)){
       if(!vpnReady)waitForExternalVpn(active,index)
       else{
        aiPlanPaused=true;aiPausedAtIndex=index
        persistAiResumeCheckpoint(index,"ضعف شديد في السيرفر ولا يوجد بديل محفوظ صالح")
        statusLabel?.text="السيرفر ضعيف ولا يوجد بديل صالح — تم إيقاف المسار عند نفس الخطوة"
       }
      }
     }
    }.start()
   }
  }
  aiVpnBackgroundMonitor=monitor
  h.postDelayed(monitor,5000L)
 }
 private fun startRecordedVpnRecovery(mainSteps:org.json.JSONArray,resumeIndex:Int,forceReconnect:Boolean=false):Boolean{
  if(!aiPlanRunning || aiVpnRecoveryActive)return false
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val profiles=try{org.json.JSONArray(prefs.getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val pkg=profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty().trim()
  val assignments=try{org.json.JSONObject(prefs.getString("externalVpnPathAssignments","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val routeName=assignments.optString(pkg).trim()
  val paths=try{org.json.JSONObject(getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE).getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
  val saved=paths.optJSONArray(routeName)?:return false
  if(pkg.isBlank()||saved.length()==0)return false
  val recoverySource=org.json.JSONArray(saved.toString())
  autoMarkVpnOpenSteps(recoverySource)
  val expanded=positionVpnOpenChecksAfterSelections(expandVpnServerNavigationSteps(recoverySource))
  val route=applyVpnPreflightFastSelection(expanded,pkg)
  if(route.length()==0)return false
  if(forceReconnect){
   val hasAlternative=(0 until route.length()).any{i->
    val candidate=route.optJSONObject(i)?:return@any false
    candidate.optBoolean("enabled",true)&&(
     candidate.optBoolean("vpnServerSelectStep",false)||
      (candidate.optBoolean("vpnCountrySelectStep",false)&&candidate.optBoolean("vpnCountryOnlySelection",false))
    )
   }
   if(!hasAlternative)return false
  }
  aiVpnRecoveryMainSteps=org.json.JSONArray(mainSteps.toString())
  aiVpnRecoveryResumeIndex=resumeIndex.coerceIn(0,(mainSteps.length()-1).coerceAtLeast(0))
  aiVpnRecoveryOriginalSetupCount=aiVpnSetupStepsCount
  aiVpnRecoveryActive=true
  aiVpnRecoveryRequireOpen=forceReconnect
  aiVpnExternalTunnelVerified=false
  prefs.edit().putBoolean("vpnRecoveryActive",true).putString("vpnRecoveryMainSteps",mainSteps.toString())
   .putInt("vpnRecoveryResumeIndex",aiVpnRecoveryResumeIndex).putInt("vpnRecoveryOriginalSetupCount",aiVpnRecoveryOriginalSetupCount)
   .putString("vpnRecoveryPackage",pkg).commit()
  persistAiResumeCheckpoint(aiVpnRecoveryResumeIndex,"تشغيل مسار إعادة اتصال VPN المسجل")
  aiActiveSteps=route;aiVpnSetupStepsCount=route.length()
  aiLastStepStartedAt=0L;aiStepTimingKey="";aiStepStartedAtMs=0L;aiPreDelayAppliedKey=""
  statusLabel?.text="لم يعد VPN تلقائيًا — فتح التطبيق وتشغيل مسار إعادة الاتصال المحفوظ"
  countdownLabel?.text="إعادة الاتصال بنفس تطبيق VPN والدولة والسيرفر المسجل"
  if(stopDnsFilterBeforeExternalVpn{if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested)runAiStep(route,0)})return true
  return try{
   val launch=packageManager.getLaunchIntentForPackage(pkg)?:throw IllegalStateException("VPN app unavailable")
   launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(launch)
   h.postDelayed({if(aiPlanRunning&&aiVpnRecoveryActive&&!aiPlanPaused&&!aiPlanPauseRequested)runAiStep(route,0)},1300L);true
  }catch(e:Exception){
   android.util.Log.w("ClickNoor","Unable to launch saved VPN recovery route",e)
   aiVpnRecoveryActive=false;aiVpnRecoveryRequireOpen=false;aiActiveSteps=mainSteps;aiVpnSetupStepsCount=aiVpnRecoveryOriginalSetupCount
   prefs.edit().putBoolean("vpnRecoveryActive",false).apply();false
  }
 }
 private fun completeRecordedVpnRecovery(){
  if(!aiVpnRecoveryActive||!isExternalVpnReady())return
  val main=aiVpnRecoveryMainSteps?:return
  val resume=aiVpnRecoveryResumeIndex.coerceIn(0,(main.length()-1).coerceAtLeast(0))
  aiVpnRecoveryActive=false;aiVpnRecoveryRequireOpen=false;aiVpnRecoveryMainSteps=null;aiActiveSteps=main;aiVpnSetupStepsCount=aiVpnRecoveryOriginalSetupCount
  aiWaitingForInternet=false;aiInternetWaitRunnable?.let{h.removeCallbacks(it)};aiInternetWaitRunnable=null;releaseInternetWaitScreen()
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  prefs.edit().putBoolean("vpnRecoveryActive",false).remove("vpnRecoveryMainSteps").remove("vpnRecoveryResumeIndex")
   .remove("vpnRecoveryOriginalSetupCount").remove("vpnRecoveryPackage").commit()
  aiCurrentStepIndex=resume;aiPausedAtIndex=resume
  // Keep the pre-disconnect checkpoint, including the original foreground app.
  statusLabel?.text="تم التحقق من عودة VPN — استكمال المسار الأصلي من الخطوة "+(resume+1)
  restoreCheckpointAppThenResume(main,resume)
 }
 private fun waitForRecoveredVpn(){
  if(!aiVpnRecoveryActive||!aiPlanRunning)return
  val poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning||!aiVpnRecoveryActive)return
    if(isExternalVpnReady())completeRecordedVpnRecovery()
    else{statusLabel?.text="انتهى مسار إعادة الاتصال لكن VPN لم يتأكد بعد — انتظار الاتصال دون استكمال المسار العادي";h.postDelayed(this,1200L)}
   }
  }
  h.postDelayed(poll,1200L)
 }
 private fun vpnConnectedKeywordForWait(steps:org.json.JSONArray,index:Int):String{
  for(i in (index-1).coerceAtLeast(0) downTo 0){
   val step=steps.optJSONObject(i)?:continue
   if(step.optBoolean("vpnServerSelectStep",false)||step.optBoolean("vpnCountrySelectStep",false)||step.optBoolean("vpnOpenStep",false)){
    val keyword=step.optString("vpnConnectedKeyword").trim()
    if(keyword.isNotBlank())return keyword
   }
  }
  return ""
 }
 private fun isVpnConnectedKeywordVisible(keyword:String):Boolean{
  if(keyword.isBlank())return false
  val root=rootInActiveWindow?:return false
  val target=keyword.trim().lowercase(java.util.Locale.ROOT)
  val queue=java.util.ArrayDeque<AccessibilityNodeInfo>()
  queue.add(root)
  var visited=0
  try{
   while(queue.isNotEmpty()&&visited<1200){
    val node=queue.removeFirst();visited++
    val text=(node.text?.toString().orEmpty()+" "+node.contentDescription?.toString().orEmpty()).lowercase(java.util.Locale.ROOT)
    if(text.contains(target))return true
    for(i in 0 until node.childCount){node.getChild(i)?.let{queue.add(it)}}
   }
  }catch(_:Exception){}finally{try{root.recycle()}catch(_:Exception){}}
  return false
 }
 private fun waitForExternalVpn(steps:org.json.JSONArray,index:Int){
  if(!aiPlanRunning || aiWaitingForInternet)return
  aiWaitingForInternet=true
  persistAiResumeCheckpoint(index,"انقطاع اتصال VPN — إيقاف المسار لحماية عنوان IP")
  acquireInternetWaitScreen()
  statusLabel?.text="اتصال VPN انقطع — المسار متوقف عند الخطوة "+(index+1)
  countdownLabel?.text="انتظار عودة VPN؛ لن يستكمل المسار عبر الاتصال العادي"
  val waitStartedAt=android.os.SystemClock.elapsedRealtime()
  val connectedKeyword=vpnConnectedKeywordForWait(steps,index)
  var recoveryRouteStarted=false
  val wait=object:Runnable{
   override fun run(){
    val waitPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    if(!aiPlanRunning || aiPlanPaused || aiPlanPauseRequested){
     aiWaitingForInternet=false
     aiInternetWaitRunnable=null
     releaseInternetWaitScreen()
     return
    }
    if(!waitPrefs.getBoolean("vpnManagerEnabled",true) ||
        !waitPrefs.getBoolean("vpnFailClosedEnabled",true)){
     waitPrefs.edit().putBoolean("vpnManagerEnabled",true)
      .putBoolean("vpnFailClosedEnabled",true)
      .putBoolean("protectionAndAdBlockEnabled",true).apply()
    }
    val keywordConfirmed=connectedKeyword.isNotBlank()&&isVpnConnectedKeywordVisible(connectedKeyword)
    val tunnelReady=isExternalVpnReady()
    val connectionConfirmed=tunnelReady&&(connectedKeyword.isBlank()||keywordConfirmed)
    if(connectionConfirmed){
     if(aiVpnRecoveryActive){completeRecordedVpnRecovery();return}
     aiWaitingForInternet=false
     aiInternetWaitRunnable=null
     releaseInternetWaitScreen()
     statusLabel?.text=if(connectedKeyword.isNotBlank())"تأكد ظهور «$connectedKeyword» واتصال VPN — استعادة التطبيق واستكمال المسار" else "عاد اتصال VPN تلقائيًا — استعادة التطبيق واستكمال المسار"
     restoreCheckpointAppThenResume(steps,index)
    }else{
     val waited=android.os.SystemClock.elapsedRealtime()-waitStartedAt
     if(!recoveryRouteStarted && waited>=15000L){
      recoveryRouteStarted=true;aiWaitingForInternet=false;aiInternetWaitRunnable=null;releaseInternetWaitScreen()
      if(startRecordedVpnRecovery(steps,index))return
      aiWaitingForInternet=true
      statusLabel?.text="لم يرجع VPN تلقائيًا ولا يوجد مسار إعادة اتصال صالح محفوظ لهذا التطبيق — المسار متوقف بأمان"
     }else statusLabel?.text=if(recoveryRouteStarted)"مسار إعادة الاتصال يعمل أو ينتظر التحقق — لن يستكمل المسار العادي قبل تأكيد VPN" else "VPN غير متصل — انتظار العودة التلقائية ("+(waited/1000L)+" ثانية) قبل تشغيل خطوات إعادة الاتصال المسجلة"
     h.postDelayed(this,if(connectedKeyword.isNotBlank())450L else 1200L)
    }
   }
  }
  aiInternetWaitRunnable=wait
  // Start the first check immediately; when a keyword is configured, keep checks close together.
  h.postDelayed(wait,if(connectedKeyword.isNotBlank())0L else 1200L)
 }
 private val aiAndroidVpnConsentWaiters=HashSet<String>()
 private fun waitForAndroidVpnConsent(steps:org.json.JSONArray,index:Int,step:org.json.JSONObject){
  val key=aiPlanCyclesDone.toString()+":"+index
  if(!aiAndroidVpnConsentWaiters.add(key))return
  val startedAt=android.os.SystemClock.elapsedRealtime()
  val recordedLabel=step.optString("targetLabel").ifBlank{step.optString("text")}
   .trim().lowercase(java.util.Locale.ROOT)
  val allowedLabels=setOf("ok","allow","موافق","السماح","سماح")
  val preferred=if(recordedLabel in allowedLabels) setOf(recordedLabel) else allowedLabels
  val waitForPrompt=object:Runnable{
   override fun run(){
    if(!aiPlanRunning || aiCurrentStepIndex!=index){
     aiAndroidVpnConsentWaiters.remove(key)
     return
    }
    if(aiPlanPaused || aiPlanPauseRequested || aiManualTouchActive){
     statusLabel?.text="خطوة إذن Android متوقفة مؤقتًا — لن يتم اختيار زر الموافقة"
     h.postDelayed(this,400L)
     return
    }
    var accepted=false
    val root=try{rootInActiveWindow}catch(_:Exception){null}
    try{
     if(root!=null){
      val dialogPackage=root.packageName?.toString().orEmpty()
      val trustedSystemDialog=dialogPackage.contains("vpndialog",true) ||
       dialogPackage in setOf("com.android.settings","com.android.systemui",
        "com.android.permissioncontroller","com.google.android.permissioncontroller")
      if(trustedSystemDialog){
       val labels=ArrayList<String>()
       fun collectVpnDialogText(node:AccessibilityNodeInfo){
        node.text?.toString()?.trim()?.takeIf{it.isNotBlank()}?.let{labels.add(it)}
        node.contentDescription?.toString()?.trim()?.takeIf{it.isNotBlank()}?.let{labels.add(it)}
        for(childIndex in 0 until node.childCount){
         val child=node.getChild(childIndex)?:continue
         try{collectVpnDialogText(child)}finally{child.recycle()}
        }
       }
       collectVpnDialogText(root)
       val dialogText=labels.joinToString(" ").lowercase(java.util.Locale.ROOT)
       val isVpnConsent=listOf("vpn","virtual private network","connection request",
        "set up a vpn","vpn connection","اتصال vpn","شبكة خاصة افتراضية",
        "إعداد اتصال","طلب اتصال vpn").any{dialogText.contains(it)}
       if(isVpnConsent){
        val action=findTextActionNode(root,preferred)
        if(action!=null){
         try{accepted=action.performAction(AccessibilityNodeInfo.ACTION_CLICK)}
         finally{action.recycle()}
        }
       }
      }
     }
    }catch(_:Exception){
     accepted=false
    }finally{root?.recycle()}
    if(accepted){
     aiAndroidVpnConsentWaiters.remove(key)
     statusLabel?.text="تم اختيار زر الموافقة في نافذة VPN النظامية — متابعة المسار"
     h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},500L)
    }else if(android.os.SystemClock.elapsedRealtime()-startedAt>=120000L){
     aiAndroidVpnConsentWaiters.remove(key)
     skipFailedAiStep(steps,index,step.optString("text").ifBlank{"موافقة Android على VPN"},
      "لم تظهر نافذة تأكيد VPN النظامية المطابقة خلال دقيقتين؛ لم يتم الضغط على أي زر بديل")
    }else{
     statusLabel?.text="انتظار نافذة موافقة VPN من Android — تحديد الزر بمكانه الحالي"
     h.postDelayed(this,400L)
    }
   }
  }
  statusLabel?.text="خطوة إذن Android: انتظار نافذة VPN الصحيحة لتحديد زر الموافقة"
  h.post(waitForPrompt)
 }
 private fun resetAiStepRepeatRuntime(steps:org.json.JSONArray,startIndex:Int){
  for(i in 0 until steps.length()){
   val step=steps.optJSONObject(i)?:continue
   step.remove("_repeatDoneRuntime")
   step.remove("_repeatCheckedAtNextIndex")
   steps.put(i,step)
  }
  if(startIndex>0){
   val previous=steps.optJSONObject(startIndex-1)
   if(previous!=null){
    previous.put("_repeatCheckedAtNextIndex",startIndex)
    steps.put(startIndex-1,previous)
   }
  }
 }
 private fun markPreviousStepRepeatHandled(steps:org.json.JSONArray,nextIndex:Int){
  if(nextIndex<=0)return
  val previous=steps.optJSONObject(nextIndex-1)?:return
  previous.remove("_repeatDoneRuntime")
  previous.put("_repeatCheckedAtNextIndex",nextIndex)
  steps.put(nextIndex-1,previous)
 }
  private fun waitAndMeasureVpnTestUnit(steps:org.json.JSONArray,resumeIndex:Int,key:String,name:String,country:String,measureSpeed:Boolean=true){
   val began=android.os.SystemClock.elapsedRealtime()
   val limit=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getLong("externalVpnServerConnectTimeoutMs",30000L).coerceIn(5000L,120000L)
   val connectedKeyword=vpnConnectedKeywordForWait(steps,resumeIndex)
   statusLabel?.text="اختبار $name: فحص فوري لاتصال VPN الحقيقي — مهلة الانتظار حسب الإعداد"
   val poll=object:Runnable{
    var checking=false
    override fun run(){
     if(!aiPlanRunning&&!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode)
     if(checking)return
     val elapsed=android.os.SystemClock.elapsedRealtime()-began
     checking=true
     Thread{
      var verifiedExit=org.json.JSONObject()
      var vpnNetwork:android.net.Network?=null
      try{
       val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
       val vpnNetworks=cm.allNetworks.filter{n->val caps=cm.getNetworkCapabilities(n);caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)&&caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)}
       for(candidate in vpnNetworks){
        val proof=inspectVpnExit(candidate,fast=true)
        if(proof.optString("exitCheckStatus")=="verified"&&proof.optString("exitIp").isNotBlank()){
         vpnNetwork=candidate;verifiedExit=proof;break
        }
       }
      }catch(_:Exception){}
      val actualVpnReady=verifiedExit.optString("exitCheckStatus")=="verified"&&verifiedExit.optString("exitIp").isNotBlank()
      h.post{
       checking=false
       if(!aiPlanRunning&&!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode)return@post
       val keywordSeen=connectedKeyword.isBlank()||isVpnConnectedKeywordVisible(connectedKeyword)
       // A saved UI keyword is diagnostic only; it must not veto a proven VPN tunnel.
       if(actualVpnReady&&vpnNetwork!=null){
        Thread{
         val r=org.json.JSONObject().put("unit",name).put("unitKey",key).put("country",country).put("expectedCountry",country)
          .put("connectedKeyword",connectedKeyword).put("keywordConfirmed",keywordSeen).put("checkedAt",System.currentTimeMillis())
          .put("connectWaitMs",elapsed).put("timeoutMs",limit).put("vpnConnected",true).put("internetValidated",true).put("passed",true)
         val exitKeys=verifiedExit.keys();while(exitKeys.hasNext()){val k=exitKeys.next();r.put(k,verifiedExit.get(k))}
         if(!measureSpeed){
          r.put("grade","غير مقاس").put("speedStatus","skipped_by_quick_test")
          h.post{
           val p=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
           val all=try{org.json.JSONObject(p.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
           all.put(key,r);p.edit().putString("externalVpnCountryPreflightResults",all.toString()).apply()
           statusLabel?.text="$name: تم تأكيد اتصال VPN الحقيقي — اختبار سريع دون قياس السرعة"
           if(aiPlanRunning||aiVpnProfileTestMode||aiVpnQuickRouteTestMode)runAiStep(steps,resumeIndex)
          }
          return@Thread
         }
         // Full preflight must finish measuring this exact server before the
         // route advances to another server; otherwise measurements can overlap.
         h.post{if(aiPlanRunning||aiVpnProfileTestMode)statusLabel?.text="$name: تم تأكيد الاتصال — قياس الاستجابة والسرعة قبل الانتقال للسيرفر التالي"}
         val samples=ArrayList<Long>()
         repeat(1){var connection:java.net.HttpURLConnection?=null
          try{val t=android.os.SystemClock.elapsedRealtime()
           connection=vpnNetwork!!.openConnection(java.net.URL("https://connectivitycheck.gstatic.com/generate_204")) as java.net.HttpURLConnection
           connection.requestMethod="GET";connection.connectTimeout=1800;connection.readTimeout=1800;connection.useCaches=false
           if(connection.responseCode in 200..299)samples.add(android.os.SystemClock.elapsedRealtime()-t)
          }catch(_:Exception){}finally{try{connection?.disconnect()}catch(_:Exception){}}
         }
         val avg=if(samples.isNotEmpty())samples.average() else -1.0
         val jitter=if(samples.size>1)samples.zipWithNext().map{kotlin.math.abs(it.second-it.first).toDouble()}.average() else -1.0
         val token=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("token","").orEmpty()
         // Baseline on physical Wi-Fi/mobile immediately before this server/country VPN test.
         val baseline=getSavedExternalVpnPreflightBaseline(token,fast=true)
         val speed=measureVpnThroughput(vpnNetwork!!,token,fast=true)
         val relativePercent=vpnRelativeSpeedPercent(speed,baseline)
         val down=speed.optDouble("downloadMbps",0.0);val stable=samples.size*100
         // A proven VPN exit IP is valid even when the latency probe endpoint is blocked.
         // Use measured throughput as the fallback quality signal in that case.
         val rawGrade=if(samples.size<2){
          when{down>=10.0->"ممتاز";down>=5.0->"قوي";down>=2.0->"متوسط";down>0.0->"ضعيف";else->"غير مكتمل"}
         }else if(avg<250&&down>=10&&stable>=90)"ممتاز" else if(avg<400&&down>=5&&stable>=80)"قوي" else if(avg<700&&down>=2&&stable>=60)"متوسط" else if(down>0.0)"ضعيف" else "غير مكتمل"
         val grade=adjustVpnGradeForBaseline(rawGrade,relativePercent,baseline)
         r.put("latencyAverageMs",if(avg>=0)avg else org.json.JSONObject.NULL).put("latencyJitterMs",if(jitter>=0)jitter else org.json.JSONObject.NULL)
          .put("probeSuccessPercent",stable).put("latencySamples",samples.size).put("grade",grade)
          .put("vpnVsBaseDownloadPercent",if(relativePercent>=0)relativePercent else org.json.JSONObject.NULL)
         val bk=baseline.keys();while(bk.hasNext()){val k=bk.next();r.put("baseline"+k.replaceFirstChar{it.uppercase()},baseline.get(k))}
         val sk=speed.keys();while(sk.hasNext()){val k=sk.next();r.put(k,speed.get(k))}
         h.post{
          val p=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
          val all=try{org.json.JSONObject(p.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
          all.put(key,r);p.edit().putString("externalVpnCountryPreflightResults",all.toString()).apply()
          refreshExternalVpnCountryRanking(aiVpnTestPackage)
          statusLabel?.text="$name: $grade — اكتمل فحص السرعة"
          if(aiPlanRunning||aiVpnProfileTestMode)runAiStep(steps,resumeIndex)
         }
        }.start()
       }else if(elapsed<limit){
        statusLabel?.text="اختبار $name: فحص اتصال VPN الحقيقي... الوقت المتبقي ضمن المهلة المحددة"
        h.postDelayed(this,50L)
       }else{
        val r=org.json.JSONObject().put("unit",name).put("unitKey",key).put("country",country).put("expectedCountry",country)
         .put("checkedAt",System.currentTimeMillis()).put("connectWaitMs",elapsed).put("timeoutMs",limit)
         .put("vpnConnected",false).put("internetValidated",false).put("passed",false).put("grade","غير مكتمل")
         .put("status","connection_not_confirmed").put("failureReason","انتهت مهلة الانتظار دون تأكيد اتصال VPN الحقيقي؛ لم يتم تقييم السرعة")
        val p=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
        val all=try{org.json.JSONObject(p.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
        all.put(key,r);p.edit().putString("externalVpnCountryPreflightResults",all.toString()).apply()
        statusLabel?.text="$name: لم يكتمل الاتصال — غير مصنف ضعيفًا"
        if(aiPlanRunning||aiVpnProfileTestMode)runAiStep(steps,resumeIndex)
       }
      }
     }.start()
    }
   }
   h.post(poll)
  }
  private fun rotateGalleryImageThen(after:()->Unit){
  if(!GalleryImageRotation.isEnabled(this)){after();return}
  Thread{
   val result=GalleryImageRotation.rotateForNextCycle(this)
   h.post{
    if(!result.ok)android.widget.Toast.makeText(this,result.message,android.widget.Toast.LENGTH_LONG).show()
    after()
   }
  }.start()
 }

 private fun runAiStep(steps:org.json.JSONArray,index:Int){
  if(!aiPlanRunning)return
  val dispatchAttemptPrefix="$diagnosticRouteStartedAt:$aiPlanCyclesDone:$index:${(aiCycleRetryAttempts[index] ?: 0)+1}:"
  aiVpnNavigationDispatchInFlight.removeAll{!it.startsWith(dispatchAttemptPrefix)}
  val diagnosticMode=when {
   aiVpnQuickRouteTestMode -> "quick_test"
   aiVpnSpeedInspectionMode -> "instant_check"
   aiVpnProfileTestMode -> "vpn_profile_test"
   else -> "normal_route"
  }
  val diagnosticExecutionId=diagnosticRouteStartedAt
  val diagnosticStep=steps.optJSONObject(index)
  val diagnosticOptions=listOf("enabled","vpnCountrySelectStep","vpnCountryOnceForServers","vpnServerSelectStep","vpnOpenStep","vpnOpenOncePerEntry","vpnServerMenuStep","androidPermissionStep","temporaryAdProtectionStep","waitForTarget","waitForCoverToPass","coordinateOnly","captureNumericId","numberedFileByCycle","verifyAppExit")
   .filter{diagnosticStep?.has(it)==true}
   .joinToString(","){key->key+"="+diagnosticStep?.optBoolean(key,false)}
  val diagnosticRouteName=aiRunEditableRouteName.ifBlank{getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty()}
  val diagnosticStepSignature=listOf(diagnosticStep?.optString("type").orEmpty(),diagnosticStep?.optString("targetLabel").orEmpty(),diagnosticStep?.optString("text").orEmpty(),diagnosticStep?.optString("x").orEmpty(),diagnosticStep?.optString("y").orEmpty()).joinToString("|")
  val diagnosticStepId=diagnosticStep?.optString("diagnosticStepId").orEmpty().ifBlank{"sig:"+diagnosticStepSignature.hashCode().toUInt().toString(16)}
  val diagnosticAttempt=(aiCycleRetryAttempts[index] ?: 0)+1
  ClickNoorDiagnostics.log(this,"route_execution","step_runtime_input_received",
   "executionId=$diagnosticExecutionId; mode=$diagnosticMode; route=$diagnosticRouteName; step=${index+1}; stepId=$diagnosticStepId; attempt=$diagnosticAttempt; type=${diagnosticStep?.optString("type").orEmpty()}; enabled=${diagnosticStep?.optBoolean("enabled",true)}; options=$diagnosticOptions")
  val diagnosticTarget=when{
   diagnosticStep?.optBoolean("vpnCountrySelectStep",false)==true -> "country:"+diagnosticStep.optString("vpnCountryName").take(80)
   diagnosticStep?.optBoolean("vpnServerSelectStep",false)==true -> "server:"+diagnosticStep.optString("vpnServerName").ifBlank{diagnosticStep.optString("targetLabel")}.take(80)
   else -> if(diagnosticStep?.optString("targetLabel").orEmpty().isNotBlank())"named_target" else "coordinate_or_action"
  }
  ClickNoorDiagnostics.log(this,"route_step","step_entered","index=$index; type=${diagnosticStep?.optString("type").orEmpty()}; target=$diagnosticTarget; coordinates=${diagnosticStep?.has("x")==true && diagnosticStep.has("y")}")
  // No background VPN quality scans during route repeats. The full preflight test
  // owns connection/IP/speed checks; normal playback only consumes its saved results.
  // Repeat the entire previous action, not just its tap count. This boundary is
  // shared by taps, long presses, swipes and other completed actions. Search
  // steps retain their existing dedicated search/branch behavior unchanged.
  if(index>0){
   val previous=steps.optJSONObject(index-1)
   if(previous!=null && previous.optString("type")!="word_search" &&
      previous.optInt("_repeatCheckedAtNextIndex",-1)!=index){
    val total=previous.optInt("repeatStepCount",1).coerceIn(1,100)
    val done=previous.optInt("_repeatDoneRuntime",0)
    if(done<total-1){
     previous.put("_repeatDoneRuntime",done+1);steps.put(index-1,previous)
     statusLabel?.text="تكرار الخطوة رقم ${index} — ${done+2} من $total"
     runAiStep(steps,index-1)
     return
    }else{
     previous.remove("_repeatDoneRuntime")
     previous.put("_repeatCheckedAtNextIndex",index)
     steps.put(index-1,previous)
    }
   }
  }
  if(aiVpnRecoveryActive && isExternalVpnReady() && !aiVpnRecoveryRequireOpen){completeRecordedVpnRecovery();return}
  // androidPermissionStep is metadata only: replay this recorded tap/gesture
  // through the ordinary route engine at its exact position. It does not grant
  // or bypass Android consent; the user-recorded action is the consent action.
  // Evaluate each marked country/server unit after its final navigation step.
  // Include Instant Check as well as profile and quick tests; otherwise the route
  // completes globally without ever waiting for the first selected country's VPN.
  if(index>0 && (aiVpnProfileTestMode || aiVpnSpeedInspectionMode || aiVpnQuickRouteTestMode)){
   val done=steps.optJSONObject(index-1)
   if(done?.optBoolean("_vpnTestUnitBoundary",false)==true){val key=done.optString("_vpnTestUnitKey")
    if(key.isNotBlank()&&aiVpnCountryCheckKeys.add("unit:"+key)){waitAndMeasureVpnTestUnit(steps,index,key,done.optString("_vpnTestUnitName").ifBlank{"وحدة VPN"},done.optString("_vpnTestUnitCountry").trim(),!aiVpnQuickRouteTestMode);return}}
  }
  // Runtime fallback: when a country selector is followed by ordinary navigation
  // taps and then another country selector, verify the preceding country before
  // dispatching the next selector. This protects Instant Check if a positional
  // boundary marker was lost while composing the VPN setup and route arrays.
  if(index>0 && (aiVpnProfileTestMode || aiVpnSpeedInspectionMode || aiVpnQuickRouteTestMode)){
   val current=steps.optJSONObject(index)
   if(current?.optBoolean("vpnCountrySelectStep",false)==true){
    val previousCountryIndex=(index-1 downTo 0).firstOrNull{j->
     steps.optJSONObject(j)?.optBoolean("vpnCountrySelectStep",false)==true
    }?:-1
    if(previousCountryIndex>=0){
     val hasServer=(previousCountryIndex+1 until index).any{j->
      steps.optJSONObject(j)?.optBoolean("vpnServerSelectStep",false)==true
     }
     val previousCountry=steps.optJSONObject(previousCountryIndex)
     val countryName=previousCountry?.optString("vpnCountryName").orEmpty()
      .ifBlank{previousCountry?.optString("targetLabel").orEmpty()}
      .ifBlank{previousCountry?.optString("text").orEmpty()}.trim()
     val key="$aiVpnTestPackage|$countryName|country-only|runtime-before:$index"
     if(!hasServer && countryName.isNotBlank() && aiVpnCountryCheckKeys.add("unit:"+key)){
      ClickNoorDiagnostics.log(this,"vpn_test","country_unit_runtime_fallback_triggered",
       "country=$countryName; nextCountry="+current.optString("vpnCountryName").ifBlank{current.optString("targetLabel")}+
       "; boundaryStep="+(index+1)+"; reason=missing_or_lost_positional_boundary")
      waitAndMeasureVpnTestUnit(steps,index,key,countryName,countryName,!aiVpnQuickRouteTestMode)
      return
     }
    }
   }
  }
  if(false){ // Do not inspect VPN during normal route repeats; use preflight cache only.
   val endStep=steps.optJSONObject(index-1)
   val countryName=endStep?.optString("vpnCountryName").orEmpty().trim()
   if(endStep?.optString("vpnCountryBoundary")=="end" && countryName.isNotBlank()){
    val hasStart=(0 until index-1).any{j->
     val candidate=steps.optJSONObject(j)
     candidate!=null && candidate.optString("vpnCountryBoundary")=="start" &&
      candidate.optString("vpnCountryName").equals(countryName,true)
    }
    val key="$aiVpnTestPackage|$countryName|$index"
    if(hasStart && aiVpnCountryCheckKeys.add(key)){
     Thread {
     val cmExit=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
     val vpnExitNetwork=cmExit.allNetworks.firstOrNull{network->
      val caps=cmExit.getNetworkCapabilities(network)
      caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
       caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
     }
     val exit=if(vpnExitNetwork!=null)inspectVpnExit(vpnExitNetwork)
      else org.json.JSONObject().put("exitCheckStatus","vpn_or_internet_unavailable")
     // A successful public-IP request through the VPN network proves usable connectivity.
     val internet=exit.optString("exitCheckStatus")=="verified"&&exit.optString("exitIp").isNotBlank()
     val vpn=internet
     val actualCountry=exit.optString("exitCountry")
     val actualExitIp=exit.optString("exitIp")
     val pkg=if(aiVpnTestPackage.isNotBlank())aiVpnTestPackage else {
      val profiles=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
      profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty()
     }
     val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
     val results=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
     // Compare globally with the last accepted public exit, across VPN apps.
     // Failed, duplicate, and unknown checks never replace the accepted address.
     val previousExitIp=prefs.getString("externalVpnLastAcceptedExitIp","").orEmpty()
     val duplicateExit=actualExitIp.isNotBlank() && previousExitIp.isNotBlank() && actualExitIp==previousExitIp
     val exitUsable=exit.optString("exitCheckStatus")=="verified"
     val baseResult=org.json.JSONObject()
      .put("country",countryName).put("package",pkg).put("passed",vpn&&internet&&(!exitUsable||!duplicateExit))
      .put("vpnConnected",vpn).put("internetValidated",internet)
      .put("duplicateExit",duplicateExit).put("previousExitIp",if(duplicateExit)previousExitIp else "")
      .put("expectedCountry",countryName).put("endStep",index).put("checkedAt",System.currentTimeMillis())
      .put("measurement","VPN + internet validation + consecutive public exit IP deduplication when available")
     val exitKeys=exit.keys()
     while(exitKeys.hasNext()){val exitKey=exitKeys.next();baseResult.put(exitKey,exit.get(exitKey))}
     results.put("$pkg|$countryName",baseResult)
     val resultEdit=prefs.edit().putString("externalVpnCountryPreflightResults",results.toString())
     if(vpn&&internet&&exitUsable&&!duplicateExit)resultEdit.putString("externalVpnLastAcceptedExitIp",actualExitIp)
     resultEdit.apply()
     val connectionStatus=when{
      !vpn->"فشل اتصال VPN لدولة $countryName"
      !internet->"لا يوجد إنترنت عبر VPN لدولة $countryName"
      duplicateExit->"عنوان الخروج مكرر ("+actualExitIp+") — استبعاد هذا الخروج وتجربة التالي"
      !exitUsable->"تعذر قراءة IP الخروج؛ الاتصال مستمر ويُقبل دون مقارنة الدولة"
      else->"اتصال ناجح — خروج "+actualExitIp+" ("+actualCountry.ifBlank{countryName.ifBlank{"دولة غير محددة"}}+") — قياس الاستجابة والسرعة"
     }
     h.post{if(aiPlanRunning||aiVpnProfileTestMode)statusLabel?.text=connectionStatus}
     if(aiPlanRunning && (!vpn || !internet)){
      val runtimePoor=try{org.json.JSONObject(prefs.getString("externalVpnRuntimePoorCountries","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
      runtimePoor.put(pkg+"|"+countryName,org.json.JSONObject()
       .put("reason",if(!vpn)"vpn_disconnected" else "vpn_internet_unavailable")
       .put("vpnConnected",vpn).put("internetValidated",internet).put("checkedAt",System.currentTimeMillis()))
      prefs.edit().putString("externalVpnRuntimePoorCountries",runtimePoor.toString()).apply()
      h.post{if(aiPlanRunning)statusLabel?.text="اتصال VPN/الإنترنت غير متاح في $countryName — متابعة اختيار السيرفر/الدولة التالية المسجلة"}
     }
     val shouldMeasureVpnSpeed=aiVpnSpeedInspectionMode || (!aiVpnProfileTestMode && !aiVpnQuickRouteTestMode)
     if(vpn && internet && shouldMeasureVpnSpeed && ((aiVpnProfileTestMode && (!exitUsable || !duplicateExit)) || aiPlanRunning)){
      Thread {
       val samples=ArrayList<Long>()
       repeat(3){
        var connection:java.net.HttpURLConnection?=null
        try{
         val probeStart=android.os.SystemClock.elapsedRealtime()
         val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
         val vpnNetwork=cm.allNetworks.firstOrNull{network->
          val caps=cm.getNetworkCapabilities(network)
          caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
           caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
         }?:throw IllegalStateException("VPN network unavailable for latency probe")
         connection=(vpnNetwork.openConnection(java.net.URL("https://connectivitycheck.gstatic.com/generate_204")) as java.net.HttpURLConnection).apply{
          requestMethod="GET";connectTimeout=2500;readTimeout=2500;useCaches=false
          setRequestProperty("Cache-Control","no-cache")
         }
         val code=connection.responseCode
         val elapsed=android.os.SystemClock.elapsedRealtime()-probeStart
         if(code in 200..299)samples.add(elapsed)
        }catch(_:Exception){
        }finally{try{connection?.disconnect()}catch(_:Exception){}}
       }
       val average=if(samples.isNotEmpty())samples.average() else -1.0
       val jitter=if(samples.size>1)samples.zipWithNext().map{ kotlin.math.abs(it.second-it.first).toDouble() }.average() else -1.0
       val stability=samples.size*100/3
       val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
       val activeVpn=cm.allNetworks.firstOrNull{network->
        val caps=cm.getNetworkCapabilities(network)
        caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
       }
       val token=getSharedPreferences("clicknoor_account",MODE_PRIVATE).getString("token","").orEmpty()
       // Measure physical Wi-Fi/mobile speed first for this country.
       val baseline=getSavedExternalVpnPreflightBaseline(token,fast=false)
       val throughput=if(activeVpn!=null)measureVpnThroughput(activeVpn,token) else org.json.JSONObject().put("speedStatus","vpn_network_missing")
       ClickNoorDiagnostics.log(this@ClickAccessibilityService,"vpn_speed","vpn_country_speed_measured","country=$countryName; downloadMbps=${throughput.optDouble("downloadMbps",-1.0)}; uploadMbps=${throughput.optDouble("uploadMbps",-1.0)}; status=${throughput.optString("speedStatus")}")
       val relativePercent=vpnRelativeSpeedPercent(throughput,baseline)
       h.post{
        val latest=try{org.json.JSONObject(prefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
        val record=latest.optJSONObject("$pkg|$countryName")?:org.json.JSONObject(baseResult.toString())
        val countryDown=throughput.optDouble("downloadMbps",0.0)
         val rawCountryGrade=when {
          !record.optBoolean("passed",false) -> "فشل"
          average<250 && countryDown>=10 && stability>=90 -> "ممتاز"
          average<400 && countryDown>=5 && stability>=80 -> "قوي"
          average<700 && countryDown>=2 && stability>=60 -> "متوسط"
          else -> "ضعيف"
         }
         val countryGrade=adjustVpnGradeForBaseline(rawCountryGrade,relativePercent,baseline)
         record.put("grade",countryGrade).put("country",countryName).put("unit",countryName)
          .put("vpnVsBaseDownloadPercent",if(relativePercent>=0)relativePercent else org.json.JSONObject.NULL)
         record.put("latencyAverageMs",if(average>=0)average else org.json.JSONObject.NULL)
         .put("latencyJitterMs",if(jitter>=0)jitter else org.json.JSONObject.NULL)
         .put("probeSuccessPercent",stability).put("latencySamples",samples.size)
        val baselineKeys=baseline.keys()
        while(baselineKeys.hasNext()){val baselineKey=baselineKeys.next();record.put("baseline"+baselineKey.replaceFirstChar{it.uppercase()},baseline.get(baselineKey))}
        val speedKeys=throughput.keys()
        while(speedKeys.hasNext()){val speedKey=speedKeys.next();record.put(speedKey,throughput.get(speedKey))}
        latest.put("$pkg|$countryName",record)
        prefs.edit().putString("externalVpnCountryPreflightResults",latest.toString()).apply()
        refreshExternalVpnCountryRanking(pkg)
        val down=throughput.optDouble("downloadMbps",0.0)
        val up=throughput.optDouble("uploadMbps",0.0)
        val speedText=if(down>0&&up>0)" • تنزيل "+String.format(java.util.Locale.US,"%.1f",down)+" Mbps / رفع "+String.format(java.util.Locale.US,"%.1f",up)+" Mbps" else " • السرعة: "+throughput.optString("speedStatus","غير متاحة")
        // During an actual route, distinguish severe unusable performance from
        // ordinary/slight slowness. Only severe measurements trigger a switch
        // to the next already-recorded VPN server/country in this route.
        val severeLatency=average>=1800.0
        val severeStability=samples.size<2
        val severeThroughput=down>0.0 && up>0.0 && down<0.75 && up<0.75
        val severeRuntime=aiPlanRunning && (severeLatency || severeStability || severeThroughput)
        if(severeRuntime){
         val reason=when{
          severeLatency->"استجابة شديدة البطء ("+average.toLong()+" ms)"
          severeStability->"اتصال غير مستقر"
          else->"سرعة تنزيل ورفع منخفضة جدًا"
         }
         statusLabel?.text="أداء VPN ضعيف جدًا في "+countryName+" — "+reason+"؛ الانتقال للسيرفر/الدولة التالية المسجلة"
         val runtimePrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
         val poor=try{org.json.JSONObject(runtimePrefs.getString("externalVpnRuntimePoorCountries","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
         poor.put(pkg+"|"+countryName,org.json.JSONObject().put("reason",reason)
          .put("latencyAverageMs",if(average>=0)average else org.json.JSONObject.NULL)
          .put("probeSuccessPercent",stability).put("downloadMbps",if(down>0)down else org.json.JSONObject.NULL)
          .put("uploadMbps",if(up>0)up else org.json.JSONObject.NULL).put("checkedAt",System.currentTimeMillis()))
         runtimePrefs.edit().putString("externalVpnRuntimePoorCountries",poor.toString()).apply()
        }else{
         statusLabel?.text=if(samples.isNotEmpty())"دولة "+countryName+": استجابة "+average.toLong()+" ms — ثبات "+stability+"%"+speedText else "تعذر قياس استجابة دولة "+countryName+speedText
        }
        // Background-only measurement: the route executor has already
        // continued synchronously and must never be re-entered from this worker.
       }
      }.start()
      }
     }.start()
    }else if(!hasStart){
     statusLabel?.text="مقطع الدولة $countryName بلا علامة بداية؛ لم تُسجل له نتيجة منفصلة"
    }
   }
  }
  val runPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  // During real runs, skip only country segments that the preflight explicitly
  // marked failed. Unmarked countries and legacy routes remain untouched.
  if(!aiVpnProfileTestMode && !aiVpnQuickRouteTestMode && aiVpnProfileIndex>=0){
   val current=steps.optJSONObject(index)
   val boundaryCountry=current?.optString("vpnCountryName").orEmpty().trim()
   if(current?.optString("vpnCountryBoundary")=="start" && boundaryCountry.isNotBlank()){
    val profiles=try{org.json.JSONArray(runPrefs.getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    val pkg=profiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty()
    val countryResults=try{org.json.JSONObject(runPrefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val result=countryResults.optJSONObject("$pkg|$boundaryCountry")
    if(result!=null && !result.optBoolean("passed",false)){
     val endIndex=(index+1 until steps.length()).firstOrNull{j->
      val candidate=steps.optJSONObject(j)
      candidate!=null && candidate.optString("vpnCountryBoundary")=="end" &&
       candidate.optString("vpnCountryName").equals(boundaryCountry,true)
     }
     if(endIndex!=null){
      statusLabel?.text="تم تجاوز الدولة "+boundaryCountry+" لأنها فشلت في الفحص المسبق — الانتقال للدولة التالية"
      h.post{if(aiPlanRunning)runAiStep(steps,endIndex+1)}
      return
     }
    }
   }
  }
  val currentVpnStep=steps.optJSONObject(index)
  val routeUsesExternalVpn=aiVpnProfileIndex>=0 || aiVpnSetupStepsCount>0
  // Apply the same DNS-protection handoff during normal runs and both
  // full/quick VPN tests. Testing must not bypass the recorded Open-only stop.
  val vpnProtectionRequired=routeUsesExternalVpn &&
   runPrefs.getBoolean("vpnManagerEnabled",true) &&
   runPrefs.getBoolean("vpnFailClosedEnabled",true)
  // Keep ClickNoor DNS filtering active throughout external VPN app launch
  // and all country/server navigation. Stop it only immediately before the
  // recorded Open action, because Android permits only one active VPN tunnel.
  // Clear the hand-off latch only after Android confirms the external VPN tunnel.
  if(runPrefs.getBoolean("vpnExternalConnectPending",false) && isExternalVpnReady()){
   runPrefs.edit().putBoolean("vpnExternalConnectPending",false).commit()
  }
  val vpnNavigationStep=currentVpnStep?.let{isVpnControlStep(it)}==true
  val vpnSwitchFilterActive=runPrefs.getBoolean("vpnSwitchAdProtectionActive",false)
  val vpnExternalConnectPending=runPrefs.getBoolean("vpnExternalConnectPending",false)
  if(vpnSwitchFilterActive && isVpnConnectionTriggerStep(steps,index) && !vpnExternalConnectPending){
   ClickNoorDiagnostics.log(this,"vpn_protection","dns_stop_before_open","stepIndex=$index")
   // Stop the built-in VPN immediately before the country/server/Open tap that
   // starts the external connection. The latch prevents DNS from restarting
   // when this exact same route step is resumed after the stop delay.
   runPrefs.edit().putBoolean("vpnExternalConnectPending",true)
    .putBoolean("vpnSwitchAdProtectionActive",false).commit()
   if(stopDnsFilterBeforeExternalVpn{if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested)runAiStep(steps,index)}){
    return
   }
  }
  val dnsSuppressedForThisRepeat=runPrefs.getBoolean("vpnDnsSuppressedUntilNextExternalCycle",false)
  if(vpnNavigationStep && vpnProtectionRequired && !vpnSwitchFilterActive && !vpnExternalConnectPending && !dnsSuppressedForThisRepeat){
   try{
    val start=Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
    if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
    runPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true)
     .putBoolean("vpnSwitchAdProtectionActive",true).commit()
    statusLabel?.text="حجب DNS المؤقت يعمل أثناء تبديل الدولة/السيرفر"
    h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},900L)
   }catch(e:Exception){
    runPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",false).putBoolean("vpnSwitchAdProtectionActive",false).apply()
    aiPlanPaused=true;aiPausedAtIndex=index
    statusLabel?.text="تعذر تشغيل الحجب أثناء تبديل VPN — أوقف المسار بأمان"
    android.util.Log.e("ClickNoor","Failed to start VPN-switch DNS protection",e)
   }
   return
  }
  // A marked ad step temporarily takes Android's single VPN slot for
  // ClickNoor DNS filtering. After that step, restore the selected external
  // VPN through the user's recorded reconnect route before resuming the path.
  // Consecutive marked ad steps share one temporary DNS VPN session.
  // Restore the external VPN only after the final marked step has completed.
  if(index>0 && steps.optJSONObject(index-1)?.optBoolean("temporaryAdProtectionStep",false)==true &&
     currentVpnStep?.optBoolean("temporaryAdProtectionStep",false)!=true &&
     runPrefs.getBoolean("vpnAdProtectionStepActive",false)){
   runPrefs.edit().putBoolean("vpnAdProtectionStepActive",false).commit()
   // Persist the exact next step BEFORE disconnecting the temporary DNS VPN.
   // If Android restores the external VPN by itself, resume here. If not,
   // waitForExternalVpn starts the recorded recovery route after its timeout.
   aiCurrentStepIndex=index
   aiPausedAtIndex=index
   persistAiResumeCheckpoint(index,"انتهت خطوة الحجب — انتظار عودة VPN واستكمال نفس موضع المسار")
   statusLabel?.text="انتهت خطوة الإعلانات — إيقاف الحجب والعودة إلى آخر موضع محفوظ"
   if(stopDnsFilterBeforeExternalVpn{if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested)waitForExternalVpn(steps,index)}){
    return
   }
   waitForExternalVpn(steps,index)
   return
  }
  if(currentVpnStep?.optBoolean("temporaryAdProtectionStep",false)==true &&
     !runPrefs.getBoolean("vpnAdProtectionStepActive",false) &&
     !dnsSuppressedForThisRepeat){
   if(!routeUsesExternalVpn){
    aiPlanPaused=true;aiPausedAtIndex=index
    statusLabel?.text="خطوة الحجب المؤقت تتطلب تشغيل ملف VPN خارجي في هذا المسار"
    return
   }
   try{
    val start=Intent(this,ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
    if(android.os.Build.VERSION.SDK_INT>=26)startForegroundService(start) else startService(start)
    runPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",true).putBoolean("vpnAdProtectionStepActive",true).commit()
    statusLabel?.text="الحجب المدمج يعمل لهذه الخطوة فقط — تنفيذ خطوة الإعلانات"
    h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},900L)
   }catch(e:Exception){
    runPrefs.edit().putBoolean("clickNoorDnsVpnEnabled",false).putBoolean("vpnAdProtectionStepActive",false).apply()
    aiPlanPaused=true;aiPausedAtIndex=index
    statusLabel?.text="تعذر تشغيل الحجب المدمج — أوقف المسار بأمان"
    android.util.Log.e("ClickNoor","Failed to start temporary DNS protection",e)
   }
   return
  }
  // If the recorded route has an explicit Open step, keep the existing
  // repeat behavior: that step owns connection initiation and its normal flow.
  // If Open is absent, country/server selection is the connection trigger.
  // Wait for Android's external VPN tunnel at the first step after the VPN
  // navigation segment (aiVpnSetupStepsCount), without adding or replaying Open.
  // Dedicated VPN tests and explicit recovery routes retain their existing gate.
  val routeHasExplicitVpnOpen=(0 until steps.length()).any{stepIndex->
   steps.optJSONObject(stepIndex)?.optBoolean("vpnOpenStep",false)==true
  }
  val normalRepeatSkipsVpnReadyGate=aiVpnProfileIndex>=0 &&
   routeHasExplicitVpnOpen &&
   !aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnSpeedInspectionMode&&!aiVpnRecoveryActive
  if(normalRepeatSkipsVpnReadyGate && !isVpnControlStep(currentVpnStep) && !isExternalVpnReady()){
   val homeBoundary=(0 until steps.length()).firstOrNull{j->
    steps.optJSONObject(j)?.optBoolean("_vpnReturnHomeBeforeNormalRoute",false)==true
   }?:-1
   if(index==homeBoundary+1){
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_repeat_started_without_connection_wait",
     "repeat="+(aiPlanCyclesDone+1)+"; firstNormalStep="+(index+1)+"; vpnTransport=false; connectionVerification=skipped; action=continue_normal_route")
   }
  }
  if(vpnProtectionRequired && index>=aiVpnSetupStepsCount &&
     !isVpnControlStep(currentVpnStep) && !normalRepeatSkipsVpnReadyGate && !isExternalVpnReady()){
   waitForExternalVpn(steps,index)
   return
  }
  if(aiDeferredTargetReady && aiDeferredTargetSteps===steps){
   val deferred=aiDeferredTargetStep
   val deferredIndex=aiDeferredTargetIndex
   val label=listOf("targetLabel","text","contentDescription","recognizedImageName","imageLabel","visualLabel")
    .map{deferred?.optString(it).orEmpty().trim()}
    .firstOrNull{it.isNotBlank()}.orEmpty()
   val savedViewId=deferred?.optString("viewIdResourceName").orEmpty()
    .ifBlank{deferred?.optString("viewId").orEmpty()}
   val center=if(label.isNotBlank())currentBoundsCenter(label,savedViewId) else null
   if(deferred!=null && center!=null){
    aiDeferredTargetReady=false
    aiDeferredTargetSteps=null;aiDeferredTargetStep=null;aiDeferredTargetIndex=-1
    aiDeferredTargetWatcher?.let{h.removeCallbacks(it)};aiDeferredTargetWatcher=null
    val delayedStep=org.json.JSONObject(deferred.toString())
     .put("x",center.first.toDouble()).put("y",center.second.toDouble())
     .put("coordinateOnly",true).put("monitor",false)
    statusLabel?.text="ظهر الهدف المؤجل — تنفيذ الخطوة رقم "+(deferredIndex+1)+" ثم استكمال المسار من موضعه الحالي"
    dispatchCoordinateTapSequence(steps,deferredIndex,delayedStep){success->
     if(aiPlanRunning){
      if(!success){
       recordAiStepVerification("unconfirmed","ظهر الهدف المؤجل لكن تعذر تنفيذ الخطوة رقم "+(deferredIndex+1))
       val failedCycle=aiPlanCyclesDone+1
       if(!aiPlanFailedCycles.contains(failedCycle))aiPlanFailedCycles.add(failedCycle)
       recordAiCycleIssue(failedCycle,deferredIndex,label,"ظهر الهدف المؤجل لكن فشل تنفيذ اللمسة عند موضعه الحالي",deferred,"deferred_target_failed")
      }else recordAiStepVerification("confirmed","تم تنفيذ الهدف المؤجل بعد ظهوره")
      runAiStep(steps,index)
     }
    }
    return
   }else{
    aiDeferredTargetReady=false
    startDeferredAiTargetWatcher(steps,label)
   }
  }
  if(finishMissingTargetFallbackIfNeeded(steps,index))return
  // Free accounts get one route run with at most five executed steps.
  // Stop at the first boundary after that allowance, before dispatching step 6
  // or starting another repeat, and leave the upgrade card above other apps.
  if(index>=steps.length()){
   aiCurrentStepIndex=index
   if(aiDeferredTargetSteps===steps && aiDeferredTargetStep!=null && !aiDeferredTargetReady){
    statusLabel?.text="انتهت بقية الخطوات — انتظار الهدف المؤجل قبل إنهاء المسار"
    return
   }
  }
  if(aiVpnRecoveryActive && index>=steps.length()){
   if(isExternalVpnReady())completeRecordedVpnRecovery() else waitForRecoveredVpn()
   return
  }
  if(!hasActivePaidSubscription() && (index>=5 || index>=steps.length() || aiPlanCyclesDone>0)){
   if(aiVpnProfileTestMode){
    val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val tested=try{org.json.JSONObject(prefs.getString("externalVpnTestedProfiles","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    if(aiVpnTestPackage.isNotBlank())tested.put(aiVpnTestPackage,false)
    prefs.edit().putString("externalVpnTestedProfiles",tested.toString())
     .putBoolean("externalVpnTestPending",false).putBoolean("externalVpnTestPassed",false).apply()
    aiVpnProfileTestMode=false
    aiVpnTestPackage=""
    aiVpnTestCountry=""
    scheduleNextExternalVpnPreflight()
   }
   clearDeferredAiTarget()
   aiPlanRunning=false
   aiPlanPaused=false
   aiPlanPauseRequested=false
   getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
    .putBoolean("interruptedRunPending",false).apply()
   aiPlanTimer?.let{h.removeCallbacks(it)};aiPlanTimer=null
   stopAiRouteForeground()
   stopAiStepTouchGuard()
   releaseInternetWaitScreen()
   finishAiRunTracking("stopped_by_limit")
   statusLabel?.text="انتهت التجربة المجانية — اشترك لمتابعة المسارات"
   showFreePlanSubscriptionCard()
   return
  }
  if(aiManualTouchActive){
   aiPausedAtIndex=index
   aiManualTouchResumeRequired=true
   statusLabel?.text="الشاشة محمية — انتظر رفع إصبعك لاستكمال المسار"
   return
  }
  if(aiPlanPauseRequested || aiPlanPaused){
   releaseInternetWaitScreen()
   aiPlanPaused=true;stopAiStepTouchGuard()
   aiPlanPauseRequested=false
   aiPausedAtIndex=index
   statusLabel?.text="المسار متوقف مؤقتًا عند الخطوة "+(index+1)
   return
  }
  // Set the active step before any delayed overlay/cover checks so every
  // step after the first remains eligible for the automatic cover watcher.
  aiCurrentStepIndex=index
  if(!aiVpnProfileTestMode&&!aiVpnQuickRouteTestMode&&!aiVpnRecoveryActive)ensureAiVpnBackgroundMonitor(steps)
  val activePackage=currentForegroundPackageName()
  if(aiVpnOpenPendingStepIndex>=0 && index!=aiVpnOpenPendingStepIndex){
   if(aiVpnOpenPendingPackage.isNotBlank()) aiVpnOpenExecutedEntries[aiVpnOpenPendingPackage]=aiVpnOpenPendingGeneration
   aiVpnOpenPendingStepIndex=-1; aiVpnOpenPendingPackage=""; aiVpnOpenPendingGeneration=0L
  }
  // Only a switch between VPN apps starts a new Open session.
  // Ordinary apps used between route cycles must not force Open again.
  if(activePackage.isNotBlank() && activePackage!=packageName && !activePackage.contains("incallui") && !activePackage.contains("dialer") && !activePackage.contains("phone")){
   aiLastForegroundPackageName=activePackage
   aiLastForegroundPageSignature=try{aiWindowSignature()}catch(_:Exception){aiLastForegroundPageSignature}
  }
  val routeStep=steps.optJSONObject(index)
  if(routeStep?.optBoolean("conditionalOnly", false) == true &&
     !routeStep.has("_searchBranchOwnerIndex") && aiFallbackExecutionSteps !== steps){
   statusLabel?.text="تخطي خطوة مرتبطة بفرع شرطي — انتظار تحقق شرطها"
   h.post { if(aiPlanRunning) runAiStep(steps,index+1) }
   return
  }
  val activeStep=steps.optJSONObject(index)
  if(activeStep!=null && (activeStep.optBoolean("_vpnReturnHomeBeforeNormalRoute",false) || activeStep.optString("type")=="vpn_return_home")){
   if(activeStep.optBoolean("_vpnReturnHomeCompleted",false)){
    h.post{if(aiPlanRunning&&aiCurrentStepIndex==index)runAiStep(steps,index+1)}
    return
   }
   if(activeStep.optBoolean("_vpnReturnHomePending",false))return
   activeStep.put("_vpnReturnHomePending",true);steps.put(index,activeStep)
   val vpnProfiles=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("externalVpnProfiles","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
   val vpnPackage=vpnProfiles.optJSONObject(aiVpnProfileIndex)?.optString("package").orEmpty()
    .ifBlank{aiVpnTestPackage}
   ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_return_home_requested",
    "vpnPackage=$vpnPackage; nextStep="+(index+2)+"; destination=android_home_before_normal_route")
   statusLabel?.text="تم إرسال Open للخادم المختار — الرجوع إلى الشاشة الرئيسية لبدء التكرار"
   try{
    val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
     .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(home)
   }catch(e:Exception){
    activeStep.put("_vpnReturnHomePending",false);steps.put(index,activeStep)
    aiPlanPaused=true;aiPausedAtIndex=index
    persistAiResumeCheckpoint(index,"تعذر الرجوع للشاشة الرئيسية قبل المسار العادي")
    statusLabel?.text="تعذر الرجوع للشاشة الرئيسية — تم إيقاف المسار دون بدء الخطوات العادية"
    ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_return_home_failed","cause="+e.javaClass.simpleName)
    return
   }
   val homeStartedAt=android.os.SystemClock.elapsedRealtime()
   lateinit var verifyPhoneHome:Runnable
   verifyPhoneHome=Runnable{
    if(!aiPlanRunning||aiCurrentStepIndex!=index||aiPlanPaused)return@Runnable
    val foreground=currentForegroundPackageName()
    val homeConfirmed=foreground.isNotBlank()&&foreground!=vpnPackage&&foreground!=packageName
    if(homeConfirmed){
     activeStep.put("_vpnReturnHomePending",false).put("_vpnReturnHomeCompleted",true);steps.put(index,activeStep)
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_return_home_confirmed",
      "vpnPackage=$vpnPackage; foreground=$foreground; nextStep="+(index+2))
     statusLabel?.text="تم تأكيد الشاشة الرئيسية — بدء المسار العادي"
     h.postDelayed({if(aiPlanRunning&&aiCurrentStepIndex==index)runAiStep(steps,index+1)},350L)
    }else if(android.os.SystemClock.elapsedRealtime()-homeStartedAt>=5000L){
     activeStep.put("_vpnReturnHomePending",false);steps.put(index,activeStep)
     aiPlanPaused=true;aiPausedAtIndex=index
     persistAiResumeCheckpoint(index,"لم يتم تأكيد الشاشة الرئيسية قبل المسار العادي")
     ClickNoorDiagnostics.log(this,"vpn_navigation","vpn_return_home_not_confirmed",
      "vpnPackage=$vpnPackage; foreground=$foreground; waitedMs="+(android.os.SystemClock.elapsedRealtime()-homeStartedAt))
     statusLabel?.text="لم يتم تأكيد الشاشة الرئيسية — أوقفت المسار قبل تنفيذ الخطوات العادية"
    }else h.postDelayed(verifyPhoneHome,200L)
   }
   h.postDelayed(verifyPhoneHome,200L)
   return
  }
  val isVpnAppStep = activeStep?.optBoolean("vpnOpenStep",false)==true ||
   activeStep?.optBoolean("vpnServerSelectStep",false)==true ||
   activeStep?.optBoolean("vpnCountrySelectStep",false)==true
  if(isVpnAppStep && activePackage.isNotBlank()){
   // Remember packages explicitly tagged as VPN app interactions. Moving
   // through ordinary apps does not reset Open; switching to another tagged
   // VPN app does, so returning to the first VPN app requires Open again.
   if(aiVpnOpenObservedPackage.isBlank()){
    aiVpnOpenObservedPackage=activePackage
   }else if(aiVpnOpenObservedPackage!=activePackage){
    aiVpnOpenObservedPackage=activePackage
    aiVpnOpenEntryGeneration++
   }
  }
  // Always execute the recorded Open/Connect control, even when Android
  // already reports this VPN as connected. This intentional toggle verifies
  // that the selected VPN app owns the active tunnel on every Android version.
  // If the tap turns the tunnel off, the fail-closed VPN wait/recovery path
  // below the next ordinary route step must reconnect through the saved Open
  // action before any ordinary route step is allowed to continue. This applies
  // to normal routes and both quick/fast VPN tests.
  if(activeStep?.optBoolean("vpnOpenStep",false)==true){
   val openPackage=activePackage
   if(openPackage.isNotBlank()){
    aiVpnOpenPendingStepIndex=index
    aiVpnOpenPendingPackage=openPackage
    aiVpnOpenPendingGeneration=aiVpnOpenEntryGeneration
   }
  }
  applySavedCoordinateFallback(activeStep,index)
  // Protect the screen throughout this step's waits and checks. Immediately
  // before each gesture, only that gesture's target/path becomes pass-through.
  ensureAiStepTouchGuard()
  // Adapt pacing to measured UI response time; no user-configured speed is used.
  val now=android.os.SystemClock.uptimeMillis()
  // Keep the AI adaptive step cadence unchanged by the action-speed setting.
  val pacingStep=steps.optJSONObject(index)
  // Execution pacing is selected automatically from measured screen response; AI recognition keeps its own cadence.
  val autoGap=(adaptiveExecutionGapMs().coerceIn(220L,2200L)/getStepSpeedFactor(pacingStep)).toLong().coerceAtLeast(90L)
  val elapsed=now-aiLastStepStartedAt
  if(aiLastStepStartedAt>0L && autoGap>elapsed){
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},autoGap-elapsed)
   return
  }
  aiLastStepStartedAt=now
  // Remember that this path is interacting with an online app. If its network
  // drops unexpectedly, freeze the ENTIRE path (including local steps) at this index.
  // Airplane mode is an intentional offline state: allow its setup/teardown steps.
  if(isInternetDependentForeground()) aiInternetAppInPath=true
  if(index<steps.length() && aiInternetAppInPath && !hasValidatedInternet() &&
     !isAirplaneModeOn() && !isSystemSettingsForeground()){
    aiWaitingForInternet=true
    persistAiResumeCheckpoint(index,"انقطاع الإنترنت أو انتهاء الباقة")
    acquireInternetWaitScreen()
    statusLabel?.text="انقطع الإنترنت فجأة — تجميد المسار بالكامل عند الخطوة "+(index+1)
    countdownLabel?.text="انتظار عودة الإنترنت — الشاشة ستظل مستيقظة"
    aiInternetWaitRunnable?.let{h.removeCallbacks(it)}
    val internetWaitStartedAt=android.os.SystemClock.elapsedRealtime()
    val waitForInternet=object:Runnable{
     override fun run(){
      if(!aiPlanRunning || aiPlanPaused || aiPlanPauseRequested){
       aiWaitingForInternet=false
       releaseInternetWaitScreen()
       return
      }
      if(hasValidatedInternet() || isAirplaneModeOn() || isSystemSettingsForeground()){
       aiWaitingForInternet=false
       aiInternetWaitRunnable=null
       releaseInternetWaitScreen()
       statusLabel?.text=if(hasValidatedInternet()) "عاد الاتصال — استعادة التطبيق والصفحة السابقة" else "إعدادات الشبكة/وضع الطيران — متابعة الخطوة "+(index+1)
       restoreCheckpointAppThenResume(steps,index)
      }else{
       val waited=(android.os.SystemClock.elapsedRealtime()-internetWaitStartedAt).coerceAtLeast(0L)/1000L
       statusLabel?.text="انتظار عودة الإنترنت — "+waited+" ثانية؛ لن يتم تخطي المسار"
       h.postDelayed(this,1200L)
      }
     }
    }
    aiInternetWaitRunnable=waitForInternet
    h.postDelayed(waitForInternet,1200L)
    return
  }
  if(handleTransientOverlay(steps,index))return
  var nextIndex=index
  while(nextIndex<steps.length() && nextIndex<=aiSkipThroughIndex){
   statusLabel?.text="تخطي الخطوة "+(nextIndex+1)
   nextIndex++
  }
  if(nextIndex>index){
   aiSkipThroughIndex=-1
   h.post{if(aiPlanRunning)runAiStep(steps,nextIndex)}
   return
  }
  val progressPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  if(progressPrefs.getInt("lastFailedStepIndex",-1)>=0 && progressPrefs.getInt("lastFailedStepIndex",-1)!=index){
   progressPrefs.edit().remove("lastFailedStepIndex").remove("lastFailedReason").apply()
  }
  progressPrefs.edit()
   .putInt("currentStepNumber",(index+1).coerceAtMost(steps.length()))
   .putString("interruptedRunSteps",steps.toString())
   .putInt("interruptedRunStepIndex",if(index>=steps.length())aiPlanStartIndex else index)
   .putInt("interruptedRunCycles",aiPlanCycles)
   .putInt("interruptedRunCyclesDone",aiPlanCyclesDone)
   .putInt("interruptedRunStartIndex",aiPlanStartIndex)
   .putBoolean("interruptedRunPending",true).apply()
  if(index>=steps.length()){
   if(aiDeferredTargetSteps===steps && aiDeferredTargetStep!=null){
    statusLabel?.text="انتهت بقية الخطوات — ما زلت أنتظر الهدف المؤجل قبل اعتبار التكرار مكتملًا"
    if(aiDeferredTargetReady)h.post{if(aiPlanRunning)runAiStep(steps,steps.length())}
    return
   }
   val completedCycle=aiPlanCyclesDone+1
   recordAiCycleIssue(completedCycle,steps.length()-1,"اكتمال التكرار",
    "اكتملت جميع خطوات التكرار بنجاح"+if((aiCycleRetryAttempts[completedCycle]?:0)>0)" بعد إعادة المحاولة من أول المسار" else "",
    null,"cycle_succeeded")
   aiCycleRetryAttempts.remove(completedCycle)
   aiCycleFirstFailureDetails.remove(completedCycle)
   aiFallbackRestartedCycles.remove(completedCycle)
   aiPlanCyclesDone++
   if(aiVpnProfileTestMode)finishExternalVpnProfileTest()
   if(aiVpnQuickRouteTestMode){
    val quickPrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    val unitResults=try{org.json.JSONObject(quickPrefs.getString("externalVpnCountryPreflightResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    val checked=ArrayList<org.json.JSONObject>()
    val unitKeys=unitResults.keys()
    while(unitKeys.hasNext()){val value=unitResults.optJSONObject(unitKeys.next())?:continue
     if(value.optString("unitKey").startsWith(aiVpnTestPackage+"|"))checked.add(value)}
    val passed=aiPlanFailedCycles.isEmpty() && aiVpnQuickVerifiedOpenCount>0
    val quickResults=try{org.json.JSONObject(quickPrefs.getString("externalVpnQuickTestResults","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
    quickResults.put(aiVpnTestPackage,org.json.JSONObject()
     .put("package",aiVpnTestPackage).put("passed",passed)
     .put("routeName",quickPrefs.getString("externalVpnTestPath","").orEmpty())
     .put("checkedAt",System.currentTimeMillis()).put("mode","quick_route_logic_android_vpn_state_only")
     .put("testedUnits",aiVpnQuickVerifiedOpenCount).put("completedRouteCycles",aiPlanCyclesDone).put("completedRouteSteps",steps.length())
     .put("message",if(passed)"اكتمل تنفيذ خطوات المسار دون أخطاء، وتم تأكيد حالات Open من أندرويد فقط؛ لم يُفحص الإنترنت أو IP أو السرعة" else "لم يكتمل المسار أو تعثرت خطوة Open؛ راجع سجل الخطوات لمعرفة موضع الخلل"))
    quickPrefs.edit().putString("externalVpnQuickTestResults",quickResults.toString()).apply()
    android.widget.Toast.makeText(this,if(passed)"نجح اختبار التنقل السريع للدول والسيرفرات" else "انتهى اختبار التنقل السريع مع وجود تعثر",android.widget.Toast.LENGTH_LONG).show()
    aiVpnQuickRouteTestMode=false
    aiVpnTestPackage=""
   }
   aiCurrentStepIndex=aiPlanStartIndex
   if(aiPlanCyclesDone>=aiPlanCycles){
    if(aiPlanFreshRun && aiPlanStartIndex==0 && aiPlanFailedCycles.isEmpty()){
     persistSuccessfulLearningSnapshot(steps)
    }else{
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
      .putString("pendingLearningRuns","[]").apply()
    }
    getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit()
     .putBoolean("confirmSaveScreenProfile",false).apply()
    clearDeferredAiTarget()
    aiPlanRunning=false
     stopAiRouteForeground()
     stopAiStepTouchGuard()
     finishAiRunTracking()
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putBoolean("interruptedRunPending",false).remove("lastUnconfirmedStepIndex").remove("lastUnconfirmedReason").remove("lastFailedStepIndex").remove("lastFailedReason").apply()
    aiPlanTimer?.let{h.removeCallbacks(it)}
    countdownLabel?.text="اكتمل: "+aiPlanCyclesDone+"/"+aiPlanCycles
    val summary=if(aiPlanFailedCycles.isEmpty()) "اكتمل تنفيذ المسار: "+aiPlanCyclesDone+" مرة"
     else "انتهى المسار. تعثرت مرات التكرار: "+aiPlanFailedCycles.joinToString(", ")+" — وتم تجاوزها وإكمال الباقي"
    android.widget.Toast.makeText(this,summary,android.widget.Toast.LENGTH_LONG).show()
    statusLabel?.text=if(aiPlanFailedCycles.isEmpty()) "اكتمل المسار" else "اكتمل مع "+aiPlanFailedCycles.size+" تعثر"
    return
   }
   rotateGalleryImageThen{
    if(aiPlanRunning){
     aiRouteScreenObservations=org.json.JSONArray()
     val baseForNext=aiVpnBaseRouteSteps
     // Successful repetition boundary: continue normal rotation across apps/countries/servers.
     // Same-cycle recovery does not enter this branch and keeps its current VPN profile.
     val nextVpn=if(!aiVpnProfileTestMode && baseForNext!=null)prepareNextExternalVpnCycle(baseForNext,aiVpnProfileIndex,aiVpnBaseStartIndex,forceRestartFromFirst=true)else null
     if(nextVpn!=null){
      val normalRoute=aiVpnBaseRouteSteps?:steps
      val nextPlayback=composeExternalVpnAndNormalRoute(nextVpn.first,normalRoute)
      aiActiveSteps=nextPlayback
      aiPlanStartIndex=0
      aiCurrentStepIndex=0
      aiVpnProfileIndex=nextVpn.third
      resetAiStepRepeatRuntime(nextPlayback,0)
      // Keep ClickNoor DNS suppressed continuously while an external VPN
      // owns Android's single VPN slot; the next cycle must not restart it.
      launchExternalVpnProfile(nextVpn.second,nextPlayback)
     }else{
      h.postDelayed({
       if(aiPlanRunning){
        statusLabel?.text="بدء التكرار التالي"
        resetAiStepRepeatRuntime(steps,aiPlanStartIndex)
        runAiStep(steps,aiPlanStartIndex)
       }
      },700L)
     }
    }
   }
   return
  }
  val storedStep=steps.optJSONObject(index)?:run{skipFailedAiStep(steps,index,"خطوة غير قابلة للقراءة","بيانات الخطوة تالفة أو غير مكتملة؛ تم إيقاف المسار عندها دون تخطيها");return}
  if(storedStep.optBoolean("_vpnReturnHomeBeforeNormalRoute",false)){
   statusLabel?.text="تم تجهيز VPN بنجاح — العودة إلى الرئيسية للهاتف ثم بدء المسار العادي"
   ClickNoorDiagnostics.log(this,"vpn_navigation","return_to_phone_home_before_normal_route","step=${index+1}; normalSteps=${(steps.length()-index-1)}")
   val moved=try{performGlobalAction(GLOBAL_ACTION_HOME)}catch(_:Exception){false}
   if(!moved){
    aiPlanPaused=true;aiPausedAtIndex=index
    statusLabel?.text="تعذر الرجوع إلى الرئيسية للهاتف — أوقفت التنفيذ قبل المسار العادي"
    ClickNoorDiagnostics.log(this,"vpn_navigation","return_to_phone_home_failed","step=${index+1}")
   }else{
    h.postDelayed({if(aiPlanRunning&&!aiPlanPaused&&!aiPlanPauseRequested)runAiStep(steps,index+1)},850L)
   }
   return
  }
  val executionMode=storedStep.optString("executionMode","smart")
  val manualAlternative=if(executionMode=="manual")storedStep.optJSONObject("manualAlternative")else null
  val step=when {
   executionMode=="coordinates" -> org.json.JSONObject(storedStep.toString()).put("coordinateOnly",true).put("monitor",false)
   manualAlternative!=null -> org.json.JSONObject(storedStep.toString()).apply{
    val keys=manualAlternative.keys()
    while(keys.hasNext()){
     val key=keys.next()
     if(key !in setOf("preDelayMs","preDelayStep","enabled","manualAlternative","executionMode"))put(key,manualAlternative.get(key))
    }
   }
   else -> storedStep
  }
  val selectedLabel=step.optString("targetLabel").ifBlank{step.optString("text").ifBlank{step.optString("type","خطوة")}}
  if(!step.optBoolean("enabled",true)){
   ClickNoorDiagnostics.log(this,"route_step","step_skipped","executionId=$diagnosticExecutionId; mode=$diagnosticMode; route=$diagnosticRouteName; step=${index+1}; stepId=$diagnosticStepId; type=${step.optString("type")}; target=${selectedLabel.take(100)}; reason=user_disabled")
   ClickNoorDiagnostics.log(this,"route_step","step_disabled_by_user_selection","repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; target="+selectedLabel.take(100)+"; selected=false; result=skip_condition_applied")
   statusLabel?.text="الخطوة "+(index+1)+" غير محددة — تم تطبيق شرط الإلغاء وتخطيها دون تنفيذ"
   aiStepTimingKey=""
   h.post{if(aiPlanRunning)runAiStep(steps,index+1)}
   return
  }
  ClickNoorDiagnostics.log(this,"route_step","step_enabled_by_user_selection","repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; target="+selectedLabel.take(100)+"; selected=true; result=eligible_for_execution")
  val runtimeOptions=listOf(
   "waitForTarget" to "انتظار ظهور الهدف",
   "waitForCoverToPass" to "انتظار زوال الغطاء",
   "coordinateOnly" to "تنفيذ بالإحداثيات فقط",
   "captureNumericId" to "التقاط المعرّف المتغير",
   "numberedFileByCycle" to "تغيير اسم الملف حسب التكرار",
   "verifyAppExit" to "التحقق من الخروج من التطبيق",
   "vpnCountrySelectStep" to "اختيار دولة VPN",
   "vpnServerSelectStep" to "اختيار خادم VPN",
   "vpnOpenStep" to "فتح/توصيل VPN"
  )
  runtimeOptions.forEach{(key,label)->if(step.has(key)){
   val enabled=step.optBoolean(key,false)
   ClickNoorDiagnostics.log(this,"route_condition","step_option_runtime_state","repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; option="+key+"; label="+label+"; selected="+enabled+"; result="+(if(enabled)"option_enabled_for_runtime_evaluation" else "option_disabled_runtime_default"))
  }}
  val timingKey=aiPlanCyclesDone.toString()+":"+index
  if(aiStepTimingKey!=timingKey){
   aiStepTimingKey=timingKey
   aiStepStartedAtMs=android.os.SystemClock.elapsedRealtime()
  }
  val preDelay=step.optLong("preDelayMs",0L).coerceIn(0L,120000L)
  val preDelayKey=aiPlanCyclesDone.toString()+":"+index
  if(preDelay>0L && !aiVpnQuickRouteTestMode && aiPreDelayAppliedKey!=preDelayKey){
   aiPreDelayAppliedKey=preDelayKey
   statusLabel?.text="انتظار مخصص قبل تنفيذ الخطوة "+(index+1)
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},preDelay)
   return
  }
  if(step.optBoolean("androidPermissionStep",false)){
   waitForAndroidVpnConsent(steps,index,step)
   return
  }
  val type=step.optString("type").trim()
  if(type.isBlank()){
   val invalidReason="missing_type_or_empty_step_payload"
   ClickNoorDiagnostics.log(this,"route_execution","step_invalid","executionId=$diagnosticExecutionId; mode=$diagnosticMode; route=$diagnosticRouteName; step=${index+1}; stepId=$diagnosticStepId; reason=$invalidReason; enabled=${step.optBoolean("enabled",true)}")
   ClickNoorDiagnostics.log(this,"route_step","step_skipped","executionId=$diagnosticExecutionId; mode=$diagnosticMode; route=$diagnosticRouteName; step=${index+1}; stepId=$diagnosticStepId; type=; target=${selectedLabel.take(100)}; reason=$invalidReason")
   statusLabel?.text="تم تخطي الخطوة ${index+1}: بياناتها فارغة أو نوعها غير محدد"
   aiStepTimingKey=""
   h.post{if(aiPlanRunning)runAiStep(steps,index+1)}
   return
  }
  if(type=="word_search"){
   val searchWord=step.optString("searchWord").trim()
   if(searchWord.isBlank()){
    statusLabel?.text="خطوة البحث عن كلمة غير مكتملة — اكتب الكلمة من تعديل الخطوة"
    stopAiRouteForWordSearch("لم يتم تحديد كلمة للبحث عنها")
    return
   }
   runWordSearchStep(steps,index,step,searchWord)
   return
  }
  // For non-tap actions that carry a captured semantic target, honor the same
  // per-step wait toggle before dispatching the action. Tap steps use the
  // visual/text target resolver below, which can also recognize image targets.
  val genericTarget= listOf("targetLabel","contentDescription","recognizedImageName","imageLabel","visualLabel")
   .map{step.optString(it).trim()}.firstOrNull{it.isNotBlank()}.orEmpty()
  if(type!="tap" && step.optBoolean("waitForTarget",false) && genericTarget.isNotBlank() && !screenContainsWord(genericTarget)){
   val waitKey=aiPlanCyclesDone.toString()+":"+index+":"+genericTarget
   if(aiGenericTargetWaitKey!=waitKey){
    aiGenericTargetWaitKey=waitKey
    val waitForSemanticTarget=object:Runnable{
     override fun run(){
      if(!aiPlanRunning || aiCurrentStepIndex!=index || aiGenericTargetWaitKey!=waitKey)return
      if(aiPlanPaused || aiPlanPauseRequested || aiManualTouchActive){
       statusLabel?.text="انتظار ظهور الهدف المحدد — الخطوة "+(index+1)
       h.postDelayed(this,250L)
       return
      }
      if(screenContainsWord(genericTarget)){
       aiGenericTargetWaitKey=""
       statusLabel?.text="ظهر الهدف المحدد — استكمال الخطوة "+(index+1)
       runAiStep(steps,index)
      }else{
       statusLabel?.text="انتظار ظهور الهدف «"+genericTarget+"» قبل تنفيذ الخطوة "+(index+1)
       h.postDelayed(this,500L)
      }
     }
    }
    statusLabel?.text="انتظار ظهور الهدف المحدد قبل الخطوة "+(index+1)
    h.post(waitForSemanticTarget)
   }
   return
  }else if(type!="tap" && aiGenericTargetWaitKey.startsWith(aiPlanCyclesDone.toString()+":"+index+":")){
   aiGenericTargetWaitKey=""
  }
  if(type=="skip_range"){
   statusLabel?.text="تعليمة تخطي محفوظة — تعمل في كل تكرار"
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},80L)
   return
  }
  val persistentSkip=(0 until steps.length()).asSequence()
   .mapNotNull{steps.optJSONObject(it)}
   .filter{it.optString("type")=="skip_range"}
   .firstOrNull{rule->
    val first=(rule.optInt("skipStartStep",1)-1).coerceAtLeast(0)
    val amount=rule.optInt("skipCount",1).coerceIn(1,100)
    index>=first && index<first+amount
   }
  if(persistentSkip!=null){
   statusLabel?.text="تخطي محفوظ داخل المسار — الخطوة "+(index+1)
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},100L)
   return
  }
  val text=step.optString("text")
  if(type=="screenshot"){
   skipFailedAiStep(steps,index,text.ifBlank{"لقطة شاشة"},"تم إلغاء خطوة التقاط الشاشة نهائيًا في هذا الإصدار. استخدم خطوة بحث بالنص أو اسم العنصر بدلًا منها.")
   return
  }
  if(aiConditionalSkipWord.isNotBlank()){
   val conditionWord=aiConditionalSkipWord
   val skipStartStep=aiConditionalSkipStartStep.coerceAtLeast(1)
   val skipCount=aiConditionalSkipCount.coerceIn(1,100)
   aiConditionalSkipWord=""
   aiConditionalSkipCount=0
   aiConditionalSkipStartStep=1
   if(!screenContainsWord(conditionWord)){
    val firstSkipIndex=skipStartStep-1
    aiSkipThroughIndex=maxOf(aiSkipThroughIndex,firstSkipIndex+skipCount-1)
    statusLabel?.text="الكلمة غير موجودة — سيبدأ التخطي من الخطوة "+skipStartStep
    h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},180L)
    return
   }
   statusLabel?.text="الكلمة موجودة — متابعة المسار"
  }
  val presentWords=listOf(step.optString("skipIfWordPresent"),step.optString("skipIfWordPresent2"))
   .flatMap{raw->raw.split(Regex("[,،;|\\n]+")).map{it.trim()}.filter{it.isNotBlank()}}
   .distinct()
  val matchedSkipWord=presentWords.firstOrNull{screenContainsWord(it)}
  if(presentWords.isNotEmpty()) ClickNoorDiagnostics.log(this,"route_condition","forbidden_word_check","repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; configured="+presentWords.joinToString("|").take(120)+"; matched="+matchedSkipWord.orEmpty().take(80)+"; result="+(if(matchedSkipWord!=null)"matched_skip" else "not_matched_continue"))
  if(matchedSkipWord!=null){
   val following=step.optInt("skipIfWordPresentFollowingCount",step.optInt("skipFollowingCount",0)).coerceIn(0,100)
   aiSkipThroughIndex=maxOf(aiSkipThroughIndex,index+following)
   statusLabel?.text="ظهر النص «"+matchedSkipWord+"» — تخطي هذه الخطوة و"+following+" خطوة بعدها"
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},180L)
   return
  }
  val requiredWord=step.optString("skipIfWordMissing").trim()
  if(requiredWord.isNotBlank()){
   val requiredFound=screenContainsWord(requiredWord)
   ClickNoorDiagnostics.log(this,"route_condition","required_word_check","repeat="+(aiPlanCyclesDone+1)+"; step="+(index+1)+"; required="+requiredWord.take(100)+"; result="+(if(requiredFound)"found_continue" else "missing_skip"))
   if(!requiredFound){
   val following=step.optInt("skipFollowingCount",0).coerceIn(0,100)
   aiSkipThroughIndex=maxOf(aiSkipThroughIndex,index+following)
   statusLabel?.text="الكلمة غير موجودة — تخطي هذه الخطوة و"+following+" خطوة بعدها"
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},180L)
   return
   }
  }
  // The edit-screen switch must use the same live target-detection loop as
  // ordinary automatic tapping. waitForAiTapTarget() below waits for the
  // target to become visible, checks for a cover immediately before dispatch,
  // and retries rapidly if the cover is still present. Avoid a separate
  // window-layer-only pre-wait, which behaved differently from auto mode.
aiStepEventBaseline=aiStepUiEventCount;aiStepLocalBaselineSignature=aiWindowLocalSignature()
    aiStepLastEventType=""
    aiStepLastEventText=""
notifyMovedRepeatedPathButton(step,index)
  val signatureBefore=aiWindowSignature()
  // System navigation commands are semantic actions, not coordinate taps.
  // They must never be retried as screen clicks or wait forever for a UI-tree change.
  // A tap may be followed by another tap elsewhere on the same page.
  // Do not require a screen transition for coordinate taps.
  val requireScreenChange=type in setOf("tap_text","scroll","press_enter","launch_app")
  var retryAction:(()->Unit)?=null
  var wait=450L
  when(type){
   "tap_text"->{
    val target=org.json.JSONObject(step.toString())
     .put("targetLabel",step.optString("targetLabel",text))
     .put("monitor",step.optBoolean("monitor",true))
    waitForAiTapTarget(steps,index,target,text)
    return
   }
   "paste"->{
      val value=if(step.optString("pasteMode")=="phone_clipboard"){
       try{
        val manager=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        if(manager.hasPrimaryClip() && manager.primaryClipDescription?.hasMimeType("text/plain")==true)
         manager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        else manager.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
       }catch(_:Exception){""}
      }else if(step.optString("pasteMode")=="random_name"){
       randomArabicNameForRun(step)
      }else if(step.optString("pasteMode")=="random"){
       val alphabet=step.optString("alphabet","ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")
       val unique=alphabet.toList().distinct()
       createRandomPasteValue(alphabet,step.optInt("length",12).coerceIn(1,unique.size))
      }else{
       val explicit=step.optString("content").takeIf{it.isNotBlank()}
        ?:step.optString("savedPhrase").takeIf{it.isNotBlank()}
       if(explicit!=null) explicit else {
        // Compatibility for older saved paths whose paste step did not store
        // its selected phrase: recover the latest saved phrase, not the phone clipboard.
        val saved=try{org.json.JSONArray(getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("savedClipboardPhrases","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
        val latest=(0 until saved.length()).map{saved.optString(it)}.lastOrNull{it.isNotBlank()}
        latest ?: text.takeIf{it.isNotBlank() && !it.startsWith("لصق كلمة محفوظة") && !it.startsWith("لصق نص عشوائي")}.orEmpty()
       }
      }
      if(value.isBlank()){
       skipFailedAiStep(steps,index,text,if(step.optString("pasteMode")=="phone_clipboard")"حافظة الهاتف فارغة أو تعذر قراءتها وقت تنفيذ المسار" else "نص اللصق فارغ")
       return
      }
      var pasteAttempts=0
      val pasteAttempt=object:Runnable{
       override fun run(){
        if(!aiPlanRunning)return
        pasteAttempts++
        val root=rootInActiveWindow
        var target:AccessibilityNodeInfo?=null
        var pasted=false
        var fieldFound=false
        var retry=false
        try{
         // Strategy 1: reacquire the currently focused input on every attempt.
         target=root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
         if(target!=null && (!target.isEditable || !target.isEnabled || !target.isVisibleToUser)){
          target.recycle()
          target=null
         }
         // Strategy 2: search the active window for another visible editable field.
         if(target==null && root!=null)target=findEditableNode(root)
         fieldFound=target!=null && target.isEditable && target.isEnabled && target.isVisibleToUser
         if(fieldFound){
          val replacing=step.optBoolean("replaceExistingWord",false)
          val beforeText=target?.text?.toString().orEmpty()
          val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
          // Strategy 3: refresh the phone clipboard immediately before every attempt.
          clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor",value))
          if(replacing){
           // Preserve an existing selection (for example a selected filename).
           target?.refresh()
           val selectionStart=target?.textSelectionStart ?: -1
           val selectionEnd=target?.textSelectionEnd ?: -1
           if(selectionStart<0 || selectionEnd<0 || selectionStart==selectionEnd){
            if(target?.isFocused!=true)target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            target?.refresh()
            val currentLength=target?.text?.length ?: 0
            if(currentLength>0){
             val selectAll=android.os.Bundle().apply{
              putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,0)
              putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,currentLength)
             }
             target?.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION,selectAll)
            }
           }
          }else if(target?.isFocused!=true){
           target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          }
          // Strategy 4: native Android paste action.
          pasted=target?.performAction(AccessibilityNodeInfo.ACTION_PASTE)==true
          target?.refresh()
          var currentText=target?.text?.toString().orEmpty()
          pasted=pasted || currentText==value || currentText!=beforeText
          // Strategy 5: set-text fallback for ordinary paste fields that reject ACTION_PASTE.
          if(!pasted && !replacing){
           val args=android.os.Bundle().apply{
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)
           }
           pasted=target?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)==true
           target?.refresh()
           currentText=target?.text?.toString().orEmpty()
           pasted=pasted || currentText==value || currentText!=beforeText
          }
          // Strategy 6: use the app/site's visible Paste menu item when exposed.
          if(!pasted){
           val freshRoot=rootInActiveWindow
           try{
            val pasteButton=freshRoot?.let{findTextActionNode(it,setOf("لصق","paste"))}
            if(pasteButton!=null){
             pasteButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)
             pasteButton.recycle()
             target?.refresh()
             currentText=target?.text?.toString().orEmpty()
             pasted=currentText==value || currentText!=beforeText
            }
           }finally{freshRoot?.recycle()}
          }
          // Some WebViews expose the editor only after focus settles; retry safely.
          if(!pasted && pasteAttempts<5)retry=true
         }else if(pasteAttempts<9){
          retry=true
         }
        }catch(_:Exception){
         pasted=false
         if(pasteAttempts<5)retry=true
        }finally{
         target?.recycle()
         root?.recycle()
        }
        if(pasted){
         statusLabel?.text=if(step.optBoolean("replaceExistingWord",false))"تم استبدال الكلمة داخل الخانة" else "تم تنفيذ خطوة اللصق"
         if(aiPlanRunning)h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},180L)
        }else if(retry && aiPlanRunning){
         statusLabel?.text=if(fieldFound)"إعادة محاولة اللصق ("+pasteAttempts+"/5)" else "في انتظار ظهور خانة الكتابة ("+pasteAttempts+"/9)"
         h.postDelayed(this,if(fieldFound)350L else 400L)
        }else{
         val reason=if(!fieldFound)"لم تظهر خانة كتابة قابلة للتعديل بعد عدة محاولات" else "جُرّبت طرق اللصق المتاحة ولم يقبل الموقع النص"
         skipFailedAiStep(steps,index,text,reason)
        }
       }
      }
      h.postDelayed(pasteAttempt,250L)
      return
     }
   "type"->{
    val root=rootInActiveWindow
    var typed=false
    try{
     var target=root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
     if(target==null && root!=null)target=findEditableNode(root)
     try{
      if(target!=null && target.isEditable && target.isEnabled){
       if(!target.isFocused)target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
       val args=android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)}
       typed=target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)
      }
     }finally{target?.recycle()}
    }finally{root?.recycle()}
    if(!typed){skipFailedAiStep(steps,index,text,"لم يتم العثور على خانة كتابة قابلة للتعديل أو رفضت تنفيذ الكتابة");return}
    wait=350L
   }
   "touch","swipe","drag"->{
    // Backward compatibility: older saved routes may identify the same recorded
    // gesture as swipe/drag, or store points as a JSON array / endpoint pair.
    val duration=step.optLong("durationMs",step.optLong("duration",step.optLong("holdMs",500L))).coerceIn(80L,60000L)
    val rawPoints=ArrayList<Pair<Float,Float>>()
    val pointsArray=step.optJSONArray("points")
    if(pointsArray!=null){
     for(pointIndex in 0 until pointsArray.length()){
      val item=pointsArray.optJSONObject(pointIndex)
      if(item!=null){
       val px=item.optDouble("x",Double.NaN).toFloat()
       val py=item.optDouble("y",Double.NaN).toFloat()
       if(px.isFinite()&&py.isFinite())rawPoints.add(px to py)
      }else{
       val pair=pointsArray.optString(pointIndex).split(",")
       if(pair.size>=2){
        val px=pair[0].toFloatOrNull();val py=pair[1].toFloatOrNull()
        if(px!=null&&py!=null)rawPoints.add(px to py)
       }
      }
     }
    }else{
     step.optString("points").split(";").forEach{pair->
      val xy=pair.split(",")
      if(xy.size>=2){
       val px=xy[0].toFloatOrNull();val py=xy[1].toFloatOrNull()
       if(px!=null&&py!=null)rawPoints.add(px to py)
      }
     }
    }
    if(rawPoints.isEmpty()){
     val sx=step.optDouble("startX",step.optDouble("x1",Double.NaN)).toFloat()
     val sy=step.optDouble("startY",step.optDouble("y1",Double.NaN)).toFloat()
     val ex=step.optDouble("endX",step.optDouble("x2",Double.NaN)).toFloat()
     val ey=step.optDouble("endY",step.optDouble("y2",Double.NaN)).toFloat()
     if(sx.isFinite()&&sy.isFinite()&&ex.isFinite()&&ey.isFinite()){
      rawPoints.add(sx to sy);rawPoints.add(ex to ey)
     }
    }
    if(rawPoints.isEmpty()){
     skipFailedAiStep(steps,index,text,"خطوة السحب لا تحتوي على مسار صالح")
     return
    }
    val recordedWidth=step.optInt("screenWidth",0)
    val recordedHeight=step.optInt("screenHeight",0)
    val currentWidth=realScreenMetrics().widthPixels
    val currentHeight=realScreenMetrics().heightPixels
    val (scaleX,scaleY)=recordedCoordinateScale(recordedWidth,recordedHeight)
    val points=rawPoints.map{(px,py)->(px*scaleX) to (py*scaleY)}
     val gestureStrategyKey=stepStrategyKey(step,index)
     val preferredGestureStrategy=preferredStepStrategy(gestureStrategyKey)
     val gestureLabel=if(preferredGestureStrategy=="coordinates")"" else targetLabelsForStep(step).firstOrNull().orEmpty()
     val matchedGestureCenter=if(step.optBoolean("monitor",true) && !step.optBoolean("coordinateOnly",false) && gestureLabel.isNotBlank())
      findAiVisualTargetCenter(gestureLabel) else null
     // The semantic target is the gesture's recorded start anchor.
     // Move the complete swipe/drag path by the same delta so direction,
     // length, curvature and duration remain unchanged when the target moves.
     val offsetX=matchedGestureCenter?.first?.minus(points.first().first)?:0f
     val offsetY=matchedGestureCenter?.second?.minus(points.first().second)?:0f
     val resolvedPoints=points.map{(px,py)->(px+offsetX) to (py+offsetY)}
     val path=Path().apply{
      moveTo(resolvedPoints.first().first,resolvedPoints.first().second)
      resolvedPoints.drop(1).forEach{lineTo(it.first,it.second)}
     }
     ensureAiStepTouchGuard(path=path)
    val gesture=try{GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0L,duration)).build()}catch(_:Exception){null}
    if(gesture==null){
     skipFailedAiStep(steps,index,text,"تعذر إنشاء حركة السحب")
     return
    }
    // Keep the barrier between steps, but release it while Android injects
    // this swipe so SystemUI and app surfaces receive the real gesture.
    val hiddenOverlay=temporarilyHideFloatingOverlayForTarget(resolvedPoints.first().first,resolvedPoints.first().second)
    val restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
    if(!dispatchGesture(gesture,object:GestureResultCallback(){
     override fun onCompleted(g:GestureDescription?){
      if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
      restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
      if(step.optBoolean("monitor",true) && !step.optBoolean("coordinateOnly",false))
       saveStepStrategy(gestureStrategyKey,if(matchedGestureCenter!=null)"live_bounds" else "coordinates")
      if(aiPlanRunning)waitForUiSettled(signatureBefore,true,null,250L,{
       if(preferredStepStrategy(gestureStrategyKey)=="coordinates")clearStepStrategy(gestureStrategyKey)
       else saveStepStrategy(gestureStrategyKey,"coordinates")
       pauseAiStepForConfirmation(steps,index,text,"لم يظهر أثر طريقة تنفيذ السحب — ستُجرّب طريقة بديلة في التكرار التالي")
      }){if(aiPlanRunning)runAiStep(steps,index+1)}
     }
     override fun onCancelled(g:GestureDescription?){
      if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
      restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
      clearStepStrategy(gestureStrategyKey)
      skipFailedAiStep(steps,index,text,"تم إلغاء تنفيذ حركة السحب؛ ستُجرّب طريقة التعرف البديلة في التكرار التالي")
     }
    },h)){
     if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
     restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
     clearStepStrategy(gestureStrategyKey)
     skipFailedAiStep(steps,index,text,"تعذر بدء حركة السحب؛ ستُجرّب طريقة التعرف البديلة في التكرار التالي")
    }
    return
   }
   "tap"->{
    val numberedStep=if(step.optBoolean("numberedFileByCycle",false)) buildNumberedFileStep(step,aiPlanCyclesDone+1) else org.json.JSONObject(step.toString())
    // The per-step "prevent monitoring" option always wins, including numbered-file steps.
    // Keep page-before/page-after observation, but never resolve a label or move this touch.
    val forceRecordedCoordinates=step.optBoolean("coordinateOnly",false) || !step.optBoolean("monitor",true)
    if(forceRecordedCoordinates)numberedStep.put("coordinateOnly",true).put("monitor",false)
    if(numberedStep.optBoolean("numberedRangeFinished",false)){
     statusLabel?.text="اكتمل نطاق الملفات المحدد — إيقاف تكرار المسار"
     stop()
     return
    }
    val monitor=numberedStep.optBoolean("monitor",true)
    val tapCount=numberedStep.optInt("tapCount",1).coerceIn(1,20)
    // VPN country/server selections are navigation targets, never blind recorded taps.
    // Always route them through the same live semantic search/scroll matcher, even
    // when legacy route metadata says coordinateOnly, monitor=false, multi-tap,
    // or numeric capture. The current country/server label must be found on screen.
    val vpnSelectionSemantic =
     (numberedStep.optBoolean("vpnCountrySelectStep",false) ||
      numberedStep.optBoolean("vpnServerSelectStep",false)) &&
     targetLabelsForStep(numberedStep).isNotEmpty()
    if((!vpnSelectionSemantic && forceRecordedCoordinates) ||
       (!vpnSelectionSemantic && numberedStep.optBoolean("captureNumericId",false)) ||
       (!vpnSelectionSemantic && tapCount>1) ||
       (!vpnSelectionSemantic && numberedStep.optLong("longPressMs",0L)>0L)){
     val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
     val previousClip=try{if(clipboard.hasPrimaryClip())clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty() else ""}catch(_:Exception){""}
     statusLabel?.text=if(forceRecordedCoordinates)"تنفيذ هذه الخطوة بالإحداثيات الأصلية المحفوظة — متابعة حالة الصفحة قبل وبعد" else "تنفيذ "+tapCount+" نقرات متتالية"
     dispatchCoordinateTapSequence(steps,index,numberedStep){success->
      if(!success)skipFailedAiStep(steps,index,text,"تعذر تنفيذ النقرة المحفوظة")
      else if(aiPlanRunning){
       val continueAfterCapture:()->Unit={
        if(aiPlanRunning && numberedStep.optInt("tapCount",1).coerceIn(1,20)>1 && !numberedStep.optBoolean("captureNumericId",false)){
         // A multi-tap coordinate step is an action, not a navigation step.
         // dispatchCoordinateTapSequence reports success only after Android
         // completes every requested tap; a refresh/polling control may keep
         // the same page and produce no accessibility-tree or scroll change.
         statusLabel?.text="اكتملت جميع النقرات المتعددة بالإحداثيات — متابعة الخطوة التالية دون اشتراط تغيّر الصفحة"
         h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},300L)
        }else if(aiPlanRunning)h.postDelayed({
         if(!aiPlanRunning)return@postDelayed
         // Opening the soft keyboard or focusing an editable field is a
         // concrete result of a coordinate tap, even when the page itself
         // remains unchanged and emits no useful window-content event.
         if(hasFocusedEditableOrVisibleKeyboard()){
          statusLabel?.text="تمت النقرة وظهرت لوحة المفاتيح أو تم التركيز على خانة الكتابة — الخطوة ناجحة"
          runAiStep(steps,index+1)
         }else{
          waitForUiSettled(signatureBefore,false,null,250L,{
           val longPressStrategyKey=stepStrategyKey(numberedStep,index)
           if(preferredStepStrategy(longPressStrategyKey)=="coordinates")clearStepStrategy(longPressStrategyKey)
           else saveStepStrategy(longPressStrategyKey,"coordinates")
           pauseAiStepForConfirmation(steps,index,text,"لم يظهر أثر طريقة تنفيذ النقرة — ستُجرّب طريقة بديلة في التكرار التالي")
          }){
           if(aiPlanRunning)runAiStep(steps,index+1)
          }
         }
        },350L)
        Unit
       }
       if(numberedStep.optBoolean("captureNumericId",false))
        captureChangedNumericIdAfterStep(steps,index,previousClip,continueAfterCapture)
       else continueAfterCapture()
      }
     }
     return
    }
    val numberedDescription=numberedStep.optString("targetLabel").ifBlank{numberedStep.optString("text",text)}
    waitForAiTapTarget(steps,index,numberedStep,numberedDescription)
    return
   }
   "scroll"->{
    val direction=step.optString("direction",text.ifBlank{"down"})
    val count=if(step.optBoolean("toEnd",false))30 else step.optInt("amount",1).coerceIn(1,100)
    statusLabel?.text="تمرير "+direction+" ("+(if(step.optBoolean("toEnd",false))"حتى النهاية" else count.toString()+" درجات")+")"
    val adaptiveScrollDuration=aiAdaptiveDelayMs.coerceIn(280L,900L).toInt()
    runScrollGestures(direction,count,adaptiveScrollDuration,0.5f,220L){
     if(aiPlanRunning)waitForUiSettled(signatureBefore,true,null,250L,{
      pauseAiStepForConfirmation(steps,index,text,"اكتمل التمرير لكن لم يصل حدث يؤكد تغير موضع الصفحة")
     }){if(aiPlanRunning)runAiStep(steps,index+1)}
    }
    return
   }
   "back"->{performGlobalAction(GLOBAL_ACTION_BACK);wait=600L}
    "home"->{performGlobalAction(GLOBAL_ACTION_HOME);wait=900L}
    "recents"->{aiRecentsStepPending=true;performGlobalAction(GLOBAL_ACTION_RECENTS);wait=1000L}
   "notifications"->{performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);wait=700L}
   "airplane_settings"->{
    try{startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
    catch(_:Exception){startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
    wait=1200L
   }
   "press_enter"->{
    val root=rootInActiveWindow
    try{
     val candidates=listOf("بحث","Search","Go")
     var clicked=false
     for(label in candidates){
      val found=root?.findAccessibilityNodeInfosByText(label).orEmpty()
      val button=found.firstOrNull{it.isVisibleToUser&&it.isEnabled&&it.isClickable}
      if(button!=null)clicked=button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      found.forEach{it.recycle()}
      if(clicked)break
     }
     if(!clicked){val focused=root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);try{focused?.performAction(AccessibilityNodeInfo.ACTION_CLICK)}finally{focused?.recycle()}}
    }finally{root?.recycle()}
    wait=700L
   }
   "wait"->{
    val duration=step.optLong("value",1000L).coerceIn(25L,60000L)
    statusLabel?.text="انتظار المدة المحددة: "+duration+" مللي ثانية"
    h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},duration)
    return
   }
   "launch_app"->{launchAppByName(text);wait=1800L}
  }
  if(!step.optBoolean("monitor",true)){
   statusLabel?.text="الخطوة "+(index+1)+": الرصد متوقف — متابعة بدون انتظار تغيّر الشاشة"
   h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},wait.coerceIn(250L,3000L))
   return
  }
  waitForUiSettled(signatureBefore,requireScreenChange,retryAction,wait,onTimeout={
   pauseAiStepForConfirmation(steps,index,text,"لم يصل حدث واضح يؤكد نتيجة الإجراء خلال مهلة التحقق")
  }) {
   if(aiPlanRunning)runAiStep(steps,index+1)
  }
 }

 private fun findTransientDismissNode(node:AccessibilityNodeInfo,allowX:Boolean):AccessibilityNodeInfo?{
  val label=(node.text?.toString()?:node.contentDescription?.toString()).orEmpty().trim().lowercase(java.util.Locale.ROOT)
  val skipLabels=setOf("تخطي الإعلان","تخطي الاعلان","تخطي","skip ad","skip")
  val closeLabels=setOf("إغلاق الإعلان","اغلاق الاعلان","close ad","dismiss ad")
  val xLabels=setOf("x","×","✕","✖")
  val match=label in skipLabels || (allowX && (label in closeLabels || label in xLabels))
  if(node.isVisibleToUser && node.isEnabled && node.isClickable && match){
   val bounds=android.graphics.Rect()
   node.getBoundsInScreen(bounds)
   if(!bounds.isEmpty)return AccessibilityNodeInfo.obtain(node)
  }
  for(i in 0 until node.childCount){
   val child=node.getChild(i)?:continue
   val found=try{findTransientDismissNode(child,allowX)}finally{child.recycle()}
   if(found!=null)return found
  }
  return null
 }
 private fun hasVisibleLabel(root:AccessibilityNodeInfo,label:String):Boolean{
  if(label.isBlank())return false
  val matches=try{root.findAccessibilityNodeInfosByText(label)}catch(_:Exception){null}
  return try{
   matches?.any{node->
    if(!node.isVisibleToUser || !node.isEnabled)return@any false
    val bounds=android.graphics.Rect()
    node.getBoundsInScreen(bounds)
    !bounds.isEmpty
   }==true
  }finally{matches?.forEach{it.recycle()}}
 }
 private fun handleTransientOverlay(steps:org.json.JSONArray,index:Int):Boolean{
  if(index>=steps.length())return false
  if(!getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
    .getBoolean("overlayGuardEnabled",true))return false
  val root=rootInActiveWindow?:return false
  var closeNode:AccessibilityNodeInfo?=null
  var dismissed=false
  try{
   val signature=aiWindowSignature().lowercase(java.util.Locale.ROOT)
   val adMarkers=listOf("إعلان","اعلان","advertisement","sponsored","skip ad","close ad","ad choices","إعلان ممول")
   val hasAdMarker=adMarkers.any{signature.contains(it)}
   // A visible Skip control is actionable by itself. An unlabeled X is
   // accepted only when the same screen contains a clear ad/sponsored marker.
   closeNode=findTransientDismissNode(root,hasAdMarker)
   if(closeNode!=null){
    dismissed=try{closeNode!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)}catch(_:Exception){false}
    if(!dismissed){
     val bounds=android.graphics.Rect()
     closeNode!!.getBoundsInScreen(bounds)
     if(!bounds.isEmpty){
      val path=Path().apply{moveTo(bounds.exactCenterX(),bounds.exactCenterY())}
      val gesture=GestureDescription.Builder()
       .addStroke(GestureDescription.StrokeDescription(path,0L,70L)).build()
      val closePoint=bounds.exactCenterX() to bounds.exactCenterY()
      if(aiPlanRunning)ensureAiStepTouchGuard(point=closePoint)
      val restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
      aiGestureDispatchInProgress=aiPlanRunning
      dismissed=dispatchGesture(gesture,object:GestureResultCallback(){
       override fun onCompleted(gestureDescription:GestureDescription?){
        aiGestureDispatchInProgress=false
        restoreAiTouchBarrierAfterGesture(restoreBarrier,point=closePoint)
       }
       override fun onCancelled(gestureDescription:GestureDescription?){
        aiGestureDispatchInProgress=false
        restoreAiTouchBarrierAfterGesture(restoreBarrier,point=closePoint)
       }
      },h)
      if(!dismissed)restoreAiTouchBarrierAfterGesture(restoreBarrier,point=closePoint)
     }
    }
   }
  }finally{
   closeNode?.recycle()
   root.recycle()
  }
  if(!dismissed)return false

  statusLabel?.text="تم إغلاق الإعلان أو الضغط على تخطي — متابعة الخطوة"
  // This is a one-shot dismissal, not a reason to wait for the target label
  // or for the screen to look different.
  h.postDelayed({if(aiPlanRunning)runAiStep(steps,index)},450L)
  return true
 }
 private fun hasFocusedEditableOrVisibleKeyboard():Boolean {
  val root=rootInActiveWindow
  if(root!=null)try{
   val focused=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
   if(focused!=null){
    val valid=focused.isEditable && focused.isFocused && focused.isVisibleToUser
    focused.recycle()
    if(valid)return true
   }
  }catch(_:Exception){}finally{root.recycle()}
  return try{
   windows.orEmpty().any{window->
    try{
     if(window.type!=AccessibilityWindowInfo.TYPE_INPUT_METHOD)return@any false
     val bounds=android.graphics.Rect()
     window.getBoundsInScreen(bounds)
     !bounds.isEmpty
    }catch(_:Exception){false}
   }
  }catch(_:Exception){false}
 }
 private fun aiWindowSignature():String {
  val out=StringBuilder()
  val root=rootInActiveWindow
  if(root!=null)try{collectAiSignature(root,out,0)}finally{root.recycle()}
  return out.toString()
 }
 private fun aiWindowLocalSignature():String {
   val items=java.util.TreeSet<String>()
   val root=rootInActiveWindow ?: return ""
   fun visit(node:AccessibilityNodeInfo,depth:Int){
    if(depth>12 || items.size>1200)return
    if(node.isVisibleToUser){
     val label=(node.text?.toString()?:node.contentDescription?.toString()).orEmpty().trim()
      .replace("|"," ").replace(";"," ").replace("\\n"," ").take(100)
     val viewId=try{node.viewIdResourceName.orEmpty()}catch(_:Exception){""}
     if(label.isNotBlank() || viewId.isNotBlank()){
      val flags=(if(node.isEnabled)"E" else "-")+(if(node.isClickable)"C" else "-")+
       (if(node.isLongClickable)"L" else "-")+(if(node.isChecked)"K" else "-")+
       (if(node.isSelected)"S" else "-")+(if(node.isFocused)"F" else "-")
      items.add(node.className.toString()+"|"+viewId+"|"+flags+"|"+label)
     }
    }
    for(i in 0 until node.childCount){
     val child=try{node.getChild(i)}catch(_:Exception){null}?:continue
     try{visit(child,depth+1)}finally{child.recycle()}
    }
   }
   try{visit(root,0)}finally{root.recycle()}
   return items.joinToString(";")
  }
 private fun collectAiSignature(node:AccessibilityNodeInfo,out:StringBuilder,depth:Int){
  if(depth>9 || out.length>7000)return
  if(node.isVisibleToUser){
   val label=(node.text?.toString()?:node.contentDescription?.toString()).orEmpty().trim()
   if(label.isNotEmpty() || node.isClickable || node.isLongClickable || node.isEditable){
    val b=android.graphics.Rect();node.getBoundsInScreen(b)
    val safeLabel=label.replace("|"," ").replace(";"," ").replace("@"," ").replace("\n"," ").take(90)
    val viewId=try{node.viewIdResourceName.orEmpty()}catch(_:Exception){""}
    val flags=(if(node.isClickable)"C" else "-")+(if(node.isLongClickable)"L" else "-")+
     (if(node.isEditable)"E" else "-")+(if(node.isEnabled)"+" else "-")
    out.append(node.className).append('|').append(viewId).append('|').append(flags).append('|')
     .append(safeLabel).append('@').append(b.left).append(',').append(b.top).append(',')
     .append(b.right).append(',').append(b.bottom).append(';')
   }
  }
  for(i in 0 until node.childCount){
   val child=node.getChild(i)?:continue
   try{collectAiSignature(child,out,depth+1)}finally{child.recycle()}
   if(out.length>7000)break
  }
 }
 private fun pauseAiStepForConfirmation(steps:org.json.JSONArray,stepIndex:Int,description:String,reason:String){
   skipFailedAiStep(steps,stepIndex,description,reason)
  }
private fun skipFailedAiStep(steps:org.json.JSONArray,stepIndex:Int,description:String,reason:String){
    val dispatchPrefix="$diagnosticRouteStartedAt:$aiPlanCyclesDone:$stepIndex:"
    aiVpnNavigationDispatchInFlight.removeAll{it.startsWith(dispatchPrefix)}
    if(aiFallbackExecutionSteps===steps){
     aiFallbackFailedIndexes.add(stepIndex)
     recordAiCycleIssue(aiPlanCyclesDone+1,stepIndex,description.ifBlank{"الخطوة البديلة "+(stepIndex+1)},reason,null,"fallback_failed")
     requestManualAlternative(steps,stepIndex,description,reason)
     return
    }
    advanceAiPastFailedCycle(steps,stepIndex,description,reason)
   }
 private fun requestManualAlternative(steps:org.json.JSONArray,stepIndex:Int,description:String,reason:String){
  if(!aiPlanRunning || stepIndex !in 0 until steps.length())return
  val dispatchPrefix="$diagnosticRouteStartedAt:$aiPlanCyclesDone:$stepIndex:"
  aiVpnNavigationDispatchInFlight.removeAll{it.startsWith(dispatchPrefix)}
  aiPlanPaused=true
  aiPlanPauseRequested=false
  stopAiStepTouchGuard()
  releaseInternetWaitScreen()
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
  val savedPath=prefs.getString("replaceSavedPath","").orEmpty().ifBlank{
   prefs.getString("activeSavedPath","").orEmpty()
  }
  var editorSteps=steps
  var editorIndex=stepIndex
  // Failure handling can receive a temporary execution array (sometimes one step).
  // Always reopen the complete saved route when its owner is known.
  if(savedPath.isNotBlank()){
   val all=try{org.json.JSONObject(library.getString("paths","{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
   val full=all.optJSONArray(savedPath)
   if(full!=null && full.length()>0){
    val failed=steps.optJSONObject(stepIndex)
    var match=-1
    if(failed!=null){
     val stamp=failed.optLong("recordedAt",0L)
     if(stamp>0L) for(i in 0 until full.length()){
      if(full.optJSONObject(i)?.optLong("recordedAt",0L)==stamp){match=i;break}
     }
     if(match<0) for(i in 0 until full.length()){
      val candidate=full.optJSONObject(i)?:continue
      val sameType=candidate.optString("type","tap")==failed.optString("type","tap")
      val sameText=candidate.optString("targetLabel").ifBlank{candidate.optString("text")}==
       failed.optString("targetLabel").ifBlank{failed.optString("text")}
      val samePoint=kotlin.math.abs(candidate.optDouble("x",Double.NaN)-failed.optDouble("x",Double.NaN))<3.0 &&
       kotlin.math.abs(candidate.optDouble("y",Double.NaN)-failed.optDouble("y",Double.NaN))<3.0
      if(sameType && (sameText || samePoint)){match=i;break}
     }
    }
    editorSteps=org.json.JSONArray(full.toString())
    editorIndex=when{
     match>=0->match
     steps.length()==full.length()->stepIndex.coerceIn(0,full.length()-1)
     else->stepIndex.coerceIn(0,full.length()-1)
    }
   }
  }else{
   // For an unsaved draft, never replace a longer current snapshot with a short playback array.
   val current=try{org.json.JSONArray(prefs.getString("steps","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
   if(current.length()>editorSteps.length()){
    editorSteps=current
    editorIndex=stepIndex.coerceIn(0,current.length()-1)
   }
  }
  aiPausedAtIndex=editorIndex
  prefs.edit().putString("steps",editorSteps.toString()).putInt("stepCount",editorSteps.length())
   .putInt("manualAlternativeStepIndex",editorIndex)
   .putString("manualAlternativeReason",reason).putBoolean("manualAlternativePending",true)
   .putBoolean("pendingManualAlternativeCapture",false).apply()
  statusLabel?.text="الخطوة "+(editorIndex+1)+" تعثرت — اختر طريقة تنفيذ أخرى من تعديلها"
  countdownLabel?.text="المسار متوقف عند الخطوة "+(editorIndex+1)+" حتى تغيّر طريقة تنفيذها وتحفظ التعديل."
  try{
   val editIntent=Intent(this,MainActivity::class.java).apply{
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    putExtra("clicknoor_open_failed_step_editor",true)
    putExtra("clicknoor_failed_step_index",editorIndex)
    putExtra("clicknoor_failed_steps",editorSteps.toString())
    putExtra("clicknoor_failed_saved_path",savedPath)
   }
   startActivity(editIntent)
  }catch(e:Exception){
   android.widget.Toast.makeText(this,"تعذّر فتح تعديل الخطوة تلقائيًا. افتح تعديل المسار للخطوة "+(editorIndex+1),android.widget.Toast.LENGTH_LONG).show()
  }
 }
 private fun confirmManualAlternativeCapture(steps:org.json.JSONArray,stepIndex:Int,alternative:org.json.JSONObject){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val dialog=ThemedFloatingAlertBuilder(this)
   .setTitle("هل نجح البديل؟")
   .setMessage("تم تنفيذ الحركة التي حددتها مرة واحدة. إذا نفذت المطلوب بالفعل، احفظها كبديل دائم لهذه الخطوة. لن يتم تغيير الخطوة الأصلية.")
   .setPositiveButton("نعم، احفظ البديل دائمًا"){_,_->
    val current=steps.optJSONObject(stepIndex)
    if(current==null){requestManualAlternative(steps,stepIndex,"الخطوة "+(stepIndex+1),"تعذر استعادة الخطوة الأصلية");return@setPositiveButton}
    current.put("manualAlternative",org.json.JSONObject(alternative.toString()))
     .put("manualAlternativeSavedAt",System.currentTimeMillis())
    persistAiLearningSteps(steps)
    prefs.edit().remove("manualAlternativeStepIndex").remove("manualAlternativeReason")
     .remove("manualAlternativePending").remove("pendingManualAlternativeCapture")
     .remove("pendingManualAlternativeStepIndex").remove("pendingManualAlternativeData").apply()
    val resumePausedRun=aiPlanRunning && aiPlanPaused
    if(resumePausedRun){
     aiPlanPaused=false;aiPlanPauseRequested=false
     aiFallbackExecutionSteps=null;aiFallbackParentSteps=null;aiFallbackResumeIndex=-1
     aiFallbackFailedIndexes.clear();aiFallbackLastStartedIndex=-1
     aiCycleFailureKey=""
     statusLabel?.text="تم حفظ البديل لهذه الخطوة — متابعة المسار"
     runAiStep(steps,stepIndex+1)
    }else{
     statusLabel?.text="تم حفظ البديل اليدوي لهذه الخطوة دائمًا"
     android.widget.Toast.makeText(this,"تم حفظ البديل لهذه الخطوة. سيُستخدم في التشغيلات القادمة.",android.widget.Toast.LENGTH_LONG).show()
    }
   }
   .setNegativeButton("لا، اختر بديلًا آخر"){_,_->
    requestManualAlternative(steps,stepIndex,steps.optJSONObject(stepIndex)?.optString("text").orEmpty(),"البديل الذي جربته لم ينجح")
   }
   .setNeutralButton("اترك المسار متوقفًا",null)
   .create()
  try{dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)}catch(_:Exception){}
  dialog.show()
 }
  private fun skipFailedAiCycle(steps:org.json.JSONArray,stepIndex:Int,description:String,reason:String){
  // Compatibility wrapper: a failed step must never skip the rest of its cycle.
  skipFailedAiStep(steps,stepIndex,description,reason)
 }
 private fun classifyAiScreenChange(before:String,after:String):org.json.JSONObject{
  if(before.isBlank() || after.isBlank()){
   return org.json.JSONObject().put("changeType","unknown").put("pageChanged",false)
    .put("positionsOnly",false).put("unchanged",false).put("addedCount",0)
    .put("removedCount",0).put("movedCount",0).put("details",org.json.JSONArray().put("تعذر المقارنة لعدم توفر بيانات كافية عن إحدى الحالتين"))
  }
  val beforeMap=linkedMapOf<String,String>()
  val afterMap=linkedMapOf<String,String>()
  fun collect(signature:String,target:MutableMap<String,String>){
   signature.split(';').filter{it.isNotBlank()}.forEach{part->
    val at=part.lastIndexOf('@')
    if(at<=0)return@forEach
    target[part.substring(0,at)]=part.substring(at+1)
   }
  }
  collect(before,beforeMap);collect(after,afterMap)
  val added=afterMap.keys.filter{it !in beforeMap}
  val removed=beforeMap.keys.filter{it !in afterMap}
  val moved=beforeMap.keys.intersect(afterMap.keys).filter{beforeMap[it]!=afterMap[it]}
  val pageChanged=added.isNotEmpty() || removed.isNotEmpty()
  val positionsOnly=!pageChanged && moved.isNotEmpty()
  val unchanged=!pageChanged && moved.isEmpty()
  val details=org.json.JSONArray()
  added.take(35).forEach{details.put("ظهر عنصر: "+it.take(130))}
  removed.take(35).forEach{details.put("اختفى عنصر: "+it.take(130))}
  moved.take(35).forEach{details.put("تغير موضع: "+it.take(130)+" من "+beforeMap[it]+" إلى "+afterMap[it])}
  return org.json.JSONObject()
   .put("changeType",when{pageChanged->"page_changed";positionsOnly->"positions_only";else->"unchanged"})
   .put("pageChanged",pageChanged).put("positionsOnly",positionsOnly).put("unchanged",unchanged)
   .put("addedCount",added.size).put("removedCount",removed.size).put("movedCount",moved.size)
   .put("details",details)
 }
 private fun recordAiRouteScreenTransition(before:String,after:String){
  if(!aiPlanRunning || after.isBlank())return
  val cycle=aiPlanCyclesDone+1
  val step=aiCurrentStepIndex
  val stepData=aiActiveSteps?.optJSONObject(step)
  val referenceStepIndex=stepData?.optInt("_referenceSourceIndex",step) ?: step
  val change=classifyAiScreenChange(before,after)
  val next=org.json.JSONArray()
  for(i in 0 until aiRouteScreenObservations.length()){
   val item=aiRouteScreenObservations.optJSONObject(i)?:continue
   if(item.optInt("cycle")!=cycle || item.optInt("stepIndex")!=step)next.put(item)
  }
  val pageReference=org.json.JSONObject()
   .put("kind","page").put("package",currentForegroundPackageName())
   .put("beforeSignature",before.take(6500)).put("afterSignature",after.take(6500))
   .put("beforeHash",before.hashCode()).put("afterHash",after.hashCode())
   .put("changeType",change.optString("changeType"))
  val targetReference=buildAiTargetReference(stepData,before)
  val coordinateFallback=buildAiCoordinateFallback(stepData)
  val transition=org.json.JSONObject().put("cycle",cycle).put("stepIndex",step)
   .put("before",before.take(6500)).put("after",after.take(6500))
   .put("package",currentForegroundPackageName())
   .put("pageReference",pageReference)
   .put("targetReference",targetReference)
   .put("coordinateFallback",coordinateFallback)
   .put("changeType",change.optString("changeType"))
   .put("pageChanged",change.optBoolean("pageChanged"))
   .put("positionsOnly",change.optBoolean("positionsOnly"))
   .put("unchanged",change.optBoolean("unchanged"))
   .put("addedCount",change.optInt("addedCount")).put("removedCount",change.optInt("removedCount"))
   .put("movedCount",change.optInt("movedCount")).put("changeDetails",change.optJSONArray("details"))
   .put("capturedAt",System.currentTimeMillis())
  next.put(transition)
  while(next.length()>220)next.remove(0)
  aiRouteScreenObservations=next
  // Save this step's reference immediately into the active route profile.
  // The user does not need to open "Save this" or approve a learning batch.
  try{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val route=prefs.getString("activeReferenceRouteName","").orEmpty().ifBlank{
    prefs.getString("activeSavedPath","").orEmpty()
   }.trim()
   if(route.isNotBlank()){
    val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
    val paths=org.json.JSONObject(library.getString("paths","{}").orEmpty())
    val savedSteps=paths.optJSONArray(route)
    if(savedSteps!=null && referenceStepIndex in 0 until savedSteps.length()){
     val profiles=org.json.JSONObject(library.getString("screenProfiles","{}").orEmpty())
     val profile=org.json.JSONObject(profiles.optJSONObject(route)?.toString() ?: "{}")
     val savedTransitions=org.json.JSONArray()
     val previous=profile.optJSONArray("transitions") ?: org.json.JSONArray()
     for(i in 0 until previous.length()){
      val old=previous.optJSONObject(i) ?: continue
      if(old.optInt("stepIndex",-1)!=referenceStepIndex)savedTransitions.put(old)
     }
     transition.put("stepIndex",referenceStepIndex)
     val stepReference=org.json.JSONObject(transition.toString())
     savedTransitions.put(stepReference)
     // Keep the reference physically attached to its route step as well as
     // in the route profile, so export/import and step editing retain it.
     val savedStep=savedSteps.optJSONObject(referenceStepIndex)
     if(savedStep!=null){
      savedStep.put("screenReference",org.json.JSONObject(stepReference.toString()))
      savedSteps.put(referenceStepIndex,savedStep)
      paths.put(route,savedSteps)
      library.edit().putString("paths",paths.toString()).apply()
     }
     while(savedTransitions.length()>savedSteps.length()*3 && savedTransitions.length()>0)savedTransitions.remove(0)
     profile.put("routeName",route)
      .put("stepCount",savedSteps.length())
      .put("stepsHash",savedSteps.toString().hashCode())
      .put("createdAt",System.currentTimeMillis())
      .put("transitions",savedTransitions)
     profiles.put(route,profile)
     library.edit().putString("screenProfiles",profiles.toString()).apply()
    }
   }
  }catch(e:Exception){android.util.Log.w("ClickNoor","Unable to autosave step reference",e)}
 }
 private fun buildAiTargetReference(step:org.json.JSONObject?,signature:String):org.json.JSONObject{
  val label=step?.optString("targetLabel").orEmpty().ifBlank{step?.optString("text").orEmpty()}
  val normalized=label.replace("|"," ").replace(";"," ").replace("@"," ").replace("\n"," ").trim()
  val parts=signature.split(';').filter{it.contains('@')}
  val byLabel=if(normalized.isBlank())null else parts.firstOrNull{part->
   part.substringBefore('@').endsWith("|"+normalized)
  }
  val x=step?.optDouble("x",Double.NaN)?:Double.NaN
  val y=step?.optDouble("y",Double.NaN)?:Double.NaN
  val byPoint=if(x.isFinite() && y.isFinite())parts.mapNotNull{part->
   val values=part.substringAfter('@').split(',').mapNotNull{it.toDoubleOrNull()}
   if(values.size<4)null else{
    val left=values[0];val top=values[1];val right=values[2];val bottom=values[3]
    val dx=when{x<left->left-x;x>right->x-right;else->0.0}
    val dy=when{y<top->top-y;y>bottom->y-bottom;else->0.0}
    part to kotlin.math.sqrt(dx*dx+dy*dy)
   }
  }.filter{it.second<=120.0}.minByOrNull{it.second}?.first else null
  val matched=byLabel?:byPoint
  val identity=matched?.substringBefore('@').orEmpty()
  val bounds=matched?.substringAfter('@').orEmpty()
  val fields=identity.split('|')
  return org.json.JSONObject()
   .put("kind","element")
   .put("label",label.take(180))
   .put("exactLabel",label.take(500))
   .put("normalizedLabel",normalizeTargetLabel(label).take(500))
   .put("matchedLabel",fields.getOrNull(3).orEmpty())
   .put("className",fields.getOrNull(0).orEmpty())
   .put("viewIdResourceName",fields.getOrNull(1).orEmpty())
   .put("capabilities",fields.getOrNull(2).orEmpty())
   .put("packageName",currentForegroundPackageName())
   .put("bounds",bounds)
   .put("matchedInBeforePage",matched!=null)
   .put("matchStrategy",if(fields.getOrNull(1).orEmpty().isNotBlank())"exact_view_id_then_exact_label" else "exact_label_class_bounds")
 }
 private fun buildAiCoordinateFallback(step:org.json.JSONObject?):org.json.JSONObject{
  val result=org.json.JSONObject().put("kind","coordinates").put("available",false)
  if(step==null)return result
  val x=step.optDouble("x",Double.NaN)
  val y=step.optDouble("y",Double.NaN)
  val hasPointPath=step.optJSONArray("points")!=null || step.optString("points").isNotBlank()
  val hasCoordinates=x.isFinite() && y.isFinite()
  result.put("available",hasCoordinates || hasPointPath)
  if(hasCoordinates)result.put("x",x).put("y",y)
  result.put("screenWidth",step.optInt("screenWidth",realScreenMetrics().widthPixels))
   .put("screenHeight",step.optInt("screenHeight",realScreenMetrics().heightPixels))
   .put("gestureType",step.optString("type","tap"))
   .put("durationMs",step.optLong("durationMs",step.optLong("longPressMs",0L)))
  val points=step.optJSONArray("points")
  if(points!=null)result.put("points",JSONArray(points.toString()))
  else if(step.has("points"))result.put("pointsRaw",step.optString("points"))
  return result
 }
 private fun applySavedCoordinateFallback(step:org.json.JSONObject?,stepIndex:Int){
  if(step==null)return
  val hasX=step.optDouble("x",-1.0)>=0.0
  val hasY=step.optDouble("y",-1.0)>=0.0
  val hasPoints=step.optJSONArray("points")!=null || step.optString("points").isNotBlank()
  if((hasX && hasY) || hasPoints)return
  val fallback=savedScreenProfileTransition(stepIndex)?.optJSONObject("coordinateFallback")?:return
  if(!fallback.optBoolean("available",false))return
  if(fallback.has("x") && fallback.has("y")){
   step.put("x",fallback.optDouble("x")).put("y",fallback.optDouble("y"))
   val screen=realScreenMetrics()
   step.put("screenWidth",fallback.optInt("screenWidth",screen.widthPixels))
    .put("screenHeight",fallback.optInt("screenHeight",screen.heightPixels))
  }
  if(!step.has("points") && fallback.has("points"))step.put("points",JSONArray(fallback.optJSONArray("points")?.toString() ?: "[]"))
  if(!step.has("points") && fallback.has("pointsRaw"))step.put("points",fallback.optString("pointsRaw"))
 }
 private fun savedScreenProfileTransition(stepIndex:Int):org.json.JSONObject?{
  return try{
   val routePrefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val route=routePrefs.getString("activeReferenceRouteName","").orEmpty().ifBlank{
    routePrefs.getString("activeSavedPath","").orEmpty()
   }
   if(route.isBlank())return null
   val library=getSharedPreferences("clicknoor_ai_library",MODE_PRIVATE)
   val savedPaths=org.json.JSONObject(library.getString("paths","{}").orEmpty())
   val currentSteps=savedPaths.optJSONArray(route) ?: return null
   // Expanded VPN navigation steps retain their original route index.
   val runtimeStep=aiActiveSteps?.optJSONObject(stepIndex)
   val referenceIndex=runtimeStep?.optInt("_referenceSourceIndex",stepIndex) ?: stepIndex
   if(referenceIndex !in 0 until currentSteps.length())return null
   // Prefer the reference stored directly on the step. It follows that step
   // when users move or reorder it in the editor.
   currentSteps.optJSONObject(referenceIndex)?.optJSONObject("screenReference")?.let{
    return org.json.JSONObject(it.toString())
   }
   val profiles=org.json.JSONObject(library.getString("screenProfiles","{}").orEmpty())
   val profile=profiles.optJSONObject(route)?:return null
   val transitions=profile.optJSONArray("transitions")?:return null
   (0 until transitions.length()).mapNotNull{transitions.optJSONObject(it)}
    .lastOrNull{it.optInt("stepIndex",-1)==referenceIndex}
  }catch(_:Exception){null}
 }
 private fun screenProfileSimilarity(expected:String,actual:String):Float{
  if(expected.isBlank() || actual.isBlank())return 0f
  fun canonical(signature:String):Set<String> = signature.split(';').filter{it.isNotBlank()}.mapNotNull{part->
   val at=part.lastIndexOf('@')
   if(at<=0)return@mapNotNull null
   val identity=part.substring(0,at)
   val bounds=part.substring(at+1)
   val label=if(identity.contains('|')){
    val fields=identity.split('|')
    (fields.getOrNull(0).orEmpty()+":"+
     fields.getOrNull(3).orEmpty().ifBlank{fields.getOrNull(1).orEmpty()})
   }else identity
   label+"@"+bounds
  }.toSet()
  val e=canonical(expected);val a=canonical(actual)
  if(e.isEmpty() || a.isEmpty())return 0f
  return e.count{it in a}.toFloat()/e.size.toFloat()
 }
 private fun recordAiStepVerification(state:String,reason:String){
  val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
  val steps=aiActiveSteps
  val step=steps?.optJSONObject(aiCurrentStepIndex)
  val label=step?.optString("targetLabel").orEmpty()
   .ifBlank{step?.optString("text").orEmpty()}
   .ifBlank{"الخطوة "+(aiCurrentStepIndex+1)}
  val history=try{org.json.JSONArray(prefs.getString("stepVerificationHistory","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
  val verificationTime=System.currentTimeMillis()
  val cycleNumber=aiPlanCyclesDone+1
  history.put(org.json.JSONObject()
   .put("stepIndex",aiCurrentStepIndex)
   .put("label",label)
   .put("state",state)
   .put("reason",reason.take(240))
   .put("time",verificationTime)
   .put("cycle",cycleNumber))
  // Correlate verification state without recording route text or coordinates.
  ClickNoorDiagnostics.log(this,"route_step","step_verification",
   "cycle=$cycleNumber; step=${aiCurrentStepIndex+1}; state=${state.take(32)}; reasonHash=${reason.hashCode()}")
  while(history.length()>100)history.remove(0)
  prefs.edit()
   .putString("stepVerificationHistory",history.toString())
   .putString("lastStepVerificationState",state)
   .putString("lastStepVerificationReason",reason.take(240))
   .putInt("lastStepVerificationIndex",aiCurrentStepIndex)
   .putLong("lastStepVerificationAt",System.currentTimeMillis())
   .apply()
 }
 private fun waitForUiSettled(signatureBefore:String,requireScreenChange:Boolean,retryAction:(()->Unit)?,offlineDelay:Long,onTimeout:()->Unit,onReady:()->Unit){
  fun waitForNetworkRecovery(){
   aiWaitingForInternet=true
   statusLabel?.text="انقطع الإنترنت — الاحتفاظ بالخطوة الحالية حتى عودة الاتصال"
   val waitForNetwork=object:Runnable{
    override fun run(){
     if(!aiPlanRunning)return
     if(aiManualTouchActive){statusLabel?.text="لمستك اليدوية — تجميد التحقق دون تغيير الخطوة";h.postDelayed(this,150L);return}
     if(aiPlanPaused || aiPlanPauseRequested){
      aiPlanPaused=true;stopAiStepTouchGuard()
      aiPlanPauseRequested=false
      aiPausedAtIndex=aiCurrentStepIndex
      return
     }
     if(hasValidatedInternet() || isAirplaneModeOn() || isSystemSettingsForeground()){
      aiWaitingForInternet=false
      statusLabel?.text="عاد الاتصال — التحقق من نفس الخطوة"
      h.postDelayed({if(aiPlanRunning)onReady()},250L)
     }else{
      statusLabel?.text="انتظار عودة الإنترنت — لا يتم تخطي الخطوة"
      h.postDelayed(this,1200L)
     }
    }
   }
   h.postDelayed(waitForNetwork,1200L)
  }
  if(!hasValidatedInternet() && !isAirplaneModeOn()){
   val current=aiWindowSignature()
   if((isInternetDependentForeground() || aiInternetAppInPath || isOfflineConnectionScreen(current)) && !isSystemSettingsForeground()){
    waitForNetworkRecovery()
    return
   }
  }
  val startedAt=android.os.SystemClock.elapsedRealtime()
  val packageAtVerificationStart=currentForegroundPackageName()
  val baseline=aiStepEventBaseline
  var previousSignature=signatureBefore
  var stablePolls=0
  var profileRetryUsed=false
   var loadingIndicatorSeen=false
   var loadingClearPolls=0
   val loadingWaitStartedAt=android.os.SystemClock.elapsedRealtime()
  val expectedTransition=savedScreenProfileTransition(aiCurrentStepIndex)
  val expectedProfileBefore=expectedTransition?.optString("before").orEmpty()
  val expectedProfileAfter=expectedTransition?.optString("after").orEmpty()
  val expectedProfilePackage=expectedTransition?.optString("package").orEmpty()
  val learnedSamePage=expectedProfileBefore.isNotBlank() && expectedProfileAfter.isNotBlank() &&
   screenProfileSimilarity(expectedProfileBefore,expectedProfileAfter)>=0.90f
  val verifySpeed=getAiSpeedFactor()
  val adaptiveFloor=(aiAdaptiveDelayMs.coerceIn(220L,1800L)/verifySpeed).toLong().coerceAtLeast(90L)
  val poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning)return
    // Keep the current step passage until the next step takes over.
    if(aiManualTouchActive){
     statusLabel?.text="لمستك اليدوية — انتظار رفع إصبعك قبل استكمال التحقق"
     h.postDelayed(this,120L)
     return
    }
    if(aiPlanPaused || aiPlanPauseRequested){
     aiPlanPaused=true;stopAiStepTouchGuard()
     aiPlanPauseRequested=false
     aiPausedAtIndex=aiCurrentStepIndex
     statusLabel?.text="إيقاف مؤقت عند الخطوة الحالية"
     return
    }
    if(!hasValidatedInternet() && !isAirplaneModeOn()){
     val current=aiWindowSignature()
     if((aiInternetAppInPath || isInternetDependentForeground() || isOfflineConnectionScreen(current)) && !isSystemSettingsForeground()){
      waitForNetworkRecovery()
      return
     }
    }
    val currentSignature=aiWindowSignature()
    val loadingVisible=isPageLoadingOverlayVisible()
    if(loadingVisible){
     loadingIndicatorSeen=true
     loadingClearPolls=0
     if(android.os.SystemClock.elapsedRealtime()-loadingWaitStartedAt<12000L){
      statusLabel?.text="مؤشر تحميل فعلي ظاهر — انتظار اختفائه قبل متابعة الخطوة"
      h.postDelayed(this,180L)
      return
     }
    }else if(loadingIndicatorSeen && loadingClearPolls<2){
     loadingClearPolls++
     if(loadingClearPolls<2){
      statusLabel?.text="اختفى مؤشر التحميل الفعلي — تأكيد سريع ثم متابعة"
      h.postDelayed(this,120L)
      return
     }
    }
    val signatureChanged=signatureBefore.isNotBlank() && currentSignature.isNotBlank() && currentSignature!=signatureBefore
    if(currentSignature==previousSignature)stablePolls++ else {stablePolls=0;previousSignature=currentSignature}
    val elapsed=android.os.SystemClock.elapsedRealtime()-startedAt
    val eventSeen=aiStepUiEventCount>baseline
    val packageMatch=expectedProfilePackage.isBlank() || expectedProfilePackage==currentForegroundPackageName()
    val localNow=aiWindowLocalSignature()
    val localUiChanged=aiStepLocalBaselineSignature.isNotBlank() && localNow.isNotBlank() &&
     localNow!=aiStepLocalBaselineSignature
    // Confirm meaningful local element changes for every gesture type, including
    // long-press and multi-tap. A full-screen profile match or a separate event
    // counter is not required when the accessibility tree itself changed stably.
    if(localUiChanged && packageMatch &&
       elapsed>=adaptiveFloor && stablePolls>=2){
     aiLastUiLatencyMs=elapsed
     aiAdaptiveDelayMs=(aiAdaptiveDelayMs*0.65+elapsed*0.35).toLong().coerceIn(220L,2200L)
     saveAppAdaptiveDelay(packageAtVerificationStart,elapsed)
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putLong("adaptiveDelayMs",aiAdaptiveDelayMs).apply()
     statusLabel?.text="تم رصد تغير داخل عناصر الصفحة نفسها — متابعة الخطوة التالية"
     recordAiStepVerification("local_ui_change","تغير عنصر أو نص أو حالة داخل الصفحة مع وصول حدث واجهة واستقرار العناصر")
     onReady()
     return
    }
    val profileMatch=expectedProfileAfter.isBlank() || (packageMatch && screenProfileSimilarity(expectedProfileAfter,currentSignature)>=0.60f)
    val profileBeforeMatch=expectedProfileBefore.isNotBlank() && packageMatch &&
     screenProfileSimilarity(expectedProfileBefore,currentSignature)>=0.60f
    // A learned post-step page is enough to continue. For same-page actions,
    // wait briefly for an accessibility event; if none arrives, retry once.
    if(expectedProfileAfter.isNotBlank() && profileMatch && currentSignature.isNotBlank() && elapsed>=55L){
     if(learnedSamePage && !eventSeen && elapsed<(500L/verifySpeed).toLong().coerceAtLeast(140L)){
      h.postDelayed(this,(120L/verifySpeed).toLong().coerceIn(60L,120L))
      return
     }
     if(learnedSamePage && !eventSeen && retryAction!=null && !profileRetryUsed){
      profileRetryUsed=true
      statusLabel?.text="لم يصل حدث يؤكد النقرة داخل الصفحة — إعادة المحاولة مرة واحدة"
      retryAction.invoke()
      return
     }
     aiLastUiLatencyMs=elapsed
     statusLabel?.text="النتيجة تطابق المرجع المحفوظ — متابعة فورية بالسرعة المحددة"
     recordAiRouteScreenTransition(signatureBefore,currentSignature)
     recordAiStepVerification("profile_match","تطابقت نصوص وعناصر وأماكن الصفحة مع المرجع المحفوظ")
     onReady()
     return
    }
    val retryThreshold=(700L/verifySpeed).toLong().coerceAtLeast(180L)
    if(expectedProfileAfter.isNotBlank() && !learnedSamePage && profileBeforeMatch &&
       !profileMatch && !eventSeen && retryAction!=null && !profileRetryUsed && elapsed>=retryThreshold){
     profileRetryUsed=true
     statusLabel?.text="ما زالت الصفحة السابقة كما هي — إعادة النقرة مرة واحدة"
     retryAction.invoke()
     return
    }
    // Android Settings/SystemUI may change windows without reliable accessibility
    // events. Treat a stable system settings window as sufficient confirmation.
    val systemSettingsVisible=isSystemSettingsForeground()
    // Scale automatic verification time with the user's slider. Loading indicators
    // and network recovery above remain unshortened; two stable polls are still required.

    if(elapsed>=adaptiveFloor && stablePolls>=2 && (signatureChanged || eventSeen || systemSettingsVisible) && profileMatch){
     aiLastUiLatencyMs=elapsed
     aiAdaptiveDelayMs=(aiAdaptiveDelayMs*0.55+elapsed*0.45).toLong().coerceIn(220L,2200L)
     saveAppAdaptiveDelay(packageAtVerificationStart,elapsed)
     getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putLong("adaptiveDelayMs",aiAdaptiveDelayMs).apply()
     statusLabel?.text="استقرت الشاشة بعد "+elapsed+" مللي ثانية — تأكد مدير الخطوات من الاستجابة"
     recordAiRouteScreenTransition(signatureBefore,currentSignature)
     recordAiStepVerification("confirmed","تغيرت الشاشة أو وصل حدث وصول وأصبحت مستقرة")
     onReady()
     return
    }
    // Coordinate taps often intentionally leave the screen unchanged. Gesture dispatch
    // is sufficient evidence to continue after a learned safety interval; do not call it failure.
    if(!requireScreenChange && elapsed>=adaptiveFloor+(180L/verifySpeed).toLong().coerceAtLeast(45L) && (profileMatch || localUiChanged)){
     if(eventSeen){
      aiLastUiLatencyMs=elapsed
      aiAdaptiveDelayMs=(aiAdaptiveDelayMs*0.7+elapsed*0.3).toLong().coerceIn(220L,1800L)
      saveAppAdaptiveDelay(packageAtVerificationStart,elapsed)
      getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).edit().putLong("adaptiveDelayMs",aiAdaptiveDelayMs).apply()
     }
     statusLabel?.text="اكتملت مهلة التحقق — متابعة آمنة دون إعادة إرسال النقرة"
     // A dispatched gesture without an observed UI event or screen change is
     // not proof that the target accepted it. Keep the previous learned
     // reference; only confirmed transitions above may replace it.
     recordAiStepVerification(if(eventSeen) "confirmed" else "dispatch_only",
      if(eventSeen) "تم رصد حدث من التطبيق واستقرت الشاشة" else "تم إرسال الإيماءة دون دليل كافٍ على تغير الشاشة؛ لم يتم تحديث مرجع الخطوة")
     onReady()
     return
    }
    if(elapsed>=8000L){
     if(!profileMatch && retryAction!=null && !profileRetryUsed){
      profileRetryUsed=true
      statusLabel?.text="الصفحة الحالية مختلفة عن المرجع المحفوظ — تجربة النقرة بالإحداثيات مرة واحدة"
      retryAction.invoke()
      return
     }
     if(!profileMatch){
      statusLabel?.text="لم تظهر الصفحة المحفوظة بعد المحاولة — إيقاف هذه الخطوة للمراجعة"
     }else statusLabel?.text="لم أستطع تأكيد نتيجة الخطوة — لن أعيد النقرة تلقائيًا لتجنب التكرار"
     recordAiStepVerification("unconfirmed","انتهت مهلة التأكد دون تغير شاشة أو حدث موثوق؛ تم إيقاف التقدم للمراجعة")
     onTimeout()
     return
    }
    statusLabel?.text=when{
     signatureChanged->"الشاشة تتغير — انتظار استقرارها قبل الخطوة التالية"
     eventSeen->"وصل حدث من التطبيق — التحقق من استقرار الشاشة"
     else->"مراقبة استجابة الشاشة وتحديد وقت الخطوة التالية تلقائيًا"
    }
    h.postDelayed(this,(150L/verifySpeed).toLong().coerceIn(60L,150L))
   }
  }
  statusLabel?.text="تحليل استجابة الشاشة وتقدير زمن الخطوة تلقائيًا"
  // Faster polling at higher slider values; stable-screen and loading checks remain mandatory.
  h.postDelayed(poll,(offlineDelay.coerceIn(100L,700L)/getAiSpeedFactor()).toLong().coerceIn(60L,700L))
 }
 private fun isDeviceUnderPressure():Boolean{
  return try{
   val manager=getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
   val memory=android.app.ActivityManager.MemoryInfo()
   manager.getMemoryInfo(memory)
   val memoryPressure=memory.lowMemory || memory.availMem < memory.threshold
   val power=getSystemService(Context.POWER_SERVICE) as PowerManager
   val powerSave=power.isPowerSaveMode
   val thermalPressure=if(android.os.Build.VERSION.SDK_INT>=29){
    power.currentThermalStatus>=PowerManager.THERMAL_STATUS_MODERATE
   }else false
   memoryPressure || powerSave || thermalPressure
  }catch(_:Exception){false}
 }
 private fun acquireInternetWaitScreen(){
  try{
   val power=getSystemService(Context.POWER_SERVICE) as PowerManager
   val lock=aiInternetWakeLock?:power.newWakeLock(
    PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
    "ClickNoor:InternetWaitScreen"
   ).also{it.setReferenceCounted(false);aiInternetWakeLock=it}
   if(!lock.isHeld)lock.acquire()
  }catch(_:Exception){
   statusLabel?.text="انتظار الإنترنت — تعذر منع إطفاء الشاشة على هذا الجهاز"
  }
 }
 private fun releaseInternetWaitScreen(){
  aiInternetWaitRunnable?.let{h.removeCallbacks(it)}
  aiInternetWaitRunnable=null
  try{aiInternetWakeLock?.let{if(it.isHeld)it.release()}}catch(_:Exception){}
  aiWaitingForInternet=false
 }
 private fun isInternetDependentForeground():Boolean{
  val root=rootInActiveWindow ?: return false
  val packageName=try{root.packageName?.toString().orEmpty()}finally{root.recycle()}
  if(packageName.isBlank() || packageName==this.packageName ||
     packageName=="com.android.settings" || packageName=="com.android.systemui" ||
     packageName=="com.android.launcher" || packageName.startsWith("com.android.launcher") ||
     packageName.startsWith("com.google.android.apps.nexuslauncher")) return false
  return try{packageManager.checkPermission(android.Manifest.permission.INTERNET,packageName)==android.content.pm.PackageManager.PERMISSION_GRANTED}catch(_:Exception){false}
 }
 private fun isAirplaneModeOn():Boolean {
  return try{Settings.Global.getInt(contentResolver,Settings.Global.AIRPLANE_MODE_ON,0)==1}catch(_:Exception){false}
 }
 private fun hasValidatedInternet():Boolean {
   return try{
    val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network=cm.activeNetwork ?: return false
    val caps=cm.getNetworkCapabilities(network) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
     caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
   }catch(_:Exception){false}
  }
   private fun completeAiRouteScreenshot(requestId:String,path:String,status:String){
  if(requestId.isBlank() || requestId!=aiRouteScreenshotPendingId)return
  val index=aiRouteScreenshotPendingIndex
  aiRouteScreenshotTimeout?.let{h.removeCallbacks(it)}
  aiRouteScreenshotTimeout=null;aiRouteScreenshotPendingId="";aiRouteScreenshotPendingIndex=-1
  if(!aiPlanRunning || index<0)return
  if(status!="captured_temporary" || path.isBlank()){skipFailedAiStep(aiActiveSteps ?: getSharedStepsForPlayback(),index,"لقطة شاشة","تعذر التقاط لقطة الشاشة");return}
  try{
   val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE)
   val old=prefs.getString("lastRouteScreenshotPath","").orEmpty()
   if(old.isNotBlank() && old!=path)try{java.io.File(old).delete()}catch(_:Exception){}
   val analysis=aiWindowSignature().take(2400)
   prefs.edit().putString("lastRouteScreenshotPath",path).putString("lastRouteScreenshotText",analysis).putLong("lastRouteScreenshotAt",System.currentTimeMillis()).apply()
   statusLabel?.text="تم التقاط الشاشة وتحليل النص الظاهر — متابعة المسار"
  }catch(_:Exception){}
  val steps=aiActiveSteps ?: getSharedStepsForPlayback()
  h.postDelayed({if(aiPlanRunning)runAiStep(steps,index+1)},100L)
 }
 private fun clearAiRouteScreenshot(){
  try{val prefs=getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE);val path=prefs.getString("lastRouteScreenshotPath","").orEmpty();if(path.isNotBlank())java.io.File(path).delete();prefs.edit().remove("lastRouteScreenshotPath").remove("lastRouteScreenshotText").remove("lastRouteScreenshotAt").apply()}catch(_:Exception){}
 }
 private fun recordAiCycleIssue(cycle:Int,stepIndex:Int,stepText:String,reason:String,step:org.json.JSONObject?=null,status:String="failed"){
   try{
    val prefs=getSharedPreferences("clicknoor_ai_issues",MODE_PRIVATE)
    val issues=try{org.json.JSONArray(prefs.getString("issues","[]").orEmpty())}catch(_:Exception){org.json.JSONArray()}
    val root=rootInActiveWindow
    val activePackage=try{root?.packageName?.toString().orEmpty()}finally{root?.recycle()}
    val snapshot=aiWindowSignature()
    val issueId=java.util.UUID.randomUUID().toString()
    if(status.contains("failed",true) || status.contains("error",true) || status=="cycle_failed"){
     ClickNoorDiagnostics.log(this,"route_failure","route_step_failed","cycle=$cycle; step=${stepIndex+1}; status=$status; reasonHash=${reason.hashCode()}")
    } else if(status=="cycle_succeeded") {
     ClickNoorDiagnostics.log(this,"route","route_cycle_succeeded","cycle=$cycle; step=${stepIndex+1}")
    }
    val target=step?.optString("targetLabel").orEmpty().ifBlank{step?.optString("text").orEmpty()}
    val type=step?.optString("type").orEmpty()
    val x=step?.optString("x").orEmpty()
    val y=step?.optString("y").orEmpty()
    val viewId=step?.optString("viewIdResourceName").orEmpty().ifBlank{step?.optString("viewId").orEmpty()}
    val className=step?.optString("className").orEmpty()
    val code=when{
     status=="cycle_succeeded"->"CYCLE_SUCCEEDED"
     reason.contains("إنترنت")||reason.contains("اتصال")||reason.contains("network",true)->"NETWORK_OR_CONNECTION"
     reason.contains("ظهر الهدف")||reason.contains("الهدف غير ظاهر")||reason.contains("لم يظهر")->"TARGET_NOT_FOUND"
     reason.contains("تأكيد")||reason.contains("استجابة")->"UI_RESPONSE_NOT_CONFIRMED"
     reason.contains("تنفيذ")||reason.contains("نقرة")->"ACTION_DISPATCH_FAILED"
     else->"STEP_FAILED"
    }
    val report=buildString{
     appendLine("رمز المشكلة: $code")
     appendLine("المسار: "+getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty())
     appendLine("التكرار: $cycle | الخطوة: "+(stepIndex+1))
     appendLine("نوع الخطوة: "+type.ifBlank{"غير محدد"})
     appendLine("الهدف: "+target.ifBlank{"لا يوجد اسم هدف محفوظ"})
     appendLine("التطبيق الحالي: "+activePackage.ifBlank{"تعذر تحديد الحزمة"})
     appendLine("معرّف العنصر: "+viewId.ifBlank{"غير متاح"})
     appendLine("نوع العنصر: "+className.ifBlank{"غير متاح"})
     appendLine("الإحداثيات المسجلة: "+if(x.isNotBlank()&&y.isNotBlank())"$x, $y" else "غير متاحة")
     appendLine(if(status=="cycle_succeeded")"نتيجة التنفيذ: $reason" else "سبب الفشل: $reason")
     appendLine("آخر حدث واجهة: "+aiStepLastEventType.ifBlank{"لم يصل حدث"})
     appendLine("نص آخر حدث: "+aiStepLastEventText.ifBlank{"لا يوجد"})
     appendLine("عدد أحداث الواجهة بعد بدء الخطوة: "+(aiStepUiEventCount-aiStepEventBaseline).coerceAtLeast(0))
     appendLine("مصدر التشخيص: شجرة عناصر Accessibility فقط")
     appendLine("ملخص العناصر الحالية:")
     append(snapshot.take(5000).ifBlank{"لم يتمكن أندرويد من إتاحة شجرة عناصر لهذه النافذة"})
    }
    val issue=org.json.JSONObject()
     .put("issueId",issueId).put("diagnosticCode",code).put("diagnosticReport",report)
     .put("cycle",cycle).put("step",stepIndex+1)
     .put("pathName",getSharedPreferences("clicknoor_ai_learning",MODE_PRIVATE).getString("activeSavedPath","").orEmpty())
     .put("description",stepText.take(180)).put("reason",reason)
     .put("status",status).put("stepType",type).put("target",target.take(180))
     .put("totalCycles",aiPlanCycles).put("retryAttempts",aiCycleRetryAttempts[cycle]?:0)
     .put("packageName",activePackage).put("screenSnapshot",snapshot.take(5000))
     .put("lastUiEvent",aiStepLastEventType).put("lastUiEventText",aiStepLastEventText.take(240))
     .put("uiEventsAfterStart",(aiStepUiEventCount-aiStepEventBaseline).coerceAtLeast(0))
     .put("viewId",viewId).put("className",className).put("x",x).put("y",y)
     .put("time",System.currentTimeMillis())
    issues.put(issue)
    val trimmed=org.json.JSONArray()
    for(i in (issues.length()-1000).coerceAtLeast(0) until issues.length())trimmed.put(issues.getJSONObject(i))
    prefs.edit().putString("issues",trimmed.toString()).apply()
    val shortReason=reason.take(150)
    h.post{
     val message=if(status=="cycle_succeeded")"نجح التكرار رقم $cycle من أصل $aiPlanCycles"
      else "مشكلة في التكرار $cycle، الخطوة "+(stepIndex+1)+": $shortReason"
     android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
    }
   }catch(_:Exception){}
  }
 private fun isPhoneCallUiForeground():Boolean {
  val root=rootInActiveWindow ?: return false
  return try {
   val pkg=root.packageName?.toString().orEmpty().lowercase(java.util.Locale.ROOT)
   if(!(pkg.contains("incallui") || pkg.contains("dialer") || pkg.contains("phone"))) return false
   val q=java.util.ArrayDeque<AccessibilityNodeInfo>()
   q.add(AccessibilityNodeInfo.obtain(root))
   var visited=0
   var callUi=false
   val words=listOf("incoming call","ongoing call","answer","decline","end call","calling","مكالمة واردة","مكالمة جارية","رد","رفض","إنهاء المكالمة","اتصال وارد")
   while(q.isNotEmpty() && visited++<180){
    val n=q.removeFirst()
    try{
     val v=(n.text?.toString().orEmpty()+" "+n.contentDescription?.toString().orEmpty()).lowercase(java.util.Locale.ROOT)
     if(words.any{v.contains(it)}){callUi=true;break}
     for(i in 0 until n.childCount)n.getChild(i)?.let{q.add(it)}
    }finally{n.recycle()}
   }
   while(q.isNotEmpty())try{q.removeFirst().recycle()}catch(_:Exception){}
   callUi
  }catch(_:Exception){false}finally{root.recycle()}
 }
 private fun pauseForPhoneCallIfNeeded(){
  if(!aiPlanRunning || aiCallPauseActive || !isPhoneCallUiForeground())return
  aiCallPauseActive=true
  aiPausedAtIndex=aiCurrentStepIndex
  persistAiResumeCheckpoint(aiPausedAtIndex,"مكالمة هاتفية")
  aiPlanPaused=true
  aiPlanPauseRequested=false
  stopAiStepTouchGuard()
  aiInternetWaitRunnable?.let{h.removeCallbacks(it)}
  aiInternetWaitRunnable=null
  releaseInternetWaitScreen()
  statusLabel?.text="مكالمة هاتفية نشطة — حفظ موضع المسار وانتظار انتهائها"
  val poll=object:Runnable{
   override fun run(){
    if(!aiPlanRunning){aiCallPauseActive=false;aiCallResumeRunnable=null;return}
    if(isPhoneCallUiForeground()){
     h.postDelayed(this,900L)
     return
    }
    aiCallPauseActive=false
    aiCallResumeRunnable=null
    if(aiPlanPaused && !aiPlanPauseRequested){
     aiPlanPaused=false
     statusLabel?.text="انتهت المكالمة — استعادة التطبيق والصفحة السابقة"
     val steps=aiActiveSteps
     if(steps!=null)h.postDelayed({if(aiPlanRunning && !aiPlanPaused)restoreCheckpointAppThenResume(steps,aiPausedAtIndex)},450L)
    }
   }
  }
  aiCallResumeRunnable=poll
  h.postDelayed(poll,900L)
 }
 private fun isSystemSettingsForeground():Boolean {
  val root=rootInActiveWindow ?: return false
  return try {
   val pkg=root.packageName?.toString().orEmpty()
   pkg=="com.android.settings" || pkg=="com.android.systemui"
  } finally { root.recycle() }
 }
 private fun isOfflineConnectionScreen(signature:String):Boolean {
  val value=signature.lowercase(java.util.Locale.ROOT)
  val phrases=listOf(
   "no internet","no internet connection","you're offline","you are offline",
   "check your connection","network error","connection failed","connection lost",
   "لا يوجد اتصال","لا يتوفر اتصال","تحقق من الاتصال","تعذر الاتصال",
   "فشل الاتصال","انقطع الاتصال","غير متصل بالإنترنت","أنت غير متصل"
  )
  return phrases.any{value.contains(it)}
 }
 private fun launchAppByName(name:String):Boolean{
  if(name.isBlank())return false
  return try{
   val apps=packageManager.getInstalledApplications(0)
   val app=apps.firstOrNull{packageManager.getApplicationLabel(it).toString().equals(name,true)}
    ?:apps.firstOrNull{packageManager.getApplicationLabel(it).toString().contains(name,true)}
   val intent=app?.let{packageManager.getLaunchIntentForPackage(it.packageName)}
   if(intent!=null){intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(intent);true}else false
  }catch(_:Exception){false}
 }
 private fun runScrollGestures(direction:String,count:Int,speedMs:Int=420,travelFraction:Float=0.5f,pauseAfterMs:Long=220L,onComplete:()->Unit){
  val metrics=realScreenMetrics()
  val cx=metrics.widthPixels/2f
  val cy=metrics.heightPixels/2f
  val fraction=travelFraction.coerceIn(0.08f,0.75f)
  val verticalTravel=metrics.heightPixels*fraction/2f
  val horizontalTravel=metrics.widthPixels*fraction/2f
  val start:Pair<Float,Float>
  val end:Pair<Float,Float>
  when(direction){
   "up"->{start=cx to (cy+verticalTravel);end=cx to (cy-verticalTravel)}
   "down"->{start=cx to (cy-verticalTravel);end=cx to (cy+verticalTravel)}
   "left"->{start=(cx+horizontalTravel) to cy;end=(cx-horizontalTravel) to cy}
   else->{start=(cx-horizontalTravel) to cy;end=(cx+horizontalTravel) to cy}
  }
  var completed=0
  var finished=false
  lateinit var next:Runnable
  next=Runnable{
   if(finished || !aiPlanRunning){finished=true;return@Runnable}
   if(aiManualTouchActive){statusLabel?.text="لمستك اليدوية — إيقاف السحب الآلي حتى رفع الإصبع";h.postDelayed(next,150L);return@Runnable}
   if(completed>=count){finished=true;onComplete();return@Runnable}
   val path=Path().apply{moveTo(start.first,start.second);lineTo(end.first,end.second)}
   ensureAiStepTouchGuard(path=path)
   val gesture=try{GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0L,speedMs.toLong())).build()}catch(_:Exception){finished=true;onComplete();return@Runnable}
   val hiddenOverlay=temporarilyHideFloatingOverlayForTarget(start.first,start.second)
   val restoreBarrier=temporarilyReleaseAiTouchBarrierForGesture()
   aiGestureDispatchInProgress=true
   val accepted=dispatchGesture(gesture,object:GestureResultCallback(){
    override fun onCompleted(gestureDescription:GestureDescription?){
     aiGestureDispatchInProgress=false
     if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
     restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
     completed++
     h.postDelayed(next,pauseAfterMs.coerceIn(100L,2000L))
    }
    override fun onCancelled(gestureDescription:GestureDescription?){
     aiGestureDispatchInProgress=false
     if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
     restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
     if(!finished){finished=true;onComplete()}
    }
   },h)
   if(!accepted && !finished){
    aiGestureDispatchInProgress=false
    if(hiddenOverlay)restoreFloatingOverlayAfterTarget()
    restoreAiTouchBarrierAfterGesture(restoreBarrier,path=path)
    finished=true;onComplete()
   }
  }
  h.post(next)
 }
 private fun swipeScreen(up:Boolean){
  val metrics=realScreenMetrics()
  val x=metrics.widthPixels/2f
  val startY=if(up)metrics.heightPixels*0.72f else metrics.heightPixels*0.32f
  val endY=if(up)metrics.heightPixels*0.30f else metrics.heightPixels*0.74f
  val path=Path().apply{moveTo(x,startY);lineTo(x,endY)}
  val gesture=GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,450)).build()
  dispatchAutomatedGesture(gesture,path=path)
 }


 // Android permission prompts are never accepted automatically.
 // The user records the exact consent tap as an ordinary route step and marks it
 // for identification in the editor. Replaying that recorded gesture does not
 // bypass Android consent or click any unrelated permission dialog.
 private fun handleGlobalAndroidPermissionPrompt(event:AccessibilityEvent){
  // Intentionally no-op: never auto-click system permission buttons.
 }
 // After a server/country selection returns to the VPN app's main screen,
 // connect only when a selected profile is visible and the tunnel is still down.
 // Never tap Open/Connect when Android already reports an active external VPN.
 override fun onAccessibilityEvent(event:AccessibilityEvent?){
  if(event==null)return
  handleGlobalAndroidPermissionPrompt(event)
  AutomaticAdUiDetector.onAccessibilityEvent(this,event)
  if(aiPlanRunning)pauseForPhoneCallIfNeeded()
  if(aiPlanRunning){
   // Track real interaction boundaries even if an automated gesture callback is
   // still pending; otherwise a user's finger-down can be missed during that window.
   // dispatchGesture() can itself produce touch-interaction accessibility events.
   // Never classify an in-flight ClickNoor gesture as a human touch: doing so can
   // leave aiManualTouchActive set and every later step waits forever for a finger-up.
   if(!aiGestureDispatchInProgress) when(event.eventType){
    AccessibilityEvent.TYPE_TOUCH_INTERACTION_START->{
     aiManualTouchActive=true
     if(aiPlanRunning && !aiGestureDispatchInProgress){
      // Treat an actual user touch as a possible route deviation. Preserve the
      // current step and the foreground app before allowing any further action.
      aiPausedAtIndex=aiCurrentStepIndex.coerceAtLeast(0)
      aiManualTouchResumeRequired=true
      persistAiResumeCheckpoint(aiPausedAtIndex,"تدخل يدوي على الشاشة")
     }
     statusLabel?.text="تم لمس الشاشة يدويًا — تجميد المسار وفحص المرجع بعد رفع الإصبع"
    }
    AccessibilityEvent.TYPE_TOUCH_INTERACTION_END->{
     if(aiManualTouchActive){
      aiManualTouchActive=false
      statusLabel?.text="انتهى اللمس اليدوي — انتظار استقرار الشاشة ومطابقة المسار"
      if(aiManualTouchResumeRequired){
       aiManualTouchResumeRequired=false
       val resumeIndex=aiPausedAtIndex
       h.postDelayed({
        if(aiPlanRunning && !aiPlanPaused && !aiPlanPauseRequested &&
           !aiManualTouchActive && !aiWaitingForInternet && !aiCallPauseActive){
         val steps=aiActiveSteps
         if(steps!=null)restoreCheckpointAppThenResume(steps,resumeIndex)
        }
       },650L)
      }
     }
    }
   }
  }
  if(aiPlanRunning && event.packageName?.toString()!=packageName){
   aiStepUiEventCount++
   aiStepLastEventType=when(event.eventType){
    AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED->"window_state_changed"
    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED->"window_content_changed"
    AccessibilityEvent.TYPE_VIEW_CLICKED->"view_clicked"
    AccessibilityEvent.TYPE_VIEW_LONG_CLICKED->"view_long_clicked"
    AccessibilityEvent.TYPE_VIEW_SCROLLED->"view_scrolled"
    AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED->"view_text_changed"
    else->"event_${event.eventType}"
   }
   aiStepLastEventText=(event.text?.joinToString(" ") ?: event.contentDescription?.toString().orEmpty()).trim().take(180)
  }
  if(!recording)return
  if(relayRecordingActive) return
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
  // Store accessible element identity and bounds only; never request a screenshot.
  val eventId=java.util.UUID.randomUUID().toString()
  val eventTime = if (event.eventTime > 0L) event.eventTime else android.os.SystemClock.uptimeMillis()
  appendRecordedEvent("${if (isLongClick) "LONG_CLICK" else "CLICK"}|$cls|$label|$x|$y||$eventId|$eventTime")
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
   if(p.size>=7 && (p[0]=="CLICK" || p[0]=="LONG_CLICK") && p[6]==eventId) p.toMutableList().also{it[5]=path}.joinToString("|") else if(p.size>=6 && p[0]=="TOUCH" && p[3]==eventId) p.toMutableList().also{it[4]=path}.joinToString("|") else line
  }.toList()
  prefs.edit().putString("events",lines.filter{it.isNotBlank()}.joinToString("\n",postfix="\n")).apply()
 }; override fun onInterrupt(){
  // Android may interrupt accessibility feedback while switching to Overview.
  // That callback is not a user Stop command: never cancel an active route here.
  if(aiPlanRunning){
   statusLabel?.text="مقاطعة مؤقتة من النظام — المسار مستمر"
   if(!aiPlanPaused && !aiPlanPauseRequested)h.postDelayed({
    if(aiPlanRunning && !aiPlanPaused && !aiPlanPauseRequested)ensureAiStepTouchGuard()
   },250L)
  }else{
   stopAiTapSelection()
   updateStatus()
  }
 }; override fun onDestroy(){h.removeCallbacks(automaticAdMonitor);h.removeCallbacks(globalStopPoll);h.removeCallbacks(floatingOverlayWatch);removeFreePlanSubscriptionCard();stopAiStepTouchGuard();releaseInternetWaitScreen();flushPendingScroll();stopAiTapSelection();stop();hideControlPanel();try{unregisterReceiver(receiver)}catch(_:Exception){};super.onDestroy()}
}