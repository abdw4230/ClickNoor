package com.clicknoor.app
import android.app.*
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import android.text.InputType
import org.json.*
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlin.concurrent.thread
class ClickNoorChatActivity:Activity(){
 val p by lazy{getSharedPreferences("clicknoor_chat",0)}
 lateinit var log:LinearLayout
 lateinit var edit:EditText
 lateinit var send:Button
 val history=JSONArray()
 var busy=false
 fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 fun add(s:String,u:Boolean){val t=TextView(this).apply{text=s;textSize=15f;setTextColor(-1);setPadding(dp(12),dp(10),dp(12),dp(10));setBackgroundColor(if(u)0xff493691.toInt() else 0xff1f2f4b.toInt())};log.addView(LinearLayout(this).apply{gravity=if(u)Gravity.START else Gravity.END;addView(t)})}
 override fun onCreate(b:Bundle?){super.onCreate(b);window.statusBarColor=0xff080d1e.toInt();window.navigationBarColor=0xff080d1e.toInt()
 val root=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));setBackgroundColor(0xff080d1e.toInt());layoutDirection=2}
 val bar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
 bar.addView(TextView(this).apply{text="مساعد ClickNoor";textSize=22f;setTextColor(-1)},LinearLayout.LayoutParams(0,-2,1f))
 bar.addView(Button(this).apply{text="إعداد API";isAllCaps=false;setOnClickListener{settings()}},LinearLayout.LayoutParams(dp(100),dp(46)));root.addView(bar)
 val scroll=ScrollView(this);log=LinearLayout(this).apply{orientation=1};scroll.addView(log);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
 edit=EditText(this).apply{hint="اكتب طلبك";setTextColor(-1);minLines=2};root.addView(edit)
 send=Button(this).apply{text="إرسال";isAllCaps=false;setOnClickListener{sendMsg()}};root.addView(send)
 root.addView(Button(this).apply{text="مسح المحادثة";isAllCaps=false;setOnClickListener{p.edit().remove("history").apply();while(history.length()>0)history.remove(0);log.removeAllViews()}})
 setContentView(root)
 try{val a=JSONArray(p.getString("history","[]"));for(i in 0 until a.length()){val o=a.getJSONObject(i);add(o.getString("text"),o.getBoolean("user"));history.put(JSONObject().put("role",if(o.getBoolean("user"))"user" else "model").put("parts",JSONArray().put(JSONObject().put("text",o.getString("text")))))}}catch(e:Exception){}
 }
 fun save(s:String,u:Boolean){val a=try{JSONArray(p.getString("history","[]"))}catch(e:Exception){JSONArray()};a.put(JSONObject().put("text",s).put("user",u));while(a.length()>40)a.remove(0);p.edit().putString("history",a.toString()).apply();history.put(JSONObject().put("role",if(u)"user" else "model").put("parts",JSONArray().put(JSONObject().put("text",s))));while(history.length()>16)history.remove(0)}
 fun secret():SecretKey{val k=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};val old=k.getKey("CNGemini",null) as? SecretKey;if(old!=null)return old;val g=KeyGenerator.getInstance("AES","AndroidKeyStore");g.init(KeyGenParameterSpec.Builder("CNGemini",3).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());return g.generateKey()}
 fun encrypt(s:String):String{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(1,secret());return Base64.encodeToString(c.iv,2)+"."+Base64.encodeToString(c.doFinal(s.toByteArray()),2)}
 fun key():String?=try{val a=p.getString("key",null)?.split(".")?:return null;val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(2,secret(),GCMParameterSpec(128,Base64.decode(a[0],2)));String(c.doFinal(Base64.decode(a[1],2)))}catch(e:Exception){null}
 fun settings(){val f=EditText(this).apply{hint="Gemini API Key";inputType=129;setText(key().orEmpty());setTextColor(Color.BLACK)};AlertDialog.Builder(this).setTitle("مفتاح Gemini").setMessage("أنشئ المفتاح من Google AI Studio. سيُحفظ مشفرًا على الجهاز.").setView(f).setNegativeButton("إلغاء",null).setNeutralButton("حذف"){_,_->p.edit().remove("key").apply()}.setPositiveButton("حفظ"){_,_->try{p.edit().putString("key",encrypt(f.text.toString().trim())).apply()}catch(e:Exception){Toast.makeText(this,"تعذر حفظ المفتاح",1).show()}}.show()}
 fun sendMsg(){if(busy)return;val q=edit.text.toString().trim();if(q.isEmpty())return;edit.setText("");add(q,true);save(q,true);val local=local(q);if(local!=null){add(local,false);save(local,false);return};val k=key();if(k.isNullOrBlank()){add("أضف مفتاح Gemini من إعداد API أولًا.",false);return};busy=true;send.isEnabled=false;add("جاري التفكير...",false);thread{val ans=try{ask(k)}catch(e:Exception){"تعذر الاتصال بـ Gemini: "+e.message};runOnUiThread{if(log.childCount>0)log.removeViewAt(log.childCount-1);add(ans,false);save(ans,false);busy=false;send.isEnabled=true}}}
 fun local(q:String):String?{val s=q.replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9');val m=Regex("(?:بطئ|بطّئ|زود الانتظار)\\s*(?:في\\s*)?(?:الخطوة|خطوه)\\s*(\\d+)(?:\\s*(?:ب|لمدة)\\s*(\\d+)\\s*(?:ثانية|ثواني))?").find(s)?:return null;val n=m.groupValues[1].toInt();val sec=(m.groupValues[2].toIntOrNull()?:2).coerceIn(1,120);val pref=getSharedPreferences("clicknoor_ai_learning",0);val steps=JSONArray(pref.getString("steps","[]"));if(n<1||n>steps.length())return "الخطوة غير موجودة. عدد الخطوات: "+steps.length();val step=steps.getJSONObject(n-1);step.put("preDelayMs",sec*1000L);steps.put(n-1,step);pref.edit().putString("steps",steps.toString()).apply();return "تم ضبط انتظار إضافي "+sec+" ثانية قبل الخطوة "+n+" في المسار الحالي."}
 fun ask(k:String):String{val count=try{JSONArray(getSharedPreferences("clicknoor_ai_learning",0).getString("steps","[]")).length()}catch(e:Exception){0};val a=JSONArray().put(JSONObject().put("role","user").put("parts",JSONArray().put(JSONObject().put("text","أنت مساعد عربي متخصص في ClickNoor. أجب بالمصرية. اشرح التطبيق وحل مشكلاته ولا تدّع تنفيذ أوامر. الأمر المحلي المتاح: بطئ الخطوة رقم X لمدة Y ثانية. لا تطلب بيانات خاصة. عدد الخطوات الحالي: "+count))));for(i in (history.length()-12).coerceAtLeast(0) until history.length())a.put(history.getJSONObject(i));val body=JSONObject().put("contents",a).put("generationConfig",JSONObject().put("maxOutputTokens",900));val c=URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent").openConnection() as HttpURLConnection;c.requestMethod="POST";c.connectTimeout=20000;c.readTimeout=45000;c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("x-goog-api-key",k);c.doOutput=true;try{c.outputStream.use{it.write(body.toString().toByteArray())};val code=c.responseCode;val raw=(if(code in 200..299)c.inputStream else c.errorStream).bufferedReader().use{it.readText()};if(code !in 200..299)throw Exception("HTTP "+code+" "+raw.take(140));return JSONObject(raw).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")}finally{c.disconnect()}}
}