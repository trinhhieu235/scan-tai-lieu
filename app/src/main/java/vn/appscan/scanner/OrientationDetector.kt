package vn.appscan.scanner

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import vn.appscan.scanner.core.DocEnhancer
import java.util.concurrent.TimeUnit

/**
 * Xác định trang cần xoay 0/90/180/270° bằng cách thử nhận dạng chữ ở cả 4 hướng
 * và chọn hướng đọc được nhiều chữ nhất. Chạy offline. Phải gọi ngoài luồng giao diện.
 */
object OrientationDetector {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun detect(img: DocEnhancer.Image): Int {
        val scores = IntArray(4)
        for (t in 0..3) {
            val rotated = DocEnhancer.rotate90(img, t)
            val bmp = ImagePipeline.toBitmap(rotated)
            scores[t] = try {
                score(Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)), 20, TimeUnit.SECONDS))
            } catch (e: Exception) {
                0
            } finally {
                bmp.recycle()
            }
        }
        val best = scores.indices.maxByOrNull { scores[it] } ?: 0
        // chỉ xoay khi đủ chắc chắn, tránh xoay nhầm trang ít chữ
        return if (best != 0 && scores[best] >= 20 && scores[best] >= scores[0] * 1.3 + 5) best * 90 else 0
    }

    private fun score(text: Text): Int {
        var s = 0
        for (block in text.textBlocks) for (line in block.lines) {
            val n = line.text.count { it.isLetterOrDigit() }
            if (n >= 3) s += n
        }
        return s
    }
}
