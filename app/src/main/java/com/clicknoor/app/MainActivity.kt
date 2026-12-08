package com.clicknoor.app
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity: Activity() {
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
  val box=LinearLayout(this).apply { orientation=1; setPadding(32,32,32,32); setBackgroundColor(0xFF0B1220.toInt()) }
  fun label(s:String)=TextView(this).apply { text=s; textSize=16f; setTextColor(-1); setPadding(0,16,0,8) }
  fun field(s:String)=EditText(this).apply { hint=s; setTextColor(-1); setHintTextColor(0xFFAAAAAA.toInt()) }
  fun btn(s:String, f:()->Unit)=Button(this).apply { text=s; isAllCaps=false; setOnClickListener { f() } }
  val delay=field("الفاصل بالمللي ثانية"); delay.setText("1000")
  val coords=field("النقاط بصيغة X,Y;X,Y"); coords.setText("500,900")
  val target=field("نص الزر (اختياري)")
  box.addView(label("ClickNoor — النقر التلقائي")); box.addView(label("الفاصل الزمني")); box.addView(delay); box.addView(label("نقاط النقر")); box.addView(coords); box.addView(label("البحث عن زر بالنص")); box.addView(target)
  box.addView(btn("تفعيل خدمة إمكانية الوصول") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
  box.addView(btn("السماح بالزر العائم") { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) })
  box.addView(btn("بدء النقر") { val d=delay.text.toString().toLongOrNull()?.coerceIn(100,60000)?:1000L; sendBroadcast(Intent(ClickAccessibilityService.START).setPackage(packageName).putExtra("delay",d).putExtra("points",coords.text.toString()).putExtra("target",target.text.toString())) })
  box.addView(btn("إيقاف") { sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName)) })
  box.addView(label("ملاحظة: التسجيل الشامل لكل اللمسات والسحب غير مدعوم في هذه النسخة. النقر بالنص يعتمد على ما تكشفه التطبيقات لخدمة إمكانية الوصول."))
  setContentView(ScrollView(this).apply { addView(box) })
 }
}
