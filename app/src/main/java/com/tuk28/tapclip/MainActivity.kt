package com.tuk28.tapclip

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private data class Clip(val startMs: Long, val endMs: Long)

    private val clips = mutableListOf<Clip>()
    private var recordingFromMs = -1L          // position of the Start tap, -1 when not recording
    private var videoUri: Uri? = null
    private var durationMs = 0L
    private var cutting = false

    private lateinit var prefs: SharedPreferences
    private lateinit var setupPanel: View
    private lateinit var playerPanel: View
    private lateinit var resultPanel: View
    private lateinit var videoView: VideoView
    private lateinit var tapButton: Button
    private lateinit var clipsButton: Button
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var againButton: Button

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("tapclip", MODE_PRIVATE)

        setupPanel = findViewById(R.id.setupPanel)
        playerPanel = findViewById(R.id.playerPanel)
        resultPanel = findViewById(R.id.resultPanel)
        videoView = findViewById(R.id.videoView)
        tapButton = findViewById(R.id.tapButton)
        clipsButton = findViewById(R.id.clipsButton)
        statusText = findViewById(R.id.statusText)
        resultText = findViewById(R.id.resultText)
        progress = findViewById(R.id.progress)
        againButton = findViewById(R.id.againButton)

        findViewById<TextView>(R.id.versionLabel).text = "Version ${appVersion()}"

        setupSlider(R.id.earlySeek, R.id.earlyLabel, "early", 3, "Start clip early")
        setupSlider(R.id.afterSeek, R.id.afterLabel, "after", 0, "Keep going after Stop")

        findViewById<Button>(R.id.pickButton).setOnClickListener { pickVideo() }
        tapButton.setOnClickListener { onTap() }
        clipsButton.setOnClickListener { showClipList() }
        againButton.setOnClickListener { showSetup() }

        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_PERM)
        }

        // Opened via "Share" from the gallery
        if (savedInstanceState == null && intent?.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            val shared = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (shared != null) startPlayer(shared)
        }
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun setupSlider(seekId: Int, labelId: Int, key: String, default: Int, title: String) {
        val seek = findViewById<SeekBar>(seekId)
        val label = findViewById<TextView>(labelId)
        val value = prefs.getInt(key, default)
        seek.progress = value
        label.text = "$title: $value s"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                label.text = "$title: $p s"
                prefs.edit().putInt(key, p).apply()
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    // ---------- Screens ----------

    private fun showSetup() {
        handler.removeCallbacks(ticker)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setupPanel.visibility = View.VISIBLE
        playerPanel.visibility = View.GONE
        resultPanel.visibility = View.GONE
    }

    private fun pickVideo() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK && resultCode == RESULT_OK) {
            data?.data?.let { startPlayer(it) }
        }
    }

    private fun startPlayer(uri: Uri) {
        videoUri = uri
        clips.clear()
        recordingFromMs = -1
        durationMs = 0
        setupPanel.visibility = View.GONE
        resultPanel.visibility = View.GONE
        playerPanel.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refreshTapButton()

        val controller = MediaController(this)
        controller.setAnchorView(videoView)
        videoView.setMediaController(controller)
        videoView.setOnPreparedListener { mp ->
            durationMs = mp.duration.toLong()
            videoView.start()
        }
        videoView.setOnCompletionListener { onVideoEnded() }
        videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "This video can't be played", Toast.LENGTH_LONG).show()
            showSetup()
            true
        }
        videoView.setVideoURI(uri)
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    // ---------- Marking ----------

    private fun onTap() {
        val pos = videoView.currentPosition.toLong()
        if (recordingFromMs < 0) {
            recordingFromMs = pos
        } else {
            finishClip(pos)
        }
        refreshTapButton()
        updateStatus()
    }

    private fun finishClip(stopTapMs: Long) {
        val early = prefs.getInt("early", 3) * 1000L
        val after = prefs.getInt("after", 0) * 1000L
        val start = maxOf(0L, recordingFromMs - early)
        var end = stopTapMs + after
        if (durationMs > 0) end = minOf(end, durationMs)
        recordingFromMs = -1
        if (end - start < 300) {
            Toast.makeText(this, "Clip too short, skipped", Toast.LENGTH_SHORT).show()
            return
        }
        clips.add(Clip(start, end))
    }

    private fun refreshTapButton() {
        val rec = recordingFromMs >= 0
        tapButton.text = if (rec) "STOP" else "START"
        tapButton.backgroundTintList =
            ColorStateList.valueOf(getColor(if (rec) R.color.rec else R.color.accent))
        clipsButton.text = "Clips (${clips.size})"
    }

    private fun updateStatus() {
        if (playerPanel.visibility != View.VISIBLE) return
        val pos = videoView.currentPosition.toLong()
        val head = "${fmt(pos)} / ${fmt(durationMs)}"
        statusText.text = if (recordingFromMs >= 0) {
            "● REC ${fmt(maxOf(0, pos - recordingFromMs))}   $head"
        } else {
            "${clips.size} clip${if (clips.size == 1) "" else "s"}   $head"
        }
    }

    private fun showClipList() {
        if (clips.isEmpty()) {
            Toast.makeText(this, "No clips yet", Toast.LENGTH_SHORT).show()
            return
        }
        val items = clips.mapIndexed { i, c ->
            "${i + 1}.  ${fmt(c.startMs)} – ${fmt(c.endMs)}   (${(c.endMs - c.startMs) / 1000} s)"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap a clip to delete it")
            .setItems(items) { _, which ->
                AlertDialog.Builder(this)
                    .setMessage("Delete clip ${which + 1}?")
                    .setPositiveButton("Delete") { _, _ ->
                        clips.removeAt(which)
                        refreshTapButton()
                        updateStatus()
                    }
                    .setNegativeButton("Keep", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ---------- End of video ----------

    private fun onVideoEnded() {
        if (recordingFromMs >= 0) finishClip(durationMs)
        refreshTapButton()
        if (clips.isEmpty()) {
            Toast.makeText(this, "Video ended – no clips were marked", Toast.LENGTH_LONG).show()
            showSetup()
        } else {
            startCutting()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (cutting) return
        if (playerPanel.visibility == View.VISIBLE) {
            val open = recordingFromMs >= 0
            if (clips.isEmpty() && !open) {
                videoView.stopPlayback()
                showSetup()
                return
            }
            videoView.pause()
            val count = clips.size + if (open) 1 else 0
            AlertDialog.Builder(this)
                .setTitle("Stop here?")
                .setMessage("You have $count clip${if (count == 1) "" else "s"} marked.")
                .setPositiveButton("Cut them now") { _, _ ->
                    if (recordingFromMs >= 0) finishClip(videoView.currentPosition.toLong())
                    videoView.stopPlayback()
                    startCutting()
                }
                .setNegativeButton("Discard") { _, _ ->
                    clips.clear()
                    recordingFromMs = -1
                    videoView.stopPlayback()
                    showSetup()
                }
                .setNeutralButton("Keep watching") { _, _ -> videoView.start() }
                .setCancelable(false)
                .show()
            return
        }
        if (resultPanel.visibility == View.VISIBLE) {
            showSetup()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ---------- Cutting ----------

    private fun startCutting() {
        val uri = videoUri ?: return
        handler.removeCallbacks(ticker)
        val list = clips.sortedBy { it.startMs }
        if (list.isEmpty()) {
            showSetup(); return
        }
        cutting = true
        playerPanel.visibility = View.GONE
        resultPanel.visibility = View.VISIBLE
        progress.visibility = View.VISIBLE
        againButton.visibility = View.GONE
        resultText.text = "Cutting clip 1 of ${list.size}…"

        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
        val folder = "${baseName(uri)} $stamp"

        Thread {
            var saved = 0
            var lastError: String? = null
            val tmp = File(cacheDir, "clip.mp4")
            list.forEachIndexed { i, c ->
                runOnUiThread { resultText.text = "Cutting clip ${i + 1} of ${list.size}…" }
                try {
                    ClipCutter.cut(this, uri, c.startMs * 1000, c.endMs * 1000, tmp)
                    ClipCutter.saveToMovies(this, tmp, folder, String.format(Locale.US, "Clip-%02d.mp4", i + 1))
                    saved++
                } catch (e: Exception) {
                    Log.e("TapClip", "Clip ${i + 1} failed", e)
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }
            tmp.delete()
            runOnUiThread {
                cutting = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                progress.visibility = View.GONE
                againButton.visibility = View.VISIBLE
                val sb = StringBuilder()
                sb.append(if (saved == list.size) "Done! " else "")
                sb.append("Saved $saved of ${list.size} clips to\nMovies/TapClip/$folder")
                if (lastError != null) sb.append("\n\nSome clips failed: $lastError")
                resultText.text = sb.toString()
            }
        }.start()
    }

    private fun baseName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        } catch (_: Exception) {
        }
        val n = (name ?: "Video").substringBeforeLast('.')
        return n.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(60).ifEmpty { "Video" }
    }

    override fun onPause() {
        super.onPause()
        if (playerPanel.visibility == View.VISIBLE && videoView.isPlaying) videoView.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    companion object {
        private const val REQ_PICK = 1
        private const val REQ_PERM = 2
    }
}
