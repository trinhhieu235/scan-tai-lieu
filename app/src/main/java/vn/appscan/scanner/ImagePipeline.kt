package vn.appscan.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import vn.appscan.scanner.core.DocEnhancer
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Cầu nối Bitmap <-> lõi xử lý thuần Kotlin. */
object ImagePipeline {

    /** Giải mã ảnh, thu nhỏ để cạnh dài <= maxSide, xoay theo EXIF nếu có. */
    fun decode(file: File, maxSide: Int): DocEnhancer.Image {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: throw IllegalStateException("Không đọc được ảnh ${file.name}")
        val longSide = max(bmp.width, bmp.height)
        if (longSide > maxSide) {
            val k = maxSide.toFloat() / longSide
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * k).roundToInt(), (bmp.height * k).roundToInt(), true)
            if (scaled != bmp) bmp.recycle()
            bmp = scaled
        }
        var img = fromBitmap(bmp)
        bmp.recycle()
        val exifTimes = try {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 1
                ExifInterface.ORIENTATION_ROTATE_180 -> 2
                ExifInterface.ORIENTATION_ROTATE_270 -> 3
                else -> 0
            }
        } catch (e: Exception) { 0 }
        if (exifTimes != 0) img = DocEnhancer.rotate90(img, exifTimes)
        return img
    }

    fun fromBitmap(bmp: Bitmap): DocEnhancer.Image {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return DocEnhancer.Image(px, bmp.width, bmp.height)
    }

    fun toBitmap(img: DocEnhancer.Image): Bitmap =
        Bitmap.createBitmap(img.px, img.w, img.h, Bitmap.Config.ARGB_8888)

    /** Phân tích 1 lần khi nhập trang: hướng chữ + góc nghiêng. */
    fun analyze(page: Page) {
        val small = decode(page.originalFile, 1400)
        page.autoRotation = OrientationDetector.detect(small)
        val upright = DocEnhancer.rotate90(small, page.autoRotation / 90)
        page.skewDeg = DocEnhancer.estimateSkew(upright)
        page.analyzed = true
    }

    /** Dựng ảnh trang theo đúng tham số hiện tại. */
    fun render(page: Page, maxSide: Int): Bitmap {
        var img = decode(page.originalFile, maxSide)
        img = DocEnhancer.rotate90(img, page.totalRotation / 90)
        if (page.autoStraighten && page.skewDeg != 0f) img = DocEnhancer.rotate(img, page.skewDeg)
        img = DocEnhancer.enhance(img, page.mode, page.strength)
        return toBitmap(img)
    }
}
