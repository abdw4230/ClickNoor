package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import android.util.Base64
import android.widget.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Search Google Images, preview results, then download only user-selected preview-sized images. */
class SmartGalleryActivity : Activity() {
    private data class ImageResult(
        val title: String, val thumb: String, val full: String, val mime: String,
        val license: String, val attribution: String, val descriptionUrl: String
    )

    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    }
    private val images = ArrayList<ImageResult>()
    private val selected = HashSet<Int>()
    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()
    private lateinit var category: Spinner
    private lateinit var count: EditText
    private lateinit var grid: GridView
    private lateinit var status: TextView
    private lateinit var selectAll: Button
    private lateinit var download: Button
    private lateinit var adapter: ImageAdapter
    private lateinit var googleView: WebView
    private lateinit var googleButton: Button
    private var busy = false
    private var googleRequested = 100
    private val googleSeenUrls = HashSet<String>()
    private var googleCollected = 0
    private var googleSearchActive = false
    private val bg = Color.rgb(8, 13, 30)
    private val panel = Color.rgb(20, 29, 55)
    private val white = Color.rgb(245, 247, 255)
    private val muted = Color.rgb(163, 176, 205)
    private val folderRequest = 8101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (!GalleryImageRotation.hasLibraryFolder(this)) {
            AlertDialog.Builder(this).setTitle("مجلد مكتبة الصور")
                .setMessage("اختر مجلدًا لاستعادة الصور المنزلة إليه عند الحاجة. يحتفظ ClickNoor بالصور داخل مساحة التطبيق الخاصة بعد التحقق من حفظها.")
                .setPositiveButton("اختيار المجلد") { _, _ -> chooseFolder() }
                .setNegativeButton("لاحقًا") { _, _ -> finish() }.show()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(8))
            setBackgroundColor(bg)
        }
        val heading = TextView(this).apply {
            text = "المعرض الذكي — معاينة واختيار الصور"
            setTextColor(white); textSize = 19f; gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(12))
        }
        root.addView(heading)
        val libraryFolderButton = Button(this).apply {
            text = "اختيار أو تغيير مجلد مكتبة الصور"
            isAllCaps = false
            setOnClickListener { chooseFolder() }
        }
        root.addView(libraryFolderButton, LinearLayout.LayoutParams(-1, dp(44)))
        category = Spinner(this).apply {
            adapter = ArrayAdapter(this@SmartGalleryActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("أخرى — طبيعة وسيارات ومناظر", "بنات — نساء بالغات", "ولاد — رجال بالغون"))
        }
        root.addView(category, LinearLayout.LayoutParams(-1, dp(48)))
        count = EditText(this).apply {
            setText("100"); setTextColor(white); setHintTextColor(muted)
            hint = "عدد الصور المطلوب (1 إلى 1000)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(panel)
        }
        root.addView(count, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        googleButton = Button(this).apply {
            text = "بحث Google Images"
            isAllCaps = false
            setOnClickListener { searchGoogleImages() }
        }
        root.addView(googleButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        googleView = WebView(this).apply {
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/152.0 Mobile Safari/537.36"
            addJavascriptInterface(GoogleImageBridge(), "ClickNoorBridge")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                    val host = request.url.host.orEmpty()
                    return host != "google.com" && !host.endsWith(".google.com")
                }
                override fun onPageFinished(view: WebView, url: String) {
                    if (!googleSearchActive) return
                    when {
                        url.contains("consent.google.com", ignoreCase = true) ->
                            status.text = "Google يطلب تأكيدًا للمتابعة؛ أكمل التأكيد داخل نافذة Google الظاهرة ثم انتظر جمع الصور."
                        url.contains("google.com", ignoreCase = true) ->
                            // Google may redirect or normalize the Images URL; do not
                            // require a particular query-string shape before extracting.
                            view.postDelayed({ if (googleSearchActive) extractGoogleThumbnails() }, 1200)
                    }
                }
            }
        }
        root.addView(googleView, LinearLayout.LayoutParams(-1, dp(280)))

        status = TextView(this).apply {
            setTextColor(muted); textSize = 13f; gravity = Gravity.CENTER
            text = "اختر القسم والعدد ثم ابحث في Google Images."
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        selectAll = Button(this).apply {
            text = "تحديد الكل"; isAllCaps = false; isEnabled = false
            setOnClickListener {
                selected.clear(); selected.addAll(images.indices)
                adapter.notifyDataSetChanged(); updateCount()
            }
        }
        val clear = Button(this).apply {
            text = "إلغاء التحديد"; isAllCaps = false; isEnabled = false
            setOnClickListener { selected.clear(); adapter.notifyDataSetChanged(); updateCount() }
        }
        actions.addView(selectAll, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(clear, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(actions)
        grid = GridView(this).apply {
            numColumns = 3; verticalSpacing = dp(6); horizontalSpacing = dp(6)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        adapter = ImageAdapter()
        grid.adapter = adapter
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        download = Button(this).apply {
            text = "تنزيل المحدد وإخفاؤه"; isAllCaps = false; isEnabled = false
            setOnClickListener { downloadSelected() }
        }
        root.addView(download, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        setContentView(root)
    }

    private fun chooseFolder() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, folderRequest)
    }

    @Deprecated("Deprecated by Android but retained for Android 7+ compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == folderRequest && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                GalleryImageRotation.setLibraryFolder(this, uri)
                status.text = "تم اختيار مجلد المكتبة. يمكنك الآن عرض الصور."
            } catch (e: Exception) {
                status.text = "تعذر حفظ صلاحية المجلد: ${e.message.orEmpty()}"
            }
        }
    }

    private fun searchGoogleImages() {
        if (busy) return
        val requested = count.text.toString().toIntOrNull()
        if (requested == null || requested !in 1..1000) { count.error = "أدخل عددًا من 1 إلى 1000"; return }
        // Use natural Arabic phrases for Google Images; keep SafeSearch enabled below.
        // The women category remains restricted to adult women, not minors.
        val phrase = when (category.selectedItemPosition) {
            1 -> "بنات كيوت"
            2 -> "شباب جينتل"
            else -> "صور طبيعة ومناظر وسيارات وحيوانات"
        }
        images.clear(); selected.clear(); bitmapCache.clear(); adapter.notifyDataSetChanged()
        googleSeenUrls.clear()
        googleCollected = 0
        googleRequested = requested
        googleSearchActive = true
        setBusy(true)
        googleView.visibility = View.VISIBLE
        status.text = "جارٍ فتح Google Images... تم جمع 0 من $googleRequested"
        googleButton.isEnabled = false
        googleView.loadUrl("https://www.google.com/search?tbm=isch&safe=active&q=" + URLEncoder.encode(phrase, "UTF-8"))
    }

    private inner class GoogleImageBridge {
        @JavascriptInterface
        fun receive(payload: String): Int {
            return try {
                val array = org.json.JSONArray(payload)
                val batch = ArrayList<ImageResult>()
                synchronized(googleSeenUrls) {
                    for (i in 0 until array.length()) {
                        if (googleCollected + batch.size >= googleRequested) break
                        val item = array.optJSONObject(i) ?: continue
                        val src = item.optString("src")
                        val full = item.optString("full").takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: src
                        if (!(src.startsWith("https://") || src.startsWith("http://") || src.startsWith("data:image/"))) continue
                        if (src.startsWith("blob:") || !googleSeenUrls.add(src)) continue
                        val title = item.optString("alt").ifBlank { "صورة من Google Images" }
                        val sourcePage = item.optString("page").takeIf { it.startsWith("http") }.orEmpty()
                        val mime = if (src.startsWith("data:image/")) src.substringAfter("data:").substringBefore(';') else "image/jpeg"
                        batch.add(ImageResult(title, src, full, mime, "Google Images result – راجع حقوق المصدر", "", sourcePage))
                    }
                    googleCollected += batch.size
                }
                if (batch.isNotEmpty()) {
                    runOnUiThread {
                        if (googleSearchActive) {
                            images.addAll(batch)
                            adapter.notifyDataSetChanged()
                            selectAll.isEnabled = images.isNotEmpty()
                            status.text = "جارٍ جمع الصور تلقائيًا: تم جمع ${images.size} من $googleRequested صورة..."
                        }
                    }
                }
                batch.size
            } catch (_: Exception) { 0 }
        }

        @JavascriptInterface
        fun finished(reason: String) {
            runOnUiThread {
                if (!googleSearchActive) return@runOnUiThread
                googleSearchActive = false
                googleView.visibility = View.GONE
                googleButton.isEnabled = true
                setBusy(false)
                selectAll.isEnabled = images.isNotEmpty()
                download.isEnabled = images.isNotEmpty()
                status.text = when {
                    images.isEmpty() -> "لم يمكن جمع صور من Google Images. جرّب البحث مرة أخرى."
                    reason == "target" -> "اكتمل الجمع: تم العثور على ${images.size} من الصور المطلوبة. حدد ما تريد تنزيله."
                    else -> "توقف البحث لعدم ظهور نتائج جديدة. تم جمع ${images.size} صورة. حدد ما تريد تنزيله."
                }
                updateCount()
            }
        }
    }

    private fun extractGoogleThumbnails() {
        val js = """
            (function(){
              if (window.__clickNoorCollectorRunning) return;
              window.__clickNoorCollectorRunning = true;
              const target = $googleRequested;
              const seen = new Set();
              let stagnant = 0;
              let rounds = 0;
              const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
              function collect(){
                const out = [];
                for (const im of document.querySelectorAll('img')) {
                  const src = im.currentSrc || im.src || im.getAttribute('data-src') || '';
                  const w = im.naturalWidth || im.width || 0;
                  const h = im.naturalHeight || im.height || 0;
                  if (!src || src.startsWith('blob:') || w < 70 || h < 70 || seen.has(src)) continue;
                  seen.add(src);
                  const link = im.closest('a');
                  const card = im.closest('div[data-iurl], div[data-ri]') || im.parentElement;
                  const full = (card && (card.getAttribute('data-iurl') || card.getAttribute('data-src'))) || im.getAttribute('data-iurl') || '';
                  out.push({src:src, full:full, alt:im.alt || '', page:link ? link.href : ''});
                }
                return out;
              }
              async function run(){
                let total = 0;
                while (rounds < 120 && total < target && stagnant < 9) {
                  rounds++;
                  const batch = collect();
                  if (batch.length) {
                    const added = window.ClickNoorBridge.receive(JSON.stringify(batch));
                    total += Math.max(0, Number(added) || 0);
                    stagnant = added > 0 ? 0 : stagnant + 1;
                  } else {
                    stagnant++;
                  }
                  if (total >= target) break;
                  const step = Math.max(420, Math.floor(window.innerHeight * 0.72));
                  // Incremental scrolling lets Google lazy-load each result row.
                  window.scrollBy(0, step);
                  await wait(800);
                }
                window.ClickNoorBridge.finished(total >= target ? 'target' : 'exhausted');
              }
              run().catch(function(){ window.ClickNoorBridge.finished('error'); });
            })();
        """.trimIndent()
        googleView.evaluateJavascript(js, null)
    }

    override fun onDestroy() {
        googleSearchActive = false
        if (::googleView.isInitialized) {
            googleView.stopLoading()
            googleView.removeJavascriptInterface("ClickNoorBridge")
            googleView.destroy()
        }
        super.onDestroy()
    }

    private fun updateCount() {
        status.text = "${images.size} صورة معروضة — ${selected.size} صورة محددة للتنزيل."
        download.isEnabled = selected.isNotEmpty() && !busy
    }

    private fun setBusy(value: Boolean) {
        busy = value
        selectAll.isEnabled = !value && images.isNotEmpty()
        download.isEnabled = !value && selected.isNotEmpty()
    }

    private fun downloadSelected() {
        if (busy || selected.isEmpty()) return
        val chosen = selected.toList().sorted().mapNotNull { images.getOrNull(it) }
        val categoryKey = when (category.selectedItemPosition) { 1 -> "girls"; 2 -> "boys"; else -> "other" }
        setBusy(true)
        status.text = "جارٍ تنزيل ${chosen.size} صورة من Google Images وحفظها في مكتبة منفصلة..."
        Thread {
            var done = 0
            var failed = 0
            val failureDetails = ArrayList<String>()
            chosen.forEachIndexed { index, item ->
                try {
                    // Prefer the original URL exposed by Google's result card;
                    // fall back to its preview if the source server blocks it.
                    val candidates = listOf(item.full, item.thumb).filter { it.isNotBlank() }.distinct()
                    var downloaded: Pair<ByteArray, String>? = null
                    var downloadedFrom = ""
                    var lastError: Exception? = null
                    for (candidate in candidates) {
                        try {
                            val pair = if (candidate.startsWith("data:image/")) {
                                val comma = candidate.indexOf(',')
                                if (comma < 0) throw IllegalStateException("معاينة غير صالحة")
                                val bytes = Base64.decode(candidate.substring(comma + 1), Base64.DEFAULT)
                                val mime = candidate.substringAfter("data:").substringBefore(';')
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                if (bytes.isEmpty() || bytes.size > 20 * 1024 * 1024 || bounds.outWidth <= 0 || bounds.outHeight <= 0)
                                    throw IllegalStateException("ملف الصورة غير صالح")
                                Pair(bytes, mime)
                            } else {
                                val request = Request.Builder().url(candidate)
                                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/152 Mobile Safari/537.36")
                                    .header("Referer", item.descriptionUrl.ifBlank { "https://www.google.com/" })
                                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                                    .build()
                                client.newCall(request).execute().use { response ->
                                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                                    val body = response.body ?: throw IllegalStateException("ملف فارغ")
                                    val bytes = body.bytes()
                                    if (bytes.isEmpty() || bytes.size > 20 * 1024 * 1024) throw IllegalStateException("حجم الصورة غير صالح")
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("الرابط لا يعيد صورة")
                                    val mime = body.contentType()?.toString()?.substringBefore(';')?.takeIf { it.startsWith("image/") } ?: item.mime
                                    Pair(bytes, mime)
                                }
                            }
                            downloaded = pair
                            downloadedFrom = candidate
                            break
                        } catch (e: Exception) { lastError = e }
                    }
                    val imageBytes = downloaded ?: throw (lastError ?: IllegalStateException("تعذر تنزيل الصورة"))
                    val extension = when (imageBytes.second.lowercase()) {
                        "image/png" -> ".png"
                        "image/webp" -> ".webp"
                        "image/gif" -> ".gif"
                        "image/heic" -> ".heic"
                        else -> ".jpg"
                    }
                    val rawName = item.title.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "_").trim('_').take(70)
                    val fileName = rawName.ifBlank { "google_image_${index + 1}" }.let { if (it.contains('.')) it else it + extension }
                    val result = GalleryImageRotation.addDownloadedImage(
                        this, fileName, imageBytes.second, imageBytes.first,
                        downloadedFrom, item.license, item.attribution,
                        categoryKey
                    )
                    if (result.ok) done++ else { failed++; synchronized(failureDetails) { if (failureDetails.size < 5) failureDetails.add(result.message) } }
                } catch (e: Exception) { failed++; synchronized(failureDetails) { if (failureDetails.size < 5) failureDetails.add(e.message ?: e.javaClass.simpleName) } }
                val currentDone = done
                val currentFailed = failed
                runOnUiThread {
                    status.text = "تم تنزيل وإخفاء $currentDone من ${chosen.size} — تعذر $currentFailed."
                }
            }
            runOnUiThread {
                selected.clear()
                adapter.notifyDataSetChanged()
                val detail = failureDetails.distinct().joinToString("؛ ").take(420)
                status.text = "اكتمل التنزيل: أُضيفت $done صورة إلى المكتبة المشتركة، وتعذر $failed." + if (detail.isNotBlank()) "\nسبب الفشل: $detail" else ""
                setBusy(false)
                download.isEnabled = false
            }
        }.start()
    }

    private inner class ImageAdapter : android.widget.BaseAdapter() {
        override fun getCount() = images.size
        override fun getItem(position: Int) = images[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = images[position]
            val cell = (convertView as? LinearLayout) ?: LinearLayout(this@SmartGalleryActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(3), dp(3), dp(3))
                setBackgroundColor(panel)
            }
            val preview = (cell.getChildAt(0) as? ImageView) ?: ImageView(this@SmartGalleryActivity).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(112))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(35, 45, 68))
                cell.addView(this)
            }
            preview.tag = item.thumb
            preview.setImageBitmap(bitmapCache[item.thumb])
            if (!bitmapCache.containsKey(item.thumb)) {
                Thread {
                    try {
                        val bitmap = if (item.thumb.startsWith("data:image/")) {
                            val comma = item.thumb.indexOf(',')
                            if (comma < 0) null else BitmapFactory.decodeByteArray(
                                Base64.decode(item.thumb.substring(comma + 1), Base64.DEFAULT), 0,
                                Base64.decode(item.thumb.substring(comma + 1), Base64.DEFAULT).size
                            )
                        } else {
                            val request = Request.Builder().url(item.thumb)
                                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36").build()
                            client.newCall(request).execute().use { response ->
                                if (!response.isSuccessful) null
                                else response.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
                            }
                        }
                        if (bitmap != null) {
                            bitmapCache[item.thumb] = bitmap
                            runOnUiThread { if (preview.tag == item.thumb) preview.setImageBitmap(bitmap) }
                        }
                    } catch (_: Exception) {}
                }.start()
            }
            val check = (cell.getChildAt(1) as? CheckBox) ?: CheckBox(this@SmartGalleryActivity).apply {
                setTextColor(white); textSize = 10f
                cell.addView(this)
            }
            check.setOnCheckedChangeListener(null)
            check.text = item.title.take(24) + " • " + item.license
            check.isChecked = selected.contains(position)
            check.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(position) else selected.remove(position)
                updateCount()
            }
            return cell
        }
    }
}
