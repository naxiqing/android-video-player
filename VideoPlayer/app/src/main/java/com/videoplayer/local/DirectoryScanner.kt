package com.videoplayer.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只扫描用户通过 SAF 授权的目录，递归查找其中的视频文件；结果按目录绑定的分组 id 归类。 */
object DirectoryScanner {

    private const val MAX_DOCUMENTS = 20_000

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "avi", "mov", "wmv", "flv",
        "3gp", "3g2", "ts", "m2ts", "mpg", "mpeg", "rmvb", "rm", "ogv", "f4v", "asf"
    )

    suspend fun scan(
        context: Context,
        dirs: List<DirectoryStore.Directory>
    ): Map<Long, List<VideoItem>> = withContext(Dispatchers.IO) {
        val result = LinkedHashMap<Long, MutableList<VideoItem>>()
        val seenByGroup = HashMap<Long, HashSet<String>>()
        dirs.forEach { dir ->
            val groupId = dir.groupId
            val list = result.getOrPut(groupId) { ArrayList() }
            val seen = seenByGroup.getOrPut(groupId) { HashSet() }
            try {
                collect(context, Uri.parse(dir.uri), seen, list)
            } catch (e: Exception) {
                // 目录已被移除或不可访问时跳过
            }
        }
        result.mapValues { entry -> entry.value.sortedBy { it.title.lowercase() } }
    }

    private fun collect(
        context: Context,
        treeUri: Uri,
        seen: MutableSet<String>,
        out: MutableList<VideoItem>
    ) {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val pending = ArrayDeque<String>()
        pending.add(rootId)
        var visited = 0
        while (pending.isNotEmpty() && visited < MAX_DOCUMENTS) {
            val parentId = pending.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val cursor = resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null,
                null,
                null
            ) ?: continue
            cursor.use { c ->
                val idIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (c.moveToNext()) {
                    visited++
                    if (visited > MAX_DOCUMENTS) break
                    if (idIndex < 0 || nameIndex < 0) continue
                    val docId = c.getString(idIndex) ?: continue
                    val name = c.getString(nameIndex) ?: continue
                    val mime = if (mimeIndex >= 0) c.getString(mimeIndex) ?: "" else ""
                    val size = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else 0L
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        pending.add(docId)
                    } else if (isVideoFile(name, mime)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        if (seen.add(docUri.toString())) {
                            val title = name.substringBeforeLast('.', name).ifBlank { name }
                            out.add(VideoItem.external(docUri, title, size))
                        }
                    }
                }
            }
        }
    }

    private fun isVideoFile(name: String, mime: String): Boolean {
        if (mime.startsWith("video/")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext.isNotEmpty() && ext in VIDEO_EXTENSIONS
    }
}
