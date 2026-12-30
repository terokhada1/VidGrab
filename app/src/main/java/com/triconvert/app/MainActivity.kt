package com.triconvert.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.mzgs.ffmpegx.FFmpeg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var ffmpeg: FFmpeg
    private lateinit var status: TextView
    private lateinit var history: TextView
    private lateinit var selected: TextView
    private lateinit var progress: ProgressBar
    private lateinit var convertButton: Button
    private lateinit var cancelButton: Button
    private lateinit var preset: Spinner
    private val videos = mutableListOf<Uri>()
    private var conversionJob: Job? = null
    private var busy = false

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            videos.clear()
            data.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) videos.add(clip.getItemAt(i).uri)
            } ?: data.data?.let { videos.add(it) }
            selected.text = "Selected: ${videos.size} video(s)"
            convertButton.isEnabled = videos.isNotEmpty() && !busy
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
            text = "Offline batch video converter"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 20)
        }
        val pick = Button(this).apply {
            text = "Select multiple videos"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                picker.launch(intent)
            }
        }
        selected = TextView(this).apply {
            text = "No videos selected"
            textSize = 16f
            setPadding(4, 16, 4, 12)
        }
        val presetLabel = TextView(this).apply {
            text = "Output preset"
            textSize = 14f
            setPadding(4, 8, 4, 4)
        }
        preset = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf(
                    "Marcel A26i: 3GP / H.263 / 176×144 / 15 FPS / AAC",
                    "Small 3GP: H.263 / 320×240 / 15 FPS / AAC"
                )
            )
        }
        val details = TextView(this).apply {
            text = "Files are processed one by one. Output: Movies/TriConvert"
            textSize = 13f
            setPadding(4, 12, 4, 12)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        convertButton = Button(this).apply {
            text = "Convert all"
            isEnabled = false
            setOnClickListener { convertAll() }
        }
        cancelButton = Button(this).apply {
            text = "Cancel"
            isEnabled = false
            setOnClickListener { conversionJob?.cancel() }
        }
        status = TextView(this).apply {
            text = "Ready"
            textSize = 14f
            setPadding(4, 16, 4, 4)
        }
        val historyTitle = TextView(this).apply {
            text = "Recent conversions"
            textSize = 18f
            setPadding(4, 20, 4, 4)
        }
        history = TextView(this).apply {
            textSize = 13f
            setPadding(4, 4, 4, 12)
            text = loadHistory()
        }

        listOf(title, subtitle, pick, selected, presetLabel, preset, details,
            progress, convertButton, cancelButton, status, historyTitle, history).forEach { root.addView(it, match()) }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = 8 }

    private fun convertAll() {
        if (busy || videos.isEmpty()) return
        busy = true
        convertButton.isEnabled = false
        cancelButton.isEnabled = true
        progress.progress = 0
        val selectedUris = videos.toList()
        val presetIndex = preset.selectedItemPosition

        conversionJob = lifecycleScope.launch {
            var done = 0
            var failed = 0
            try {
                selectedUris.forEachIndexed { index, uri ->
                    status.text = "Converting ${index + 1}/${selectedUris.size}…"
                    val ok = withContext(Dispatchers.IO) { convertOne(uri, index, presetIndex) }
                    if (ok) done++ else failed++
                    status.text = "Video ${index + 1}/${selectedUris.size}: ${if (ok) "Saved" else "Failed"}"
                    progress.progress = ((index + 1) * 100) / selectedUris.size
                }
                status.text = "Finished: $done converted, $failed failed. See Movies/TriConvert."
                addHistory("Finished: $done converted, $failed failed")
            } catch (_: CancellationException) {
                status.text = "Cancelled. Completed: $done, failed: $failed."
                addHistory("Cancelled: $done completed, $failed failed")
            } finally {
                busy = false
                convertButton.isEnabled = videos.isNotEmpty()
                cancelButton.isEnabled = false
                conversionJob = null
            }
        }
    }

    private suspend fun convertOne(uri: Uri, index: Int, presetIndex: Int): Boolean {
        val input = File(cacheDir, "input_${System.currentTimeMillis()}_$index")
        val output = File(cacheDir, "output_${System.currentTimeMillis()}_$index.3gp")
        return try {
            val copied = contentResolver.openInputStream(uri)?.use { source ->
                input.outputStream().use { target -> source.copyTo(target) }
                true
            } ?: false
            if (!copied) return false

            val dimensions = if (presetIndex == 0) "176:144" else "320:240"
            val command = listOf(
                "-y", "-i", input.absolutePath,
                "-vf", "scale=$dimensions:force_original_aspect_ratio=decrease,pad=$dimensions:(ow-iw)/2:(oh-ih)/2,fps=15",
                "-c:v", "h263", "-b:v", if (presetIndex == 0) "96k" else "180k",
                "-r", "15", "-c:a", "aac", "-b:a", "32k", "-ar", "22050", "-ac", "1",
                "-f", "3gp", output.absolutePath
            )
            val success = ffmpeg.execute(command)
            if (success && output.exists() && output.length() > 0) saveToMovies(output, index) else false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun loadHistory(): String {
        val entries = getSharedPreferences("triconvert_history", MODE_PRIVATE)
            .getString("entries", "") ?: ""
        return if (entries.isBlank()) "No conversions yet." else entries
    }

    private fun addHistory(message: String) {
        val prefs = getSharedPreferences("triconvert_history", MODE_PRIVATE)
        val old = prefs.getString("entries", "") ?: ""
        val stamp = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date())
        val updated = ("$stamp — $message\n" + old.lines().filter { it.isNotBlank() }
            .take(9).joinToString("\n")).trim()
        prefs.edit().putString("entries", updated).apply()
        history.text = updated
    }

    private fun saveToMovies(file: File, index: Int): Boolean {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "TriConvert_${stamp}_${index + 1}.3gp")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/3gpp")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/TriConvert")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val uri = contentResolver.insert(collection, values) ?: return false
        return try {
            val copied = contentResolver.openOutputStream(uri)?.use { target ->
                file.inputStream().use { it.copyTo(target) }
                true
            } ?: false
            if (!copied) throw IllegalStateException("Could not export output")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) {
            contentResolver.delete(uri, null, null)
            false
        }
    }
}
