package com.olchat.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** App-private media files: avatars, wallpapers and export/share temp files. TTS audio lives in [ttsCacheDir]. */
@Singleton
class FileStore @Inject constructor(@ApplicationContext private val context: Context) {

    val avatarsDir: File get() = File(context.filesDir, "avatars").apply { mkdirs() }
    val wallpapersDir: File get() = File(context.filesDir, "wallpapers").apply { mkdirs() }
    val exportsDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }
    val ttsCacheDir: File get() = File(context.cacheDir, "tts").apply { mkdirs() }

    /** Copies a picked image into app storage, downscaled to at most [maxDim] px. No storage permission needed. */
    suspend fun importImageFromUri(uri: Uri, kind: Kind): String? = withContext(Dispatchers.IO) {
        runCatching {
            // Decode bounds only. Note: with inJustDecodeBounds=true decodeStream always returns null (the sizes are
            // written into the Options), so the stream result must not be null-checked here.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= kind.maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmapStream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
            val bitmap = bitmapStream.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
            val scaled = scaleDown(bitmap, kind.maxDim)
            saveBitmap(scaled, kind)
        }.getOrNull()
    }

    /** Stores raw PNG/JPEG card artwork as an avatar (downscaled). */
    suspend fun saveAvatarBytes(bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            saveBitmap(scaleDown(bmp, Kind.AVATAR.maxDim), Kind.AVATAR)
        }.getOrNull()
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(src.width, src.height)
        if (largest <= maxDim) return src
        val ratio = maxDim.toFloat() / largest
        val out = Bitmap.createScaledBitmap(src, (src.width * ratio).toInt().coerceAtLeast(1), (src.height * ratio).toInt().coerceAtLeast(1), true)
        if (out !== src) src.recycle()
        return out
    }

    private fun saveBitmap(bitmap: Bitmap, kind: Kind): String {
        val dir = when (kind) { Kind.AVATAR -> avatarsDir; Kind.WALLPAPER -> wallpapersDir }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, kind.quality, out) }
        return file.absolutePath
    }

    /**
     * Re-encodes an avatar as a JPEG of at most [targetBytes] (default ~16 KB) for publishing to the server.
     * Tries the largest dimension / highest quality first and steps down using [AvatarCompressor] until it fits.
     * Returns null when the file is missing or not a decodable image.
     */
    suspend fun compressAvatarForUpload(path: String?, targetBytes: Int = com.olchat.app.data.server.AvatarData.TARGET_BYTES): ByteArray? = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext null
        runCatching {
            val file = File(path).takeIf { it.exists() } ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AvatarCompressor.DIMENSIONS.first()) sample *= 2
            val source = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
            var dimIndex = 0
            var qualityIndex = 0
            var result: ByteArray? = null
            while (true) {
                val bytes = encodeJpeg(source, AvatarCompressor.DIMENSIONS[dimIndex], AvatarCompressor.QUALITIES[qualityIndex])
                result = bytes
                val next = AvatarCompressor.nextCandidate(dimIndex, qualityIndex, bytes.size, targetBytes) ?: break
                dimIndex = next.first
                qualityIndex = next.second
            }
            source.recycle()
            result
        }.getOrNull()
    }

    /** Scales [source] down to fit [maxDim] (if needed) and JPEG-encodes it; transparent pixels become white. */
    private fun encodeJpeg(source: Bitmap, maxDim: Int, quality: Int): ByteArray {
        val largest = maxOf(source.width, source.height)
        val bitmap = if (largest <= maxDim) source else Bitmap.createScaledBitmap(
            source, (source.width * maxDim / largest).coerceAtLeast(1), (source.height * maxDim / largest).coerceAtLeast(1), true,
        )
        val out = ByteArrayOutputStream()
        if (bitmap.hasAlpha()) {
            val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, 0f, 0f, null)
            flattened.compress(Bitmap.CompressFormat.JPEG, quality, out)
            flattened.recycle()
        } else {
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        if (bitmap !== source) bitmap.recycle()
        return out.toByteArray()
    }

    /** Copies an app-private media file to a fresh avatars/wallpapers entry (used by duplicate/remix and restore). */
    fun copyLocal(path: String?, kind: Kind): String? {
        if (path.isNullOrBlank()) return null
        val src = File(path).takeIf { it.exists() } ?: return null
        val dir = if (kind == Kind.AVATAR) avatarsDir else wallpapersDir
        val dst = File(dir, "${UUID.randomUUID()}.jpg")
        return runCatching { src.copyTo(dst, overwrite = true); dst.absolutePath }.getOrNull()
    }

    fun deleteFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).takeIf { it.exists() && (it.startsWith(context.filesDir) || it.startsWith(context.cacheDir)) }?.delete() }
    }

    fun uriForShare(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun readBytes(path: String?): ByteArray? = path?.let { runCatching { File(it).readBytes() }.getOrNull() }

    enum class Kind(val maxDim: Int, val quality: Int) { AVATAR(512, 88), WALLPAPER(1600, 88) }
}
