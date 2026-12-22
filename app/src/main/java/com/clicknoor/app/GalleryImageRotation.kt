package com.clicknoor.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Moves the user's original image documents into hidden sibling folders.
 * No image bytes are copied. The original parent and document URIs are kept
 * so every item can be restored to its original folder.
 */
object GalleryImageRotation {
    private const val PREFS = "clicknoor_gallery_images"
    private const val ITEMS = "items"
    private const val LAST = "lastRevealed"
    private const val ENABLED = "autoRotate"
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "tif", "tiff", "dng")

    data class Result(val ok: Boolean, val message: String, val count: Int = 0)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun read(context: Context): JSONArray = try {
        JSONArray(prefs(context).getString(ITEMS, "[]").orEmpty())
    } catch (_: Exception) { JSONArray() }

    private fun save(context: Context, items: JSONArray, last: String? = null) {
        val edit = prefs(context).edit().putString(ITEMS, items.toString())
        if (last != null) edit.putString(LAST, last)
        edit.commit()
    }

    private fun key(item: JSONObject): String = item.optString("id").ifBlank {
        item.optString("originalParent") + "/" + item.optString("name")
    }

    private fun isImage(file: DocumentFile): Boolean {
        val ext = file.name.orEmpty().substringAfterLast('.', "").lowercase()
        return ext in imageExtensions || file.type?.startsWith("image/") == true
    }

    private fun move(context: Context, source: Uri, from: Uri, to: Uri): Uri? = try {
        val moved = DocumentsContract.moveDocument(context.contentResolver, source, from, to)
        if (moved != null) {
            try { context.contentResolver.notifyChange(Uri.parse("content://media/external/images/media"), null) } catch (_: Exception) {}
        }
        moved
    } catch (_: Exception) { null }

    private fun ensureHiddenFolder(parent: DocumentFile): DocumentFile? {
        var folder = parent.findFile(".ClickNoorHidden")
        if (folder == null) folder = parent.createDirectory(".ClickNoorHidden")
        if (folder == null || !folder.isDirectory) return null
        if (folder.findFile(".nomedia") == null) folder.createFile("application/octet-stream", ".nomedia")
        return folder
    }

    private fun collectImages(dir: DocumentFile, out: MutableList<Pair<DocumentFile, DocumentFile>>, depth: Int = 0) {
        if (depth > 18 || !dir.isDirectory) return
        val children = try { dir.listFiles() } catch (_: Exception) { return }
        for (child in children) {
            val name = child.name.orEmpty()
            if (name == ".ClickNoorHidden" || name.startsWith(".") || name == "Android") continue
            if (child.isDirectory) collectImages(child, out, depth + 1)
            else if (child.isFile && isImage(child)) {
                val parent = child.parentFile ?: continue
                out.add(parent to child)
            }
        }
    }

    /** User explicitly selects a folder tree; originals are moved, never copied. */
    @Synchronized
    fun hideImages(context: Context, treeUri: Uri): Result {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return Result(false, "تعذر فتح المجلد المحدد.")
        val candidates = ArrayList<Pair<DocumentFile, DocumentFile>>()
        collectImages(root, candidates)
        if (candidates.isEmpty()) return Result(false, "لم يتم العثور على صور داخل المجلد المحدد.")
        val items = read(context)
        val known = HashSet<String>()
        for (i in 0 until items.length()) known.add(key(items.optJSONObject(i) ?: JSONObject()))
        var moved = 0
        var failed = 0
        for ((parent, file) in candidates) {
            val id = parent.uri.toString() + "/" + file.name.orEmpty()
            if (known.contains(id)) continue
            val hidden = ensureHiddenFolder(parent)
            if (hidden == null) { failed++; continue }
            val movedUri = move(context, file.uri, parent.uri, hidden.uri)
            if (movedUri == null) { failed++; continue }
            val item = JSONObject()
                .put("id", id)
                .put("name", file.name.orEmpty())
                .put("originalParent", parent.uri.toString())
                .put("hiddenParent", hidden.uri.toString())
                .put("currentUri", movedUri.toString())
                .put("revealed", false)
                .put("seen", false)
            items.put(item)
            known.add(id)
            moved++
            save(context, items)
        }
        save(context, items)
        return if (moved > 0) Result(true, "تم إخفاء $moved صورة بنقل الملفات الأصلية دون نسخ." + if (failed > 0) " تعذر نقل $failed صورة." else "", items.length())
        else Result(false, if (failed > 0) "تعذر نقل الصور. تأكد من صلاحية المجلد المحدد." else "الصور المحددة مسجلة بالفعل.", items.length())
    }

    /** Called once after each completed route repetition (success or failure). */
    @Synchronized
    fun rotateForNextCycle(context: Context): Result {
        if (!prefs(context).getBoolean(ENABLED, false)) return Result(true, "التدوير التلقائي متوقف.")
        val items = read(context)
        if (items.length() < 2) return Result(false, "يلزم إخفاء صورتين على الأقل لمنع ظهور الصورة نفسها مرتين متتاليتين.", items.length())

        // Re-hide the last exposed image before revealing the next one.
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (!item.optBoolean("revealed", false)) continue
            val from = Uri.parse(item.optString("originalParent"))
            val to = Uri.parse(item.optString("hiddenParent"))
            val current = Uri.parse(item.optString("currentUri"))
            val moved = move(context, current, from, to) ?: return Result(false, "تعذر إخفاء الصورة السابقة؛ لم يتم تغيير الصورة الحالية.", items.length())
            item.put("currentUri", moved.toString()).put("revealed", false)
            save(context, items)
        }

        var unseen = (0 until items.length()).filter { items.optJSONObject(it)?.optBoolean("seen", false) != true }
        if (unseen.isEmpty()) {
            for (i in 0 until items.length()) items.optJSONObject(i)?.put("seen", false)
            unseen = (0 until items.length()).toList()
        }
        val last = prefs(context).getString(LAST, "").orEmpty()
        var candidates = unseen.filter { key(items.optJSONObject(it) ?: JSONObject()) != last }
        if (candidates.isEmpty()) candidates = unseen
        val selected = candidates[SecureRandom().nextInt(candidates.size)]
        val item = items.getJSONObject(selected)
        val from = Uri.parse(item.optString("hiddenParent"))
        val to = Uri.parse(item.optString("originalParent"))
        val current = Uri.parse(item.optString("currentUri"))
        val moved = move(context, current, from, to)
            ?: return Result(false, "تعذر إظهار الصورة التالية في مجلدها الأصلي.", items.length())
        item.put("currentUri", moved.toString()).put("revealed", true).put("seen", true)
        val selectedKey = key(item)
        save(context, items, selectedKey)
        return Result(true, "تم إظهار صورة جديدة. المتبقي في هذه الدورة: " +
            (0 until items.length()).count { items.optJSONObject(it)?.optBoolean("seen", false) != true } +
            " من " + items.length(), items.length())
    }

    @Synchronized
    fun restoreAll(context: Context): Result {
        val items = read(context)
        var restored = 0
        var blocked = 0
        val remaining = JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val current = Uri.parse(item.optString("currentUri"))
            val originalParent = Uri.parse(item.optString("originalParent"))
            val sourceParent = if (item.optBoolean("revealed", false)) originalParent
                else Uri.parse(item.optString("hiddenParent"))
            if (item.optBoolean("revealed", false)) {
                restored++
                continue
            }
            val expectedName = item.optString("name")
            val moved = move(context, current, sourceParent, originalParent)
            if (moved != null) {
                val restoredDoc = DocumentFile.fromSingleUri(context, moved)
                if (restoredDoc?.name != null && restoredDoc.name != expectedName) {
                    // Never silently rename an original photo to resolve a collision.
                    val rolledBack = move(context, moved, originalParent, sourceParent)
                    if (rolledBack != null) item.put("currentUri", rolledBack.toString())
                    remaining.put(item); blocked++
                } else restored++
            } else { remaining.put(item); blocked++ }
        }
        save(context, remaining, "")
        if (remaining.length() == 0) prefs(context).edit().putBoolean(ENABLED, false).apply()
        return Result(blocked == 0, "تمت استعادة $restored صورة إلى مجلداتها الأصلية." +
            if (blocked > 0) " بقيت $blocked صورة مخفية بسبب تعارض اسم أو تعذر الوصول للمجلد." else "", remaining.length())
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()
    }
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)
    fun count(context: Context): Int = read(context).length()
}
