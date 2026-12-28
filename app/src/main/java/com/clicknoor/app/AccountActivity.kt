package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.BitmapFactory
import android.widget.ImageView
import java.io.IOException
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class AccountActivity : Activity() {
 private val prefs by lazy { getSharedPreferences("clicknoor_account", MODE_PRIVATE) }
 private val http=OkHttpClient()
 private val token get()=prefs.getString("token","").orEmpty()
 private val api="https://clicknoor-accounts.bdw423058.workers.dev"
 private val bg=Color.rgb(8,13,30); private val panel=Color.rgb(24,35,62)
 private val accent=Color.rgb(92,76,220); private val cyan=Color.rgb(24,153,190)
 private val white=Color.WHITE; private val muted=Color.rgb(170,184,210)
 private var proofUri:Uri?=null
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);render()}
 override fun onResume(){super.onResume();if(token.isNotBlank())profile()}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun dateOnly(raw:String):String{if(raw.isBlank())return "غير متاح";val p=raw.take(10).split("-");return if(p.size==3)"${p[2]}/${p[1]}/${p[0]}" else raw.take(10)}
 private fun label(s:String,n:Float=14f,c:Int=white)=TextView(this).apply{text=s;textSize=n;setTextColor(c);gravity=Gravity.CENTER_VERTICAL}
 private fun input(h:String,secret:Boolean=false)=EditText(this).apply{hint=h;setHintTextColor(muted);setTextColor(white);textSize=14f;setPadding(dp(10),dp(7),dp(10),dp(7));setBackgroundColor(panel);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
 private fun btn(s:String,c:Int=accent,fn:()->Unit)=Button(this).apply{
  text=s;setTextColor(white);textSize=14f;isAllCaps=false;minHeight=dp(48);setPadding(dp(14),dp(8),dp(14),dp(8))
  background=android.graphics.drawable.GradientDrawable().apply{setColor(c);cornerRadius=dp(13).toFloat()}
  elevation=dp(2).toFloat();setOnClickListener{fn()}
 }
 private fun root()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(20));setBackgroundColor(bg);layoutDirection=View.LAYOUT_DIRECTION_RTL}
 private fun render(){
  val box=root()
  val pageHeader=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(16));background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(Color.rgb(48,56,132),Color.rgb(17,119,139))).apply{cornerRadius=dp(18).toFloat()}}
  pageHeader.addView(label("مركز حسابك",22f,white))
  pageHeader.addView(label("بياناتك الشخصية واشتراكاتك وطلبات الدفع في مكان واحد.",13f,Color.rgb(220,230,250)))
  box.addView(pageHeader)
  box.addView(label("إدارة الحساب والاشتراك",15f,cyan))
  val raw=prefs.getString("user","").orEmpty()
  // Once login or registration succeeds, keep the auth entry points hidden.
  // They reappear only after logout or when no valid local session is stored.
  if(token.isBlank() || raw.isBlank()){
   box.addView(btn("تسجيل الدخول"){auth(false)})
   box.addView(btn("إنشاء حساب",cyan){auth(true)})
  }
  if(raw.isNotBlank())try{
   val u=JSONObject(raw)
   val profileCard=LinearLayout(this).apply{
    orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(14),dp(16),dp(14))
    background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(49,65,130),Color.rgb(18,105,125))).apply{cornerRadius=dp(18).toFloat()}
   }
   val profileHead=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
   val profileText=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutParams=LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f)}
   profileText.addView(label("حسابك الشخصي",12f,Color.rgb(195,220,255)))
   profileText.addView(label(u.optString("display_name"),20f,white))
   profileText.addView(label("معرّف العميل: "+u.optString("id"),13f,Color.rgb(220,235,255)))
   profileHead.addView(profileText)
   profileHead.addView(btn("تعديل الاسم",Color.rgb(30,145,160)){editDisplayName(u.optString("display_name"))},LinearLayout.LayoutParams(dp(112),dp(44)))
   profileCard.addView(profileHead)
   profileCard.addView(label(u.optString("email"),12f,Color.rgb(205,220,240)))
   box.addView(profileCard)
   val active=prefs.getString("subscription","").orEmpty()
   if(active.isNotBlank())try{val sub=JSONObject(active);val expiry=sub.optString("expires_at");if(expiry.isNotBlank()){
    val statusCard=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));background=android.graphics.drawable.GradientDrawable().apply{setColor(Color.rgb(18,67,62));cornerRadius=dp(16).toFloat()}}
    statusCard.addView(label("تم تفعيل اشتراكك بنجاح",17f,Color.rgb(130,255,205)))
    if(sub.optInt("approved_months",0)>0)statusCard.addView(label("مدة اشتراكك: "+sub.optInt("approved_months")+" شهر",15f,white))
    statusCard.addView(label("تاريخ انتهاء الاشتراك: "+dateOnly(expiry),14f,white))
    box.addView(statusCard)
   }}catch(_:Exception){}
   box.addView(btn("الاشتراك وطلب الدفع"){payment()})
   box.addView(btn("متابعة طلبات الاشتراك",panel){myRequests()})
   box.addView(btn("تحديث الحساب",panel){profile()})
   if(u.optString("role")=="owner")box.addView(btn("مركز تحكم المالك",cyan){admin()})
   box.addView(btn("تسجيل الخروج",Color.rgb(130,55,75)){prefs.edit().clear().apply();render()})
  }catch(_:Exception){}
  setContentView(ScrollView(this).apply{addView(box)})
 }
 private fun auth(register:Boolean){
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(8),dp(14),0);setBackgroundColor(panel)}
  val name=input("الاسم").apply{if(!register)visibility=View.GONE};val email=input("البريد الإلكتروني");val pass=input("كلمة المرور",true)
  box.addView(name);box.addView(email);box.addView(pass)
  val d=AlertDialog.Builder(this).setTitle(if(register)"إنشاء حساب" else "تسجيل الدخول").setView(box).setPositiveButton(if(register)"إنشاء" else "دخول",null).setNegativeButton("إلغاء",null).create()
  d.setOnShowListener{d.getButton(-1).setOnClickListener{
   val body=JSONObject().put("email",email.text.toString().trim()).put("password",pass.text.toString());if(register)body.put("name",name.text.toString().trim())
   apiCall(if(register)"/v1/register" else "/v1/login","POST",body){r->if(r!=null){val newToken=r.optString("token");val user=r.optJSONObject("user");if(newToken.isBlank()||user==null){toast("استجابة تسجيل الدخول غير مكتملة");return@apiCall};prefs.edit().putString("token",newToken).putString("user",user.toString()).putString("subscription",r.optJSONObject("subscription")?.toString() ?: "").apply();d.dismiss();startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK));finish()}}
  }};d.show()
 }
 private fun myRequests(){
  apiCall("/v1/subscription-requests","GET",null){r->
   if(r==null)return@apiCall
   val arr=r.optJSONArray("requests")?:JSONArray()
   if(arr.length()==0){toast("لا توجد طلبات اشتراك مسجلة");return@apiCall}
   val lines=(0 until arr.length()).map{i->
    val x=arr.getJSONObject(i)
    val status=when(x.optString("status")){"pending"->"قيد مراجعة الإدارة — لا يوجد حد زمني";"approved"->"تم الاشتراك لمدة "+x.optInt("approved_months",0)+" شهر • تاريخ الانتهاء: "+dateOnly(x.optString("expires_at"));"rejected"->"مرفوض";else->x.optString("status")}
    (if(x.optString("plan")=="yearly")"اشتراك سنوي" else "اشتراك شهري")+" • المبلغ: "+String.format(java.util.Locale.US,"%.2f",x.optLong("amount_minor",0L)/100.0)+" جنيه • "+status+(if(x.optInt("approved_months",0)>0)" • المدة: "+x.optInt("approved_months")+" شهر" else "")
   }
   AlertDialog.Builder(this).setTitle("طلبات اشتراكي").setItems(lines.toTypedArray(),null).setPositiveButton("تحديث"){_,_->myRequests()}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun editDisplayName(current:String){
  val field=input("الاسم الظاهر").apply{setText(current);filters=arrayOf(android.text.InputFilter.LengthFilter(80))}
  val wrap=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),0);setBackgroundColor(panel);addView(label("اكتب الاسم الذي تريد ظهوره في بطاقة حسابك.",13f,muted));addView(field)}
  val dialog=AlertDialog.Builder(this).setTitle("تعديل الاسم").setView(wrap).setPositiveButton("حفظ",null).setNegativeButton("إلغاء",null).create()
  dialog.setOnShowListener{dialog.getButton(-1).setOnClickListener{
   val name=field.text.toString().trim()
   if(name.length !in 2..80){toast("الاسم يجب أن يكون من حرفين إلى 80 حرفًا");return@setOnClickListener}
   apiCall("/v1/profile","PUT",JSONObject().put("display_name",name)){r->if(r!=null){
    val updated=r.optJSONObject("user")
    if(updated!=null)prefs.edit().putString("user",updated.toString()).apply()
    dialog.dismiss();render();toast("تم تحديث اسم الحساب")
   }}
  }};dialog.show()
 }
 private fun registerCurrentBuild(){
  apiCall("/v1/builds/register","POST",JSONObject().put("buildId",BuildConfig.ADMIN_BUILD_ID).put("versionCode",BuildConfig.VERSION_CODE).put("versionName",BuildConfig.VERSION_NAME)){ }
 }
 private fun profile(){apiCall("/v1/me","GET",null){r->if(r!=null){prefs.edit().putString("user",r.optJSONObject("user")?.toString()).putString("subscription",r.optJSONObject("subscription")?.toString() ?: "").apply();registerCurrentBuild();render()}}}
 private fun monthlyCardState(monthly:Button,yearly:Button,isMonthly:Boolean){monthly.setBackgroundColor(if(isMonthly)accent else panel);yearly.setBackgroundColor(if(isMonthly)panel else accent)}
 private fun payment(){
  apiCall("/v1/config","GET",null){cfg->if(cfg==null)return@apiCall
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),0);setBackgroundColor(panel)}
   box.addView(label("رقم الاستقبال: "+cfg.optString("walletNumber","لم يضفه المالك بعد"),16f,cyan))
   box.addView(label("الشبكة: "+cfg.optString("walletNetwork","كل المحافظ المتاحة"),13f,muted))
   box.addView(label("اختر نوع الاشتراك:",14f,cyan))
   var selectedPlan="monthly"
   val monthlyPrice=cfg.optString("monthlyPrice").toDoubleOrNull()?:0.0
   val yearlyPrice=cfg.optString("yearlyPrice").toDoubleOrNull()?:0.0
   val planInfo=label("الاشتراك الشهري: "+String.format(java.util.Locale.US,"%.2f",monthlyPrice)+" جنيه",13f,white)
   val plans=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER;weightSum=2f}
   lateinit var monthlyCard:Button
   lateinit var yearlyCard:Button
   monthlyCard=btn("الاشتراك الشهري\nانقر هنا",accent){selectedPlan="monthly";planInfo.text="الاشتراك الشهري: "+String.format(java.util.Locale.US,"%.2f",monthlyPrice)+" جنيه";monthlyCardState(monthlyCard,yearlyCard,true)}
   yearlyCard=btn("الاشتراك السنوي\nانقر هنا",panel){selectedPlan="yearly";planInfo.text="الاشتراك السنوي: "+String.format(java.util.Locale.US,"%.2f",yearlyPrice)+" جنيه";monthlyCardState(monthlyCard,yearlyCard,false)}
   plans.addView(monthlyCard,LinearLayout.LayoutParams(0,dp(58),1f).apply{marginEnd=dp(5)})
   plans.addView(yearlyCard,LinearLayout.LayoutParams(0,dp(58),1f).apply{marginStart=dp(5)})
   box.addView(plans);box.addView(planInfo)
   box.addView(label("يمكن التحويل من فودافون كاش أو أورنج كاش أو اتصالات كاش أو WE Pay، وفق دعم التحويل بين المحافظ لدى جهة الاستقبال.",12f,muted))
   box.addView(label("لأي مشكلة في التحويل أو الاشتراك، تواصل مع الدعم.",12f,muted))
   box.addView(label("أدخل قيمة المبلغ الذي حوّلته؛ مدة الاشتراك يحددها المدير بعد مراجعة الطلب.",13f,muted))
   val amount=input("قيمة الدفع بالجنيه المصري").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL}
   val sender=input("اسم صاحب التحويل");val phone=input("رقم المحفظة المُحوِّل منها").apply{inputType=android.text.InputType.TYPE_CLASS_PHONE}
   box.addView(amount);box.addView(sender);box.addView(phone);box.addView(btn("اختيار صورة إثبات الدفع",cyan){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*"},8101)})
   val telegram=cfg.optString("telegramUrl","");if(telegram.isNotBlank())box.addView(btn("تواصل مع الدعم",panel){startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(telegram)))})
   val d=AlertDialog.Builder(this).setTitle("طلب اشتراك").setView(box).setPositiveButton("إرسال",null).setNegativeButton("إغلاق",null).create()
   d.setOnShowListener{d.getButton(-1).setOnClickListener{
    val paid=amount.text.toString().trim().toDoubleOrNull();if(paid==null||paid<=0.0||paid>10000000.0){toast("أدخل قيمة دفع صحيحة");return@setOnClickListener}
    val required=if(selectedPlan=="monthly")monthlyPrice else yearlyPrice
    if(required<=0.0){toast("سعر هذا الاشتراك غير محدد حاليًا؛ تواصل مع الإدارة");return@setOnClickListener}
    if(paid+0.0001<required){toast("تعذر قبول المبلغ؛ المبلغ قليل. قيمة الاشتراك المطلوب "+String.format(java.util.Locale.US,"%.2f",required)+" جنيه");return@setOnClickListener}
    val uri=proofUri;if(uri==null){toast("اختر صورة إثبات الدفع");return@setOnClickListener}
    upload(uri){key->if(key.isNullOrBlank())return@upload
     val body=JSONObject().put("amount",paid).put("plan",selectedPlan).put("senderName",sender.text.toString()).put("senderWallet",phone.text.toString()).put("proofKey",key)
     apiCall("/v1/subscription-requests","POST",body){r->if(r!=null){proofUri=null;d.dismiss();val months=r.optInt("equivalentMonths",0);toast(if(months>0)"تم استلام طلبك؛ المبلغ يعادل "+months+" شهرًا، والمدة النهائية بعد موافقة الإدارة." else "تم استلام طلبك للمراجعة؛ المدة النهائية بعد موافقة الإدارة.")}}
    }
   }};d.show()
  }
 }
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==8101&&resultCode==RESULT_OK){proofUri=data?.data;toast("تم اختيار صورة الإثبات")}}
 private fun upload(uri:Uri,done:(String?)->Unit){

  Thread{try{
   val bytes=contentResolver.openInputStream(uri)?.use{it.readBytes()}?:throw IOException()
   val mime=contentResolver.getType(uri)?:"image/jpeg"
   val req=Request.Builder().url(api+"/v1/payment-proof").header("Authorization","Bearer "+token).post(bytes.toRequestBody(mime.toMediaType())).build()
   http.newCall(req).execute().use{res->val j=JSONObject(res.body?.string().orEmpty());runOnUiThread{if(res.isSuccessful)done(j.optString("proofKey"))else{toast(j.optString("error","فشل رفع الصورة"));done(null)}}}
  }catch(_:Exception){runOnUiThread{toast("تعذر رفع إثبات الدفع");done(null)}}}.start()
 }
 private fun admin(){
  apiCall("/v1/config","GET",null){cfg->if(cfg==null)return@apiCall
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),0);setBackgroundColor(panel)}
   val wallet=input("رقم محفظة الاستقبال").apply{setText(cfg.optString("walletNumber"))}
   val network=input("الشبكة أو اكتب كل المحافظ").apply{setText(cfg.optString("walletNetwork"))}
   val telegram=input("رابط تيليجرام للدعم").apply{setText(cfg.optString("telegramUrl"))}
   val monthlyPrice=input("سعر الاشتراك الشهري بالجنيه").apply{setText(cfg.optString("monthlyPrice"));inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL}
   val yearlyPrice=input("سعر الاشتراك السنوي بالجنيه").apply{setText(cfg.optString("yearlyPrice"));inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL}
   box.addView(label("الأسعار التي ستظهر في البطاقة العائمة لغير المشتركين:",13f,cyan))
   box.addView(monthlyPrice)
   box.addView(yearlyPrice)
   box.addView(label("مدة الاشتراك الفعلية يحددها المالك عند مراجعة طلب الدفع.",13f,muted))
   val emergencyStatus=label(if(cfg.optBoolean("globalStop",false)) "حالة النظام: متوقف طارئًا على جميع الأجهزة" else "حالة النظام: يعمل بصورة طبيعية",13f,if(cfg.optBoolean("globalStop",false)) Color.rgb(255,105,105) else Color.rgb(90,220,170))
   box.addView(emergencyStatus)
   lateinit var emergencyButton: Button
   emergencyButton=btn(if(cfg.optBoolean("globalStop",false)) "إعادة تشغيل ClickNoor للجميع" else "إيقاف طوارئ لجميع الأجهزة",if(cfg.optBoolean("globalStop",false)) Color.rgb(20,145,105) else Color.rgb(175,45,65)) {
    val currentlyStopped=cfg.optBoolean("globalStop",false)
    val nextStopped=!currentlyStopped
    AlertDialog.Builder(this).setTitle(if(nextStopped) "تأكيد الإيقاف الطارئ" else "تأكيد إعادة التشغيل")
     .setMessage(if(nextStopped) "سيتم إيقاف المسارات والنقر التلقائي على جميع الأجهزة المتصلة، وإزالة حاجز اللمس. لن يتمكن المستخدمون من بدء التشغيل حتى تعيد تفعيل التطبيق." else "سيُسمح للتطبيق بالعمل مجددًا على الأجهزة بعد وصول تحديث الحالة من الخادم.")
     .setNegativeButton("إلغاء",null).setPositiveButton(if(nextStopped) "إيقاف الجميع الآن" else "إعادة التشغيل") { _,_->
      apiCall("/v1/admin/kill-switch","POST",JSONObject().put("stopped",nextStopped)){result->if(result!=null){cfg.put("globalStop",nextStopped);emergencyStatus.text=if(nextStopped) "حالة النظام: متوقف طارئًا على جميع الأجهزة" else "حالة النظام: يعمل بصورة طبيعية";emergencyStatus.setTextColor(if(nextStopped) Color.rgb(255,105,105) else Color.rgb(90,220,170));emergencyButton.text=if(nextStopped) "إعادة تشغيل ClickNoor للجميع" else "إيقاف طوارئ لجميع الأجهزة";emergencyButton.setBackgroundColor(if(nextStopped) Color.rgb(20,145,105) else Color.rgb(175,45,65));toast(if(nextStopped) "تم إرسال أمر الإيقاف الطارئ لجميع الأجهزة المتصلة" else "تمت إعادة تشغيل الخدمة لجميع الأجهزة")}}
     }.show()
   }
   box.addView(emergencyButton)
   box.addView(btn("رسائل وتنبيهات كل إصدار",Color.rgb(125,78,190)){buildMessages()})
   box.addView(btn("سجل إصدارات APK",cyan){
    apiCall("/v1/admin/builds","GET",null){r->if(r!=null){
     val arr=r.optJSONArray("builds")?:JSONArray()
     val rows=(0 until arr.length()).map{i->val x=arr.getJSONObject(i);x.optString("build_id")+" • Android "+x.optInt("version_code")+" • "+x.optString("created_at")}
     AlertDialog.Builder(this).setTitle("إصدارات APK المسجلة").setItems(rows.toTypedArray(),null).setPositiveButton("إغلاق",null).show()
    }}
   })
   listOf(wallet,network,telegram).forEach{box.addView(it)}
   AlertDialog.Builder(this).setTitle("إعدادات المالك").setView(box)
    .setPositiveButton("حفظ"){_,_->
     val m=monthlyPrice.text.toString().trim().toDoubleOrNull()
     val y=yearlyPrice.text.toString().trim().toDoubleOrNull()
     if(m==null||y==null||m<0||y<0){toast("أدخل سعرًا صحيحًا للاشتراك الشهري والسنوي");return@setPositiveButton}
     apiCall("/v1/admin/settings","PUT",JSONObject()
      .put("walletNumber",wallet.text.toString())
      .put("walletNetwork",network.text.toString())
      .put("telegramUrl",telegram.text.toString())
      .put("monthlyPrice",monthlyPrice.text.toString().trim())
      .put("yearlyPrice",yearlyPrice.text.toString().trim())){if(it!=null)toast("تم حفظ الإعدادات والأسعار")}
    }
    .setNeutralButton("طلبات الدفع"){_,_->requests()}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun requests(){
  apiCall("/v1/admin/requests","GET",null){r->if(r==null)return@apiCall
   val arr=r.optJSONArray("requests")?:JSONArray();if(arr.length()==0){toast("لا توجد طلبات معلقة");return@apiCall}
   val labels=(0 until arr.length()).map{i->val x=arr.getJSONObject(i);x.optString("display_name")+" • "+x.optString("sender_wallet")+" • "+String.format(java.util.Locale.US,"%.2f",x.optLong("amount_minor",0L)/100.0)+" جنيه"}
   AlertDialog.Builder(this).setTitle("طلبات الدفع").setItems(labels.toTypedArray()){_,i->review(arr.getJSONObject(i))}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun showProof(key:String){
  if(key.isBlank())return
  Thread{try{
   val req=Request.Builder().url(api+"/v1/admin/proofs/"+Uri.encode(key)).header("Authorization","Bearer "+token).get().build()
   http.newCall(req).execute().use{res->
    val bytes=res.body?.bytes()
    runOnUiThread{
     if(res.isSuccessful&&bytes!=null){
      val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
      if(bitmap!=null){
       val image=ImageView(this).apply{setImageBitmap(bitmap);adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER}
       AlertDialog.Builder(this).setTitle("إثبات التحويل").setView(ScrollView(this).apply{addView(image)}).setPositiveButton("إغلاق",null).show()
      }else toast("تعذر قراءة صورة الإثبات")
     }else toast("تعذر تحميل صورة الإثبات")
    }
   }
  }catch(_:Exception){runOnUiThread{toast("تعذر تحميل صورة الإثبات")}}}.start()
 }
 private fun review(x:JSONObject){
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),0);setBackgroundColor(panel)}
  box.addView(label("المستخدم: "+x.optString("display_name")))
  box.addView(label("البريد: "+x.optString("email"),12f,muted))
  box.addView(label("رقم المحفظة المحوِّلة: "+x.optString("sender_wallet"),14f,cyan))
  box.addView(label("صاحب التحويل: "+x.optString("sender_name")))
  box.addView(label("نوع الطلب: "+(if(x.optString("plan")=="yearly")"اشتراك سنوي" else "اشتراك شهري"),14f,cyan))
  box.addView(label("قيمة التحويل: "+String.format(java.util.Locale.US,"%.2f",x.optLong("amount_minor",0L)/100.0)+" جنيه مصري",17f,cyan))
  box.addView(label("رقم الطلب: "+x.optString("id"),11f,muted))
  box.addView(btn("عرض صورة إثبات الدفع",cyan){showProof(x.optString("proof_key"))})
  box.addView(label("حدد مدة اشتراك هذا العميل قبل الموافقة.",13f,muted))
  val months=input("مدة الاشتراك لهذا العميل بالأشهر").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER};box.addView(months)
  val d=AlertDialog.Builder(this).setTitle("مراجعة الدفع").setView(box).setPositiveButton("موافقة",null).setNeutralButton("رفض",null).setNegativeButton("إغلاق",null).create()
  d.setOnShowListener{
   d.getButton(-1).setOnClickListener{val duration=months.text.toString().toIntOrNull();if(duration==null||duration !in 1..120){toast("اكتب مدة صحيحة من شهر إلى 120 شهرًا");return@setOnClickListener};apiCall("/v1/admin/requests/"+x.optString("id")+"/approve","POST",JSONObject().put("months",duration)){r->if(r!=null){d.dismiss();toast("تم تفعيل الاشتراك لمدة "+duration+" شهرًا");requests()}}}
   d.getButton(-3).setOnClickListener{apiCall("/v1/admin/requests/"+x.optString("id")+"/reject","POST",JSONObject()){r->if(r!=null){d.dismiss();toast("تم رفض الطلب");requests()}}}
  };d.show()
 }
 private fun apiCall(path:String,method:String,body:JSONObject?,done:(JSONObject?)->Unit){

  Thread{try{
   val b=Request.Builder().url(api+path);if(token.isNotBlank())b.header("Authorization","Bearer "+token)
   val data=body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
   when(method){"POST"->b.post(data?:ByteArray(0).toRequestBody(null));"PUT"->b.put(data?:ByteArray(0).toRequestBody(null));else->b.get()}
   http.newCall(b.build()).execute().use{res->val j=try{JSONObject(res.body?.string().orEmpty())}catch(_:Exception){JSONObject()}
    runOnUiThread{if(res.isSuccessful)done(j)else{toast(j.optString("error","تعذر الاتصال بالخدمة") + if(j.optString("requestId").isNotBlank()) " | كود المتابعة: " + j.optString("requestId") else "");done(null)}}
   }
  }catch(_:Exception){runOnUiThread{toast("تعذر الاتصال بالخدمة الخلفية");done(null)}}}.start()
 }
 private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
 private fun buildMessages(){
  apiCall("/v1/admin/build-messages","GET",null){r->if(r==null)return@apiCall
   val arr=r.optJSONArray("builds")?:JSONArray()
   if(arr.length()==0){toast("لا توجد بناءات مسجلة بعد");return@apiCall}
   val labels=(0 until arr.length()).map{i->val x=arr.getJSONObject(i);x.optString("build_id")+" • "+x.optString("version_name")+" • "+if(x.optInt("enabled")==1)"رسالة مفعلة" else "بدون رسالة"}
   AlertDialog.Builder(this).setTitle("اختر البناء لإدارة رسالته").setItems(labels.toTypedArray()){_,i->editBuildMessage(arr.getJSONObject(i))}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun editBuildMessage(x:JSONObject){
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),0);background=android.graphics.drawable.GradientDrawable().apply{setColor(panel);cornerRadius=dp(14).toFloat()}}
  box.addView(label("البناء الإداري: "+x.optString("build_id"),15f,cyan))
  val message=EditText(this).apply{hint="اكتب رسالة هذا البناء";setText(x.optString("message"));setTextColor(white);setHintTextColor(muted);minLines=3;gravity=Gravity.TOP;setBackgroundColor(bg)}
  box.addView(message)
  val link=input("رابط اختياري قابل للنقر").apply{setText(x.optString("link_url"));inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI}
  val start=input("بداية الظهور ISO مثل 2026-12-22T10:00:00Z").apply{setText(x.optString("starts_at"))}
  val end=input("نهاية الظهور ISO مثل 2026-12-31T23:59:00Z").apply{setText(x.optString("ends_at"))}
  val mode=Spinner(this).apply{adapter=ArrayAdapter(this@AccountActivity,android.R.layout.simple_spinner_dropdown_item,listOf("زر تخطي","إجباري بدون أي أزرار","زر إغلاق"));setSelection(when(x.optString("skip_mode","skip")){"mandatory"->1;"close"->2;else->0})}
  val frequency=Spinner(this).apply{adapter=ArrayAdapter(this@AccountActivity,android.R.layout.simple_spinner_dropdown_item,listOf("مرة واحدة","عند كل فتح"));setSelection(if(x.optString("frequency")=="every_open")1 else 0)}
  val enabled=CheckBox(this).apply{text="تفعيل الرسالة لهذا البناء";setTextColor(white);isChecked=x.optInt("enabled")==1}
  listOf(label("نص الرسالة"),message,label("الرابط"),link,label("بداية الظهور"),start,label("نهاية الظهور"),end,label("طريقة الإغلاق"),mode,label("تكرار الظهور"),frequency,enabled).forEach{box.addView(it)}
  AlertDialog.Builder(this).setTitle("إدارة رسالة البناء "+x.optString("build_id")).setView(ScrollView(this).apply{addView(box)}).setNegativeButton("إلغاء",null).setPositiveButton("حفظ"){_,_->
   val skip=when(mode.selectedItemPosition){1->"mandatory";2->"close";else->"skip"}
   val freq=if(frequency.selectedItemPosition==1)"every_open" else "once"
   apiCall("/v1/admin/build-messages","PUT",JSONObject().put("buildId",x.optString("build_id")).put("message",message.text.toString()).put("linkUrl",link.text.toString()).put("startsAt",start.text.toString()).put("endsAt",end.text.toString()).put("skipMode",skip).put("frequency",freq).put("enabled",enabled.isChecked)){if(it!=null)toast("تم حفظ رسالة البناء "+x.optString("build_id"))}
  }.show()
 }

}