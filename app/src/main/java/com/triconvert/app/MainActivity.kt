package com.triconvert.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.mzgs.ffmpegx.FFmpeg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {\n    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ffmpeg: FFmpeg
    private lateinit var status: TextView
    private lateinit var selected: TextView
    private lateinit var convertButton: Button
    private val videos = mutableListOf<Uri>()
    private var busy = false

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            if (data != null) {
                videos.clear()
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) videos.add(clip.getItemAt(i).uri)
                } ?: data.data?.let { videos.add(it) }
                selected.text = "Selected: ${videos.size} video(s)"
                convertButton.isEnabled = videos.isNotEmpty() && !busy
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ffmpeg = FFmpeg.initialize(this)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFFF5F7FA.toInt())
        }
        val title = TextView(this).apply {
            text = "TriConvert"
            textSize = 28f
            setTextColor(0xFF172554.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Open-source batch video converter"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 22)
        }
        val pick = Button(this).apply {
            text = "Select multiple videos"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                picker.launch(intent)
            }
        }
        selected = TextView(this).apply {
            text = "No videos selected"
            textSize = 16f
            setPadding(4, 18, 4, 18)
        }
        val info = TextView(this).apply {
            text = "Output preset: 3GP • H.263 • 176×144 • 15 FPS\nAudio: AAC • Saved to Movies/TriConvert"
            textSize = 14f
            setPadding(4, 8, 4, 18)
        }
        convertButton = Button(this).apply {
            text = "Convert all"
            isEnabled = false
            setOnClickListener { convertAll() }
        }
        status = TextView(this).apply {
            text = "Ready"
            textSize = 14f
            setPadding(4, 20, 4, 4)
        }
        root.addView(title, match())
        root.addView(subtitle, match())
        root.addView(pick, match())
        root.addView(selected, match())
        root.addView(info, match())
        root.addView(convertButton, match())
        root.addView(status, match())
        setContentView(root)
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = 8 }

    private fun convertAll() {
        if (busy || videos.isEmpty()) return
        busy = true
        convertButton.isEnabled = false
        appScope.launch {
            var done = 0
            var failed = 0
            videos.toList().forEachIndexed { index, uri ->
                status.text = "Converting ${index + 1}/${videos.size}…"
                val ok = withContext(Dispatchers.IO) { convertOne(uri, index) }
                if (ok) done++ else failed++
            }
            status.text = "Finished: $done converted, $failed failed. Check Movies/TriConvert."
            busy = false
            convertButton.isEnabled = videos.isNotEmpty()
        }
    }

    private suspend fun convertOne(uri: Uri, index: Int): Boolean {
        val input = File(cacheDir, "input_${System.currentTimeMillis()}_$index")
        val output = File(cacheDir, "output_${System.currentTimeMillis()}_$index.3gp")
        return try {
            contentResolver.openInputStream(uri)?.use { source ->
                input.outputStream().use { target -> source.copyTo(target) }
            } ?: return false

            val command = listOf(
                "-y", "-i", input.absolutePath,
                "-vf", "scale=176:144:force_original_aspect_ratio=decrease,pad=176:144:(ow-iw)/2:(oh-ih)/2,fps=15",
                "-c:v", "h263", "-b:v", "128k", "-r", "15",
                "-c:a", "aac", "-b:a", "48k", "-ar", "22050", "-ac", "1",
                "-f", "3gp", output.absolutePath
            )
            val success = ffmpeg.execute(command)
            if (success && output.exists() && output.length() > 0) {
                saveToMovies(output, index)
            } else false
        } catch (_: Exception) {
            false
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun saveToMovies(file: File, index: Int): Boolean {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "TriConvert_${stamp}_${index + 1}.3gp")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/3gpp")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/TriConvert")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = contentResolver.insert(collection, values) ?: return false
        return try {
            contentResolver.openOutputStream(uri)?.use { target -> file.inputStream().use { it.copyTo(target) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            true
        } catch (_: Exception) {
            contentResolver.delete(uri, null, null)
            false
        }
    }
}
