package id.logobitmap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.nio.ByteBuffer
import java.nio.ByteOrder

object BitmapConverter {

    enum class Mode { THRESHOLD, DITHER }

    /**
     * Ubah [src] menjadi bitmap hitam-putih berukuran tepat [w] x [h] dot.
     * Piksel hitam = dot tinta/cetak. Transparansi dianggap putih.
     */
    fun convert(src: Bitmap, w: Int, h: Int, threshold: Int, mode: Mode, invert: Boolean): Bitmap {
        val scaled = scaleOnWhite(src, w, h)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        scaled.recycle()

        val gray = FloatArray(w * h) {
            val c = px[it]
            0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }
        val black = BooleanArray(w * h)

        if (mode == Mode.THRESHOLD) {
            for (i in gray.indices) black[i] = gray[i] < threshold
        } else {
            // Slider berfungsi sebagai kecerahan: geser nilai abu-abu lalu Floyd-Steinberg di 128
            val shift = (128 - threshold).toFloat()
            for (i in gray.indices) gray[i] = (gray[i] + shift).coerceIn(0f, 255f)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    val old = gray[i]
                    val isBlack = old < 128f
                    black[i] = isBlack
                    val err = old - if (isBlack) 0f else 255f
                    if (x + 1 < w) gray[i + 1] += err * 7f / 16f
                    if (y + 1 < h) {
                        if (x > 0) gray[i + w - 1] += err * 3f / 16f
                        gray[i + w] += err * 5f / 16f
                        if (x + 1 < w) gray[i + w + 1] += err * 1f / 16f
                    }
                }
            }
        }

        val out = IntArray(w * h) {
            val isBlack = black[it] != invert
            if (isBlack) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun scaleOnWhite(src: Bitmap, w: Int, h: Int): Bitmap {
        // Perkecil bertahap agar detail tidak hilang saat pengecilan besar
        var cur = src
        while (cur.width / 2 >= w && cur.height / 2 >= h) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(cur, Rect(0, 0, cur.width, cur.height), RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        return out
    }

    /** Tulis bitmap hitam-putih sebagai file BMP 1-bit (2 warna: hitam, putih). */
    fun toBmp1(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val rowBytes = ((w + 31) / 32) * 4
        val dataSize = rowBytes * h
        val offset = 14 + 40 + 8
        val buf = ByteBuffer.allocate(offset + dataSize).order(ByteOrder.LITTLE_ENDIAN)

        buf.put('B'.code.toByte()).put('M'.code.toByte())
        buf.putInt(offset + dataSize).putInt(0).putInt(offset)
        buf.putInt(40).putInt(w).putInt(h)
        buf.putShort(1).putShort(1)
        buf.putInt(0).putInt(dataSize).putInt(2835).putInt(2835)
        buf.putInt(2).putInt(0)
        // Palet: indeks 0 = hitam, indeks 1 = putih (B,G,R,0)
        buf.put(byteArrayOf(0, 0, 0, 0))
        buf.put(byteArrayOf(-1, -1, -1, 0))

        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (y in h - 1 downTo 0) { // BMP disimpan dari baris bawah
            val row = ByteArray(rowBytes)
            for (x in 0 until w) {
                if (Color.red(px[y * w + x]) > 127) {
                    val idx = x shr 3
                    row[idx] = (row[idx].toInt() or (0x80 shr (x and 7))).toByte()
                }
            }
            buf.put(row)
        }
        return buf.array()
    }
}
