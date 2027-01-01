package app.setcast.record

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer

/**
 * Sets are recorded as MPEG-TS, which stays playable if the app dies mid-write, then converted
 * to MP4 in Movies/SetCast without re-encoding. Leftover files are converted on the next launch.
 */
class SetRecorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onSaved: (setId: String, uris: List<String>) -> Unit,
    private val onFailed: () -> Unit,
) {
    private val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings").apply { mkdirs() }
    private val mutex = Mutex()
    private val _converting = MutableStateFlow(0)
    val converting: StateFlow<Int> = _converting

    fun freeBytes(): Long = dir.usableSpace
    fun newFile(setId: String): File = File(dir, "${setId}_${System.currentTimeMillis()}.ts")

    fun recoverLeftovers() = dir.listFiles { f -> f.extension == "ts" }?.sorted()?.forEach(::finish)

    fun finish(file: File) {
        _converting.update { it + 1 }
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (file.length() < 10_000) { file.delete(); return@withLock }
                    val uris = convert(file)
                    onSaved(file.name.substringBefore('_'), uris.map { it.toString() })
                    file.delete()
                } catch (_: Exception) {
                    onFailed() // The TS file stays, and is tried again on the next launch.
                } finally {
                    _converting.update { it - 1 }
                }
            }
        }
    }

    private fun convert(file: File): List<Uri> {
        val resolver = context.contentResolver
        val done = mutableListOf<Uri>()
        val extractor = MediaExtractor()
        var part: Part? = null
        try {
            extractor.setDataSource(file.path)
            val tracks = (0 until extractor.trackCount).filter {
                val mime = extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty()
                mime.startsWith("video/") || mime.startsWith("audio/")
            }
            check(tracks.isNotEmpty())
            tracks.forEach(extractor::selectTrack)
            val formats = tracks.associateWith(extractor::getTrackFormat)
            val videoTrack = tracks.firstOrNull { formats[it]!!.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var sawVideoKey = videoTrack == null
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val track = extractor.sampleTrackIndex
                val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                val time = extractor.sampleTime
                if (track == videoTrack && key) sawVideoKey = true
                if (sawVideoKey) {
                    // MP4 files get unreliable past 4 GB, so long sets split at a keyframe.
                    if (part == null || (part.bytes > PART_LIMIT && (videoTrack == null || (track == videoTrack && key)))) {
                        part?.let { it.finish(); done += it.uri }
                        part = Part(newVideo(file, done.size), formats, time)
                    }
                    val pts = time - part.startUs
                    if (pts >= 0) {
                        info.set(0, size, pts, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        part.write(track, buffer, info)
                    }
                }
                extractor.advance()
            }
            checkNotNull(part).let { it.finish(); done += it.uri }
            part = null
            return done
        } catch (e: Exception) {
            part?.abandon()
            done.forEach { runCatching { resolver.delete(it, null, null) } }
            throw e
        } finally {
            extractor.release()
        }
    }

    private fun newVideo(file: File, index: Int): Uri {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", java.util.Locale.US)
            .format(file.nameWithoutExtension.substringAfter('_').toLongOrNull() ?: file.lastModified())
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Set $stamp${if (index > 0) " part ${index + 1}" else ""}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SetCast")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        return checkNotNull(
            context.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        )
    }

    private inner class Part(val uri: Uri, formats: Map<Int, MediaFormat>, val startUs: Long) {
        private val fd = checkNotNull(context.contentResolver.openFileDescriptor(uri, "rw"))
        private val muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val map = formats.mapValues { muxer.addTrack(it.value) }
        private val last = HashMap<Int, Long>()
        var bytes = 0L

        init { muxer.start() }

        fun write(track: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (info.presentationTimeUs <= (last[track] ?: -1)) return
            last[track] = info.presentationTimeUs
            muxer.writeSampleData(map.getValue(track), buffer, info)
            bytes += info.size
        }

        fun finish() {
            muxer.stop(); muxer.release(); fd.close()
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }

        fun abandon() {
            runCatching { muxer.release() }
            runCatching { fd.close() }
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    private companion object { const val PART_LIMIT = 3_500_000_000L }
}
