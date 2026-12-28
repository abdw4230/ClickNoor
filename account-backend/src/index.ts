export interface Env {
  DB: D1Database;
  PAYMENT_PROOFS: KVNamespace;
  JWT_SECRET: string;
  ADMIN_BOOTSTRAP_TOKEN: string;
  APP_ORIGIN?: string;
}

const json = (data: unknown, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { "content-type": "application/json; charset=utf-8" } });
const fail = (message: string, status = 400) => json({ error: message }, status);
const nowIso = () => new Date().toISOString();
const enc = new TextEncoder();
const b64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
const unb64url = (s: string) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), c => c.charCodeAt(0));

async function hmac(secret: string, data: string) {
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(data)));
}
async function tokenFor(user: any, secret: string) {
  const head = b64url(enc.encode(JSON.stringify({ alg: "HS256", typ: "JWT" })));
  const body = b64url(enc.encode(JSON.stringify({ sub: user.id, role: user.role, exp: Math.floor(Date.now()/1000)+60*60*24*30 })));
  const input = head + "." + body;
  return input + "." + b64url(await hmac(secret, input));
}
async function currentUser(request: Request, env: Env) {
  const raw = request.headers.get("authorization") || "";
  const token = raw.startsWith("Bearer ") ? raw.slice(7) : "";
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  const expected = b64url(await hmac(env.JWT_SECRET, parts[0] + "." + parts[1]));
  if (expected !== parts[2]) return null;
  try {
    const claims = JSON.parse(new TextDecoder().decode(unb64url(parts[1])));
    if (claims.exp < Date.now()/1000) return null;
    return await env.DB.prepare("SELECT id,email,display_name,role FROM users WHERE id=?").bind(claims.sub).first<any>();
  } catch { return null; }
}
async function passwordHash(password: string, salt: Uint8Array) {
  const material = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits({ name: "PBKDF2", salt, iterations: 100000, hash: "SHA-256" }, material, 256);
  return b64url(new Uint8Array(bits));
}
const randomId = () => crypto.randomUUID();
async function createSixDigitId(env: Env) {
  for (let i=0;i<30;i++) {
    const id = String(crypto.getRandomValues(new Uint32Array(1))[0] % 1000000).padStart(6,"0");
    const exists = await env.DB.prepare("SELECT id FROM users WHERE id=?").bind(id).first();
    if (!exists) return id;
  }
  throw new Error("تعذر إنشاء رقم مستخدم فريد، حاول مرة أخرى");
}
async function settings(env: Env) {
  const rows = await env.DB.prepare("SELECT key,value FROM app_settings").all<any>();
  const out: Record<string,string> = {};
  for (const row of rows.results || []) out[row.key] = row.value;
  return out;
}
async function activeSubscription(env: Env, userId: string) {
  return env.DB.prepare("SELECT e.plan,e.starts_at,e.expires_at,(SELECT s.approved_months FROM subscriptions s WHERE s.user_id=e.user_id AND s.status='approved' ORDER BY s.reviewed_at DESC LIMIT 1) AS approved_months FROM entitlements e WHERE e.user_id=? AND e.starts_at<=? AND e.expires_at>?")
    .bind(userId, nowIso(), nowIso()).first<any>();
}
const ownerSetupPage = () => new Response(`<!doctype html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<title>ClickNoor — إعداد حساب المدير</title>
<style>
:root{color-scheme:dark;font-family:system-ui,-apple-system,"Segoe UI",sans-serif}
*{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;padding:22px;background:radial-gradient(circle at 15% 10%,#173c64 0,transparent 38%),#090f1d;color:#f3f6ff}
main{width:min(100%,470px);padding:28px;border:1px solid #263957;border-radius:22px;background:#111c30;box-shadow:0 22px 70px #0008}
h1{font-size:24px;margin:0 0 8px}p{color:#b8c6dc;line-height:1.7;margin:0 0 20px}
label{display:block;margin:14px 0 7px;font-size:14px;color:#dce7f8}
input{width:100%;padding:13px 14px;border-radius:11px;border:1px solid #354966;background:#0b1424;color:white;font:inherit;outline:none}
input:focus{border-color:#53a6ff;box-shadow:0 0 0 3px #2784e533}
button{width:100%;margin-top:20px;padding:14px;border:0;border-radius:12px;background:linear-gradient(100deg,#2878e8,#16b6a2);color:white;font:700 16px inherit;cursor:pointer}
button:disabled{opacity:.6;cursor:wait}
#result{display:none;margin-top:16px;padding:12px;border-radius:10px;line-height:1.6;overflow-wrap:anywhere}
#result.ok{display:block;background:#123b32;color:#b9ffe8}#result.err{display:block;background:#48232c;color:#ffd6dc}
.note{font-size:12px;color:#94a8c4;margin-top:16px}
</style></head>
<body><main>
<h1>إعداد حساب مدير ClickNoor</h1>
<p>أنشئ حساب المالك الأول لمركز التحكم. هذه الصفحة خارج التطبيق وتتصل بخادم ClickNoor مباشرة.</p>
<form id="ownerForm" autocomplete="off">
<label for="name">اسم المدير</label><input id="name" name="name" maxlength="80" required>
<label for="email">البريد الإلكتروني</label><input id="email" name="email" type="email" required>
<label for="password">كلمة المرور (8 أحرف على الأقل)</label><input id="password" name="password" type="password" minlength="8" maxlength="128" required>
<label for="bootstrapToken">رمز التهيئة السري</label><input id="bootstrapToken" name="bootstrapToken" type="password" required autocomplete="new-password">
<button id="submit" type="submit">إنشاء حساب المدير</button>
</form><div id="result" role="status" aria-live="polite"></div>
<div class="note">لا تشارك رمز التهيئة أو كلمة المرور مع أي شخص. لا تحفظهما الصفحة.</div>
</main>
<script>
const form=document.getElementById('ownerForm');
const button=document.getElementById('submit');
const result=document.getElementById('result');
function showResult(message,ok){
 result.style.display='block';result.className=ok?'ok':'err';result.textContent=message;
}
form.addEventListener('submit',async function(e){
 e.preventDefault();
 if(button.disabled)return;
 button.disabled=true;button.textContent='جارٍ إنشاء الحساب…';
 showResult('جارٍ الاتصال بالخادم…',true);
 const data={
  name:document.getElementById('name').value.trim(),
  email:document.getElementById('email').value.trim(),
  password:document.getElementById('password').value,
  bootstrapToken:document.getElementById('bootstrapToken').value
 };
 try{
  const response=await fetch(new URL('/v1/bootstrap-owner',window.location.href).toString(),{
   method:'POST',mode:'same-origin',cache:'no-store',
   headers:{'content-type':'application/json','accept':'application/json'},
   body:JSON.stringify(data)
  });
  const raw=await response.text();
  let body={};try{body=raw?JSON.parse(raw):{};}catch(_){}
  if(!response.ok)throw new Error(body.error||('تعذر إنشاء الحساب. رمز الاستجابة: '+response.status));
  if(!body.created||!body.user)throw new Error('وصل رد غير متوقع من الخادم؛ لم يتم تأكيد إنشاء الحساب.');
  showResult('تم إنشاء حساب المدير بنجاح. رقم المدير: '+body.user.id+' — يمكنك الآن تسجيل الدخول من التطبيق.',true);
  form.reset();
 }catch(error){
  showResult((error&&error.message)?error.message:'تعذر الاتصال بالخادم. تأكد من اتصال الإنترنت ثم أعد المحاولة.',false);
 }finally{
  button.disabled=false;button.textContent='إنشاء حساب المدير';
 }
});
window.addEventListener('error',function(){showResult('تعذر تشغيل نموذج التسجيل في المتصفح. حدّث الصفحة وافتحها في Chrome.',false);});

</script></body></html>`,{headers:{"content-type":"text/html; charset=utf-8","cache-control":"no-store","x-content-type-options":"nosniff","referrer-policy":"no-referrer","content-security-policy":"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"}});

