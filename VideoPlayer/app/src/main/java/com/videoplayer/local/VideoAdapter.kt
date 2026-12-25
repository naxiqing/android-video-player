package com.videoplayer.local

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.videoplayer.local.databinding.ItemVideoBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VideoAdapter(private val onClick: (Int) -> Unit) :
    RecyclerView.Adapter<VideoAdapter.VideoHolder>() {

    private val items = ArrayList<VideoItem>()
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var thumbnailLoader: ThumbnailLoader? = null
    private var prefetchJob: Job? = null

    var selectionMode: Boolean = false
        private set

    /** 为 false 时长按不会进入多选（例如垃圾桶「已卸载」视图）。 */
    var selectionEnabled: Boolean = true

    private val selectedIds = LinkedHashSet<Long>()
    var onSelectionChanged: ((Boolean, Int) -> Unit)? = null

    init {
        setHasStableIds(true)
    }

    fun attachThumbnailLoader(loader: ThumbnailLoader) {
        thumbnailLoader = loader
        loader.onInfoUpdated = { id -> notifyInfoChanged(id) }
    }

    private fun notifyInfoChanged(id: Long) {
        val position = items.indexOfFirst { it.id == id }
        if (position >= 0) notifyItemChanged(position)
    }

    fun submit(list: List<VideoItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
        startPrefetch()
    }

    /** 后台并行预热列表前几条（并发由 ThumbnailLoader 的信号量控制），滑到这些位置时直接内存命中。 */
    private fun startPrefetch() {
        val loader = thumbnailLoader ?: return
        prefetchJob?.cancel()
        val targets = items.take(PREFETCH_COUNT)
        if (targets.isEmpty()) return
        prefetchJob = scope.launch {
            for (item in targets) {
                launch {
                    try {
                        loader.load(item)
                    } catch (e: CancellationException) {
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun itemAt(position: Int): VideoItem? = items.getOrNull(position)

    fun selectedItems(): List<VideoItem> = items.filter { it.id in selectedIds }

    fun startSelection(id: Long) {
        selectionMode = true
        selectedIds.clear()
        selectedIds.add(id)
        notifyDataSetChanged()
        onSelectionChanged?.invoke(true, selectedIds.size)
    }

    fun toggleSelection(id: Long) {
        if (!selectedIds.remove(id)) {
            selectedIds.add(id)
        }
        if (selectedIds.isEmpty()) {
            exitSelection()
        } else {
            notifyDataSetChanged()
            onSelectionChanged?.invoke(true, selectedIds.size)
        }
    }

    fun selectAll() {
        if (!selectionMode) return
        items.mapTo(selectedIds) { it.id }
        notifyDataSetChanged()
        onSelectionChanged?.invoke(true, selectedIds.size)
    }

    fun exitSelection() {
        if (!selectionMode) return
        selectionMode = false
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke(false, 0)
    }

    fun release() {
        scope.cancel()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoHolder {
        val binding = ItemVideoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VideoHolder(binding)
    }

    override fun onBindViewHolder(holder: VideoHolder, position: Int) {
        val item = items[position]
        holder.binding.title.text = item.title
        holder.binding.thumb.tag = item.id
        holder.binding.itemCheck.visibility = if (selectionMode) View.VISIBLE else View.GONE
        holder.binding.itemCheck.isChecked = item.id in selectedIds

        val loader = thumbnailLoader
        val cached = loader?.peek(item.id)
        holder.binding.subtitle.text = buildSubtitle(item, cached)
        val cachedThumb = cached?.thumbnail
        if (cachedThumb != null) {
            holder.binding.thumb.setImageBitmap(cachedThumb)
        } else {
            holder.binding.thumb.setImageDrawable(null)
        }

        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
            val current = items.getOrNull(pos) ?: return@setOnClickListener
            if (selectionMode) toggleSelection(current.id) else onClick(pos)
        }
        holder.itemView.setOnLongClickListener {
            if (!selectionEnabled) return@setOnLongClickListener false
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener false
            val current = items.getOrNull(pos) ?: return@setOnLongClickListener false
            if (selectionMode) toggleSelection(current.id) else startSelection(current.id)
            true
        }

        holder.thumbJob?.cancel()
        holder.thumbJob = null
        if (loader != null && cached == null) {
            holder.thumbJob = scope.launch {
                val info = loader.load(item)
                if (holder.binding.thumb.tag == item.id) {
                    if (info.thumbnail != null) {
                        holder.binding.thumb.setImageBitmap(info.thumbnail)
                    }
                    holder.binding.subtitle.text = buildSubtitle(item, info)
                }
            }
        }
    }

    override fun onViewRecycled(holder: VideoHolder) {
        holder.thumbJob?.cancel()
        holder.thumbJob = null
        holder.binding.thumb.setImageDrawable(null)
        super.onViewRecycled(holder)
    }

    private fun buildSubtitle(item: VideoItem, info: ThumbnailLoader.MediaInfo?): String {
        val duration = if (info != null && info.durationMs > 0) info.durationMs else item.durationMs
        val width = if (info != null && info.width > 0) info.width else item.width
        val height = if (info != null && info.height > 0) info.height else item.height
        val parts = ArrayList<String>(3)
        if (duration > 0) parts.add(Formats.duration(duration))
        if (width > 0 && height > 0) parts.add("${width}×${height}")
        if (item.sizeBytes > 0) parts.add(Formats.size(item.sizeBytes))
        return parts.joinToString(" · ")
    }

    class VideoHolder(val binding: ItemVideoBinding) : RecyclerView.ViewHolder(binding.root) {
        var thumbJob: Job? = null
    }

    companion object {
        private const val PREFETCH_COUNT = 24
    }
}
