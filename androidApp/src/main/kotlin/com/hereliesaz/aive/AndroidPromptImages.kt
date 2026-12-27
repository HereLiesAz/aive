package com.hereliesaz.aive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.os.Build
import com.hereliesaz.geministrator.PromptImageStore
import com.hereliesaz.geministrator.PromptImages
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/** Attached pictures on the phone: kept in [folder], and converted by whatever Android can decode (HEIC included). */
internal class AndroidPromptImages(private val folder: File) : PromptImageStore {
    override fun save(id: String, bytes: ByteArray) {
        folder.mkdirs()
        File(folder, id).writeBytes(bytes)
    }

    override fun load(id: String): ByteArray? = File(folder, id).takeIf { it.isFile }?.readBytes()

    override fun convert(bytes: ByteArray, maxBytes: Int): ByteArray? {
        return runCatching {
        var picture = decode(bytes) ?: error("not a picture Android reads")
        var quality = 85
        var jpeg: ByteArray
        while (true) {
            jpeg = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            if (jpeg.size <= maxBytes || maxOf(picture.width, picture.height) <= 64) break
            picture = Bitmap.createScaledBitmap(picture, (picture.width * 3 / 4).coerceAtLeast(1), (picture.height * 3 / 4).coerceAtLeast(1), true)
            quality = 75
        }
        jpeg
        }.getOrNull()
    }

    /** [bytes] decoded at no more than the long edge, on white where it was see-through (JPEG has no transparency). */
    private fun decode(bytes: ByteArray): Bitmap? {
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder turns a photo the way it was taken.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = PromptImages.LONG_EDGE.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            var sample = 1
            while (maxOf(options.outWidth, options.outHeight) / sample > PromptImages.LONG_EDGE) sample *= 2
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        }
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(decoded, 0f, 0f, null) }
        return flat
    }
}