async function handle(request: Request, env: Env): Promise<Response> {
  const url = new URL(request.url), path = url.pathname, method = request.method;
  if (method === "OPTIONS") return new Response(null,{headers:{ "access-control-allow-origin": env.APP_ORIGIN || "*", "access-control-allow-methods":"GET,POST,PUT,OPTIONS", "access-control-allow-headers":"authorization,content-type" }});
  if (path === "/owner-setup" && method === "GET") return ownerSetupPage();
  if (path === "/health") return json({ ok:true, service:"clicknoor-accounts" });
  if (path === "/v1/runtime-status" && method === "GET") {
    const s=await settings(env);
    return new Response(JSON.stringify({stopped:s.globalStop==="true"}),{headers:{"content-type":"application/json; charset=utf-8","cache-control":"no-store"}});
  }

  if (path === "/v1/register" && method === "POST") {
    const runtimeSettings=await settings(env);
    if(runtimeSettings.globalStop==="true") return fail("ClickNoor متوقف مؤقتًا بقرار الإدارة",503);
    const b = await request.json() as any;
    const email = String(b.email||"").trim().toLowerCase(), name = String(b.name||"").trim(), password = String(b.password||"");
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || !name || name.length>80 || password.length<8 || password.length>128)
      return fail("أدخل اسمًا وبريدًا صحيحًا وكلمة مرور من 8 أحرف على الأقل");
    const salt = crypto.getRandomValues(new Uint8Array(16)), hash = await passwordHash(password,salt);
    try {
      const id = await createSixDigitId(env);
      await env.DB.prepare("INSERT INTO users(id,email,display_name,password_hash,password_salt) VALUES(?,?,?,?,?)")
        .bind(id,email,name,hash,b64url(salt)).run();
      const user = {id,email,display_name:name,role:"user"};
      return json({ user, token: await tokenFor(user,env.JWT_SECRET), subscription:null });
    } catch (e:any) {
      return fail(String(e?.message||"تعذر إنشاء الحساب").includes("UNIQUE") ? "هذا البريد مسجل بالفعل" : "تعذر إنشاء الحساب",409);
    }
  }
  if (path === "/v1/login" && method === "POST") {
    const b = await request.json() as any, email=String(b.email||"").trim().toLowerCase(), password=String(b.password||"");
    const user = await env.DB.prepare("SELECT id,email,display_name,role,password_hash,password_salt FROM users WHERE email=?").bind(email).first<any>();
    if (!user || await passwordHash(password,unb64url(user.password_salt)) !== user.password_hash) return fail("البريد أو كلمة المرور غير صحيحة",401);
    const runtimeSettings=await settings(env);
    if(runtimeSettings.globalStop==="true" && user.role!=="owner") return fail("ClickNoor متوقف مؤقتًا بقرار الإدارة",503);
    const safe={id:user.id,email:user.email,display_name:user.display_name,role:user.role};
    return json({user:safe,token:await tokenFor(safe,env.JWT_SECRET),subscription:await activeSubscription(env,user.id)});
  }
  if (path === "/v1/bootstrap-owner" && method === "POST") {
    const b=await request.json() as any;
    if (!env.ADMIN_BOOTSTRAP_TOKEN || b.bootstrapToken !== env.ADMIN_BOOTSTRAP_TOKEN) return fail("غير مصرح",403);
    const count=await env.DB.prepare("SELECT COUNT(*) AS n FROM users WHERE role='owner'").first<any>();
    if (Number(count?.n||0)>0) return fail("تم إعداد حساب المالك بالفعل",409);
    const email=String(b.email||"").trim().toLowerCase(), name=String(b.name||"").trim(), password=String(b.password||"");
    if (!email || !name || password.length<8) return fail("بيانات المالك غير مكتملة؛ كلمة المرور 8 أحرف على الأقل");
    const salt=crypto.getRandomValues(new Uint8Array(16)), hash=await passwordHash(password,salt), id=await createSixDigitId(env);
    await env.DB.prepare("INSERT INTO users(id,email,display_name,password_hash,password_salt,role) VALUES(?,?,?,?,?,'owner')")
      .bind(id,email,name,hash,b64url(salt)).run();
    return json({created:true,user:{id,email,name,role:"owner"}});
  }
  // Authenticated, bounded throughput probes used by the Android VPN preflight.
  // The app binds these requests to the selected VPN Network, so results describe
  // the selected tunnel rather than Android's default route.
  if (path === "/v1/speedtest/down" && method === "GET") {
    const user = await currentUser(request, env);
    if (!user) return fail("غير مصرح", 401);
    const bytes = Number(url.searchParams.get("bytes") || "524288");
    if (!Number.isInteger(bytes) || bytes < 65536 || bytes > 2097152) return fail("حجم القياس غير صالح", 400);
    const started = Date.now();
    const payload = new Uint8Array(bytes);
    let seed = 0x12345678;
    for (let i=0;i<bytes;i++) { seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5; payload[i] = seed & 255; }
    return new Response(payload, { headers: {
      "content-type":"application/octet-stream",
      "content-length":String(bytes),
      "cache-control":"no-store, no-cache, must-revalidate",
      "x-clicknoor-server-ms":String(Date.now()-started),
    }});
  }
  if (path === "/v1/speedtest/up" && method === "POST") {
    const user = await currentUser(request, env);
    if (!user) return fail("غير مصرح", 401);
    const declared = Number(request.headers.get("content-length") || "0");
    if (!Number.isInteger(declared) || declared < 65536 || declared > 2097152) return fail("حجم القياس غير صالح", 400);
    const started = Date.now();
    const body = await request.arrayBuffer();
    if (body.byteLength !== declared || body.byteLength > 2097152) return fail("حجم البيانات لا يطابق الطلب", 400);
    return json({ ok:true, receivedBytes:body.byteLength, serverMs:Date.now()-started, userId:user.id }, 200);
  }

  if ((path==="/v1/builds/register" || path==="/v1/builds/register-ci") && method==="POST") {
    if (path==="/v1/builds/register-ci") {
      const registrationToken=request.headers.get("X-Build-Registration-Token")||"";
      if (!env.ADMIN_BOOTSTRAP_TOKEN || registrationToken!==env.ADMIN_BOOTSTRAP_TOKEN) return fail("غير مصرح بتسجيل البناء",401);
    }
    const b=await request.json() as any;
    const buildId=String(b.buildId||"");
    if (!/^\d{1,10}$/.test(buildId)) return fail("رقم البناء غير صالح");
    await env.DB.prepare("INSERT INTO app_builds(build_id,version_code,version_name) VALUES(?,?,?) ON CONFLICT(build_id) DO NOTHING")
      .bind(buildId,Number(b.versionCode||0),String(b.versionName||"").slice(0,80)).run();
    return json({registered:true,buildId});
  }  const user=await currentUser(request,env);
  if (path==="/v1/config" && method==="GET") {
    const s=await settings(env);
    const buildId=String(url.searchParams.get("buildId")||"").trim();
    let buildMessage:any=null;
    if (/^\\d{1,10}$/.test(buildId)) {
      const row=await env.DB.prepare("SELECT build_id,message,enabled,skip_mode,frequency,starts_at,ends_at,link_url FROM app_build_messages WHERE build_id=?").bind(buildId).first<any>();
      if(row && row.enabled===1 && (!row.starts_at || row.starts_at<=nowIso()) && (!row.ends_at || row.ends_at>=nowIso())) buildMessage=row;
    }
    return json({walletNumber:s.walletNumber||"",walletNetwork:s.walletNetwork||"",monthlyPrice:s.monthlyPrice||"",yearlyPrice:s.yearlyPrice||"",telegramUrl:s.telegramUrl||"",supportEnabled:s.supportEnabled==="true",globalStop:s.globalStop==="true",buildMessage});
  }
  if (!user) return fail("يلزم تسجيل الدخول",401);
  // Server-side enforcement: deny every authenticated non-owner API request while the global kill switch is active.
  // The owner retains access so the emergency switch can be reversed.
  const runtimeSettings=await settings(env);
  if(runtimeSettings.globalStop==="true" && user.role!=="owner") return fail("ClickNoor متوقف مؤقتًا بقرار الإدارة",503);
  if (path==="/v1/profile" && method==="PUT") {
    const b=await request.json() as any;
    const name=String(b.display_name||"").trim();
    if(name.length<2 || name.length>80 || /[<>]/.test(name)) return fail("الاسم يجب أن يكون من حرفين إلى 80 حرفًا");
    await env.DB.prepare("UPDATE users SET display_name=? WHERE id=?").bind(name,user.id).run();
    const updated=await env.DB.prepare("SELECT id,email,display_name,role FROM users WHERE id=?").bind(user.id).first<any>();
    return json({saved:true,user:updated});
  }
  if (path==="/v1/me" && method==="GET") return json({user,subscription:await activeSubscription(env,user.id)});
  if (path==="/v1/payment-proof" && method==="POST") {
    const type=request.headers.get("content-type")||"";
    if (!type.startsWith("image/")) return fail("ارفع صورة إثبات دفع فقط");
    const data=await request.arrayBuffer();
    if (data.byteLength===0 || data.byteLength>5*1024*1024) return fail("حجم الصورة يجب ألا يتجاوز 5 ميجابايت");
    const key=user.id+"/"+randomId();
    await env.PAYMENT_PROOFS.put(key,data,{metadata:{contentType:type}});
    return json({proofKey:key});
  }
  if (path==="/v1/subscription-requests" && method==="GET") {
    const rows=await env.DB.prepare("SELECT id,plan,amount_minor,currency,status,created_at,reviewed_at,approved_months,starts_at,expires_at FROM subscriptions WHERE user_id=? ORDER BY created_at DESC").bind(user.id).all<any>();
    return json({requests:rows.results||[]});
  }
  if (path==="/v1/subscription-requests" && method==="POST") {
    const b=await request.json() as any, amount=Number(b.amount), plan=String(b.plan||"monthly"), sender=String(b.senderWallet||"").trim(), senderName=String(b.senderName||"").trim(), proof=String(b.proofKey||"");
    if (!Number.isFinite(amount) || amount<=0 || amount>10000000 || !["monthly","yearly"].includes(plan) || !/^01[0125][0-9]{8}$/.test(sender) || !senderName || !proof.startsWith(user.id+"/")) return fail("أدخل نوع اشتراك وقيمة دفع صحيحة ورقم محفظة مصري واسم صاحب التحويل وارفع إثبات الدفع");
    const currentSettings=await settings(env);
    const requiredPrice=Number(currentSettings[plan==="monthly"?"monthlyPrice":"yearlyPrice"]||0);
    if (!Number.isFinite(requiredPrice) || requiredPrice<=0) return fail("سعر هذا الاشتراك غير محدد حاليًا؛ تواصل مع الإدارة");
    const amountMinor=Math.round(amount*100), requiredMinor=Math.round(requiredPrice*100);
    if (amountMinor<requiredMinor) return fail("تعذر قبول المبلغ؛ المبلغ قليل. قيمة الاشتراك المطلوب "+requiredPrice.toFixed(2)+" جنيه");
    const packageCount=Math.floor(amountMinor/requiredMinor);
    const equivalentMonths=plan==="yearly"?packageCount*12:packageCount;
    const proofObject=await env.PAYMENT_PROOFS.get(proof,{type:"stream"});
    if (!proofObject) return fail("صورة إثبات الدفع غير موجودة");
    const id=randomId();
    // The owner still chooses the final entitlement duration when approving the request.
    await env.DB.prepare("INSERT INTO subscriptions(id,user_id,plan,amount_minor,sender_wallet,sender_name,proof_key) VALUES(?,?,?,?,?,?,?)")
      .bind(id,user.id,plan,amountMinor,sender,senderName,proof).run();
    return json({submitted:true,id,status:"pending",equivalentMonths,message:"طلبك قيد المراجعة وسيظل معلقًا حتى قرار الإدارة"});
  }

  if (user.role==="owner" && path==="/v1/admin/builds" && method==="GET") {
    const rows=await env.DB.prepare("SELECT build_id,version_code,version_name,created_at FROM app_builds ORDER BY created_at DESC").all<any>();
    return json({builds:rows.results||[]});
  }
  if (user.role==="owner" && path==="/v1/admin/build-messages" && method==="GET") {
    const rows=await env.DB.prepare("SELECT b.build_id,b.version_code,b.version_name,b.created_at,COALESCE(m.message,'') AS message,COALESCE(m.enabled,0) AS enabled,COALESCE(m.skip_mode,'skip') AS skip_mode,COALESCE(m.frequency,'once') AS frequency,COALESCE(m.starts_at,'') AS starts_at,COALESCE(m.ends_at,'') AS ends_at,COALESCE(m.link_url,'') AS link_url FROM app_builds b LEFT JOIN app_build_messages m ON m.build_id=b.build_id ORDER BY b.created_at DESC").all<any>();
    return json({builds:rows.results||[]});
  }
  if (user.role==="owner" && path==="/v1/admin/build-messages" && method==="PUT") {
    const b=await request.json() as any, buildId=String(b.buildId||"").trim(), message=String(b.message||"").trim(), skipMode=String(b.skipMode||"skip"), frequency=String(b.frequency||"once"), startsAt=String(b.startsAt||""), endsAt=String(b.endsAt||""), linkUrl=String(b.linkUrl||"").trim();
    if(!/^\\d{1,10}$/.test(buildId)) return fail("رقم البناء غير صالح");
    if(!["skip","mandatory","close"].includes(skipMode)) return fail("طريقة الإغلاق غير صالحة");
    if(!["once","every_open"].includes(frequency)) return fail("تكرار الرسالة غير صالح");
    if(message.length>4000) return fail("الرسالة طويلة جدًا");
    if(linkUrl){try{const u=new URL(linkUrl);if(u.protocol!=="https:"&&u.protocol!=="http:")return fail("الرابط غير صالح")}catch{return fail("الرابط غير صالح")}}
    await env.DB.prepare("INSERT INTO app_build_messages(build_id,message,enabled,skip_mode,frequency,starts_at,ends_at,link_url,updated_at) VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP) ON CONFLICT(build_id) DO UPDATE SET message=excluded.message,enabled=excluded.enabled,skip_mode=excluded.skip_mode,frequency=excluded.frequency,starts_at=excluded.starts_at,ends_at=excluded.ends_at,link_url=excluded.link_url,updated_at=CURRENT_TIMESTAMP").bind(buildId,message,b.enabled?1:0,skipMode,frequency,startsAt,endsAt,linkUrl).run();
    return json({saved:true,buildId});
  }
  if (user.role==="owner" && path==="/v1/admin/kill-switch" && method==="POST") {
    const b=await request.json() as any;
    if (typeof b.stopped!=="boolean") return fail("حالة الإيقاف غير صالحة");
    await env.DB.prepare("INSERT INTO app_settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value,updated_at=CURRENT_TIMESTAMP").bind("globalStop",String(b.stopped)).run();
    return json({saved:true,stopped:b.stopped});
  }
  if (user.role==="owner" && path==="/v1/admin/settings" && method==="PUT") {
    const b=await request.json() as any;
    const allowed=["walletNumber","walletNetwork","monthlyPrice","yearlyPrice","telegramUrl","supportEnabled"];
    for (const key of allowed) if (b[key]!==undefined) {
      let value=String(b[key]).trim();
      if (key==="telegramUrl" && value) {
        // Accept common Telegram forms: @name, t.me/name, telegram.me/name, or full HTTPS links.
        if (value.startsWith("@")) value="https://t.me/"+value.slice(1);
        else if (/^(t\.me|telegram\.me|telegram\.dog)\//i.test(value)) value="https://"+value;
        let telegram: URL;
        try { telegram=new URL(value); } catch { return fail("أدخل رابط تيليجرام صحيحًا مثل https://t.me/username أو @username"); }
        const host=telegram.hostname.toLowerCase();
        if (!["t.me","telegram.me","telegram.dog"].includes(host) || !["https:","http:"].includes(telegram.protocol) || !telegram.pathname || telegram.pathname==="/") {
          return fail("أدخل رابط تيليجرام صحيحًا مثل https://t.me/username أو @username");
        }
        telegram.protocol="https:";
        telegram.hostname="t.me";
        value=telegram.toString();
      }
      if ((key==="monthlyPrice"||key==="yearlyPrice") && value && (!Number.isFinite(Number(value))||Number(value)<0)) return fail("السعر غير صالح");
      await env.DB.prepare("INSERT INTO app_settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value,updated_at=CURRENT_TIMESTAMP").bind(key,value).run();
    }
    return json({saved:true});
  }
  if (user.role==="owner" && path.startsWith("/v1/admin/proofs/") && method==="GET") {
    const key=decodeURIComponent(path.slice("/v1/admin/proofs/".length));
    const object=await env.PAYMENT_PROOFS.getWithMetadata<{contentType:string}>(key,{type:"stream"});
    if (!object.value) return fail("إثبات الدفع غير موجود",404);
    return new Response(object.value,{headers:{"content-type":object.metadata?.contentType||"application/octet-stream","cache-control":"private, no-store"}});
  }
  if (user.role==="owner" && path==="/v1/admin/requests" && method==="GET") {
    const rows=await env.DB.prepare("SELECT s.*,u.email,u.display_name FROM subscriptions s JOIN users u ON u.id=s.user_id WHERE s.status='pending' ORDER BY s.created_at ASC").all<any>();
    return json({requests:rows.results||[]});
  }
  const review=path.match(/^\/v1\/admin\/requests\/([0-9a-f-]+)\/(approve|reject)$/);
  if (user.role==="owner" && review && method==="POST") {
    const requestId=review[1], action=review[2], b=await request.json() as any;
    const item=await env.DB.prepare("SELECT * FROM subscriptions WHERE id=? AND status='pending'").bind(requestId).first<any>();
    if (!item) return fail("الطلب غير موجود أو تمت مراجعته",404);
    if (action==="reject") {
      await env.DB.prepare("UPDATE subscriptions SET status='rejected',reviewed_at=?,reviewed_by=? WHERE id=? AND status='pending'").bind(nowIso(),user.id,requestId).run();
      return json({reviewed:true,status:"rejected"});
    }
    const months=Number(b.months);
    if (!Number.isInteger(months)||months<1||months>120) return fail("أدخل مدة من شهر إلى 120 شهرًا");
    const existing=await env.DB.prepare("SELECT starts_at,expires_at FROM entitlements WHERE user_id=? AND expires_at>?").bind(item.user_id,nowIso()).first<any>();
    const periodStart=existing ? new Date(existing.expires_at) : new Date();
    const entitlementStart=existing ? new Date(existing.starts_at) : periodStart;
    const expires=new Date(periodStart); expires.setUTCMonth(expires.getUTCMonth()+months);
    const periodStartIso=periodStart.toISOString(), entitlementStartIso=entitlementStart.toISOString(), expiresIso=expires.toISOString();
    await env.DB.batch([
      env.DB.prepare("UPDATE subscriptions SET status='approved',reviewed_at=?,reviewed_by=?,approved_months=?,starts_at=?,expires_at=? WHERE id=? AND status='pending'").bind(nowIso(),user.id,months,periodStartIso,expiresIso,requestId),
      env.DB.prepare("INSERT INTO entitlements(user_id,plan,starts_at,expires_at) VALUES(?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET plan=excluded.plan,starts_at=excluded.starts_at,expires_at=excluded.expires_at,updated_at=CURRENT_TIMESTAMP").bind(item.user_id,item.plan,entitlementStartIso,expiresIso)
    ]);
    return json({reviewed:true,status:"approved",months,startsAt:periodStartIso,expiresAt:expiresIso});
  }
  return fail("المسار غير موجود",404);
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    try {
      const response=await handle(request,env);
      const headers=new Headers(response.headers);
      headers.set("access-control-allow-origin",env.APP_ORIGIN||"*");
      headers.set("access-control-allow-methods","GET,POST,PUT,OPTIONS");
      headers.set("access-control-allow-headers","authorization,content-type");
      return new Response(response.body,{status:response.status,headers});
    } catch (error) {
      const requestId = crypto.randomUUID();
      const errorName = error instanceof Error ? error.name : "UnknownError";
      const errorMessage = error instanceof Error ? error.message.slice(0, 300) : "Unknown error";
      // Never log request bodies, passwords, bootstrap tokens, or authorization headers.
      console.error("clicknoor request failed", {
        requestId,
        path: new URL(request.url).pathname,
        method: request.method,
        errorName,
        errorMessage
      });
      return json(
        { error: "حدث خطأ بالخدمة؛ حاول لاحقًا", requestId },
        500
      );
    }
  }
};
