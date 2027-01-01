package com.revideos.app

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.io.File
import kotlin.math.max

private data class VideoEntry(val uri: Uri, val name: String, val durationMs: Long)
private data class StorySegment(
    val id: Long,
    val videoIndex: Int,
    val videoName: String,
    val startMs: Long,
    val endMs: Long,
    var thumbnail: Bitmap? = null
)

class MainActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var emptyLabel: TextView
    private lateinit var grid: RecyclerView
    private lateinit var adapter: StoryboardAdapter
    private val videos = mutableListOf<VideoEntry>()
    private val segments = mutableListOf<StorySegment>()
    private val thumbExecutor = Executors.newFixedThreadPool(3)
    private val thumbJobs = mutableListOf<Future<*>>()
    private var nextSegmentId = 1L
    private var activeVideoIndex = -1
    private var selectedExportMode = ExportMode.COPY
    private val exportExecutor = Executors.newSingleThreadExecutor()
    private var pendingExportSegments: List<StorySegment> = emptyList()
    private var storyboardColumns = 5
    private var gestureStartY = 0f
    private var gestureStartValue = 0f
    private var gestureSide = 0
    private var gestureChanged = false
    private var playerBrightness = 1f
    private var playerVolume = 1f
    private var slidePlaybackArmed = false
    private var autoTagEnabled = false
    private var autoTagCustomText = ""
    private val normalStoryboardSlots = 120

    private enum class ExportMode { COPY, REENCODE }

    private val createExportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) startStreamCopyExport(uri)
    }

    private val pickVideos = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        var added = 0
        uris.forEach { uri ->
            try { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            if (videos.none { it.uri == uri }) {
                val name = queryDisplayName(uri) ?: "Video ${videos.size + 1}"
                val duration = readDuration(uri)
                videos.add(VideoEntry(uri, name, duration))
                added++
            }
        }
        updateEmptyState()
        if (player == null && videos.isNotEmpty()) playVideo(0, 0L)
        if (added > 0) createInitialStoryboard()
        Toast.makeText(this, "$added video(s) imported; initial storyboard rendering started.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildInterface()
        adapter = StoryboardAdapter(segments) { segment -> if (slidePlaybackArmed) playSegment(segment) }
        grid.adapter = adapter
        restoreNormalStoryboardSlots()
        updateEmptyState()
        handleIncomingVideoIntent(intent)
    }

    private fun handleIncomingVideoIntent(incoming: android.content.Intent?) {
        if (incoming == null) return
        val incomingUris = mutableListOf<Uri>()
        when (incoming.action) {
            android.content.Intent.ACTION_SEND -> (incoming.getParcelableExtra<Uri>(android.content.Intent.EXTRA_STREAM))?.let { incomingUris.add(it) }
            android.content.Intent.ACTION_VIEW -> incoming.data?.let { incomingUris.add(it) }
            android.content.Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val list = incoming.getParcelableArrayListExtra<Uri>(android.content.Intent.EXTRA_STREAM)
                list?.let { incomingUris.addAll(it) }
            }
        }
        var added = 0
        incomingUris.forEach { uri ->
            try { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            if (videos.none { it.uri == uri }) {
                videos.add(VideoEntry(uri, queryDisplayName(uri) ?: "Video ${videos.size + 1}", readDuration(uri)))
                added++
            }
        }
        if (added > 0) {
            updateEmptyState()
            if (player == null) playVideo(videos.lastIndex, 0L)
            createInitialStoryboard()
        }
    }

    private fun selectedSourceVideo(): VideoEntry? {
        val selected = adapter.selectedIds()
        val index = segments.firstOrNull { it.id in selected && it.videoIndex >= 0 }?.videoIndex
            ?: activeVideoIndex.takeIf { it >= 0 }
        return videos.getOrNull(index ?: -1)
    }

    private fun createInitialStoryboard() {
        if (videos.isEmpty()) return
        thumbJobs.forEach { it.cancel(true) }; thumbJobs.clear()
        segments.clear()
        val valid = videos.indices.filter { videos[it].durationMs > 0L }
        if (valid.isEmpty()) { restoreNormalStoryboardSlots(); adapter.notifyDataSetChanged(); return }
        val totalSlots = normalStoryboardSlots
        val base = totalSlots / valid.size
        var remainder = totalSlots % valid.size
        valid.forEach { videoIndex ->
            val count = base + if (remainder-- > 0) 1 else 0
            val video = videos[videoIndex]
            val pieceDuration = max(1L, video.durationMs / count.coerceAtLeast(1))
            repeat(count.coerceAtLeast(1)) { part ->
                val start = part * pieceDuration
                if (start < video.durationMs) {
                    val end = if (part == count - 1) video.durationMs else minOf(video.durationMs, start + pieceDuration)
                    segments.add(StorySegment(nextSegmentId++, videoIndex, video.name, start, end))
                }
            }
        }
        restoreNormalStoryboardSlots()
        adapter.clearSelection(); adapter.clearFilter(); adapter.notifyDataSetChanged()
        val workItems = segments.filter { it.videoIndex >= 0 }
        for (worker in 0 until 3) {
            val from = worker * workItems.size / 3
            val to = (worker + 1) * workItems.size / 3
            if (from < to) thumbJobs += thumbExecutor.submit {
                workItems.subList(from, to).forEach { segment ->
                    if (Thread.currentThread().isInterrupted) return@submit
                    val bmp = extractThumbnail(videos[segment.videoIndex].uri, segment.startMs)
                    runOnUiThread { if (!isFinishing && !isDestroyed) { segment.thumbnail = bmp; val i = segments.indexOfFirst { it.id == segment.id }; if (i >= 0) adapter.notifyItemChanged(i) } else bmp?.recycle() }
                }
            }
        }
    }

    private fun buildInterface() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF101D36.toInt()) }

        val topScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFFE8E5DC.toInt()) }
        topBar.addView(toolButton("Import\nVideos", 76, 72) { pickVideos.launch(arrayOf("video/*")) })
        topBar.addView(toolButton("Save /\nExport", 76, 72) { showExportMode() })
        topBar.addView(toolButton("Delete", 86, 72, red = true) { deleteSelectedSegments() })
        topBar.addView(toolButton("On Video\nText", 76, 72) { comingSoon("Text on video") })
        topBar.addView(toolButton("Make By\nNoise\nBlur • Sharpen", 76, 72) { comingSoon("Image effects") })
        topBar.addView(toolButton("Edit\nColor\nLight", 76, 72) { comingSoon("Color and light") })
        topBar.addView(toolButton("ReDo\nUnDo", 76, 72) { comingSoon("Undo / Redo") })
        topBar.addView(toolButton("Tracks\nVideos\nVoices\nSubtitles", 76, 72) { comingSoon("Tracks") })
        topBar.addView(toolButton("Crop\nResize\nRatio", 76, 72) { comingSoon("Crop / Resize / Ratio") })
        topBar.addView(toolButton("Merge\nJoin", 76, 72) { comingSoon("Merge / Join") })
        topScroll.addView(topBar)
        page.addView(topScroll, LinearLayout.LayoutParams(-1, dp(72)))

        val previewArea = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFF05080D.toInt()) }
        val leftControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFFE8E5DC.toInt()) }
        val leftColA = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val leftColB = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        leftColA.addView(toolButton("REST", 58, 54) { player?.seekTo(0) })
        leftColA.addView(toolButton("Repeat\nA To B", 58, 54) { comingSoon("Repeat A to B") })
        leftColA.addView(toolButton("Next\nVideo", 58, 54) { if (videos.isNotEmpty()) playVideo(((activeVideoIndex + 1).coerceAtLeast(0)) % videos.size, 0L) })
        leftColA.addView(toolButton("Cover\nFrame", 58, 54) { comingSoon("Cover Frame") })
        leftColB.addView(toolButton("Forward\nPlay", 58, 54) { player?.seekTo((player?.currentPosition ?: 0L) + 5000L) })
        leftColB.addView(toolButton("Back\nPlay", 58, 54) { player?.seekTo(((player?.currentPosition ?: 0L) - 5000L).coerceAtLeast(0L)) })
        leftColB.addView(toolButton("Next\nSlide", 58, 54) { adapter.moveSelectionCursor(1) })
        leftColB.addView(toolButton("Video Info", 58, 54) { showVideoInfo() })
        leftControls.addView(leftColA); leftControls.addView(leftColB)
        previewArea.addView(leftControls, LinearLayout.LayoutParams(dp(116), -1))

        val playerColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF05080D.toInt())
        }
        val previewFrame = FrameLayout(this).apply { setBackgroundColor(0xFF05080D.toInt()) }
        playerView = PlayerView(this).apply {
            useController = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(0xFF05080D.toInt())
        }
        previewFrame.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        emptyLabel = TextView(this).apply {
            text = "Import videos, then split them into storyboard pieces"
            textSize = 14f
            setTextColor(0xFFE6EAF2.toInt())
            gravity = Gravity.CENTER
        }
        previewFrame.addView(emptyLabel, FrameLayout.LayoutParams(-1, -1))
        // This overlay changes only the displayed video brightness; it never
        // changes the Android device/window screen brightness.
        val playerBrightnessOverlay = View(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            alpha = 0f
            isClickable = false
        }
        previewFrame.addView(playerBrightnessOverlay, FrameLayout.LayoutParams(-1, -1))
        val gestureOverlay = View(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            isClickable = true
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        gestureStartY = event.y
                        gestureSide = if (event.x < view.width / 2f) 0 else 1
                        gestureChanged = false
                        gestureStartValue = if (gestureSide == 0) playerBrightness else playerVolume
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val delta = gestureStartY - event.y
                        if (kotlin.math.abs(delta) > dp(8)) gestureChanged = true
                        if (gestureChanged) {
                            val fraction = (delta / view.height.coerceAtLeast(1).toFloat()) * 1.8f
                            if (gestureSide == 0) {
                                playerBrightness = (gestureStartValue + fraction).coerceIn(0.08f, 1f)
                                playerBrightnessOverlay.alpha = 1f - playerBrightness
                            } else {
                                playerVolume = (gestureStartValue + fraction).coerceIn(0f, 1f)
                                player?.volume = playerVolume
                            }
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!gestureChanged) togglePlayback()
                        view.performClick()
                        true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> true
                    else -> true
                }
            }
        }
        previewFrame.addView(gestureOverlay, FrameLayout.LayoutParams(-1, -1))
        playerColumn.addView(previewFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        val playerTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFFE8E5DC.toInt())
            addView(toolButton("Back 5s", 56, 32) { player?.seekTo(((player?.currentPosition ?: 0L) - 5000L).coerceAtLeast(0L)) })
            addView(toolButton("Play / Pause", 76, 32) { armSlidePlaybackAndToggle() })
            addView(toolButton("Forward 5s", 66, 32) { player?.seekTo((player?.currentPosition ?: 0L) + 5000L) })
            addView(toolButton("Speed", 54, 32) { showSpeedOptions() })
        }
        playerColumn.addView(playerTools, LinearLayout.LayoutParams(-1, dp(34)))
        previewArea.addView(playerColumn, LinearLayout.LayoutParams(0, -1, 1f))

        val sideControls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFFE8E5DC.toInt()) }
        sideControls.addView(toolButton("Play\nPause", 76, 58) { armSlidePlaybackAndToggle() })
        sideControls.addView(toolButton("Speed", 76, 58) { showSpeedOptions() })
        sideControls.addView(toolButton("Delete\nOutside Frames", 76, 68) { keepSelectedSegments() })
        sideControls.addView(toolButton("Frame\nDelete", 76, 58) { deleteSelectedSegments() })
        previewArea.addView(sideControls, LinearLayout.LayoutParams(dp(76), -1))
        page.addView(previewArea, LinearLayout.LayoutParams(-1, 0, 1.12f))

        val storyboardBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFFE8E5DC.toInt()) }
        storyboardBar.addView(toolButton("Up\nBetween\nDown", 72, 60) { showSegmentOrderMenu() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("Search\nBy Photo", 72, 60) { comingSoon("Search by photo") }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("Columns\n5", 72, 60) { showColumnsMenu() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("Time\nLines", 72, 60) { showTimeSplitDialog() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("Select\nAll", 72, 60) { adapter.selectAll() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("Unselect\nAll", 72, 60) { adapter.clearSelection() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("All\nVideos", 72, 60) { showAllVideos() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        val autoTagButton = toolButton("Auto tag", 72, 60) {
            autoTagEnabled = !autoTagEnabled
            toast(if (autoTagEnabled) "Auto tag enabled" else "Auto tag disabled")
        }
        autoTagButton.setOnLongClickListener { showAutoTagSettings(); true }
        storyboardBar.addView(autoTagButton, LinearLayout.LayoutParams(0, dp(60), 1f))
        storyboardBar.addView(toolButton("All\nView", 72, 60) { adapter.clearFilter(); adapter.notifyDataSetChanged() }, LinearLayout.LayoutParams(0, dp(60), 1f))
        page.addView(storyboardBar, LinearLayout.LayoutParams(-1, dp(60)))

        grid = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, storyboardColumns)
            setBackgroundColor(0xFF101D36.toInt())
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            // A dedicated overlay scrollbar is used below so the yellow handle
            // remains visible and draggable instead of fading like the system bar.
            isVerticalScrollBarEnabled = false
            setPadding(0, 0, 0, 0)
            clipToPadding = true
        }
        val storyboardViewport = FrameLayout(this).apply {
            setBackgroundColor(0xFF101D36.toInt())
            clipChildren = true
            clipToPadding = true
        }
        storyboardViewport.addView(grid, FrameLayout.LayoutParams(-1, -1))
        val storyboardScrollbar = StoryboardScrollbar(this, grid).apply {
            elevation = dp(8).toFloat()
        }
        storyboardViewport.addView(
            storyboardScrollbar,
            FrameLayout.LayoutParams(dp(18), -1, Gravity.END or Gravity.TOP)
        )
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                storyboardScrollbar.invalidate()
            }
        })
        storyboardViewport.post { storyboardScrollbar.invalidate() }
        page.addView(storyboardViewport, LinearLayout.LayoutParams(-1, 0, 1.9f))
        setContentView(page)
    }

    private fun toolButton(label: String, width: Int, height: Int, red: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            text = label; textSize = 10.5f; isAllCaps = false
            setTextColor(if (red) 0xFF7B1616.toInt() else 0xFF9A6427.toInt())
            setBackgroundColor(if (red) 0xFFE65B55.toInt() else 0xFFE8E5DC.toInt())
            setPadding(dp(1), 0, dp(1), 0); minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            stateListAnimator = null
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(dp(width), dp(height)).apply { setMargins(0, 0, 0, 0) }
        }


    private fun showColumnsMenu() {
        val options = (1..15).map { it.toString() }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Storyboard columns")
            .setSingleChoiceItems(options, storyboardColumns - 1) { dialog, which ->
                storyboardColumns = which + 1
                (grid.layoutManager as? GridLayoutManager)?.spanCount = storyboardColumns
                dialog.dismiss()
                grid.requestLayout()
                toast("Storyboard columns: $storyboardColumns")
                adapter.notifyDataSetChanged()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun restoreNormalStoryboardSlots() {
        while (segments.size < normalStoryboardSlots) {
            segments.add(StorySegment(-segments.size.toLong() - 1L, -1, "", 0L, 0L))
        }
        adapter.notifyDataSetChanged()
    }

    private fun showCountSplitDialog() {
        if (videos.isEmpty()) { toast("Import videos first"); return }
        val input = EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER; setText("20"); hint = "Number of pieces per video" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        android.app.AlertDialog.Builder(this).setTitle("Split by number of pieces")
            .setMessage("Each imported video will be divided into equal-duration pieces.")
            .setView(box).setPositiveButton("Create storyboard") { _, _ ->
                val count = input.text.toString().toIntOrNull()
                if (count == null || count !in 1..500) toast("Enter a number from 1 to 500") else createSegments(count, null)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showTimeSplitDialog() {
        if (videos.isEmpty()) { toast("Import videos first"); return }
        val input = EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; setText("5"); hint = "Seconds per piece" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        android.app.AlertDialog.Builder(this).setTitle("Split by time")
            .setMessage("Create one storyboard piece for every entered number of seconds.")
            .setView(box).setPositiveButton("Create storyboard") { _, _ ->
                val seconds = input.text.toString().toDoubleOrNull()
                if (seconds == null || seconds <= 0.0 || seconds > 86400.0) toast("Enter a valid interval in seconds") else createSegments(null, (seconds * 1000).toLong())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun createSegments(count: Int?, intervalMs: Long?) {
        thumbJobs.forEach { it.cancel(true) }; thumbJobs.clear()
        segments.clear()
        videos.forEachIndexed { videoIndex, video ->
            val duration = video.durationMs
            if (duration <= 0L) return@forEachIndexed
            val pieceCount = count ?: ((duration + intervalMs!! - 1) / intervalMs).toInt().coerceAtLeast(1)
            val pieceDuration = if (count != null) max(1L, duration / pieceCount) else intervalMs!!
            var start = 0L
            var part = 0
            while (start < duration && part < 500) {
                val end = if (count != null && part == pieceCount - 1) duration else minOf(duration, start + pieceDuration)
                if (end <= start) break
                segments.add(StorySegment(nextSegmentId++, videoIndex, video.name, start, end))
                start = end; part++
            }
        }
        restoreNormalStoryboardSlots()
        adapter.clearSelection(); adapter.clearFilter(); adapter.notifyDataSetChanged(); updateEmptyState()
        val workItems = segments.filter { it.videoIndex >= 0 }
        for (worker in 0 until 3) {
            // Divide the storyboard into three contiguous ranges whose sizes
            // differ by at most one item, then process all ranges concurrently.
            val from = worker * workItems.size / 3
            val to = (worker + 1) * workItems.size / 3
            if (from >= to) continue
            thumbJobs += thumbExecutor.submit {
                for (segment in workItems.subList(from, to)) {
                    if (Thread.currentThread().isInterrupted) break
                    val bitmap = extractThumbnail(videos[segment.videoIndex].uri, segment.startMs)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            segment.thumbnail = bitmap
                            val index = segments.indexOfFirst { it.id == segment.id }
                            if (index >= 0) adapter.notifyItemChanged(index)
                        } else bitmap?.recycle()
                    }
                }
            }
        }
        toast("Created ${segments.size} storyboard pieces using 3 thumbnail workers")
    }

    private fun extractThumbnail(uri: Uri, timeMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Exception) { null } finally { try { retriever.release() } catch (_: Exception) { } }
    }

    private fun readDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try { retriever.setDataSource(this, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L }
        catch (_: Exception) { 0L } finally { try { retriever.release() } catch (_: Exception) { } }
    }

    private fun playSegment(segment: StorySegment) {
        playVideo(segment.videoIndex, segment.startMs)
    }

    private fun playVideo(index: Int, startMs: Long) {
        val video = videos.getOrNull(index) ?: return
        activeVideoIndex = index
        if (player == null) player = ExoPlayer.Builder(this).build().also { playerView.player = it }
        player?.setMediaItem(MediaItem.fromUri(video.uri))
        player?.prepare()
        player?.seekTo(startMs)
        player?.playWhenReady = true
        emptyLabel.visibility = View.GONE
    }

    private fun showSegmentOrderMenu() {
        val options = arrayOf("Move selected pieces up", "Move selected pieces down", "Split selected pieces at midpoint")
        android.app.AlertDialog.Builder(this).setItems(options) { _, which ->
            when (which) { 0 -> adapter.moveSelected(-1); 1 -> adapter.moveSelected(1); 2 -> splitSelectedAtMidpoint() }
        }.show()
    }

    private fun splitSelectedAtMidpoint() {
        val selected = adapter.selectedIds()
        if (selected.isEmpty()) { toast("Select one or more storyboard pieces first"); return }
        val targets = segments.filter { it.videoIndex >= 0 && it.id in selected }
        targets.forEach { old ->
            val middle = old.startMs + (old.endMs - old.startMs) / 2
            if (middle > old.startMs && middle < old.endMs) {
                val index = segments.indexOf(old)
                segments.removeAt(index)
                segments.add(index, StorySegment(nextSegmentId++, old.videoIndex, old.videoName, middle, old.endMs))
                segments.add(index, StorySegment(nextSegmentId++, old.videoIndex, old.videoName, old.startMs, middle))
            }
        }
        adapter.clearSelection(); adapter.notifyDataSetChanged(); toast("Selected pieces split at midpoint")
        segments.filter { it.videoIndex >= 0 && it.thumbnail == null }.forEach { segment ->
            val uri = videos[segment.videoIndex].uri
            thumbJobs += thumbExecutor.submit { val bmp = extractThumbnail(uri, segment.startMs); runOnUiThread { segment.thumbnail = bmp; val i = segments.indexOfFirst { it.id == segment.id }; if (i >= 0) adapter.notifyItemChanged(i) } }
        }
    }

    private fun deleteSelectedSegments() {
        val ids = adapter.selectedIds()
        if (ids.isEmpty()) { toast("Select storyboard pieces first"); return }
        segments.removeAll { it.id in ids && it.videoIndex >= 0 }
        restoreNormalStoryboardSlots()
        adapter.clearSelection(); adapter.notifyDataSetChanged(); updateEmptyState()
    }

    private fun keepSelectedSegments() {
        val ids = adapter.selectedIds()
        if (ids.isEmpty()) { toast("Select the pieces you want to keep first"); return }
        segments.removeAll { it.id !in ids && it.videoIndex >= 0 }
        restoreNormalStoryboardSlots()
        adapter.clearSelection(); adapter.notifyDataSetChanged(); updateEmptyState()
        toast("Unselected storyboard pieces removed")
    }

    private fun showVideoInfo() {
        if (videos.isEmpty()) { toast("Import a video first"); return }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        videos.forEachIndexed { index, video ->
            val metadata = readVideoMetadata(video.uri)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFF3F1EB.toInt())
                    setStroke(dp(1), 0xFF9A784E.toInt())
                    cornerRadius = dp(5).toFloat()
                }
            }
            card.addView(TextView(this).apply {
                text = "${index + 1}. ${video.name}"
                textSize = 15f
                setTextColor(0xFF70451E.toInt())
                setPadding(0, 0, 0, dp(5))
            })
            fun addInfo(label: String, value: String) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2), 0, dp(2)) }
                row.addView(TextView(this).apply { text = "$label :"; textSize = 12f; setTextColor(0xFF80511F.toInt()) })
                row.addView(TextView(this).apply {
                    text = value.ifBlank { "Not available" }
                    textSize = 13f
                    setTextColor(0xFF20252C.toInt())
                    setTextIsSelectable(true)
                })
                card.addView(row)
            }
            addInfo("Name", video.name)
            addInfo("Date", metadata["date"].orEmpty().ifBlank { readFileModifiedDate(video.uri) })
            addInfo("Creators", metadata["creators"].orEmpty())
            addInfo("Tag", metadata["tags"].orEmpty())
            addInfo("Part", "${segments.count { it.videoIndex == index && it.videoIndex >= 0 }} storyboard pieces")
            addInfo("Duration", formatTime(video.durationMs))
            addInfo("Resolution", metadata["resolution"].orEmpty())
            addInfo("Frame rate", metadata["frameRate"].orEmpty())
            addInfo("Bitrate", metadata["bitrate"].orEmpty())
            addInfo("Format", metadata["format"].orEmpty())
            addInfo("File size", readFileSize(video.uri))
            addInfo("Rotation", metadata["rotation"].orEmpty())
            addInfo("Location", metadata["location"].orEmpty())
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true; addView(content) }
        android.app.AlertDialog.Builder(this)
            .setTitle("Video Info — All Videos (${videos.size})")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun readVideoMetadata(uri: Uri): Map<String, String> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            fun value(key: Int): String = retriever.extractMetadata(key)?.trim().orEmpty()
            val width = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val height = value(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val creators = listOf(
                value(MediaMetadataRetriever.METADATA_KEY_AUTHOR),
                value(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                value(MediaMetadataRetriever.METADATA_KEY_WRITER),
                value(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
            ).filter { it.isNotBlank() }.distinct().joinToString(", ")
            val tags = listOf(
                value(MediaMetadataRetriever.METADATA_KEY_GENRE),
                value(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                value(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ).filter { it.isNotBlank() }.distinct().joinToString(" • ")
            mapOf(
                "date" to value(MediaMetadataRetriever.METADATA_KEY_DATE),
                "creators" to creators,
                "tags" to tags,
                "resolution" to if (width.isNotBlank() && height.isNotBlank()) "${width} × ${height}" else "",
                "frameRate" to value(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE).let { if (it.isBlank()) "" else "$it fps" },
                "bitrate" to value(MediaMetadataRetriever.METADATA_KEY_BITRATE).let { if (it.isBlank()) "" else "${it.toLongOrNull()?.div(1000) ?: it} kbps" },
                "format" to value(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                "rotation" to value(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).let { if (it.isBlank()) "" else "$it°" },
                "location" to value(MediaMetadataRetriever.METADATA_KEY_LOCATION)
            )
        } catch (_: Exception) {
            emptyMap()
        } finally { try { retriever.release() } catch (_: Exception) { } }
    }

    private fun readFileSize(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    val bytes = cursor.getLong(0)
                    when {
                        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
                        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                        bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
                        else -> "$bytes bytes"
                    }
                } else ""
            } ?: ""
        } catch (_: Exception) { "" }
    }

    private fun readFileModifiedDate(uri: Uri): String {
        return try {
            contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    val seconds = cursor.getLong(0)
                    if (seconds > 0L) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(seconds * 1000L)) else ""
                } else ""
            } ?: ""
        } catch (_: Exception) { "" }
    }

    private fun showAllVideos() {
        if (videos.isEmpty()) { toast("No imported videos"); return }
        val names = videos.map { "${it.name}  (${formatTime(it.durationMs)})" }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Imported videos").setItems(names) { _, which ->
            val video = videos[which]
            val segment = segments.firstOrNull { it.videoIndex == which }
            if (segment != null) playSegment(segment) else playVideo(which, 0L)
        }.show()
    }

    private fun showExportMode() {
        val selected = adapter.selectedIds()
        if (selected.isEmpty()) { toast("Tap storyboard slides to select them first"); return }
        val chosen = segments.filter { it.id in selected && it.videoIndex >= 0 }
        if (chosen.isEmpty()) { toast("No valid storyboard pieces selected"); return }
        val choices = arrayOf("Keep original codec (stream copy)", "Re-encode / change video structure")
        android.app.AlertDialog.Builder(this).setTitle("Export selected slides")
            .setSingleChoiceItems(choices, 0) { dialog, which ->
                selectedExportMode = if (which == 0) ExportMode.COPY else ExportMode.REENCODE
                dialog.dismiss()
                if (selectedExportMode == ExportMode.COPY) {
                    pendingExportSegments = chosen
                    showExportFilenameDialog(chosen)
                } else toast("Re-encode export is not implemented yet. Original-codec export is available.")
            }.setNegativeButton("Cancel", null).show()
    }


    private fun showAutoTagSettings() {
        val enabled = android.widget.CheckBox(this).apply {
            text = "Enable Auto tag"
            isChecked = autoTagEnabled
        }
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "Optional custom text"
            setText(autoTagCustomText)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(8), pad, 0)
            addView(enabled, LinearLayout.LayoutParams(-1, dp(44)))
            addView(input, LinearLayout.LayoutParams(-1, dp(52)))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Auto tag settings")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                autoTagEnabled = enabled.isChecked
                autoTagCustomText = input.text.toString().trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
                toast(if (autoTagEnabled) "Auto tag enabled" else "Auto tag disabled")
            }
            .show()
    }

    private fun autoTagName(chosen: List<StorySegment>): String {
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val sourceIndexes = chosen.map { it.videoIndex }.distinct()
        val sourcePart = if (sourceIndexes.size > 1) "Video_$date" else {
            val source = videos.getOrNull(sourceIndexes.firstOrNull() ?: -1)?.name ?: "Video"
            "${source.substringBeforeLast('.', source).ifBlank { "Video" }}_$date"
        }
        return if (autoTagCustomText.isBlank()) sourcePart else "${autoTagCustomText}_$sourcePart"
    }

    /** The editable field contains only the base name; the selected output extension is appended by the app. */
    private fun showExportFilenameDialog(chosen: List<StorySegment>) {
        val firstSource = videos.getOrNull(chosen.firstOrNull()?.videoIndex ?: -1)?.name ?: "ReVideos"
        val sourceBase = firstSource.substringBeforeLast('.', firstSource).ifBlank { "ReVideos" }
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val suggestedName = if (autoTagEnabled) autoTagName(chosen) else {
            if (chosen.map { it.videoIndex }.distinct().size > 1) "Video_$date" else "${sourceBase}_$date"
        }
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "Output file name (without extension)"
            setText(suggestedName)
            setSelection(text.length)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(8), pad, 0)
            addView(input, LinearLayout.LayoutParams(-1, dp(52)))
            addView(TextView(this@MainActivity).apply {
                text = "The .mp4 extension will be added automatically when saving."
                textSize = 12f
                setPadding(0, dp(6), 0, 0)
            })
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Export file name")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val entered = input.text.toString().trim()
                val cleanBase = entered.replace(Regex("(?i)\\.(mp4|m4v|mov|mkv|webm|avi|3gp)$"), "").trim().trimEnd('.', ' ')
                if (cleanBase.isBlank()) toast("Enter a file name")
                else createExportFile.launch("$cleanBase.mp4")
            }
            .show()
    }

    private fun startStreamCopyExport(destination: Uri) {
        val chosen = pendingExportSegments.toList()
        if (chosen.isEmpty()) return
        toast("Saving without changing the original codec…")
        exportExecutor.execute {
            val temp = File(cacheDir, "revideos_export_${System.currentTimeMillis()}.mp4")
            try {
                muxSelectedSegments(chosen, temp)
                contentResolver.openOutputStream(destination, "w")!!.use { output ->
                    temp.inputStream().use { input -> input.copyTo(output) }
                }
                runOnUiThread { toast("Export saved successfully") }
            } catch (e: Exception) {
                runOnUiThread { toast("Export failed: ${e.message ?: "unsupported source format"}") }
                try { contentResolver.delete(destination, null, null) } catch (_: Exception) { }
            } finally { temp.delete() }
        }
    }

    private fun muxSelectedSegments(chosen: List<StorySegment>, output: File) {
        require(chosen.isNotEmpty()) { "No selected pieces" }
        val reference = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            reference.setDataSource(this, videos[chosen.first().videoIndex].uri, null)
            val referenceFormats = (0 until reference.trackCount).map { reference.getTrackFormat(it) }
            val trackMap = IntArray(reference.trackCount) { -1 }
            for (i in referenceFormats.indices) {
                val mime = referenceFormats[i].getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    if (muxer == null) muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    trackMap[i] = muxer!!.addTrack(referenceFormats[i])
                }
            }
            val writer = muxer ?: throw IllegalStateException("No supported audio/video tracks")

            // Verify every source before starting the muxer. Stream copy cannot safely
            // combine files with differing track layouts or codec initialization data.
            for (sourceIndex in chosen.map { it.videoIndex }.distinct()) {
                val check = MediaExtractor()
                try {
                    check.setDataSource(this, videos[sourceIndex].uri, null)
                    val formats = (0 until check.trackCount).map { check.getTrackFormat(it) }
                    if (!sameTrackFormats(referenceFormats, formats)) {
                        throw IllegalStateException("Videos have incompatible codec/track settings; re-encoding is required.")
                    }
                } finally { check.release() }
            }

            writer.start()
            val buffer = java.nio.ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var outputBaseUs = 0L
            for (segment in chosen) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(this, videos[segment.videoIndex].uri, null)
                    for (track in trackMap.indices) if (trackMap[track] >= 0) extractor.selectTrack(track)
                    extractor.seekTo(segment.startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    var firstSampleUs = -1L
                    var lastSampleUs = 0L
                    while (true) {
                        val track = extractor.sampleTrackIndex
                        val sampleTime = extractor.sampleTime
                        if (track < 0 || sampleTime < 0L || sampleTime > segment.endMs * 1000L) break
                        if (track in trackMap.indices && trackMap[track] >= 0) {
                            if (firstSampleUs < 0L) firstSampleUs = sampleTime
                            buffer.clear()
                            val size = extractor.readSampleData(buffer, 0)
                            if (size > buffer.capacity()) throw IllegalStateException("Sample exceeds export buffer")
                            if (size > 0) {
                                val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                info.set(0, size, outputBaseUs + (sampleTime - firstSampleUs).coerceAtLeast(0L), flags)
                                writer.writeSampleData(trackMap[track], buffer, info)
                                lastSampleUs = max(lastSampleUs, sampleTime - firstSampleUs)
                            }
                        }
                        if (!extractor.advance()) break
                    }
                    outputBaseUs += max(1_000L, lastSampleUs + 1_000L)
                } finally { extractor.release() }
            }
            writer.stop()
        } finally {
            try { muxer?.release() } catch (_: Exception) { }
            reference.release()
        }
    }

    private fun sameTrackFormats(a: List<MediaFormat>, b: List<MediaFormat>): Boolean {
        if (a.size != b.size) return false
        val integerKeys = listOf(
            MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_FRAME_RATE,
            MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_PROFILE,
            MediaFormat.KEY_LEVEL
        )
        for (i in a.indices) {
            val left = a[i]
            val right = b[i]
            if (left.getString(MediaFormat.KEY_MIME) != right.getString(MediaFormat.KEY_MIME)) return false
            for (key in integerKeys) {
                val lv = try { if (left.containsKey(key)) left.getInteger(key) else null } catch (_: Exception) { null }
                val rv = try { if (right.containsKey(key)) right.getInteger(key) else null } catch (_: Exception) { null }
                if (lv != rv) return false
            }
            for (key in listOf("csd-0", "csd-1", "csd-2")) {
                val lb = try { left.getByteBuffer(key)?.duplicate() } catch (_: Exception) { null }
                val rb = try { right.getByteBuffer(key)?.duplicate() } catch (_: Exception) { null }
                if ((lb == null) != (rb == null)) return false
                if (lb != null && rb != null) {
                    if (lb.remaining() != rb.remaining()) return false
                    while (lb.hasRemaining()) if (lb.get() != rb.get()) return false
                }
            }
        }
        return true
    }

    private fun armSlidePlaybackAndToggle() {
        slidePlaybackArmed = true
        togglePlayback()
    }

    private fun togglePlayback() { val p = player; if (p == null) { if (videos.isNotEmpty()) showAllVideos() else toast("Import a video first") } else if (p.isPlaying) p.pause() else p.play() }
    private fun showSpeedOptions() {
        val speeds = arrayOf("0.5×", "0.75×", "1.0×", "1.25×", "1.5×", "2.0×")
        android.app.AlertDialog.Builder(this).setTitle("Playback speed").setItems(speeds) { _, which -> player?.setPlaybackSpeed(floatArrayOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)[which]) }.show()
    }
    private fun queryDisplayName(uri: Uri): String? = try { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Exception) { null }
    private fun formatTime(ms: Long): String = String.format(java.util.Locale.US, "%02d:%02d", ms / 60000, (ms / 1000) % 60)
    private fun updateEmptyState() { emptyLabel.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE }
    private fun comingSoon(feature: String) { toast("$feature will be implemented in its editing stage") }
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingVideoIntent(intent)
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() {
        thumbJobs.forEach { it.cancel(true) }; thumbExecutor.shutdownNow()
        playerView.player = null; player?.release(); player = null
        exportExecutor.shutdown()
        super.onDestroy()
    }
}


