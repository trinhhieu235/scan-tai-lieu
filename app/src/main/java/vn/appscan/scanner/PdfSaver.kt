package vn.appscan.scanner

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import vn.appscan.scanner.core.PdfJpegWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStream

object PdfSaver {
    /** Thư mục xuất riêng, tách biệt ảnh gốc. */
    const val OUTPUT_FOLDER = "ScanTaiLieu"
    private const val EXPORT_MAX_SIDE = 2339 // ~200 dpi cho A4
    private const val JPEG_QUALITY = 85

    fun renderPages(pages: List<Page>, onProgress: (Int, Int) -> Unit): List<PdfJpegWriter.JpegPage> =
        pages.mapIndexed { i, p ->
            onProgress(i + 1, pages.size)
            val bmp = ImagePipeline.render(p, EXPORT_MAX_SIDE)
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)
            val page = PdfJpegWriter.JpegPage(bos.toByteArray(), bmp.width, bmp.height)
            bmp.recycle()
            page
        }

    fun write(pages: List<PdfJpegWriter.JpegPage>, out: OutputStream) {
        PdfJpegWriter(out).write(pages)
    }

    /** Android 10+: lưu thẳng vào Download/ScanTaiLieu, không cần quyền. */
    fun saveToDownloads(ctx: Context, name: String, pages: List<PdfJpegWriter.JpegPage>): Uri {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + OUTPUT_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Không tạo được file trong Download")
        try {
            resolver.openOutputStream(uri)!!.use { write(pages, it) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
