package com.videoplayer.local

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * 整段视频读入内存的缓存 + 下一条预加载：
 * - 预算 = 应用堆上限的一半（配合 manifest 的 largeHeap），按 LRU 淘汰最旧的条目
 * - 播放数据源通过 [MemoryPreloadDataSourceFactory] 优先使用内存里的字节，没有则回退系统/本地读取
 */
object VideoMemoryCache {

    private val budgetBytes: Long = Runtime.getRuntime().maxMemory() / 2
    private val cache = LinkedHashMap<String, ByteArray>(4, 0.75f, true)
    private var cacheBytes: Long = 0L
    private val loading = HashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Synchronized
    fun get(key: String): ByteArray? = cache[key]

    @Synchronized
    private fun put(key: String, bytes: ByteArray) {
        cache.remove(key)?.let { cacheBytes -= it.size }
        cache[key] = bytes
        cacheBytes += bytes.size
        val iterator = cache.entries.iterator()
        while (cacheBytes > budgetBytes && cache.size > 1) {
            val eldest = iterator.next()
            if (eldest.key == key) break
            iterator.remove()
            cacheBytes -= eldest.value.size
        }
    }

    /** 后台把整个视频读进内存（超过内存预算 90% 的就不读，走普通播放）。重复调用安全。 */
    fun preload(context: Context, uri: Uri?) {
        if (uri == null) return
        if (uri.scheme == "http" || uri.scheme == "https") return
        val key = uri.toString()
        synchronized(this) {
            if (cache.containsKey(key) || loading.contains(key)) return
            loading.add(key)
        }
        val appContext = context.applicationContext
        scope.launch {
            try {
                val bytes = readAll(appContext, uri)
                if (bytes != null) put(key, bytes)
            } catch (_: Throwable) {
            } finally {
                synchronized(this@VideoMemoryCache) { loading.remove(key) }
            }
        }
    }

    private fun readAll(context: Context, uri: Uri): ByteArray? {
        val maxEntry = (budgetBytes * 0.9).toLong()
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { ins ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1 shl 20)
            var total = 0L
            while (true) {
                val read = ins.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxEntry) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }
}

/** 给 ExoPlayer 用的数据源工厂：优先用内存缓存里的整段字节，否则走默认本地读取。 */
class MemoryPreloadDataSourceFactory(context: Context) : DataSource.Factory {

    private val fallback = DefaultDataSource.Factory(context.applicationContext)

    override fun createDataSource(): DataSource = object : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var delegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            if (!listeners.contains(transferListener)) listeners.add(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val bytes = VideoMemoryCache.get(dataSpec.uri.toString())
            val target: DataSource =
                if (bytes != null) ByteArrayDataSource(bytes) else fallback.createDataSource()
            listeners.forEach { target.addTransferListener(it) }
            delegate = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1

        override fun getUri(): Uri? = delegate?.uri

        override fun close() {
            try {
                delegate?.close()
            } finally {
                delegate = null
            }
        }
    }
}