/**
 * Always-visible storyboard scrollbar matching the yellow handle in the
 * approved reference. The handle follows RecyclerView scroll position and
 * can be dragged directly; tapping the track pages toward that position.
 */
private class StoryboardScrollbar(
    context: android.content.Context,
    private val recyclerView: RecyclerView
) : View(context) {
    private val density = resources.displayMetrics.density
    private val trackPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88485B76.toInt()
        style = android.graphics.Paint.Style.FILL
    }
    private val thumbPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFC21A.toInt()
        style = android.graphics.Paint.Style.FILL
    }
    private val gripPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF6D5100.toInt()
        strokeWidth = 1.5f * density
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private var dragging = false
    private var dragOffset = 0f
    private var thumbTop = 0f
    private var thumbHeight = 0f
    private val minThumb = 48f * density
    private val horizontalInset = 2f * density

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val trackLeft = horizontalInset
        val trackRight = w - horizontalInset
        val trackTop = 2f * density
        val trackBottom = h - 2f * density
        val trackHeight = (trackBottom - trackTop).coerceAtLeast(1f)
        val range = recyclerView.computeVerticalScrollRange()
        val extent = recyclerView.computeVerticalScrollExtent()
        val offset = recyclerView.computeVerticalScrollOffset()
        val scrollable = range > extent && range > 0

        canvas.drawRoundRect(
            trackLeft, trackTop, trackRight, trackBottom,
            5f * density, 5f * density, trackPaint
        )
        if (!scrollable) {
            thumbHeight = trackHeight
            thumbTop = trackTop
            return
        }

        thumbHeight = (trackHeight * extent.toFloat() / range.toFloat())
            .coerceAtLeast(minThumb).coerceAtMost(trackHeight)
        val maxTop = trackBottom - thumbHeight
        val maxOffset = (range - extent).coerceAtLeast(1)
        thumbTop = trackTop + (maxTop - trackTop) * (offset.toFloat() / maxOffset)
        canvas.drawRoundRect(
            trackLeft, thumbTop, trackRight, thumbTop + thumbHeight,
            7f * density, 7f * density, thumbPaint
        )
        val centerX = (trackLeft + trackRight) / 2f
        val centerY = thumbTop + thumbHeight / 2f
        for (line in -1..1) {
            val y = centerY + line * 3.5f * density
            canvas.drawLine(centerX - 2.2f * density, y, centerX + 2.2f * density, y, gripPaint)
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val range = recyclerView.computeVerticalScrollRange()
        val extent = recyclerView.computeVerticalScrollExtent()
        if (range <= extent || range <= 0) return false
        val trackTop = 2f * density
        val trackBottom = height - 2f * density
        val trackHeight = (trackBottom - trackTop).coerceAtLeast(1f)
        val effectiveThumbHeight = thumbHeight.coerceAtLeast(minThumb).coerceAtMost(trackHeight)
        val maxTop = (trackBottom - effectiveThumbHeight).coerceAtLeast(trackTop)
        val maxOffset = (range - extent).coerceAtLeast(1)

        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val y = event.y
                val insideThumb = y >= thumbTop && y <= thumbTop + effectiveThumbHeight
                if (insideThumb) {
                    dragging = true
                    dragOffset = y - thumbTop
                } else {
                    dragging = true
                    dragOffset = effectiveThumbHeight / 2f
                    val targetTop = (y - dragOffset).coerceIn(trackTop, maxTop)
                    val fraction = if (maxTop <= trackTop) 0f else (targetTop - trackTop) / (maxTop - trackTop)
                    recyclerView.scrollBy(0, ((range - extent) * fraction).toInt() - recyclerView.computeVerticalScrollOffset())
                }
                invalidate()
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val targetTop = (event.y - dragOffset).coerceIn(trackTop, maxTop)
                val fraction = if (maxTop <= trackTop) 0f else (targetTop - trackTop) / (maxTop - trackTop)
                val targetOffset = ((range - extent) * fraction).toInt()
                recyclerView.scrollBy(0, targetOffset - recyclerView.computeVerticalScrollOffset())
                invalidate()
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return wasDragging
            }
        }
        return true
    }
}

