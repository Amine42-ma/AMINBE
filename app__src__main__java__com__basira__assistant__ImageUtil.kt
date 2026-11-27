package com.basira.assistant

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Base64
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

object ImageUtil {
    /** Rotates upright, shrinks to at most maxSide px, returns base64 JPEG. Always closes the image. */
    fun toBase64(image: ImageProxy, maxSide: Int): String {
        try {
            val raw = image.toBitmap()
            val matrix = Matrix()
            matrix.postRotate(image.imageInfo.rotationDegrees.toFloat())
            val scale = maxSide.toFloat() / maxOf(raw.width, raw.height)
            if (scale < 1f) matrix.postScale(scale, scale)
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            image.close()
        }
    }
}
