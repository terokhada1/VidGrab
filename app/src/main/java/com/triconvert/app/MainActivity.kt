package com.triconvert.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.mzgs.ffmpegx.FFmpeg
import com.mzgs.ffmpegx.FFmpegHelper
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
    private lateinit var folderStatus: TextView
    private var outputFolderUri: Uri? = null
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

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            val flags = result.data?.flags ?: 0
            try {
                contentResolver.takePersistableUriPermission(
                    uri, flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                )
            } catch (_: Exception) { }
            outputFolderUri = uri
            getSharedPreferences("triconvert_settings", MODE_PRIVATE).edit()
                .putString("output_folder", uri.toString()).apply()
            folderStatus.text = "Output folder selected"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ffmpeg = FFmpeg.initialize(this)
        outputFolderUri = getSharedPreferences("triconvert_settings", MODE_PRIVATE)
            .getString("output_folder", null)?.let { Uri.parse(it) }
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
                    "Small 3GP: H.263 / 320×240 / 15 FPS / AAC",
                    "Winmax MH31: MP4 / MPEG-4 / 320×240 / 15 FPS / AAC mono (Crop)"
                )
            )
        }
        val chooseFolder = Button(this).apply {
            text = "Choose output folder"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                folderPicker.launch(intent)
            }
        }
        folderStatus = TextView(this).apply {
            text = if (outputFolderUri == null) "Output folder: Movies/TriConvert (default)" else "Output folder: Selected"
            textSize = 13f
            setPadding(4, 4, 4, 8)
        }
        val details = TextView(this).apply {
            text = "Lightweight sequential batch conversion. Original filename is preserved; output extension is .3gp or .mp4."
            textSize = 13f
            setPadding(4, 8, 4, 12)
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

        listOf(title, subtitle, pick, selected, presetLabel, preset, chooseFolder, folderStatus, details,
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
                    val ok = withContext(Dispatchers.IO) { convertOne(uri, index, presetIndex, selectedUris.size) }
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

    private suspend fun convertOne(uri: Uri, index: Int, presetIndex: Int, total: Int): Boolean {
        val input = File(cacheDir, "input_${System.currentTimeMillis()}_$index")
        val output = File(cacheDir, "output_${System.currentTimeMillis()}_$index.3gp")
        val mh31 = presetIndex == 2
        val outputFile = if (mh31) File(cacheDir, "output_${System.currentTimeMillis()}_$index.mp4") else output
        return try {
            val copied = contentResolver.openInputStream(uri)?.use { source ->
                input.outputStream().use { target -> source.copyTo(target) }
                true
            } ?: false
            if (!copied) return false

            val dimensions = if (presetIndex == 0) "176:144" else "320:240"
            val fps = "15"
            val videoBitrate = if (presetIndex == 0) "96k" else "180k"
            val audioBitrate = "32k"
            val videoFilter = if (mh31) {
                "scale=320:240:force_original_aspect_ratio=increase,crop=320:240,fps=15"
            } else {
                "scale=$dimensions:force_original_aspect_ratio=decrease,pad=$dimensions:(ow-iw)/2:(oh-ih)/2,fps=15"
            }
            val command = if (mh31) listOf(
                "-y", "-i", input.absolutePath, "-vf", videoFilter,
                "-c:v", "mpeg4", "-b:v", videoBitrate, "-r", fps, "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", audioBitrate, "-ar", "22050", "-ac", "1",
                "-movflags", "+faststart", "-f", "mp4", outputFile.absolutePath
            ) else listOf(
                "-y", "-i", input.absolutePath,
                "-vf", videoFilter, "-c:v", "h263", "-b:v", videoBitrate,
                "-r", fps, "-c:a", "aac", "-b:a", audioBitrate, "-ar", "22050", "-ac", "1",
                "-f", "3gp", outputFile.absolutePath
            )
            val success = ffmpeg.execute(command, object : FFmpegHelper.FFmpegCallback {
                override fun onStart() {
                    runOnUiThread { status.text = "Converting ${index + 1}/$total — 0%" }
                }

                override fun onProgress(progressValue: Float, time: Long) {
                    val fileProgress = progressValue.coerceIn(0f, 1f)
                    val overall = ((((index + fileProgress) / total) * 100).toInt()).coerceIn(0, 100)
                    runOnUiThread {
                        progress.progress = overall
                        status.text = "Converting ${index + 1}/$total — ${(fileProgress * 100).toInt()}% (Total $overall%)"
                    }
                }

                override fun onOutput(line: String) { }
                override fun onSuccess(output: String?) { }
                override fun onFailure(error: String) {
                    runOnUiThread { status.text = "Video ${index + 1}/$total failed: $error" }
                }
                override fun onFinish() { }
            })
            if (success && outputFile.exists() && outputFile.length() > 0) saveOutput(uri, outputFile, if (mh31) "mp4" else "3gp") else false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            input.delete()
            output.delete()
            if (outputFile != output) outputFile.delete()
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

    private fun sourceBaseName(uri: Uri): String {
        var name = "video"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0) name = cursor.getString(column) ?: name
            }
        }
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    private fun saveOutput(sourceUri: Uri, file: File, extension: String): Boolean {
        val name = "${sourceBaseName(sourceUri)}.$extension"
        val mime = if (extension == "mp4") "video/mp4" else "video/3gpp"
        val folder = outputFolderUri
        return if (folder != null) saveToPickedFolder(folder, file, name, mime) else saveToMovies(file, name, mime)
    }

    private fun saveToPickedFolder(folder: Uri, file: File, name: String, mime: String): Boolean {
        return try {
            val documentId = DocumentsContract.getTreeDocumentId(folder)
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, documentId)
            val outputUri = DocumentsContract.createDocument(contentResolver, parent, mime, name)
                ?: return false
            contentResolver.openOutputStream(outputUri)?.use { target ->
                file.inputStream().use { it.copyTo(target) }
            } ?: throw IllegalStateException("Cannot open output file")
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun saveToMovies(file: File, name: String, mime: String): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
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