/**
 * A storyboard cell with a fixed width-to-height ratio. GridLayoutManager
 * supplies the exact width for each span; deriving height from that width
 * keeps every tile aligned for 1–15 columns and after runtime changes.
 */
private class StoryboardTileView(context: android.content.Context) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val targetHeight = (width * HEIGHT_RATIO).toInt()
            .coerceAtLeast((42f * resources.displayMetrics.density).toInt())
        super.onMeasure(
            widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(targetHeight, MeasureSpec.EXACTLY)
        )
        setMeasuredDimension(measuredWidth, targetHeight)
    }

    companion object {
        const val HEIGHT_RATIO = 0.68f
    }
}

private class StoryboardAdapter(
    private val items: MutableList<StorySegment>,
    private val onPlaySegment: (StorySegment) -> Unit
) : RecyclerView.Adapter<StoryboardAdapter.SegmentHolder>() {
    private val selected = linkedSetOf<Long>()
    private var filteredVideoIndex: Int? = null
    class SegmentHolder(val frame: FrameLayout) : RecyclerView.ViewHolder(frame)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SegmentHolder {
        // Derive each tile's height from the width actually assigned by
        // GridLayoutManager, not from the device's screen width.
        val frame = StoryboardTileView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setBackgroundColor(0xFF1A2D4B.toInt())
        }
        return SegmentHolder(frame)
    }

    override fun onBindViewHolder(holder: SegmentHolder, position: Int) {
        val visible = visibleItems()
        val segment = visible.getOrNull(position) ?: return
        val ctx = holder.frame.context
        holder.frame.removeAllViews()
        holder.frame.setBackgroundColor(if (segment.id in selected) 0xFF526C8D.toInt() else 0xFF1A2D4B.toInt())
        // The tile view measures itself from its real allocated width.
        // Avoid stale RecyclerView/screen-width calculations after span changes.
        val density = ctx.resources.displayMetrics.density
        val recycler = holder.frame.parent as? RecyclerView
        val columns = (recycler?.layoutManager as? GridLayoutManager)?.spanCount ?: 5
        val measuredWidth = holder.frame.width.takeIf { it > 0 }
            ?: ((recycler?.width?.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels) / columns)
        val cellWidth = measuredWidth
        val cellHeight = (cellWidth * StoryboardTileView.HEIGHT_RATIO).toInt()
            .coerceAtLeast((42f * density).toInt())
        if (segment.videoIndex >= 0) {
            val image = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF20395F.toInt())
                setImageBitmap(segment.thumbnail)
                contentDescription = segment.videoName
            }
            holder.frame.addView(image, FrameLayout.LayoutParams(-1, -1))
            if (segment.thumbnail == null) {
                val loading = TextView(ctx).apply { text = "…"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(0xFFB9C9E0.toInt()) }
                holder.frame.addView(loading, FrameLayout.LayoutParams(-1, -1))
            }
        }
        val firstForVideo = segment.videoIndex >= 0 && items.firstOrNull { it.videoIndex == segment.videoIndex }?.id == segment.id
        if (firstForVideo) {
            val badge = TextView(ctx).apply {
                text = "FIRST"
                textSize = 7f
                setTextColor(0xFF5B1236.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(4, 1, 4, 1)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFFFA6D0.toInt())
                    cornerRadius = 4f * density
                }
            }
            holder.frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        }
        val number = TextView(ctx).apply {
            text = "${position + 1}"
            textSize = 10f
            setTextColor(-1)
            setPadding(3, 0, 3, 1)
            setBackgroundColor(0x99000000.toInt())
        }
        holder.frame.addView(number, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        val time = TextView(ctx).apply {
            text = if (segment.videoIndex >= 0) "${format(segment.startMs)}–${format(segment.endMs)}" else ""
            textSize = 8f
            setTextColor(-1)
            setPadding(3, 1, 3, 1)
            setBackgroundColor(0x99000000.toInt())
        }
        holder.frame.addView(time, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        holder.frame.setOnClickListener { handleTap(segment, position, visible) }
    }

    private fun handleTap(segment: StorySegment, position: Int, visible: List<StorySegment>) {
        if (segment.videoIndex < 0) return
        if (!selected.add(segment.id)) selected.remove(segment.id)
        notifyDataSetChanged()
        onPlaySegment(segment)
    }

    override fun getItemCount(): Int = visibleItems().size
    fun selectedIds(): Set<Long> = selected.filter { id -> items.any { it.id == id && it.videoIndex >= 0 } }.toSet()
    fun selectAll() { selected.clear(); visibleItems().filter { it.videoIndex >= 0 }.forEach { selected.add(it.id) }; notifyDataSetChanged() }
    fun clearSelection() { selected.clear(); notifyDataSetChanged() }
    fun invertSelection() { visibleItems().filter { it.videoIndex >= 0 }.forEach { if (!selected.add(it.id)) selected.remove(it.id) }; notifyDataSetChanged() }
    fun clearFilter() { filteredVideoIndex = null }
    private var cursorId: Long? = null
    fun moveSelectionCursor(direction: Int) {
        val visible = visibleItems().filter { it.videoIndex >= 0 }
        if (visible.isEmpty()) return
        val current = visible.indexOfFirst { it.id == cursorId }.let { if (it < 0) 0 else it }
        val next = (current + direction).coerceIn(0, visible.lastIndex)
        cursorId = visible[next].id
        notifyDataSetChanged()
    }
    fun moveSelected(direction: Int) {
        if (selected.isEmpty()) return
        val indices = items.indices.filter { items[it].id in selected }
        if (direction < 0) indices.forEach { i -> if (i > 0 && items[i - 1].id !in selected) java.util.Collections.swap(items, i, i - 1) }
        else indices.reversed().forEach { i -> if (i < items.lastIndex && items[i + 1].id !in selected) java.util.Collections.swap(items, i, i + 1) }
        notifyDataSetChanged()
    }
    private fun visibleItems(): List<StorySegment> = if (filteredVideoIndex == null) items else items.filter { it.videoIndex == filteredVideoIndex }
    private fun format(ms: Long): String = String.format(java.util.Locale.US, "%02d:%02d", ms / 60000, (ms / 1000) % 60)
}
