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
 private val api get()=prefs.getString("api_url","https://clicknoor-accounts.bdw423058.workers.dev").orEmpty().trim().trimEnd('/')
 private val bg=Color.rgb(8,13,30); private val panel=Color.rgb(24,35,62)
 private val accent=Color.rgb(92,76,220); private val cyan=Color.rgb(24,153,190)
 private val white=Color.WHITE; private val muted=Color.rgb(170,184,210)
 private var proofUri:Uri?=null
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);render()}
 override fun onResume(){super.onResume();if(token.isNotBlank())profile()}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun label(s:String,n:Float=14f,c:Int=white)=TextView(this).apply{text=s;textSize=n;setTextColor(c);gravity=Gravity.CENTER_VERTICAL}
 private fun input(h:String,secret:Boolean=false)=EditText(this).apply{hint=h;setHintTextColor(muted);setTextColor(white);textSize=14f;setPadding(dp(10),dp(7),dp(10),dp(7));setBackgroundColor(panel);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
 private fun btn(s:String,c:Int=accent,fn:()->Unit)=Button(this).apply{text=s;setTextColor(white);setBackgroundColor(c);setOnClickListener{fn()}}
 private fun root()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(20));setBackgroundColor(bg);layoutDirection=View.LAYOUT_DIRECTION_RTL}
 private fun render(){
  val box=root()
  box.addView(label("حساب ClickNoor والاشتراكات",22f))
  box.addView(label("أنشئ حسابًا أو سجّل الدخول، ثم تابع طلبات الاشتراك.",13f,muted))
  box.addView(btn("تسجيل الدخول"){auth(false)})
  box.addView(btn("إنشاء حساب",cyan){auth(true)})
  box.addView(btn("إعداد رابط الخدمة الخلفية",panel){apiDialog()})
  box.addView(btn("تهيئة حساب المالك لأول مرة",panel){bootstrapOwner()})
  val raw=prefs.getString("user","").orEmpty()
  if(raw.isNotBlank())try{
   val u=JSONObject(raw)
   box.addView(label("مرحبًا "+u.optString("display_name")+" • رقم المستخدم "+u.optString("id"),15f,cyan))
   box.addView(btn("الاشتراك وطلب الدفع"){payment()})
   box.addView(btn("متابعة طلبات الاشتراك",panel){myRequests()})
   box.addView(btn("تحديث الحساب",panel){profile()})
   if(u.optString("role")=="owner")box.addView(btn("مركز تحكم المالك",cyan){admin()})
   box.addView(btn("تسجيل الخروج",Color.rgb(130,55,75)){val endpoint=api;prefs.edit().clear().putString("api_url",endpoint).apply();render()})
  }catch(_:Exception){}
  setContentView(ScrollView(this).apply{addView(box)})
 }
 private fun bootstrapOwner(){
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),0);setBackgroundColor(panel)}
  val secret=input("رمز التهيئة السري من إعدادات الخادم",true)
  val name=input("اسم المالك");val email=input("البريد الإلكتروني");val password=input("كلمة مرور (8 أحرف على الأقل)",true)
  listOf(secret,name,email,password).forEach{box.addView(it)}
  AlertDialog.Builder(this).setTitle("إنشاء حساب المالك الأول").setView(box)
   .setPositiveButton("إنشاء"){_,_->
    apiCall("/v1/bootstrap-owner","POST",JSONObject().put("bootstrapToken",secret.text.toString()).put("name",name.text.toString()).put("email",email.text.toString()).put("password",password.text.toString())){r->
     if(r!=null)toast("تم إنشاء المالك. سجّل الدخول بالبريد وكلمة المرور.")
    }
   }.setNegativeButton("إلغاء",null).show()
 }
 private fun apiDialog(){val e=input("رابط Cloudflare Worker").apply{setText(api)}
  AlertDialog.Builder(this).setTitle("رابط الخدمة الخلفية").setView(e).setPositiveButton("حفظ"){_,_->prefs.edit().putString("api_url",e.text.toString().trim().trimEnd('/')).apply();render()}.setNegativeButton("إلغاء",null).show()}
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
    val status=when(x.optString("status")){"pending"->"قيد مراجعة الإدارة — لا يوجد حد زمني";"approved"->"تمت الموافقة حتى "+x.optString("expires_at");"rejected"->"مرفوض";else->x.optString("status")}
    (if(x.optString("plan")=="yearly")"سنوي" else "شهري")+" • "+status
   }
   AlertDialog.Builder(this).setTitle("طلبات اشتراكي").setItems(lines.toTypedArray(),null).setPositiveButton("تحديث"){_,_->myRequests()}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun profile(){apiCall("/v1/me","GET",null){r->if(r!=null){prefs.edit().putString("user",r.optJSONObject("user")?.toString()).putString("subscription",r.optJSONObject("subscription")?.toString() ?: "").apply();render()}}}
 private fun payment(){
  apiCall("/v1/config","GET",null){cfg->if(cfg==null)return@apiCall
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),0);setBackgroundColor(panel)}
   box.addView(label("رقم الاستقبال: "+cfg.optString("walletNumber","لم يضفه المالك بعد"),16f,cyan))
   box.addView(label("الشبكة: "+cfg.optString("walletNetwork","كل المحافظ المتاحة"),13f,muted))
   box.addView(label("يمكن التحويل من فودافون كاش أو أورنج كاش أو اتصالات كاش أو WE Pay، وفق دعم التحويل بين المحافظ لدى جهة الاستقبال.",12f,muted))
   box.addView(label("لأي مشكلة في التحويل أو الاشتراك، تواصل مع الدعم.",12f,muted))
   box.addView(label("شهري "+cfg.optString("monthlyPrice")+" جنيه • سنوي "+cfg.optString("yearlyPrice")+" جنيه"))
   val plan=Spinner(this).apply{adapter=ArrayAdapter(this@AccountActivity,android.R.layout.simple_spinner_dropdown_item,listOf("شهري","سنوي"))}
   val sender=input("اسم صاحب التحويل");val phone=input("رقم المحفظة المُحوِّل منها").apply{inputType=android.text.InputType.TYPE_CLASS_PHONE}
   box.addView(plan);box.addView(sender);box.addView(phone);box.addView(btn("اختيار صورة إثبات الدفع",cyan){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*"},8101)})
   val telegram=cfg.optString("telegramUrl","");if(telegram.isNotBlank())box.addView(btn("تواصل مع الدعم",panel){startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(telegram)))})
   val d=AlertDialog.Builder(this).setTitle("طلب اشتراك").setView(box).setPositiveButton("إرسال",null).setNegativeButton("إغلاق",null).create()
   d.setOnShowListener{d.getButton(-1).setOnClickListener{
    val uri=proofUri;if(uri==null){toast("اختر صورة إثبات الدفع");return@setOnClickListener}
    upload(uri){key->if(key.isNullOrBlank())return@upload
     val body=JSONObject().put("plan",if(plan.selectedItemPosition==0)"monthly" else "yearly").put("senderName",sender.text.toString()).put("senderWallet",phone.text.toString()).put("proofKey",key)
     apiCall("/v1/subscription-requests","POST",body){r->if(r!=null){proofUri=null;d.dismiss();toast("طلبك قيد المراجعة حتى قرار الإدارة")}}
    }
   }};d.show()
  }
 }
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(requestCode==8101&&resultCode==RESULT_OK){proofUri=data?.data;toast("تم اختيار صورة الإثبات")}}
 private fun upload(uri:Uri,done:(String?)->Unit){
  if(api.isBlank()){toast("اضبط رابط الخدمة أولًا");done(null);return}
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
   val monthly=input("السعر الشهري").apply{setText(cfg.optString("monthlyPrice"))}
   val yearly=input("السعر السنوي").apply{setText(cfg.optString("yearlyPrice"))}
   val telegram=input("رابط تيليجرام للدعم").apply{setText(cfg.optString("telegramUrl"))}
   listOf(wallet,network,monthly,yearly,telegram).forEach{box.addView(it)}
   AlertDialog.Builder(this).setTitle("إعدادات المالك").setView(box)
    .setPositiveButton("حفظ"){_,_->apiCall("/v1/admin/settings","PUT",JSONObject().put("walletNumber",wallet.text.toString()).put("walletNetwork",network.text.toString()).put("monthlyPrice",monthly.text.toString()).put("yearlyPrice",yearly.text.toString()).put("telegramUrl",telegram.text.toString())){if(it!=null)toast("تم حفظ الإعدادات")}}
    .setNeutralButton("طلبات الدفع"){_,_->requests()}.setNegativeButton("إغلاق",null).show()
  }
 }
 private fun requests(){
  apiCall("/v1/admin/requests","GET",null){r->if(r==null)return@apiCall
   val arr=r.optJSONArray("requests")?:JSONArray();if(arr.length()==0){toast("لا توجد طلبات معلقة");return@apiCall}
   val labels=(0 until arr.length()).map{i->val x=arr.getJSONObject(i);x.optString("display_name")+" • "+x.optString("sender_wallet")+" • "+x.optString("plan")}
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
  box.addView(label("مفتاح الإثبات: "+x.optString("proof_key"),11f,muted))
  box.addView(btn("عرض صورة إثبات الدفع",cyan){showProof(x.optString("proof_key"))})
  val months=input("مدة الاشتراك بالأشهر (12 = سنة)").apply{setText(if(x.optString("plan")=="yearly")"12" else "1");inputType=android.text.InputType.TYPE_CLASS_NUMBER};box.addView(months)
  val d=AlertDialog.Builder(this).setTitle("مراجعة الدفع").setView(box).setPositiveButton("موافقة",null).setNeutralButton("رفض",null).setNegativeButton("إغلاق",null).create()
  d.setOnShowListener{
   d.getButton(-1).setOnClickListener{apiCall("/v1/admin/requests/"+x.optString("id")+"/approve","POST",JSONObject().put("months",months.text.toString().toIntOrNull()?:0)){r->if(r!=null){d.dismiss();toast("تم تفعيل الاشتراك");requests()}}}
   d.getButton(-3).setOnClickListener{apiCall("/v1/admin/requests/"+x.optString("id")+"/reject","POST",JSONObject()){r->if(r!=null){d.dismiss();toast("تم رفض الطلب");requests()}}}
  };d.show()
 }
 private fun apiCall(path:String,method:String,body:JSONObject?,done:(JSONObject?)->Unit){
  if(api.isBlank()){toast("اضبط رابط الخدمة الخلفية");done(null);return}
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
}