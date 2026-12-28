package com.clicknoor.app

import android.content.Context
import android.net.Uri
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Keeps hidden originals and Google downloads in app-private storage after
 * verifying each copy and removing the visible source. Original folder URIs
 * are retained so users can restore files or extract the whole library.
 * Legacy SAF-hidden items remain supported for backward compatibility.
 */
object GalleryImageRotation {
    private const val PREFS = "clicknoor_gallery_images"
    private const val ITEMS = "items"
    private const val LAST = "lastRevealed"
    private const val ENABLED = "autoRotate"
    private const val ROTATION_CATEGORY = "rotationCategory"
    private const val SELECTED_ROOT = "selectedRootUri"
    private const val LIBRARY_ROOT = "downloadLibraryRootUri"
    private const val DISPLAY_FOLDER = "rotationDisplayFolderUri"
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "tif", "tiff", "dng")

    data class Result(val ok: Boolean, val message: String, val count: Int = 0)
    @Volatile private var lastTransferFailure: String = ""
    data class HiddenImage(val name: String, val uri: Uri, val revealed: Boolean)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Hidden originals live in app-private storage, not in a user-visible
    // .ClickNoorHidden folder that could be deleted accidentally in a file manager.
    private fun privateStorage(context: Context, section: String): java.io.File? {
        val safeSection = section.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString(java.io.File.separator)
        val directory = java.io.File(java.io.File(context.filesDir, "clicknoor_gallery_store"), safeSection)
        if (!directory.exists() && !directory.mkdirs()) return null
        return directory.takeIf { it.isDirectory }
    }

    private fun uriExists(context: Context, uri: Uri): Boolean {
        return if (uri.scheme == "file") {
            try { java.io.File(uri.path ?: "").isFile } catch (_: Exception) { false }
        } else {
            try { DocumentFile.fromSingleUri(context, treeScoped(context, uri))?.exists() == true }
            catch (_: Exception) { false }
        }
    }

    private fun deleteStoredUri(context: Context, uri: Uri): Boolean {
        val deleted = if (uri.scheme == "file") {
            try { java.io.File(uri.path ?: "").delete() } catch (_: Exception) { false }
        } else deleteDocumentSafely(context, treeScoped(context, uri))
        if (deleted) notifyGalleryIndex(context, uri, scanVisible = false)
        return deleted
    }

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

    private fun embeddedTree(uri: Uri): Uri? {
        // DocumentFile child URIs created from ACTION_OPEN_DOCUMENT_TREE retain
        // /tree/<grant>/document/<id>. Recover that exact grant instead of
        // rebinding the document ID to whichever folder was selected most recently.
        val raw=uri.toString()
        val marker="/document/"
        val at=raw.indexOf(marker)
        if(at<0)return null
        return try{Uri.parse(raw.substring(0,at))}catch(_:Exception){null}
    }

    private fun treeScoped(context: Context, uri: Uri): Uri {
        // isTreeUri() is true for child documents under /tree/.../document/... too.
        // Always normalize through scopeInTree so a child is never mistaken for
        // the selected root document.
        val tree = embeddedTree(uri)
            ?: prefs(context).getString(SELECTED_ROOT, null)?.let { Uri.parse(it) }
        return scopeInTree(uri, tree)
    }

    /**
     * SAF tree URIs identify a folder selection, not a document URI. APIs such
     * as createDocument/moveDocument require the selected tree's root document
     * URI. Passing the tree URI directly makes the reveal operation fail on
     * providers that do not support native moveDocument.
     */
    private fun scopeInTree(uri: Uri, tree: Uri?): Uri {
        return try {
            val isTree = DocumentsContract.isTreeUri(uri)
            // A child document returned by DocumentFile.fromTreeUri(...).listFiles()
            // still contains /tree/<root>/document/<child>. isTreeUri() is true
            // for BOTH the tree root and its child documents. Using
            // getTreeDocumentId() unconditionally collapses every child back to
            // the root directory, causing openInputStream() to fail with EISDIR.
            // Preserve the actual child document ID whenever /document/ exists.
            val hasDocumentId = uri.toString().contains("/document/")
            val documentId = if (hasDocumentId) DocumentsContract.getDocumentId(uri)
                else if (isTree) DocumentsContract.getTreeDocumentId(uri)
                else DocumentsContract.getDocumentId(uri)
            // A DocumentFile child URI also satisfies isTreeUri(), but it is
            // NOT the grant root. Normalize any supplied child back to the
            // exact /tree/<grant> URI before rebuilding the document URI.
            val effectiveTree = tree?.let { embeddedTree(it) ?: it }
                ?: embeddedTree(uri)
                ?: if (isTree) uri else null
            if (effectiveTree != null) DocumentsContract.buildDocumentUriUsingTree(effectiveTree, documentId)
            else uri
        } catch (_: Exception) { uri }
    }

    /** Refresh the media index only for files moved into a visible folder. */
    private fun notifyGalleryIndex(context: Context, uri: Uri, scanVisible: Boolean = true) {
        try { context.contentResolver.notifyChange(Uri.parse("content://media/external/images/media"), null) } catch (_: Exception) {}
        // Explicitly scanning a file inside .ClickNoorHidden can make some
        // providers re-add it to MediaStore despite the folder's .nomedia file.
        if (!scanVisible) return
        val path = try {
            if (uri.scheme == "file") uri.path
            else if (uri.authority == "com.android.externalstorage.documents") {
                val id = if (uri.toString().contains("/document/")) DocumentsContract.getDocumentId(uri)
                    else if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri)
                    else DocumentsContract.getDocumentId(uri)
                val split = id.split(":", limit = 2)
                if (split.size != 2) null
                else {
                    val volumeRoot = if (split[0].equals("primary", true))
                        Environment.getExternalStorageDirectory()
                    else java.io.File("/storage/" + split[0])
                    java.io.File(volumeRoot, split[1]).absolutePath
                }
            } else null
        } catch (_: Exception) { null }
        if (!path.isNullOrBlank() && java.io.File(path).isFile) {
            val mime = try { context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } } catch (_: Exception) { null }
            try { MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf(mime), null) } catch (_: Exception) {}
        }
    }

    private fun isHiddenDestination(uri: Uri): Boolean {
        return try {
            val id = if (uri.toString().contains("/document/")) DocumentsContract.getDocumentId(uri)
                else if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri)
                else DocumentsContract.getDocumentId(uri)
            id.substringAfter(':', id).split('/').any { it.startsWith(".") }
        } catch (_: Exception) {
            uri.scheme == "file" && (uri.path ?: "").split('/').any { it.startsWith(".") }
        }
    }

    private fun deleteDocumentSafely(context: Context, uri: Uri): Boolean {
        val providerDeleted = try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (_: Exception) { false }
        if (providerDeleted) return true
        return try { DocumentFile.fromSingleUri(context, uri)?.delete() == true } catch (_: Exception) { false }
    }

    private fun treeForParent(context: Context, parent: Uri): Uri? {
        // Keep the SAF tree embedded in each stored document URI. Never scope an
        // older hidden folder through the most recently selected library folder:
        // doing so can address a different document with the same document ID.
        // isTreeUri() is also true for child document URIs carrying a
        // /tree/.../document/... path. Use the embedded grant root, not the
        // child folder itself, when creating sibling/child document URIs.
        embeddedTree(parent)?.let { return it }
        val alreadyTreeScoped = try { DocumentsContract.isTreeUri(parent) } catch (_: Exception) { false }
        if (alreadyTreeScoped) return parent
        val display = getRotationDisplayFolder(context)
        if (display != null && display.toString() == parent.toString()) return display
        return prefs(context).getString(SELECTED_ROOT, null)?.let { Uri.parse(it) }
    }

    private fun move(context: Context, source: Uri, from: Uri, to: Uri): Uri? {
        val fromTree = treeForParent(context, from)
        val toTree = treeForParent(context, to)
        val scopedSource = scopeInTree(source, fromTree)
        val scopedFrom = scopeInTree(from, fromTree)
        val scopedTo = scopeInTree(to, toTree)
        val hiddenTarget = isHiddenDestination(scopedTo)

        // Prefer the provider's atomic move operation. Verify the destination
        // before accepting it; never report a copy as hidden while the original
        // is still visible in its source folder.
        try {
            val moved = DocumentsContract.moveDocument(context.contentResolver, scopedSource, scopedFrom, scopedTo)
            if (moved != null) {
                val destination = scopeInTree(moved, toTree)
                val destinationDoc = DocumentFile.fromSingleUri(context, destination)
                if (destinationDoc?.exists() == true && destinationDoc.isFile) {
                    // A non-null URI returned by moveDocument is the provider's
                    // atomic-move confirmation. Do not delete through the stale
                    // source URI: on some providers it aliases the moved document.
                    notifyGalleryIndex(context, destination, scanVisible = !hiddenTarget)
                    return destination
                }
            }
        } catch (_: Exception) { }

        return try {
            val sourceDoc = DocumentFile.fromSingleUri(context, scopedSource) ?: return null
            if (!sourceDoc.exists() || !sourceDoc.isFile) return null
            val originalSize = sourceDoc.length()
            val name = sourceDoc.name?.takeIf { it.isNotBlank() } ?: "ClickNoor-image.jpg"
            val mime = sourceDoc.type?.takeIf { it.isNotBlank() } ?: "image/jpeg"
            val created = DocumentsContract.createDocument(context.contentResolver, scopedTo, mime, name) ?: return null
            var sourceRemoved = false
            try {
                val input = context.contentResolver.openInputStream(scopedSource)
                    ?: throw IllegalStateException("تعذر قراءة الملف الأصلي")
                var copied = 0L
                input.use { src ->
                    val output = context.contentResolver.openOutputStream(created, "w")
                        ?: throw IllegalStateException("تعذر الكتابة في المجلد الهدف")
                    output.use { dst ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = src.read(buffer)
                            if (count < 0) break
                            dst.write(buffer, 0, count)
                            copied += count
                        }
                        dst.flush()
                    }
                }
                if (copied <= 0L || (originalSize > 0L && copied != originalSize))
                    throw IllegalStateException("لم يتم التحقق من اكتمال النسخة؛ تم الاحتفاظ بالصورة الأصلية")
                val createdDoc = DocumentFile.fromSingleUri(context, created)
                    ?: throw IllegalStateException("تعذر التحقق من الصورة المنسوخة")
                if (!createdDoc.exists() || !createdDoc.isFile ||
                    (originalSize > 0L && createdDoc.length() > 0L && createdDoc.length() != originalSize))
                    throw IllegalStateException("النسخة غير مكتملة؛ لم يتم المساس بالصورة الأصلية")
                if (!deleteDocumentSafely(context, scopedSource)) {
                    val originalStillExists = try { sourceDoc.exists() } catch (_: Exception) { true }
                    if (originalStillExists)
                        throw IllegalStateException("تعذر إزالة الصورة الأصلية؛ تم الاحتفاظ بها دون تغيير")
                }
                sourceRemoved = true
                val destination = scopeInTree(created, toTree)
                notifyGalleryIndex(context, destination, scanVisible = !hiddenTarget)
                destination
            } catch (_: Exception) {
                // If the original still exists, remove the temporary copy. If it
                // was already removed, preserve the verified destination.
                val originalStillExists = try { sourceDoc.exists() } catch (_: Exception) { false }
                if (!sourceRemoved && originalStillExists) {
                    try { deleteDocumentSafely(context, created) } catch (_: Exception) {}
                }
                null
            }
        } catch (_: Exception) { null }
    }

    private fun ensureHiddenFolder(parent: DocumentFile): DocumentFile? {
        var folder = parent.findFile(".ClickNoorHidden")
        if (folder == null) folder = parent.createDirectory(".ClickNoorHidden")
        if (folder == null || !folder.isDirectory) return null
        val marker = folder.findFile(".nomedia") ?: folder.createFile("application/octet-stream", ".nomedia")
        if (marker == null) return null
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

    private fun recordGalleryDiagnostic(context: Context, operation: String, reason: String, extra: String = "") {
        try {
            val prefs = context.getSharedPreferences("clicknoor_ai_issues", Context.MODE_PRIVATE)
            val rows = try { JSONArray(prefs.getString("issues", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
            rows.put(JSONObject()
                .put("time", System.currentTimeMillis()).put("status", "failed")
                .put("pathName", "إدارة صور المعرض").put("cycle", 0).put("step", 0)
                .put("stepType", "gallery").put("target", operation)
                .put("description", "تشخيص عملية صور المعرض").put("reason", reason)
                .put("packageName", context.packageName)
                .put("diagnosticReport", "العملية: $operation\\nالسبب التفصيلي: $reason\\nتفاصيل إضافية: $extra"))
            while (rows.length() > 1000) rows.remove(0)
            prefs.edit().putString("issues", rows.toString()).apply()
        } catch (_: Exception) { }
    }

    /** Copy to app-private storage, verify, then remove the original via its SAF grant. */
    @Synchronized
    fun hideImages(context: Context, treeUri: Uri, category: String = "all"): Result {
        ClickNoorDiagnostics.log(context, "gallery", "hide_started", "operation=hide")
        // Keep the exact SAF tree grant for later reads of hidden child documents.
        // Without a persisted grant, the image can be hidden successfully in the
        // current process but become unreadable after Android recreates the app.
        try {
            val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            // Some picker/provider combinations expose only one of the requested
            // modes. Retain each mode independently when it was actually granted.
            try { context.contentResolver.takePersistableUriPermission(
                treeUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            ) } catch (_: Exception) {}
            try { context.contentResolver.takePersistableUriPermission(
                treeUri, android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ) } catch (_: Exception) {}
        } catch (_: Exception) {}
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return Result(false, "تعذر فتح المجلد المحدد.")
        if (!root.exists() || !root.isDirectory)
            return Result(false, "المجلد المحدد غير متاح أو ليس مجلدًا صالحًا.")
        val safeCategory = category.takeIf { it in setOf("all", "girls", "boys", "other") } ?: "all"
        val candidates = ArrayList<Pair<DocumentFile, DocumentFile>>()
        collectImages(root, candidates)
        if (candidates.isEmpty()) return Result(false, "لم يتم العثور على صور ظاهرة داخل المجلد المحدد.")
        val hiddenDirectory = privateStorage(context, "originals")
            ?: return Result(false, "تعذر إنشاء مساحة آمنة داخل التطبيق لحفظ الصور المخفية.")
        val items = read(context)
        prefs(context).edit().putString(SELECTED_ROOT, treeUri.toString()).commit()
        var moved = 0
        var failed = 0
        for ((parent, file) in candidates) {
            val sourceUri = scopeInTree(file.uri, treeUri)
            val id = parent.uri.toString() + "/" + file.uri.toString()
            val baseName = file.name?.takeIf { it.isNotBlank() } ?: "ClickNoor-image.jpg"
            val destination = java.io.File(hiddenDirectory, uniqueFileName(hiddenDirectory, baseName))
            try {
                val originalSize = file.length()
                val input = context.contentResolver.openInputStream(sourceUri)
                    ?: throw IllegalStateException("تعذر قراءة الصورة الأصلية")
                var copied = 0L
                input.use { src ->
                    destination.outputStream().use { dst ->
                        copied = src.copyTo(dst)
                        dst.flush()
                    }
                }
                if (copied <= 0L || destination.length() != copied ||
                    (originalSize > 0L && copied != originalSize))
                    throw IllegalStateException("لم يكتمل نسخ الصورة إلى مساحة التطبيق الآمنة")

                // The source is deleted only after the private copy is complete.
                if (!deleteDocumentSafely(context, sourceUri)) {
                    val originalStillExists = try {
                        DocumentFile.fromSingleUri(context, sourceUri)?.exists() == true
                    } catch (_: Exception) { true }
                    if (originalStillExists)
                        throw IllegalStateException("تعذر حذف الأصل من المعرض؛ تم الإبقاء عليه دون تغيير")
                }
                notifyGalleryIndex(context, sourceUri, scanVisible = false)

                val item = JSONObject()
                    .put("id", id)
                    .put("name", baseName)
                    .put("originalParent", parent.uri.toString())
                    .put("hiddenParent", Uri.fromFile(hiddenDirectory).toString())
                    .put("currentUri", Uri.fromFile(destination).toString())
                    .put("privateStored", true)
                    .put("revealed", false)
                    .put("seen", false)
                    .put("category", safeCategory)
                items.put(item)
                moved++
                save(context, items)
            } catch (e: Exception) {
                recordGalleryDiagnostic(context, "إخفاء الصورة: $baseName", e.message ?: e.javaClass.name,
                    "URI المصدر: $sourceUri\\nالمجلد المحدد: $treeUri\\nنوع الاستثناء: ${e.javaClass.name}")
                // If the original still exists, discard only the private copy.
                val originalStillExists = try {
                    DocumentFile.fromSingleUri(context, sourceUri)?.exists() == true
                } catch (_: Exception) { true }
                if (originalStillExists) try { destination.delete() } catch (_: Exception) {}
                else if (destination.isFile) {
                    // The provider may have removed the source despite returning
                    // a failure. Preserve the only remaining copy and register it.
                    val recovered = JSONObject()
                        .put("id", id).put("name", baseName)
                        .put("originalParent", parent.uri.toString())
                        .put("hiddenParent", Uri.fromFile(hiddenDirectory).toString())
                        .put("currentUri", Uri.fromFile(destination).toString())
                        .put("privateStored", true).put("revealed", false).put("seen", false)
                        .put("category", safeCategory)
                    items.put(recovered)
                    save(context, items)
                    moved++
                    continue
                }
                failed++
            }
        }
        save(context, items)
        return if (moved > 0)
            Result(true, "تم إخفاء $moved صورة وحفظ النسخ الآمنة داخل التطبيق بعد التحقق منها." +
                if (failed > 0) " تعذر إخفاء $failed صورة وبقيت أصولها في المعرض." else "", items.length())
        else Result(false, if (failed > 0) "تعذر إخفاء الصور؛ لم يحذف التطبيق أي صورة لم يتم حفظ نسخة آمنة منها." else "لم يتم العثور على صور جديدة لإخفائها.", items.length())
    }

    fun setRotationDisplayFolder(context: Context, uri: Uri) {
        // The in-app file browser returns file:// URIs. They are ordinary File
        // directories, not SAF tree grants; calling takePersistableUriPermission
        // on them throws and used to close the app when the user tapped "choose".
        if (uri.scheme == "file") {
            val directory = java.io.File(uri.path ?: "")
            if (!directory.exists() || !directory.isDirectory || !directory.canWrite())
                throw IllegalStateException("مجلد عرض الصور غير صالح أو لا يسمح بالكتابة")
            val probe = try { java.io.File.createTempFile(".clicknoor_display_test", ".tmp", directory) }
                catch (e: Exception) { throw IllegalStateException("تعذر اختبار الكتابة في مجلد العرض: ${e.message.orEmpty()}") }
            if (!probe.delete())
                throw IllegalStateException("تعذر حذف ملف اختبار الصلاحية من مجلد العرض")
            prefs(context).edit().putString(DISPLAY_FOLDER, uri.toString()).commit()
            return
        }

        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        val root = DocumentFile.fromTreeUri(context, uri)
            ?: throw IllegalStateException("تعذر فتح مجلد عرض الصور")
        if (!root.exists() || !root.isDirectory)
            throw IllegalStateException("مجلد عرض الصور غير صالح أو لم يعد موجودًا")
        val persisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!persisted)
            throw IllegalStateException("أندرويد لم يمنح صلاحية الكتابة الدائمة لمجلد العرض؛ أعد اختياره")
        val probe = try { root.createFile("application/octet-stream", ".clicknoor_display_test") }
            catch (_: Exception) { null }
            ?: throw IllegalStateException("مجلد العرض لا يسمح بالكتابة؛ اختر مجلدًا عاديًا")
        if (!probe.delete())
            throw IllegalStateException("تعذر حذف ملف اختبار الصلاحية من مجلد العرض")
        prefs(context).edit().putString(DISPLAY_FOLDER, uri.toString()).commit()
    }

    fun getRotationDisplayFolder(context: Context): Uri? {
        val raw = prefs(context).getString(DISPLAY_FOLDER, null) ?: return null
        val uri = try { Uri.parse(raw) } catch (_: Exception) { return null }
        if (uri.scheme == "file") {
            val directory = try { java.io.File(uri.path ?: "") } catch (_: Exception) { return null }
            return uri.takeIf { directory.exists() && directory.isDirectory && directory.canWrite() }
        }
        val granted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return null
        return try {
            DocumentFile.fromTreeUri(context, uri)?.takeIf { it.exists() && it.isDirectory }?.let { uri }
        } catch (_: Exception) { null }
    }

    private fun openImageInput(context: Context, uri: Uri, sourceTree: Uri? = null): java.io.InputStream? {
        if (uri.scheme == "file") {
            return try { java.io.FileInputStream(java.io.File(uri.path ?: "")) } catch (_: Exception) { null }
        }
        // A SAF document URI may have been stored without its tree grant, or
        // may need to be rebuilt using the exact tree embedded in that URI.
        // Try the original URI first, then its own embedded grant, and only
        // then the parent folder's grant. Never substitute the currently
        // selected gallery folder for an older image's original tree.
        val candidates = LinkedHashSet<Uri>()
        candidates.add(uri)
        embeddedTree(uri)?.let { exactTree ->
            candidates.add(scopeInTree(uri, exactTree))
        }
        if (sourceTree != null) candidates.add(scopeInTree(uri, sourceTree))
        // Legacy SAF-hidden entries may still be readable through the exact
        // gallery tree selected when they were hidden, even when their saved
        // hiddenParent grant is stale or was stored as a child-tree URI.
        // Match extractAllTo(): try the persisted selected root only after the
        // URI's own embedded grant and its saved parent grant have failed.
        val selectedRoot = prefs(context).getString(SELECTED_ROOT, null)?.let {
            try { Uri.parse(it) } catch (_: Exception) { null }
        }
        if (selectedRoot != null) candidates.add(scopeInTree(uri, selectedRoot))
        for (candidate in candidates) {
            val stream = try { context.contentResolver.openInputStream(candidate) } catch (_: Exception) { null }
            if (stream != null) return stream
        }
        return null
    }

    /**
     * Older hidden-library entries can retain a stale child content URI even
     * though the app still has permission to the hidden parent folder. Resolve
     * the exact child by its saved filename through that parent's SAF tree.
     */
    private fun resolveStoredImageUri(context: Context, current: Uri, parent: Uri, fileName: String): Uri {
        if (current.scheme == "file") return current
        val tree = treeForParent(context, parent) ?: return current
        val direct = listOf(current, scopeInTree(current, tree))
        for (candidate in direct) {
            if (openImageInput(context, candidate, tree)?.use { true } == true) return candidate
        }
        val scopedParent = scopeInTree(parent, tree)
        val parentId = try {
            if (scopedParent.toString().contains("/document/"))
                DocumentsContract.getDocumentId(scopedParent)
            else if (DocumentsContract.isTreeUri(scopedParent))
                DocumentsContract.getTreeDocumentId(scopedParent)
            else DocumentsContract.getDocumentId(scopedParent)
        } catch (_: Exception) { return current }
        val childrenUri = try {
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        } catch (_: Exception) { return current }
        return try {
            // Legacy hidden files are stored one level below the selected root
            // (inside .ClickNoorHidden). A direct-child-only lookup misses them
            // when an older SAF document URI has gone stale. Walk a small,
            // bounded directory tree and accept only a readable exact filename.
            val visited = HashSet<String>()
            fun findReadable(folderId: String, depth: Int): Uri? {
                if (depth > 4 || !visited.add(folderId)) return null
                val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
                return context.contentResolver.query(
                    childUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null, null, null
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    var match: Uri? = null
                    while (cursor.moveToNext() && match == null) {
                        if (idColumn < 0) continue
                        val documentId = cursor.getString(idColumn).orEmpty()
                        if (documentId.isBlank()) continue
                        val name = if (nameColumn >= 0) cursor.getString(nameColumn).orEmpty() else ""
                        val mime = if (mimeColumn >= 0) cursor.getString(mimeColumn).orEmpty() else ""
                        val found = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                        if (name == fileName && mime != DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (openImageInput(context, found, tree)?.use { true } == true) match = found
                        } else if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            match = findReadable(documentId, depth + 1)
                        }
                    }
                    match
                }
            }
            findReadable(parentId, 0) ?: current
        } catch (_: Exception) { current }
    }

    /**
     * Return true only when the saved hidden parent can be listed successfully
     * and the exact filename is absent. A failed/null provider query is unknown,
     * never proof that the user's image is corrupt or missing.
     */
    private fun isMissingFromReadableHiddenParent(context: Context, parent: Uri, fileName: String): Boolean {
        if (fileName.isBlank()) return false
        // App-private hidden folders use file:// parents rather than SAF trees.
        // Confirm absence directly when the directory itself is readable; this
        // prevents stale metadata rows from being counted as failed extractions.
        if (parent.scheme == "file") {
            return try {
                val directory = java.io.File(parent.path ?: return false)
                if (!directory.isDirectory || !directory.canRead()) false
                else {
                    val hiddenFile = java.io.File(directory, fileName)
                    // Existing but unreadable files are retained; only confirmed
                    // absence from a readable parent is treated as a stale record.
                    !hiddenFile.exists()
                }
            } catch (_: Exception) { false }
        }
        val tree = treeForParent(context, parent) ?: return false
        return try {
            val scopedParent = scopeInTree(parent, tree)
            val parentId = if (scopedParent.toString().contains("/document/"))
                DocumentsContract.getDocumentId(scopedParent)
            else if (DocumentsContract.isTreeUri(scopedParent))
                DocumentsContract.getTreeDocumentId(scopedParent)
            else DocumentsContract.getDocumentId(scopedParent)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val cursor = context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            ) ?: return false
            cursor.use {
                val nameColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (nameColumn < 0) return false
                var found = false
                while (it.moveToNext()) {
                    if (it.getString(nameColumn).orEmpty() == fileName) {
                        found = true
                        break
                    }
                }
                !found
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Validate managed entries before rotation. Missing, empty, or genuinely
     * undecodable stored images are removed from the private library immediately
     * so one stale row cannot randomly break a route repetition. A provider
     * read/permission failure is treated as temporary and is NOT destructive.
     */
    @Synchronized
    private fun pruneCorruptHiddenItems(context: Context): JSONArray {
        val items = read(context)
        val kept = JSONArray()
        var removed = 0
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val rawUri = item.optString("currentUri")
            val uri = try { Uri.parse(rawUri) } catch (_: Exception) { null }
            if (uri == null || rawUri.isBlank()) {
                removed++
                continue
            }
            val sourceParent = if (item.optBoolean("revealed", false) && item.optString("displayUri").isBlank())
                getRotationDisplayFolder(context) ?: Uri.parse(item.optString("originalParent"))
            else Uri.parse(item.optString("hiddenParent"))
            val resolved = if (uri.scheme == "file") uri
                else resolveStoredImageUri(context, uri, sourceParent, item.optString("name"))
            var definitelyInvalid = false
            var accessUnavailable = false
            try {
                val stream = if (resolved.scheme == "file") {
                    val file = java.io.File(resolved.path ?: "")
                    if (!file.isFile || !file.canRead() || file.length() <= 0L) {
                        definitelyInvalid = true
                        null
                    } else java.io.FileInputStream(file)
                } else {
                    openImageInput(context, resolved, treeForParent(context, sourceParent)).also {
                        if (it == null) {
                            // Do not keep phantom rows forever when the SAF link is stale:
                            // prune only if the exact hidden parent is readable and confirms
                            // that this exact filename is no longer present.
                            if (isMissingFromReadableHiddenParent(context, sourceParent, item.optString("name"))) {
                                definitelyInvalid = true
                            } else {
                                accessUnavailable = true
                            }
                        }
                    }
                }
                if (stream != null) {
                    val extension = item.optString("name").substringAfterLast('.', "").lowercase()
                    val needsBitmapDecode = extension in setOf("jpg","jpeg","png","webp","gif","bmp")
                    stream.use { input ->
                        if (needsBitmapDecode) {
                            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 16 }
                            val bitmap = try { android.graphics.BitmapFactory.decodeStream(input, null, options) }
                                catch (_: Exception) { null }
                            if (bitmap == null) definitelyInvalid = true else bitmap.recycle()
                        } else {
                            // For formats not consistently supported by BitmapFactory
                            // (HEIC/HEIF/TIFF/DNG), require a readable, non-empty stream.
                            if (input.read() < 0) definitelyInvalid = true
                        }
                    }
                }
            } catch (_: SecurityException) {
                accessUnavailable = true
            } catch (_: Exception) {
                // A provider I/O exception can be transient; do not delete user data.
                accessUnavailable = true
            }
            if (definitelyInvalid) {
                // Remove only the confirmed bad hidden source; never touch the
                // user's original folder or a separate display copy here.
                try {
                    if (resolved.scheme == "file") java.io.File(resolved.path ?: "").delete()
                    else deleteStoredUri(context, resolved)
                } catch (_: Exception) {}
                val display = item.optString("displayUri")
                if (display.isNotBlank()) {
                    try { deleteStoredUri(context, Uri.parse(display)) } catch (_: Exception) {}
                }
                removed++
                recordGalleryDiagnostic(context, "تنظيف صورة مخفية تالفة: " + item.optString("name"),
                    "تم استبعاد سجل صورة مخفية لأن الملف فارغ أو لا يمكن فك ترميزه",
                    "URI: $resolved")
            } else {
                if (resolved != uri && !accessUnavailable) item.put("currentUri", resolved.toString())
                kept.put(item)
            }
        }
        if (removed > 0) save(context, kept, prefs(context).getString(LAST, "").orEmpty())
        return if (removed > 0) kept else items
    }

    private fun imageMime(context: Context, uri: Uri, name: String): String {
        val fromProvider = try { context.contentResolver.getType(uri) } catch (_: Exception) { null }
        if (!fromProvider.isNullOrBlank()) return fromProvider
        return when (name.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "bmp" -> "image/bmp"
            else -> "image/jpeg"
        }
    }

    private fun uniqueFileName(directory: java.io.File, fileName: String): String {
        val base = fileName.ifBlank { "ClickNoor-image.jpg" }
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        var candidate = base
        var suffix = 1
        while (java.io.File(directory, candidate).exists()) {
            candidate = stem + "_" + suffix + ext
            suffix++
        }
        return candidate
    }

    private fun transferToFolder(context: Context, sourceUri: Uri, sourceParent: Uri, targetTree: Uri, fileName: String, preserveSource: Boolean = false): Uri? {
        lastTransferFailure = ""
        val sourceTree = treeForParent(context, sourceParent)
        val scopedSource = if (sourceUri.scheme == "file") sourceUri else scopeInTree(sourceUri, sourceTree)
        // Reuse the verified SAF move path when both folders are document-provider locations.
        if (sourceUri.scheme != "file" && targetTree.scheme != "file" && !preserveSource) {
            return move(context, scopedSource, sourceParent, targetTree)
        }
        // A display copy must never use moveDocument: the hidden source stays
        // in the library so the next cycle and restore operation can still read it.
        val baseName = fileName.ifBlank { "ClickNoor-image.jpg" }
        val source = openImageInput(context, sourceUri, sourceTree)
            ?: openImageInput(context, scopedSource, sourceTree)
            ?: run {
                lastTransferFailure = "تعذر فتح الصورة المخفية للقراءة بعد تجربة رابطها الأصلي وصلاحية مجلدها؛ URI=" + sourceUri
                return null
            }
        val mime = imageMime(context, sourceUri, baseName)
        val originalSize = if (sourceUri.scheme == "file") {
            try { java.io.File(sourceUri.path ?: "").length() } catch (_: Exception) { 0L }
        } else {
            try { DocumentFile.fromSingleUri(context, scopedSource)?.length() ?: 0L } catch (_: Exception) { 0L }
        }

        // In-app folder manager destinations use file:// and are written directly.
        if (targetTree.scheme == "file") {
            val directory = java.io.File(targetTree.path ?: "")
            if ((!directory.exists() && !directory.mkdirs()) || !directory.isDirectory || !directory.canWrite()) {
                try { source.close() } catch (_: Exception) {}
                lastTransferFailure = "مجلد العرض file:// غير قابل للكتابة أو تعذر إنشاؤه: " + directory.absolutePath
                return null
            }
            val destination = java.io.File(directory, uniqueFileName(directory, baseName))
            var sourceRemoved = false
            return try {
                var copied = 0L
                source.use { input ->
                    destination.outputStream().use { output ->
                        copied = input.copyTo(output)
                        output.flush()
                    }
                }
                if (copied <= 0L || (originalSize > 0L && copied != originalSize) || destination.length() != copied)
                    throw IllegalStateException("لم يتم التحقق من اكتمال الصورة المنقولة")
                if (!preserveSource) {
                    val deleted = if (sourceUri.scheme == "file") {
                        try { java.io.File(sourceUri.path ?: "").delete() } catch (_: Exception) { false }
                    } else deleteDocumentSafely(context, scopedSource)
                    if (!deleted) {
                        val sourceStillExists = if (sourceUri.scheme == "file") {
                            try { java.io.File(sourceUri.path ?: "").exists() } catch (_: Exception) { true }
                        } else try { DocumentFile.fromSingleUri(context, scopedSource)?.exists() == true } catch (_: Exception) { true }
                        if (sourceStillExists) throw IllegalStateException("تعذر إزالة المصدر؛ تم الاحتفاظ به دون تغيير")
                    }
                    sourceRemoved = true
                }
                Uri.fromFile(destination).also { notifyGalleryIndex(context, it, scanVisible = !isHiddenDestination(it)) }
            } catch (e: Exception) {
                lastTransferFailure = "فشل النسخ إلى مجلد file://: " + (e.message ?: e.javaClass.simpleName)
                if (!sourceRemoved) try { destination.delete() } catch (_: Exception) {}
                null
            }
        }

        // targetTree can be a real SAF tree URI or a child-folder document URI.
        val libraryTree = prefs(context).getString(SELECTED_ROOT, null)?.let { Uri.parse(it) }
        val targetParent = scopeInTree(targetTree, treeForParent(context, targetTree) ?: libraryTree)
        val isTree = try { DocumentsContract.isTreeUri(targetTree) } catch (_: Exception) { false }
        var createdUri: Uri? = null
        var createdDoc: DocumentFile? = null
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        val ext = if (dot > 0) baseName.substring(dot) else ""
        for (suffix in 0..99) {
            val candidate = if (suffix == 0) baseName else "${stem}_${suffix}${ext}"
            // Prefer DocumentsContract against the tree-scoped parent URI.
            // DocumentFile.createFile is unreliable on some SAF providers for
            // arbitrary user-selected folders, even when the picker granted write
            // access. Fall back to DocumentFile only if the provider rejects it.
            createdUri = try {
                DocumentsContract.createDocument(context.contentResolver, targetParent, mime, candidate)
            } catch (_: Exception) { null }
            if (createdUri == null && isTree) {
                val target = try { DocumentFile.fromTreeUri(context, targetTree) } catch (_: Exception) { null }
                if (target != null) {
                    if (try { target.findFile(candidate) != null } catch (_: Exception) { false }) continue
                    createdDoc = try { target.createFile(mime, candidate) } catch (_: Exception) { null }
                    createdUri = createdDoc?.uri
                }
            }
            if (createdUri != null) break
        }
        val destinationUri = createdUri ?: run {
            try { source.close() } catch (_: Exception) {}
            lastTransferFailure = "مزود مجلد العرض رفض إنشاء ملف جديد داخل: " + targetParent
            return null
        }
        var sourceRemoved = false
        return try {
            var copied = 0L
            source.use { input ->
                val output = context.contentResolver.openOutputStream(destinationUri, "w")
                    ?: throw IllegalStateException("المجلد المحدد لا يسمح بإنشاء ملف")
                output.use { destination ->
                    copied = input.copyTo(destination)
                    destination.flush()
                }
            }
            if (copied <= 0L || (originalSize > 0L && copied != originalSize))
                throw IllegalStateException("لم يتم التحقق من اكتمال الصورة المنقولة")
            // Some SAF providers (including folders selected through Android's
            // picker) create the document successfully but return incomplete
            // metadata from DocumentFile.fromSingleUri. Verify the actual bytes
            // through ContentResolver instead; this also works when the display
            // folder is the same tree as the original library folder.
            val verifiedBytes = try {
                context.contentResolver.openInputStream(destinationUri)?.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                    }
                    total
                } ?: -1L
            } catch (_: Exception) { -1L }
            if (verifiedBytes <= 0L || verifiedBytes != copied)
                throw IllegalStateException("تعذر التحقق من اكتمال الصورة داخل مجلد العرض")
            if (!preserveSource) {
                val deleted = if (sourceUri.scheme == "file") {
                    try { java.io.File(sourceUri.path ?: "").delete() } catch (_: Exception) { false }
                } else deleteDocumentSafely(context, scopedSource)
                if (!deleted) {
                    val sourceStillExists = if (sourceUri.scheme == "file") {
                        try { java.io.File(sourceUri.path ?: "").exists() } catch (_: Exception) { true }
                    } else try { DocumentFile.fromSingleUri(context, scopedSource)?.exists() == true } catch (_: Exception) { true }
                    if (sourceStillExists) throw IllegalStateException("تعذر إزالة المصدر؛ تم الاحتفاظ به دون تغيير")
                }
                sourceRemoved = true
            }
            notifyGalleryIndex(context, destinationUri, scanVisible = !isHiddenDestination(targetParent))
            destinationUri
        } catch (e: Exception) {
            lastTransferFailure = "فشل الكتابة/التحقق داخل مجلد SAF: " + (e.message ?: e.javaClass.simpleName) + " | المجلد=" + targetTree
            // Do not remove the verified destination if the source was already removed.
            if (!sourceRemoved) {
                try {
                    if (createdDoc != null) createdDoc?.delete()
                    else deleteDocumentSafely(context, destinationUri)
                } catch (_: Exception) {}
            }
            null
        }
    }

    private fun restoreFileToDocumentParent(context: Context, fileUri: Uri, parentUri: Uri, fileName: String): Boolean {
        val file = try { java.io.File(fileUri.path ?: "") } catch (_: Exception) { return false }
        if (!file.isFile) return false
        val parent = scopeInTree(parentUri, treeForParent(context, parentUri))
        val mime = imageMime(context, fileUri, fileName)
        val destination = try { DocumentsContract.createDocument(context.contentResolver, parent, mime, fileName) } catch (_: Exception) { null } ?: return false
        return try {
            var copied = 0L
            java.io.FileInputStream(file).use { input ->
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    copied = input.copyTo(output)
                    output.flush()
                } ?: throw IllegalStateException("تعذر الكتابة في المجلد الأصلي")
            }
            val destinationDoc = DocumentFile.fromSingleUri(context, destination)
            if (copied != file.length() || destinationDoc == null || !destinationDoc.exists() ||
                (destinationDoc.length() > 0L && destinationDoc.length() != copied))
                throw IllegalStateException("لم يتم التحقق من اكتمال الصورة المستعادة")
            if (!file.delete()) throw IllegalStateException("تعذر إزالة النسخة المؤقتة")
            notifyGalleryIndex(context, destination, scanVisible = true)
            true
        } catch (_: Exception) {
            try { DocumentsContract.deleteDocument(context.contentResolver, destination) } catch (_: Exception) {}
            false
        }
    }

    /** Called once after each completed route repetition (success or failure). */
    @Synchronized
    fun rotateForNextCycle(context: Context): Result {
        ClickNoorDiagnostics.log(context, "gallery", "rotate_started", "operation=rotate")
        if (!prefs(context).getBoolean(ENABLED, false)) return Result(true, "التدوير التلقائي متوقف.")
        val items = pruneCorruptHiddenItems(context)
        val category = getRotationCategory(context)
        val eligible = (0 until items.length()).filter { index ->
            val item = items.optJSONObject(index) ?: return@filter false
            category == "all" || item.optString("category", "all") == "all" || item.optString("category", "all") == category
        }
        if (eligible.isEmpty()) return Result(false, "لا توجد صور متاحة في القسم المحدد لعرضها.", 0)

        val displayFolder = getRotationDisplayFolder(context)
            ?: return Result(false, "حدد مجلد عرض الصور أولًا من زر «تحديد مجلد عرض الصور مع كل تكرار».", items.length())

        // Remove the previous display copy. App-private originals stay untouched;
        // legacy SAF-managed items are moved back using their original behavior.
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (!item.optBoolean("revealed", false)) continue
            val displayText = item.optString("displayUri")
            if (displayText.isNotBlank()) {
                val displayUri = Uri.parse(displayText)
                if (uriExists(context, displayUri) && !deleteStoredUri(context, displayUri))
                    return Result(false, "تعذر إزالة نسخة العرض السابقة؛ بقيت الصورة المخفية محفوظة كما هي.", items.length())
                item.put("revealed", false).remove("displayUri")
                save(context, items)
                continue
            }
            // Compatibility with older builds that moved non-private images into
            // the display folder instead of keeping a separate display copy.
            if (item.optBoolean("privateStored", false)) {
                item.put("revealed", false)
                save(context, items)
                continue
            }
            val current = Uri.parse(item.optString("currentUri"))
            val previousStillExists = uriExists(context, current)
            if (!previousStillExists) {
                item.put("revealed", false)
                save(context, items)
                continue
            }
            val previousParent = if (current.scheme == "file") current else
                (getRotationDisplayFolder(context) ?: Uri.parse(item.optString("originalParent")))
            val moved = transferToFolder(context, current, previousParent, Uri.parse(item.optString("hiddenParent")), item.optString("name"))
                ?: return Result(false, "تعذر إعادة إخفاء الصورة السابقة الموجودة فعليًا؛ لم يتم حذفها أو استبدالها.", items.length())
            item.put("currentUri", moved.toString()).put("revealed", false)
            save(context, items)
        }

        var unseen = eligible.filter { items.optJSONObject(it)?.optBoolean("seen", false) != true }
        if (unseen.isEmpty()) {
            for (i in eligible) items.optJSONObject(i)?.put("seen", false)
            unseen = eligible
        }
        val last = prefs(context).getString(LAST, "").orEmpty()
        var candidates = unseen.filter { key(items.optJSONObject(it) ?: JSONObject()) != last }
        if (candidates.isEmpty()) candidates = unseen
        val selected = candidates[SecureRandom().nextInt(candidates.size)]
        val item = items.getJSONObject(selected)
        val currentRaw = Uri.parse(item.optString("currentUri"))
        val hiddenParent = Uri.parse(item.optString("hiddenParent"))
        val current = resolveStoredImageUri(context, currentRaw, hiddenParent, item.optString("name"))
        if (current != currentRaw) {
            item.put("currentUri", current.toString())
            save(context, items)
        }
        // Always copy into the independently selected display folder. Keep the
        // managed hidden source untouched so it can be restored to its own folder
        // later and so the display folder need not share its original tree/provider.
        val displayCopy = transferToFolder(
            context, current, Uri.parse(item.optString("hiddenParent")), displayFolder,
            item.optString("name"), preserveSource = true
        ) ?: run {
            val reason = lastTransferFailure.ifBlank { "لم يحدد مزود الملفات سبب الفشل" }
            recordGalleryDiagnostic(context, "نسخ الصورة إلى مجلد العرض: ${item.optString("name")}", reason,
                "URI المصدر: $current\\nURI مجلد العرض: $displayFolder\\nURI المجلد المخفي: $hiddenParent")
            return Result(false, "تعذر نسخ الصورة إلى مجلد العرض. السبب: $reason", items.length())
        }
        item.put("displayUri", displayCopy.toString())
            .put("revealed", true).put("seen", true)
        val selectedKey = key(item)
        save(context, items, selectedKey)
        return Result(true, "تم عرض صورة جديدة في مجلد العرض المحدد. المتبقي في هذه الدورة: " +
            eligible.count { items.optJSONObject(it)?.optBoolean("seen", false) != true } +
            " من " + eligible.size, eligible.size)
    }

    /** Copy every managed image into a user-selected phone folder, then remove its hidden/original source. */
    @Synchronized
    fun extractAllTo(context: Context, targetDirectory: java.io.File): Result {
        ClickNoorDiagnostics.log(context, "gallery", "extract_started", "operation=extract")
        if (!targetDirectory.exists() || !targetDirectory.isDirectory || !targetDirectory.canWrite()) {
            return Result(false, "مجلد الاستخراج غير صالح أو لا يمكن الكتابة داخله.", read(context).length())
        }
        // Prune confirmed stale SAF records before reporting extraction totals.
        // This prevents deleted/nonexistent document links from being counted
        // as real images and then reported as failed extractions.
        val items = pruneCorruptHiddenItems(context)
        if (items.length() == 0) return Result(false, "لا توجد صور مخفية فعلية لاستخراجها.", 0)
        val remaining = JSONArray()
        var extracted = 0
        var failed = 0
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optBoolean("revealed", false) && item.optString("displayUri").isNotBlank()) {
                val displayUri = Uri.parse(item.optString("displayUri"))
                if (uriExists(context, displayUri) && !deleteStoredUri(context, displayUri)) {
                    remaining.put(item); failed++; continue
                }
                item.put("revealed", false).remove("displayUri")
                save(context, items)
            }
            val currentRaw = Uri.parse(item.optString("currentUri"))
            val current = if (item.optBoolean("privateStored", false)) currentRaw else treeScoped(context, currentRaw)
            if (current.scheme == "file") {
                val sourceFile = try { java.io.File(current.path ?: "") } catch (_: Exception) { null }
                if (sourceFile == null || !sourceFile.isFile) {
                    remaining.put(item); failed++; continue
                }
                val baseName = item.optString("name").ifBlank { sourceFile.name }
                val dot = baseName.lastIndexOf('.')
                val stem = if (dot > 0) baseName.substring(0, dot) else baseName
                val ext = if (dot > 0) baseName.substring(dot) else ""
                var destination = java.io.File(targetDirectory, baseName)
                var suffix = 1
                while (destination.exists()) { destination = java.io.File(targetDirectory, stem + "_" + suffix + ext); suffix++ }
                try {
                    sourceFile.copyTo(destination, overwrite = false)
                    if (!destination.isFile || destination.length() != sourceFile.length())
                        throw IllegalStateException("لم يتم التحقق من اكتمال نسخة الاستخراج")
                    if (!sourceFile.delete()) throw IllegalStateException("تعذر إزالة الملف من مجلد العرض")
                    notifyGalleryIndex(context, Uri.fromFile(destination), scanVisible = true)
                    extracted++
                } catch (_: Exception) {
                    try { destination.delete() } catch (_: Exception) {}
                    remaining.put(item); failed++
                }
                continue
            }
            val source = try { DocumentFile.fromSingleUri(context, current) } catch (_: Exception) { null }
            if (source == null || !source.exists()) {
                // A stale SAF row is removable only when its own saved hidden
                // parent can still be listed and confirms the exact filename
                // is absent. If access is denied or provider status is unknown,
                // preserve the record for a later retry.
                val hiddenParent = try { Uri.parse(item.optString("hiddenParent")) } catch (_: Exception) { Uri.EMPTY }
                val confirmedMissing = hiddenParent != Uri.EMPTY &&
                    isMissingFromReadableHiddenParent(context, hiddenParent, item.optString("name"))
                if (!confirmedMissing) {
                    remaining.put(item)
                    failed++
                } else {
                    recordGalleryDiagnostic(context,
                        "استبعاد سجل صورة غير موجودة أثناء الاستخراج: " + item.optString("name"),
                        "المجلد المخفي قابل للقراءة لكنه لا يحتوي على الملف المسجل",
                        "URI: $current\\nالمجلد: $hiddenParent")
                }
                continue
            }
            val baseName = item.optString("name").ifBlank { source.name ?: "image" }
            val dot = baseName.lastIndexOf('.')
            val stem = if (dot > 0) baseName.substring(0, dot) else baseName
            val ext = if (dot > 0) baseName.substring(dot) else ""
            var destination = java.io.File(targetDirectory, baseName)
            var suffix = 1
            while (destination.exists()) {
                destination = java.io.File(targetDirectory, "${stem}_${suffix}${ext}")
                suffix++
            }
            try {
                val originalSize = source.length()
                var copied = 0L
                val input = context.contentResolver.openInputStream(current)
                    ?: throw IllegalStateException("تعذر قراءة الصورة")
                input.use { stream ->
                    destination.outputStream().use { output ->
                        copied = stream.copyTo(output)
                        output.flush()
                    }
                }
                if (copied <= 0L || (originalSize > 0L && copied != originalSize) ||
                    (destination.length() > 0L && destination.length() != copied))
                    throw IllegalStateException("لم يتم التحقق من اكتمال نسخة الاستخراج")
                if (!source.delete()) {
                    destination.delete()
                    throw IllegalStateException("تعذر إزالة النسخة المخفية بعد نسخها")
                }
                notifyGalleryIndex(context, Uri.fromFile(destination), scanVisible = true)
                extracted++
            } catch (_: Exception) {
                try { destination.delete() } catch (_: Exception) {}
                remaining.put(item)
                failed++
            }
        }
        save(context, remaining, "")
        if (remaining.length() == 0) {
            prefs(context).edit().putBoolean(ENABLED, false).remove(SELECTED_ROOT).apply()
        }
        return Result(failed == 0,
            "تم استخراج $extracted صورة إلى: ${targetDirectory.absolutePath}" +
                if (failed > 0) " وتعذر استخراج $failed صورة؛ بقيت محفوظة ويمكن إعادة المحاولة." else "",
            remaining.length())
    }

    /**
     * Permanently delete all images managed as hidden originals. Unreadable SAF
     * entries are retained rather than silently orphaning user data.
     */
    @Synchronized
    fun deleteAllHidden(context: Context): Result {
        ClickNoorDiagnostics.log(context, "gallery", "delete_started", "operation=delete")
        val items = read(context)
        var deletedRecords = 0
        var inaccessible = 0
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val uris = listOf(item.optString("currentUri"), item.optString("displayUri"))
                .filter { it.isNotBlank() }.distinct()
            for (raw in uris) {
                val uri = try { Uri.parse(raw) } catch (_: Exception) { continue }
                try {
                    if (uri.scheme == "file") {
                        val file = java.io.File(uri.path ?: "")
                        if (file.exists() && !file.delete()) inaccessible++
                    } else if (!deleteStoredUri(context, uri)) {
                        // This is an intentional full reset: clear the stale app
                        // record even if Android no longer grants access to an old SAF item.
                        inaccessible++
                    }
                } catch (_: Exception) { inaccessible++ }
            }
            deletedRecords++
        }
        // Remove any unindexed leftovers from ClickNoor's private hidden-originals
        // store. Downloaded Google-library images are in a separate directory.
        val originals = privateStorage(context, "originals")
        var privateFilesLeft = 0
        try {
            originals?.listFiles()?.forEach { file ->
                if (file.isFile && !file.delete()) privateFilesLeft++
            }
        } catch (_: Exception) { privateFilesLeft++ }
        save(context, JSONArray(), "")
        prefs(context).edit().putBoolean(ENABLED, false).apply()
        val failures = inaccessible + privateFilesLeft
        return Result(failures == 0,
            "تم مسح $deletedRecords سجلًا من الصور المخفية وحذف الملفات التي أمكن الوصول إليها." +
                if (failures > 0) " تعذر حذف $failures ملفًا فعليًا بسبب صلاحيات أندرويد؛ لكن تم تصفير قائمة الصور المخفية والعداد داخل التطبيق." else "",
            0)
    }

    /** Restore every managed image into the exact folder tree selected by the user. */
    @Synchronized
    fun restoreAll(context: Context): Result {
        ClickNoorDiagnostics.log(context, "gallery", "restore_started", "operation=restore")
        val items = read(context)
        // Each image remembers its own original SAF tree in its stored URI.
        // Do not validate or rebind every old image against the latest selected root.
        val libraryTree = prefs(context).getString(SELECTED_ROOT, null)?.let { Uri.parse(it) }
        var restored = 0
        var blocked = 0
        val remaining = JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val revealed = item.optBoolean("revealed", false)
            val originalParent = Uri.parse(item.optString("originalParent"))
            if (revealed && item.optString("displayUri").isNotBlank()) {
                val displayUri = Uri.parse(item.optString("displayUri"))
                if (uriExists(context, displayUri) && !deleteStoredUri(context, displayUri)) {
                    remaining.put(item); blocked++; continue
                }
                item.put("revealed", false).remove("displayUri")
            }
            if (item.optBoolean("privateStored", false)) {
                val privateSource = Uri.parse(item.optString("currentUri"))
                if (privateSource.scheme == "file" &&
                    restoreFileToDocumentParent(context, privateSource, originalParent, item.optString("name"))) {
                    restored++
                } else {
                    remaining.put(item); blocked++
                }
                continue
            }
            // New records keep their hidden source in hiddenParent while the
            // independently selected display folder contains only displayUri.
            // Old records without displayUri may still have been moved there.
            val sourceParent = if (revealed && item.optString("displayUri").isBlank())
                getRotationDisplayFolder(context) ?: originalParent
            else Uri.parse(item.optString("hiddenParent"))
            val sourceTree = treeForParent(context, sourceParent)
            val currentRaw = Uri.parse(item.optString("currentUri"))
            val current = if (currentRaw.scheme == "file") currentRaw else scopeInTree(currentRaw, sourceTree)

            if (current.scheme == "file") {
                val restoredToOriginal = restoreFileToDocumentParent(
                    context, current, originalParent, item.optString("name")
                )
                if (restoredToOriginal) restored++ else { remaining.put(item); blocked++ }
                continue
            }

            val existing = try { DocumentFile.fromSingleUri(context, current)?.exists() == true } catch (_: Exception) { false }
            if (!existing) {
                remaining.put(item)
                blocked++
                continue
            }

            val target = scopeInTree(originalParent, treeForParent(context, originalParent) ?: libraryTree)
            if (sourceParent.toString() == originalParent.toString()) {
                restored++
                continue
            }
            val moved = move(context, current, sourceParent, target)
            if (moved != null) {
                item.put("currentUri", moved.toString()).put("revealed", false)
                restored++
            } else {
                remaining.put(item)
                blocked++
            }
        }
        save(context, remaining, "")
        if (remaining.length() == 0) prefs(context).edit().putBoolean(ENABLED, false).remove(SELECTED_ROOT).apply()
        return Result(blocked == 0,
            "تمت استعادة $restored صورة إلى مجلداتها الأصلية." +
                if (blocked > 0) " تعذر استعادة $blocked صورة؛ لم تُحذف من مكانها الحالي ويمكن إعادة المحاولة." else "",
            remaining.length())
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()
    }
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    fun setRotationCategory(context: Context, category: String) {
        val safe = category.takeIf { it in setOf("all", "girls", "boys", "other") } ?: "all"
        prefs(context).edit().putString(ROTATION_CATEGORY, safe).apply()
    }

    fun getRotationCategory(context: Context): String =
        prefs(context).getString(ROTATION_CATEGORY, "all")?.takeIf { it in setOf("all", "girls", "boys", "other") } ?: "all"

    fun countForRotationCategory(context: Context): Int {
        val category = getRotationCategory(context)
        // Use the same verified/pruned source of truth as the gallery list.
        val items = pruneCorruptHiddenItems(context)
        return (0 until items.length()).count { index ->
            val item = items.optJSONObject(index) ?: return@count false
            category == "all" || item.optString("category", "all") == "all" || item.optString("category", "all") == category
        }
    }

    fun listHiddenImages(context: Context): List<HiddenImage> {
        val items = pruneCorruptHiddenItems(context)
        val result = ArrayList<HiddenImage>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val raw = item.optString("currentUri")
            if (raw.isBlank()) continue
            val uri = try { Uri.parse(raw) } catch (_: Exception) { continue }
            val sourceParent = if (item.optBoolean("revealed", false) && item.optString("displayUri").isBlank())
                getRotationDisplayFolder(context) ?: Uri.parse(item.optString("originalParent"))
            else Uri.parse(item.optString("hiddenParent"))
            // Resolve legacy SAF entries by their saved parent and filename,
            // exactly as the rotation path does. A stale currentUri must not
            // hide a still-readable image from the library screen.
            val resolved = if (uri.scheme == "file") uri
                else resolveStoredImageUri(context, uri, sourceParent, item.optString("name"))
            if (resolved.scheme == "file") {
                val file = try { java.io.File(resolved.path ?: "") } catch (_: Exception) { null }
                if (file != null && file.isFile && file.canRead()) {
                    result.add(HiddenImage(item.optString("name", file.name), resolved, item.optBoolean("revealed", false)))
                }
            } else {
                val readable = openImageInput(context, resolved, treeForParent(context, sourceParent))
                    ?.use { true } == true
                if (readable) {
                    result.add(HiddenImage(item.optString("name", "صورة"), resolved, item.optBoolean("revealed", false)))
                }
            }
        }
        return result
    }

    /** Persist the shared gallery root selected for the smart image library. */
    fun setLibraryFolder(context: Context, treeUri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, flags)
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("تعذر فتح مجلد مكتبة الصور؛ أعد اختيار المجلد من مدير الملفات")
        if (!root.exists() || !root.isDirectory)
            throw IllegalStateException("المجلد المحدد غير موجود أو ليس مجلدًا صالحًا")
        val persisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission && it.isWritePermission
        }
        if (!persisted)
            throw IllegalStateException("أندرويد لم يمنح التطبيق صلاحية قراءة وكتابة دائمة لهذا المجلد؛ اختر مجلدًا عاديًا")
        // Verify actual provider write access now, rather than saving a stale or
        // read-only tree and failing later during image handling.
        val probe = try { root.createFile("application/octet-stream", ".clicknoor_write_test") }
            catch (e: Exception) { null }
        if (probe == null)
            throw IllegalStateException("المجلد يفتح للقراءة لكنه لا يسمح بالكتابة؛ اختر مجلدًا آخر")
        if (!probe.delete())
            throw IllegalStateException("تم اختبار الكتابة لكن تعذر حذف ملف الاختبار؛ اختر مجلدًا آخر")
        // Keep the download library separate from the hidden-originals source tree.
        prefs(context).edit().putString(LIBRARY_ROOT, treeUri.toString()).commit()
    }

    fun hasLibraryFolder(context: Context): Boolean {
        val raw = prefs(context).getString(LIBRARY_ROOT, null).orEmpty()
        if (raw.isBlank()) return false
        return try {
            val uri = Uri.parse(raw)
            val granted = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            granted && DocumentFile.fromTreeUri(context, uri)?.let { it.exists() && it.isDirectory } == true
        } catch (_: Exception) { false }
    }

    /** Store downloaded images in app-private storage; the chosen library folder is their restore destination. */
    @Synchronized
    fun addDownloadedImage(
        context: Context, fileName: String, mimeType: String, bytes: ByteArray,
        sourceUrl: String, license: String, attribution: String, category: String = "other"
    ): Result {
        if (bytes.isEmpty() || bytes.size > 20 * 1024 * 1024) return Result(false, "حجم الصورة غير صالح.")
        val rootText = prefs(context).getString(LIBRARY_ROOT, null).orEmpty()
        if (rootText.isBlank()) return Result(false, "اختر مجلد مكتبة الصور أولاً؛ مجلد الصور الأصلية المخفية منفصل.")
        val rootUri = Uri.parse(rootText)
        val persistedWrite = context.contentResolver.persistedUriPermissions.any {
            it.uri == rootUri && it.isReadPermission && it.isWritePermission
        }
        if (!persistedWrite)
            return Result(false, "صلاحية الكتابة الدائمة للمجلد غير موجودة؛ اضغط اختيار مجلد مكتبة الصور وحدده مرة أخرى.")
        val root = try { DocumentFile.fromTreeUri(context, rootUri) } catch (e: Exception) { null }
            ?: return Result(false, "تعذر فتح مجلد مكتبة الصور: صلاحية SAF غير صالحة.")
        if (!root.exists() || !root.isDirectory)
            return Result(false, "مجلد مكتبة الصور غير متاح؛ أعد اختياره من التطبيق.")
        val items = read(context)
        if ((0 until items.length()).any { items.optJSONObject(it)?.optString("sourceUrl") == sourceUrl }) {
            return Result(true, "الصورة موجودة بالفعل.", items.length())
        }
        val safeCategory = category.takeIf { it in setOf("girls", "boys", "other") } ?: "other"
        val categoryFolderName = when (safeCategory) { "girls" -> "صور_البنات"; "boys" -> "صور_الولاد"; else -> "صور_أخرى" }
        val restoreFolder = try {
            root.findFile(categoryFolderName)?.takeIf { it.isDirectory }
                ?: root.createDirectory(categoryFolderName)
        } catch (e: Exception) {
            return Result(false, "أندرويد رفض إنشاء مجلد القسم داخل المجلد المحدد: ${e.message.orEmpty()}")
        } ?: return Result(false, "تعذر إنشاء مجلد القسم داخل المجلد المحدد؛ تحقق من صلاحية الكتابة والمساحة.")
        if (!restoreFolder.exists() || !restoreFolder.isDirectory)
            return Result(false, "مجلد القسم غير صالح أو لم يتم إنشاؤه بشكل صحيح.")
        val privateDirectory = privateStorage(context, "downloaded/$safeCategory")
            ?: return Result(false, "تعذر إنشاء مساحة آمنة لمكتبة الصور داخل التطبيق.")
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100).ifBlank { "google_image.jpg" }
        val uniqueName = uniqueFileName(privateDirectory, safeName)
        val file = java.io.File(privateDirectory, uniqueName)
        try {
            file.outputStream().use { output ->
                output.write(bytes)
                output.flush()
            }
            if (!file.isFile || file.length() != bytes.size.toLong())
                throw IllegalStateException("حجم الصورة المحفوظة لا يطابق البيانات التي تم تنزيلها")
        } catch (e: Exception) {
            try { file.delete() } catch (_: Exception) {}
            return Result(false, "فشل حفظ الصورة والتحقق منها: ${e.message.orEmpty()}")
        }
        val id = "google:" + sourceUrl
        items.put(JSONObject()
            .put("id", id).put("name", uniqueName)
            .put("originalParent", restoreFolder.uri.toString())
            .put("hiddenParent", Uri.fromFile(privateDirectory).toString())
            .put("currentUri", Uri.fromFile(file).toString())
            .put("privateStored", true)
            .put("revealed", false).put("seen", false)
            .put("sourceUrl", sourceUrl).put("license", license).put("attribution", attribution)
            .put("category", safeCategory))
        save(context, items)
        return Result(true, "تم تنزيل الصورة والتحقق منها وحفظها داخل مكتبة ClickNoor الآمنة.", items.length())
    }

    // Report usable, readable library entries rather than stale JSON rows.
    // This keeps the management counter consistent with the images users can open.
    fun count(context: Context): Int = listHiddenImages(context).size
}
