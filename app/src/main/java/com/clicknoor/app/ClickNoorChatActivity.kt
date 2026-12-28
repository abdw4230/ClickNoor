package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

/** Offline command bridge to existing ClickNoor features. No cloud/API key/network. */
class ClickNoorChatActivity : Activity() {
 private val chat by lazy { getSharedPreferences("clicknoor_chat", MODE_PRIVATE) }
 private val learning by lazy { getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE) }
 private val library by lazy { getSharedPreferences("clicknoor_ai_library", MODE_PRIVATE) }
 private lateinit var log: LinearLayout
 private lateinit var input: EditText
 private val history = JSONArray()
 private var nextButtonPalette = 0
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun styledButton(label:String, action:()->Unit)=Button(this).apply{
  text=label;isAllCaps=false;textSize=13f;setTextColor(Color.WHITE)
  val hue=(nextButtonPalette++ * 47f) % 360f
  val base=Color.HSVToColor(floatArrayOf(hue,0.74f,0.88f))
  val target=Color.HSVToColor(floatArrayOf((hue+24f)%360f,0.68f,0.96f))
  val gradient=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(base,target)).apply{cornerRadius=dp(14).toFloat();setStroke(dp(1),0x55ffffff)}
  background=gradient
  val animator=android.animation.ValueAnimator.ofFloat(0f,1f).apply{
   duration=2800L;repeatCount=android.animation.ValueAnimator.INFINITE;repeatMode=android.animation.ValueAnimator.REVERSE
   addUpdateListener{v->val color=android.animation.ArgbEvaluator().evaluate(v.animatedValue as Float,base,target) as Int;gradient.setColors(intArrayOf(color,Color.rgb((Color.red(color)*.58f).toInt(),(Color.green(color)*.58f).toInt(),(Color.blue(color)*.58f).toInt())))}
  }
  addOnAttachStateChangeListener(object:android.view.View.OnAttachStateChangeListener{
   override fun onViewAttachedToWindow(v:android.view.View){animator.start()}
   override fun onViewDetachedFromWindow(v:android.view.View){animator.cancel()}
  })
  setOnClickListener{action()}
 }

 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  window.statusBarColor=0xff080d1e.toInt(); window.navigationBarColor=0xff080d1e.toInt()
  chat.edit().remove("key").remove("api_key").apply()
  val root=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));setBackgroundColor(0xff080d1e.toInt());layoutDirection=android.view.View.LAYOUT_DIRECTION_RTL}
  val head=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  head.addView(TextView(this).apply{text="مساعد ClickNoor للتحكم";textSize=20f;setTextColor(Color.WHITE)},LinearLayout.LayoutParams(0,-2,1f))
  head.addView(styledButton("أزرار الأوامر"){showCommandButtons()})
  root.addView(head)
  root.addView(TextView(this).apply{text="تحكم محلي دون إنترنت أو مفتاح API أو اشتراك";textSize=12f;setTextColor(0xffaab6d3.toInt());setPadding(0,dp(6),0,dp(8))})
  val scroll=ScrollView(this);log=LinearLayout(this).apply{orientation=1};scroll.addView(log);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  input=EditText(this).apply{hint="اكتب أمرًا للتحكم في ClickNoor";setTextColor(Color.WHITE);setHintTextColor(0xff9aa8c8.toInt());minLines=2};root.addView(input)
  root.addView(styledButton("تنفيذ الأمر"){sendMessage()})
  root.addView(styledButton("مسح المحادثة"){chat.edit().remove("history").apply();while(history.length()>0)history.remove(0);log.removeAllViews()})
  setContentView(root);restoreHistory()
  if(intent.getBooleanExtra("openCommandButtons",false)) root.post{showCommandButtons()}
  if(history.length()==0){val w="أهلًا بك. أستطيع التحكم في المسارات والخطوات والتشغيل والتسجيل وبعض الإعدادات. اكتب «كل الأوامر».";addMessage(w,false);save(w,false)}
 }
 private fun addMessage(s:String,user:Boolean){val t=TextView(this).apply{text=s;textSize=15f;setTextColor(Color.WHITE);setPadding(dp(12),dp(10),dp(12),dp(10));setBackgroundColor(if(user)0xff493691.toInt() else 0xff1f2f4b.toInt())};log.addView(LinearLayout(this).apply{gravity=if(user)Gravity.START else Gravity.END;setPadding(0,dp(4),0,dp(4));addView(t,LinearLayout.LayoutParams((resources.displayMetrics.widthPixels*.84f).toInt(),-2))})}
 private fun save(s:String,user:Boolean){val a=try{JSONArray(chat.getString("history","[]"))}catch(_:Exception){JSONArray()};a.put(JSONObject().put("text",s).put("user",user));while(a.length()>40)a.remove(0);chat.edit().putString("history",a.toString()).apply();history.put(JSONObject().put("text",s).put("user",user));while(history.length()>40)history.remove(0)}
 private fun restoreHistory(){try{val a=JSONArray(chat.getString("history","[]"));for(i in 0 until a.length()){val o=a.getJSONObject(i);addMessage(o.optString("text"),o.optBoolean("user"));history.put(o)}}catch(_:Exception){chat.edit().remove("history").apply()}}
 private fun norm(v:String):String{val a="٠١٢٣٤٥٦٧٨٩";val p="۰۱۲۳۴۵۶۷۸۹";var s=v.trim().lowercase();for(i in 0..9)s=s.replace(a[i],('0'.code+i).toChar()).replace(p[i],('0'.code+i).toChar());return s}
 private fun sendMessage(){
  val q=input.text.toString().trim()
  if(q.isEmpty())return
  input.setText("")
  addMessage(q,true);save(q,true)
  // Keep existing route-management commands on their original path. Natural
  // task requests are converted into a reviewable plan before any action runs.
  val commandStepMode=intent.getBooleanExtra("addPlanToCurrentPath",false)
  val legacyCommand=!commandStepMode && norm(q).let{it.contains("المسار")||it.contains("التسجيل")||it.contains("التكرار")||it.contains("الرصد")||it.contains("الخطوة")||it=="اوقف"||it=="أوقف"}
  val planned=if(legacyCommand) emptyList() else AiTaskPlanner.planLocal(q)
  if(planned.isNotEmpty()){
   showPlanPreview(q,planned)
   return
  }
  if(commandStepMode){
   val answer="لم أستطع تحويل الأمر إلى خطوات مدعومة. جرّب صياغة مثل: افتح تطبيق AttaPoll ثم اضغط على الاستبيانات، أو اكتب نصًا، أو مرر لأسفل."
   addMessage(answer,false);save(answer,false)
   return
  }
  val answer=command(q);addMessage(answer,false);save(answer,false)
 }

 private fun showPlanPreview(commandText:String, planned:List<AiStep>){
  val json=JSONArray()
  planned.forEach{json.put(it.toJson())}
  val descriptions=planned.mapIndexed{index,step->
   val action=when(step.type){
    "launch_app"->"فتح التطبيق: "+step.text
    "tap_text"->"العثور على «"+step.text+"» والضغط عليه"
    "type"->"كتابة النص: "+step.text
    "press_enter"->"تنفيذ بحث / إدخال"
    "scroll"->"تمرير الشاشة "+if(step.text=="up")"لأعلى" else "لأسفل"
    "back"->"رجوع"
    "wait"->"انتظار "+step.value+" مللي ثانية"
    else->step.type
   }
   val guard=when{
    step.conditionText.isNotBlank()->"إذا ظهرت «"+step.conditionText+"»: "
    step.conditionMustBeAbsent && step.conditionWord.isNotBlank()->"إذا لم تظهر «"+step.conditionWord+"»: "
    else->""
   }
   (index+1).toString()+". "+guard+action
  }
  val hasPositive=planned.any{it.conditionText.isNotBlank()}
  val hasNegative=planned.any{it.conditionMustBeAbsent && it.conditionWord.isNotBlank()}
  val conditionNote=when{
   hasPositive && hasNegative->"الشروط تعتمد على النص الظاهر في الشاشة: الإجراءات الإيجابية تعمل عند ظهور النص، والسلبية تعمل عند غيابه."
   hasPositive->"الإجراءات المشروطة تعمل فقط عند ظهور النص المحدد؛ إذا لم يظهر يتم تخطيها."
   hasNegative->"الإجراءات المشروطة تعمل فقط عند غياب النص المحدد؛ إذا ظهر يتم تخطيها."
   else->""
  }
  val preview="الأمر: "+commandText+"\n\nالخطة المقترحة ("+planned.size+" خطوة):\n"+descriptions.joinToString("\n")+
   "\n\nلن يتم تنفيذ أي خطوة قبل موافقتك. "+conditionNote+"\n\nهذه خطة أولية مبنية على الأوامر المدعومة؛ راجع أسماء الأزرار والخطوات قبل التشغيل."
  AlertDialog.Builder(this)
   .setTitle("مراجعة مهمة ClickNoor AI")
   .setMessage(preview)
   .setNegativeButton("إلغاء",null)
   .setNeutralButton("إضافة للمسار الحالي"){_,_->
    val merged=steps()
    planned.forEach{merged.put(it.toJson())}
    saveSteps(merged)
    val answer="تمت إضافة "+planned.size+" خطوة إلى المسار الحالي دون تشغيلها."
    addMessage(answer,false);save(answer,false)
   }
   .setPositiveButton("تنفيذ الآن"){_,_->
    sendAction(ClickAccessibilityService.SHOW_CONTROLS)
    sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
     .putExtra("steps",json.toString()).putExtra("cycles",1).putExtra("startIndex",0))
    val answer="تم إرسال المهمة للتنفيذ بعد موافقتك. راقب حالة الخطوات من القائمة العائمة."
    addMessage(answer,false);save(answer,false)
   }
   .show()
 }
 private fun steps()=try{JSONArray(learning.getString("steps","[]"))}catch(_:Exception){JSONArray()}
 private fun paths()=try{JSONObject(library.getString("paths","{}"))}catch(_:Exception){JSONObject()}
 private fun names(o:JSONObject=paths()):List<String>{val a=ArrayList<String>();val it=o.keys();while(it.hasNext())a.add(it.next());return a.sorted()}
 private fun saveSteps(a:JSONArray){val active=learning.getString("activeSavedPath","").orEmpty();learning.edit().putString("steps",a.toString()).putInt("stepCount",a.length()).apply();if(active.isNotBlank()){val all=paths();all.put(active,a);library.edit().putString("paths",all.toString()).apply()}}
 private fun sendAction(a:String){sendBroadcast(Intent(a).setPackage(packageName))}
 private fun runPlan(start:Int):String{val a=steps();if(a.length()==0)return "لا توجد خطوات في المسار الحالي.";if(start !in 0 until a.length())return "رقم البداية غير صحيح. عدد الخطوات: "+a.length();sendAction(ClickAccessibilityService.SHOW_CONTROLS);sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName).putExtra("steps",a.toString()).putExtra("cycles",learning.getInt("repeatCount",1).coerceIn(1,100000)).putExtra("startIndex",start));return "أُرسل أمر تشغيل المسار من الخطوة "+(start+1)+". تحقق من تفعيل خدمة إمكانية الوصول."}
 private fun addStep(o:JSONObject):String{val a=steps();a.put(o);saveSteps(a);return "تمت إضافة الخطوة رقم "+a.length()+" وحفظها في المسار الحالي."}

 private fun command(raw:String):String{
  val q=norm(raw);val all=paths();val ns=names(all)
  if(q=="الأوامر"||q=="اوامر"||q.contains("مساعدة")||q.contains("كل الأوامر"))return help()
  if(q.contains("جيميناي")||q.contains("gemini")||q.contains("فيزا")||q.contains("مفتاح api"))return "تم حذف Gemini ومفتاح API من المساعد."
  if(q.contains("اعرض المسارات")||q.contains("قائمة المسارات")||q.contains("كل المسارات"))return if(ns.isEmpty())"لا توجد مسارات محفوظة." else "المسارات المحفوظة:\n"+ns.mapIndexed{i,n->(i+1).toString()+". "+n+" ("+(all.optJSONArray(n)?.length()?:0)+" خطوة)"}.joinToString("\n")
  val load=Regex("(?:حمّل|حمل|افتح)\\s+(?:المسار\\s+)?[«\"]?(.+?)[»\"]?$").find(q)
  if(load!=null){val wanted=load.groupValues[1].trim();val n=ns.firstOrNull{it.equals(wanted,true)||it.contains(wanted,true)}?:return "لم أجد هذا المسار. اكتب اعرض المسارات.";val a=all.optJSONArray(n)?:JSONArray();learning.edit().putString("steps",a.toString()).putInt("stepCount",a.length()).putString("activeSavedPath",n).apply();return "تم تحميل المسار "+n+" وعدد خطواته "+a.length()+"."}
  val delPath=Regex("(?:احذف|حذف)\\s+(?:المسار\\s+)?(.+)$").find(q)
  if(delPath!=null&&!q.contains("الخطوة")){val wanted=delPath.groupValues[1].trim();val n=ns.firstOrNull{it.equals(wanted,true)||it.contains(wanted,true)}?:return "لم أجد المسار المطلوب.";all.remove(n);library.edit().putString("paths",all.toString()).apply();if(learning.getString("activeSavedPath","")==n)learning.edit().remove("activeSavedPath").putString("steps","[]").putInt("stepCount",0).apply();return "تم حذف المسار "+n+"."}
  val rename=Regex("(?:أعد تسمية|اعد تسمية|غيّر اسم|غير اسم)\\s+(?:المسار\\s+)?(.+?)\\s+(?:إلى|الى)\\s+(.+)$").find(q)
  if(rename!=null){val old=ns.firstOrNull{it.equals(rename.groupValues[1].trim(),true)||it.contains(rename.groupValues[1].trim(),true)}?:return "لم أجد المسار القديم.";val new=rename.groupValues[2].trim().trim('«','»','"');if(new.isBlank()||all.has(new))return "الاسم الجديد فارغ أو مستخدم.";val data=all.optJSONArray(old)?:JSONArray();all.remove(old);all.put(new,data);library.edit().putString("paths",all.toString()).apply();if(learning.getString("activeSavedPath","")==old)learning.edit().putString("activeSavedPath",new).apply();return "تمت إعادة تسمية المسار إلى "+new+"."}
  if(q=="اعرض سجل تغيرات الصفحات"||q=="سجل تغيرات الصفحات"||q=="اعرض سجل الصفحات"){
   val pending=try{JSONObject(learning.getString("lastSuccessfulRouteScreenProfile",""))}catch(_:Exception){null}
   if(pending==null)return "لا يوجد سجل لمسار ناجح بعد. شغّل المسار بالكامل بنجاح أولاً."
   val transitions=pending.optJSONArray("transitions")?:JSONArray()
   val lines=ArrayList<String>()
   for(i in 0 until transitions.length()){
    val t=transitions.optJSONObject(i)?:continue
    val label=when(t.optString("changeType")){
     "page_changed"->"تغيرت الصفحة وعناصرها"
     "positions_only"->"الصفحة نفسها، لكن مواضع العناصر تغيرت"
     else->"لم يُرصد تغير واضح في الصفحة أو المواضع"
    }
    lines.add("الخطوة "+(t.optInt("stepIndex")+1)+": "+label+
     " | ظهر "+t.optInt("addedCount")+" | اختفى "+t.optInt("removedCount")+
     " | تحرك "+t.optInt("movedCount"))
    val details=t.optJSONArray("changeDetails")?:JSONArray()
    for(j in 0 until minOf(details.length(),5))lines.add("  - "+details.optString(j))
   }
   return if(lines.isEmpty())"سجل المسار موجود لكن لم تُسجل تغيرات قابلة للمقارنة." else "سجل تغيرات الصفحات قبل الحفظ:\\n"+lines.joinToString("\\n")
  }
  if(q=="احفظ هذه"||q=="احفظ هذه الحالة"||q=="احفظ شكل هذه الصفحات"){
   val pending=try{JSONObject(learning.getString("lastSuccessfulRouteScreenProfile",""))}catch(_:Exception){null}
   if(pending==null)return "لا يوجد مسار مكتمل بنجاح لحفظ صفحاته بعد. شغّل المسار حتى يكتمل كله دون تعثر، ثم اكتب: احفظ هذه."
   val route=pending.optString("routeName").ifBlank{learning.getString("activeSavedPath","").orEmpty()}
   if(route.isBlank())return "المسار غير محفوظ باسم. احفظ المسار أولاً باسم، ثم شغّله بنجاح واكتب: احفظ هذه."
   if(!learning.getBoolean("confirmSaveScreenProfile",false)){
    learning.edit().putBoolean("confirmSaveScreenProfile",true).apply()
    val transitions=pending.optJSONArray("transitions")?:JSONArray()
    val lines=ArrayList<String>()
    for(i in 0 until transitions.length()){
     val t=transitions.optJSONObject(i)?:continue
     val kind=when(t.optString("changeType")){
      "page_changed"->"تغيرت الصفحة بالكامل/محتواها"
      "positions_only"->"الصفحة لم تتغير؛ تغيرت أماكن العناصر فقط"
      else->"لم يظهر تغير واضح في عناصر الصفحة أو أماكنها"
     }
     lines.add("الخطوة "+(t.optInt("stepIndex")+1)+": "+kind+
      " (ظهر "+t.optInt("addedCount")+"، اختفى "+t.optInt("removedCount")+"، تحرك "+t.optInt("movedCount")+")")
     val details=t.optJSONArray("changeDetails")?:JSONArray()
     for(j in 0 until minOf(details.length(),4))lines.add("  - "+details.optString(j))
    }
    val report=if(lines.isEmpty())"لم تُسجل تفاصيل كافية للمقارنة." else lines.joinToString("\\n")
    return "مراجعة ما قبل الحفظ للمسار «"+route+"»:\\n"+report+"\\n\\nلو التقرير مناسب اكتب «احفظ هذه» مرة ثانية لتثبيت المرجع."
   }
   learning.edit().putBoolean("confirmSaveScreenProfile",false).apply()
   val profiles=try{JSONObject(library.getString("screenProfiles","{}"))}catch(_:Exception){JSONObject()}
   profiles.put(route,pending)
   library.edit().putString("screenProfiles",profiles.toString()).apply()
   learning.edit().putString("activeScreenProfilePath",route).apply()
   val transitions=pending.optJSONArray("transitions")?:JSONArray()
   var pages=0;var positions=0;var same=0
   for(i in 0 until transitions.length()){
    when(transitions.optJSONObject(i)?.optString("changeType")){
     "page_changed"->pages++
     "positions_only"->positions++
     else->same++
    }
   }
   return "تم حفظ مرجع المسار «"+route+"». تغير صفحة كاملة: "+pages+"، تغير مواضع فقط: "+positions+"، دون تغير واضح: "+same+". لعرض التفاصيل اكتب: اعرض سجل تغيرات الصفحات."
  }
  if(q.contains("احفظ المسار")){val a=steps();if(a.length()==0)return "لا توجد خطوات لحفظها.";val n=Regex("(?:باسم|اسمه)\\s+(.+)$").find(q)?.groupValues?.get(1)?.trim()?.trim('«','»','"')?:"مسار ClickNoor "+System.currentTimeMillis().toString().takeLast(4);if(all.has(n))return "يوجد مسار بهذا الاسم بالفعل.";all.put(n,a);library.edit().putString("paths",all.toString()).apply();learning.edit().putString("activeSavedPath",n).apply();return "تم حفظ المسار باسم "+n+"."}
  if(q.contains("ابدأ مسار جديد")||q.contains("ابدأ مسار")||q.contains("سجل مسار")){learning.edit().putString("steps","[]").putInt("stepCount",0).remove("activeSavedPath").putInt("replaceStepIndex",-1).putInt("insertStepIndex",-1).putBoolean("learning_active",true).putBoolean("path_capture_active",true).apply();sendAction(ClickAccessibilityService.AI_LEARNING_START);return "بدأ تسجيل مسار جديد. استخدم القائمة العائمة لتسجيل الخطوات."}
  if(q.contains("إيقاف مؤقت")||q.contains("وقف مؤقت")){sendAction(ClickAccessibilityService.AI_PAUSE);return "أُرسل طلب الإيقاف المؤقت بعد الخطوة الحالية."}
  if(q.contains("استكمل")||q.contains("استأنف")||q.contains("استكمال")){sendAction(ClickAccessibilityService.AI_RESUME);return "أُرسل طلب استكمال المسار. قد يطلب التطبيق تأكيد نتيجة آخر خطوة."}
  if(q=="أوقف"||q=="اوقف"||q.contains("إيقاف المسار")||q.contains("وقف المسار")||q=="stop"){sendAction(ClickAccessibilityService.STOP);return "أُرسل أمر إيقاف المسار."}
  if(q.contains("شغّل التسجيل")||q.contains("اعادة تشغيل التسجيل")){val ms=Regex("(\\d+)\\s*مللي").find(q)?.groupValues?.get(1)?.toLongOrNull()?:1000L;sendBroadcast(Intent(ClickAccessibilityService.REC_PLAY).setPackage(packageName).putExtra("delay",ms.coerceIn(250,60000)));return "أُرسل أمر إعادة تشغيل التسجيل."}
  if(q.contains("ابدأ التسجيل")||q.contains("سجل الشاشة")){sendAction(ClickAccessibilityService.REC_START);return "أُرسل أمر بدء تسجيل اللمسات."}
  if(q.contains("أوقف التسجيل")||q.contains("انه التسجيل")){sendAction(ClickAccessibilityService.REC_STOP);return "أُرسل أمر إنهاء التسجيل."}
  if(q.contains("شغّل")||q.contains("شغل")||q.contains("تشغيل المسار")){val n=Regex("(?:من|ابتداء من)\\s+الخطوة\\s+(\\d+)").find(q)?.groupValues?.get(1)?.toIntOrNull()?:1;return runPlan(n-1)}
  if(q.contains("عدد الخطوات")||q.contains("كم خطوة")||q.contains("كام خطوة"))return "المسار الحالي يحتوي على "+steps().length()+" خطوة."
  val del=Regex("(?:احذف|حذف|امسح)\\s+(?:الخطوة\\s*)?(\\d+)").find(q)
  if(del!=null){val n=del.groupValues[1].toIntOrNull()?:return "رقم الخطوة غير صحيح.";val a=steps();if(n !in 1..a.length())return "لا توجد خطوة رقم "+n+".";val b=JSONArray();for(i in 0 until a.length())if(i!=n-1)b.put(a.get(i));saveSteps(b);return "حُذفت الخطوة "+n+". العدد الآن "+b.length()+"."}
  val wait=Regex("(?:بطّئ|بطئ|زود الانتظار|انتظر)\\s*(?:في\\s*)?الخطوة\\s*(\\d+).*?(\\d+)\\s*(?:ثانية|ثواني|ثانيه)").find(q)
  if(wait!=null){val n=wait.groupValues[1].toIntOrNull()?:return "رقم الخطوة غير صحيح.";val sec=wait.groupValues[2].toIntOrNull()?.coerceIn(0,120)?:return "مدة الانتظار غير صحيحة.";val a=steps();if(n !in 1..a.length())return "لا توجد خطوة رقم "+n+".";val o=a.getJSONObject(n-1);o.put("preDelayMs",sec*1000L);a.put(n-1,o);saveSteps(a);return "تم ضبط الانتظار قبل الخطوة "+n+" إلى "+sec+" ثانية."}
  val skip=Regex("(?:أضف|اضف)\\s+تخطي\\s+من\\s+الخطوة\\s+(\\d+)\\s+عدد\\s+(\\d+)").find(q)
  if(skip!=null){val start=skip.groupValues[1].toIntOrNull()?:1;val count=skip.groupValues[2].toIntOrNull()?.coerceIn(1,100)?:1;return addStep(JSONObject().put("type","skip_range").put("skipStartStep",start).put("skipCount",count).put("text","تخطي من الخطوة "+start+" عدد "+count+" خطوة").put("monitor",false).put("recordedAt",System.currentTimeMillis()))}
  val pasteAt=raw.indexOf("لصق")
  if((q.contains("أضف خطوة لصق")||q.contains("اضف خطوة لصق"))&&pasteAt>=0){val value=raw.substring(pasteAt+4).trim();if(value.isBlank())return "اكتب النص بعد عبارة خطوة لصق.";return addStep(JSONObject().put("type","paste").put("content",value).put("savedPhrase",value).put("text","لصق نص محفوظ").put("monitor",learning.getBoolean("monitorNextStep",true)).put("recordedAt",System.currentTimeMillis()))}
  val rep=Regex("(?:كرر|كرّر|عدد التكرارات)\\s*(\\d+)").find(q)
  if(rep!=null){val n=rep.groupValues[1].toIntOrNull()?.coerceIn(1,100000)?:1;learning.edit().putInt("repeatCount",n).apply();return "تم ضبط التكرار إلى "+n+" مرة."}
  if(q.contains("الرصد")&&(q.contains("شغل")||q.contains("فعّل")||q.contains("أوقف")||q.contains("ايقاف"))){val on=!(q.contains("أوقف")||q.contains("ايقاف"));learning.edit().putBoolean("monitorNextStep",on).apply();return if(on)"تم تشغيل الرصد." else "تم إيقاف الرصد."}
  val disableStepMonitor=Regex("(?:امنع|أوقف|اوقف|عطّل|عطل)\\s+الرصد\\s+عن\\s+(?:هذه\\s+)?الخطوة\\s*(\\d+)").find(q)
  if(disableStepMonitor!=null){
   val n=disableStepMonitor.groupValues[1].toIntOrNull()?:return "رقم الخطوة غير صحيح."
   val a=steps()
   if(n !in 1..a.length())return "لا توجد خطوة رقم "+n+"."
   val step=a.optJSONObject(n-1)?:return "تعذر قراءة الخطوة "+n+"."
   step.put("monitor",false).put("monitorDisabledByAssistant",true)
   saveSteps(a)
   return "تم منع الرصد عن الخطوة "+n+". عند تشغيلها سيحاول التطبيق النقر فورًا دون انتظار ظهور الاسم؛ وإذا كانت لها إحداثيات محفوظة فسيستخدمها مباشرة حتى لو كان اسم الهدف مكتوبًا."
  }
  val speed=Regex("(?:سرعة|الفاصل).*?(\\d+)").find(q)
  if(speed!=null){val ms=speed.groupValues[1].toLongOrNull()?.coerceIn(180,1800)?:return "قيمة السرعة غير صحيحة.";learning.edit().putLong("adaptiveDelayMs",ms).apply();return "تم ضبط الفاصل التكيفي إلى "+ms+" مللي ثانية."}
  if(q.contains("نقرة")||q.contains("اضغط على")||q.contains("سحب")||q.contains("اسحب")){val long=q.contains("مطول")||q.contains("مطوّل");val swipe=q.contains("سحب")||q.contains("اسحب");learning.edit().putInt("replaceStepIndex",-1).putInt("insertStepIndex",-1).putString("replaceSavedPath","").putBoolean("pendingReplacement",swipe).putBoolean("pendingManualSwipe",swipe).putString("pendingReplacementGesture",if(swipe)"swipe" else "tap").apply();sendBroadcast(Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName).putExtra("prompt",if(swipe)"اسحب لتسجيل الخطوة" else if(long)"اضغط مطولًا لتسجيل الخطوة" else "المس لتحديد موضع النقرة").putExtra("longPress",long).putExtra("replacement",swipe));return if(swipe)"حدد مسار السحب على الشاشة." else if(long)"اضغط مطولًا على الموضع المطلوب." else "المس موضع النقرة المطلوب."}
  return "لم أتعرف على الأمر، لذلك لم أنفذه. اكتب «كل الأوامر» لعرض الصيغ المدعومة. بعض الوظائف المتقدمة مثل الاستيراد والتصدير وتعديل خصائص كل نوع خطوة ما زالت تحتاج واجهتها الأصلية."
 }
 private fun help()="الأوامر المدعومة حاليًا:\n• اعرض المسارات / حمّل مسار الاسم / احذف المسار الاسم / أعد تسمية المسار القديم إلى الجديد.\n• احفظ المسار الحالي باسم الاسم.\n• ابدأ مسار جديد / أضف نقرة / أضف ضغطة مطولة / أضف سحب.\n• أضف خطوة لصق النص / أضف تخطي من الخطوة 3 عدد 2.\n• احذف الخطوة 3 / بطّئ الخطوة 3 لمدة 5 ثوانٍ / عدد الخطوات.\n• شغّل المسار / شغّل من الخطوة 3 / إيقاف مؤقت / استكمل / أوقف.\n• كرر 5 / سرعة 500 / شغل الرصد / أوقف الرصد.\n• ابدأ التسجيل / أوقف التسجيل / شغّل التسجيل.\n\nالأوامر غير المذكورة لم يتم توصيلها للمحادثة بعد. هذا مساعد أوامر محلي وليس نموذج محادثة عام."

 private fun runQuickCommand(q:String){
  val answer=command(q)
  addMessage(q,true);save(q,true);addMessage(answer,false);save(answer,false)
 }
 private fun askQuickCommand(title:String,hint:String,build:(String)->String){
  val field=EditText(this).apply{this.hint=hint;setTextColor(Color.WHITE);setHintTextColor(0xff9aa8c8.toInt())}
  AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("إلغاء",null)
   .setPositiveButton("تنفيذ"){_,_->val value=field.text.toString().trim();if(value.isNotBlank())runQuickCommand(build(value))}
   .show()
 }
 private fun showCommandButtons(){
  val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(10),dp(8),dp(10),dp(8));setBackgroundColor(0xff101b30.toInt())}
  val scroll=ScrollView(this).apply{addView(panel)}
  fun section(name:String){
   panel.addView(TextView(this).apply{text=name;textSize=14f;setTextColor(0xff79d8d0.toInt());setPadding(0,dp(9),0,dp(4));typeface=android.graphics.Typeface.DEFAULT_BOLD})
  }
  fun button(label:String,action:()->Unit){
   panel.addView(styledButton(label, action),
    LinearLayout.LayoutParams(-1,dp(46)).apply{bottomMargin=dp(4)})
  }
  section("المسارات")
  button("عرض المسارات المحفوظة"){runQuickCommand("اعرض المسارات")}
  button("تحميل مسار"){askQuickCommand("تحميل مسار","اكتب اسم المسار"){ "حمّل المسار $it" }}
  button("حفظ المسار الحالي"){askQuickCommand("حفظ المسار باسم","اسم المسار"){ "احفظ المسار الحالي باسم $it" }}
  button("حذف مسار"){askQuickCommand("حذف مسار","اسم المسار"){ "احذف المسار $it" }}
  button("إعادة تسمية مسار"){askQuickCommand("إعادة تسمية","الاسم القديم إلى الاسم الجديد"){ "أعد تسمية المسار $it" }}
  button("بدء مسار جديد"){runQuickCommand("ابدأ مسار جديد")}
  section("إضافة وتعديل الخطوات")
  button("إضافة نقرة"){runQuickCommand("أضف نقرة")}
  button("إضافة ضغطة مطولة"){runQuickCommand("أضف ضغطة مطولة")}
  button("إضافة سحب"){runQuickCommand("أضف سحب")}
  button("إضافة خطوة لصق"){askQuickCommand("نص الخطوة","اكتب النص المراد لصقه"){ "أضف خطوة لصق $it" }}
  button("إضافة تخطي داخل المسار"){askQuickCommand("التخطي: البداية والعدد","مثال: 3 2"){v->val p=v.split(Regex("\\s+"));if(p.size<2)"أضف تخطي من الخطوة 3 عدد 2" else "أضف تخطي من الخطوة ${p[0]} عدد ${p[1]}"}}
  button("حذف خطوة"){askQuickCommand("حذف خطوة","رقم الخطوة"){ "احذف الخطوة $it" }}
  button("ضبط انتظار قبل خطوة"){askQuickCommand("الانتظار قبل خطوة","رقم الخطوة ثم عدد الثواني، مثال: 3 5"){v->val p=v.split(Regex("\\s+"));if(p.size<2)"بطّئ الخطوة 3 لمدة 5 ثوانٍ" else "بطّئ الخطوة ${p[0]} لمدة ${p[1]} ثانية"}}
  button("منع الرصد عن خطوة"){askQuickCommand("منع الرصد عن خطوة","رقم الخطوة، مثال: 3"){ "امنع الرصد عن الخطوة $it" }}
  button("عدد الخطوات"){runQuickCommand("عدد الخطوات")}
  section("التشغيل والتحكم")
  button("تشغيل المسار بالكامل"){runQuickCommand("شغّل المسار")}
  button("تشغيل من خطوة محددة"){askQuickCommand("تشغيل من الخطوة","رقم الخطوة"){ "شغّل من الخطوة $it" }}
  button("إيقاف مؤقت"){runQuickCommand("إيقاف مؤقت")}
  button("استكمال المسار"){runQuickCommand("استكمل المسار")}
  button("إيقاف المسار"){runQuickCommand("أوقف")}
  button("ضبط عدد التكرارات"){askQuickCommand("عدد التكرارات","اكتب عدد المرات"){ "كرر $it" }}
  button("ضبط سرعة التنفيذ"){askQuickCommand("الفاصل بالمللي ثانية","مثال: 500"){ "سرعة $it" }}
  button("تشغيل الرصد"){runQuickCommand("شغل الرصد")}
  button("إيقاف الرصد"){runQuickCommand("أوقف الرصد")}
  section("تسجيل اللمسات")
  button("بدء التسجيل"){runQuickCommand("ابدأ التسجيل")}
  button("إيقاف التسجيل"){runQuickCommand("أوقف التسجيل")}
  button("تشغيل التسجيل المحفوظ"){runQuickCommand("شغّل التسجيل")}
  AlertDialog.Builder(this).setTitle("أوامر المساعد الذكي").setView(scroll)
   .setNegativeButton("إغلاق",null).show()
 }
 private fun showHelp(){AlertDialog.Builder(this).setTitle("أوامر مساعد ClickNoor").setMessage(help()).setPositiveButton("حسنًا",null).show()}
}
