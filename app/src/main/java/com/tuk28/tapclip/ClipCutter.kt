package com.tuk28.tapclip

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Lossless cutting: copies the original audio/video samples into a new MP4
 * without re-encoding. The clip starts at the keyframe at or before startUs.
 */
object ClipCutter {

    fun cut(ctx: Context, source: Uri, startUs: Long, endUs: Long, out: File) {
        out.delete()
        val extractor = MediaExtractor()
        extractor.setDataSource(ctx, source, null)
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        try {
            val trackMap = HashMap<Int, Int>()
            var videoTrack = -1
            var maxSize = 1 shl 20
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                val dst = try {
                    muxer.addTrack(format)
                } catch (e: Exception) {
                    continue // codec MP4 can't hold; skip that track
                }
                extractor.selectTrack(i)
                trackMap[i] = dst
                if (mime.startsWith("video/") && videoTrack < 0) videoTrack = i
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxSize = maxOf(maxSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
            if (trackMap.isEmpty()) throw IOException("This video has no tracks that can be copied")

            rotationOf(ctx, source)?.let { muxer.setOrientationHint(it) }

            val buffer = ByteBuffer.allocateDirect(maxOf(maxSize, 8 shl 20))
            val info = MediaCodec.BufferInfo()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            muxerStarted = true

            // Clip time zero = first video keyframe (or first sample if audio-only).
            var baseUs = -1L
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val t = extractor.sampleTime
                if (t > endUs) break
                val isSync = (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0

                if (baseUs < 0) {
                    val canStart = if (videoTrack >= 0) (track == videoTrack && isSync) else true
                    if (!canStart) {
                        extractor.advance(); continue
                    }
                    baseUs = t
                }
                if (t >= baseUs) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = t - baseUs
                    info.flags = if (isSync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(trackMap.getValue(track), buffer, info)
                }
                extractor.advance()
            }
            if (baseUs < 0) throw IOException("Nothing to cut in this range")
            muxer.stop()
            muxerStarted = false
        } finally {
            try {
                if (muxerStarted) muxer.stop()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
            extractor.release()
        }
    }

    private fun rotationOf(ctx: Context, uri: Uri): Int? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
        } catch (e: Exception) {
            null
        } finally {
            try {
                r.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Copies a finished clip into Movies/TapClip/<folder>/<name>. */
    fun saveToMovies(ctx: Context, clip: File, folder: String, name: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TapClip/$folder")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create $name")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    clip.inputStream().use { it.copyTo(out) }
                } ?: throw IOException("Could not write $name")
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "TapClip/$folder"
            )
            dir.mkdirs()
            val dest = File(dir, name)
            clip.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
        }
    }
}
