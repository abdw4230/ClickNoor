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
import android.widget.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Search Wikimedia Commons, preview results, then download only user-selected openly licensed files. */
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
    private var busy = false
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
                .setMessage("اختر مجلد الصور الذي سيحتوي على مكتبة ClickNoor المخفية. ستُحفظ الصور داخله في مجلد مخفي، ويمكن استعادتها لاحقًا.")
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
        category = Spinner(this).apply {
            adapter = ArrayAdapter(this@SmartGalleryActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("أخرى — طبيعة وسيارات ومناظر", "بنات — نساء بالغات", "ولاد — رجال بالغون"))
        }
        root.addView(category, LinearLayout.LayoutParams(-1, dp(48)))
        count = EditText(this).apply {
            setText("100"); setTextColor(white); setHintTextColor(muted)
            hint = "عدد الصور المطلوب (1 إلى 500)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(panel)
        }
        root.addView(count, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        val search = Button(this).apply {
            text = "اعرض الصور المطلوبة"; isAllCaps = false
            setOnClickListener { searchImages() }
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        status = TextView(this).apply {
            setTextColor(muted); textSize = 13f; gravity = Gravity.CENTER
            text = "اختر القسم والعدد ثم اعرض الصور قبل التنزيل."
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

    private fun searchImages() {
        if (busy) return
        if (!GalleryImageRotation.hasLibraryFolder(this)) {
            Toast.makeText(this, "اختر مجلد مكتبة الصور أولاً.", Toast.LENGTH_LONG).show()
            chooseFolder(); return
        }
        val requested = count.text.toString().toIntOrNull()
        if (requested == null || requested !in 1..500) {
            count.error = "أدخل عددًا من 1 إلى 500"; return
        }
        // Search for ordinary real-life photos in every category, not paintings or collages.
        val term = when (category.selectedItemPosition) {
            1 -> "adult woman natural photo portrait single person photograph -painting -drawing -illustration -sculpture -statue -classical art -group -crowd -collage"
            2 -> "adult man natural photo portrait single person photograph -painting -drawing -illustration -sculpture -statue -classical art -group -crowd -collage"
            else -> "nature cars landscapes real life photograph single subject -painting -drawing -illustration -sculpture -collage"
        }
        setBusy(true)
        status.text = "جارٍ البحث عن صور مرخصة..."
        Thread {
            try {
                val q = URLEncoder.encode(term, "UTF-8")
                val url = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$q&gsrnamespace=6&gsrlimit=$requested&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=420&format=json&formatversion=2"
                val request = Request.Builder().url(url)
                    .header("User-Agent", "ClickNoorAI/1.0 (Android app; licensed image preview)")
                    .header("Accept", "application/json").build()
                val body = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("خدمة الصور ردت برمز ${response.code}")
                    response.body?.string() ?: throw IllegalStateException("استجابة فارغة")
                }
                val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages")
                    ?: throw IllegalStateException("لم يتم العثور على نتائج")
                val found = ArrayList<ImageResult>()
                for (i in 0 until pages.length()) {
                    val page = pages.optJSONObject(i) ?: continue
                    val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                    val meta = info.optJSONObject("extmetadata") ?: JSONObject()
                    fun metaValue(key: String) = meta.optJSONObject(key)?.optString("value").orEmpty()
                    val license = metaValue("LicenseShortName").replace(Regex("<[^>]*>"), "").trim()
                    val allowed = license.contains("CC BY", true) ||
                        license.contains("CC0", true) || license.contains("Public domain", true)
                    if (!allowed) continue
                    val title = page.optString("title").removePrefix("File:")
                    val mime = info.optString("mime", "image/jpeg").lowercase()
                    if (mime !in setOf("image/jpeg", "image/png", "image/webp")) continue
                    val description = (metaValue("ImageDescription") + " " + metaValue("ObjectName"))
                        .replace(Regex("<[^>]*>"), " ").lowercase()
                    val searchableText = (title + " " + description).lowercase()
                    val unwanted = listOf(
                        "painting", "drawing", "illustration", "sculpture", "statue", "classical",
                        "artwork", "oil on canvas", "engraving", "woodcut", "group portrait",
                        "group of women", "group of men", "crowd", "collage", "multiple women",
                        "multiple men", "two women", "two men"
                    )
                    if (unwanted.any { searchableText.contains(it) }) continue
                    val full = info.optString("url")
                    val thumb = info.optString("thumburl", full)
                    if (full.isBlank() || thumb.isBlank()) continue
                    found.add(ImageResult(
                        title, thumb, full, mime, license,
                        metaValue("Artist").replace(Regex("<[^>]*>"), "").trim(),
                        info.optString("descriptionurl")
                    ))
                    if (found.size >= requested) break
                }
                runOnUiThread {
                    images.clear(); images.addAll(found); selected.clear(); bitmapCache.clear()
                    adapter.notifyDataSetChanged()
                    selectAll.isEnabled = images.isNotEmpty()
                    download.isEnabled = images.isNotEmpty()
                    status.text = if (images.isEmpty())
                        "لم نعثر على صور مناسبة بترخيص واضح لهذا البحث. جرّب قسمًا آخر."
                    else "تم العثور على ${images.size} صورة مرخصة. أزل تحديد أي صورة لا تريدها."
                    updateCount(); setBusy(false)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "تعذر البحث: ${e.message.orEmpty()}"; setBusy(false) }
            }
        }.start()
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
        setBusy(true)
        status.text = "جارٍ تنزيل ${chosen.size} صورة مرخصة وإخفاؤها..."
        Thread {
            var done = 0
            var failed = 0
            chosen.forEachIndexed { index, item ->
                try {
                    val request = Request.Builder().url(item.full)
                        .header("User-Agent", "ClickNoorAI/1.0 (Android app; Wikimedia Commons licensed media)").build()
                    val bytes = client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                        val stream = response.body?.byteStream() ?: throw IllegalStateException("ملف فارغ")
                        stream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                total += n
                                if (total > 20 * 1024 * 1024) throw IllegalStateException("الصورة أكبر من 20 ميجابايت")
                                out.write(buffer, 0, n)
                            }
                            out.toByteArray()
                        }
                    }
                    val result = GalleryImageRotation.addDownloadedImage(
                        this, item.title.substringAfterLast('/').takeLast(90), item.mime, bytes,
                        item.descriptionUrl.ifBlank { item.full }, item.license, item.attribution
                    )
                    if (result.ok) done++ else failed++
                } catch (_: Exception) { failed++ }
                val currentDone = done
                val currentFailed = failed
                runOnUiThread {
                    status.text = "تم تنزيل وإخفاء $currentDone من ${chosen.size} — تعذر $currentFailed."
                }
            }
            runOnUiThread {
                selected.clear()
                adapter.notifyDataSetChanged()
                status.text = "اكتمل التنزيل: أُضيفت $done صورة إلى المكتبة المشتركة، وتعذر $failed."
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
                        val request = Request.Builder().url(item.thumb)
                            .header("User-Agent", "ClickNoorAI/1.0").build()
                        val bitmap = client.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) null
                            else response.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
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
