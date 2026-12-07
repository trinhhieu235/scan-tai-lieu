package vn.appscan.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Kiểm thử lõi trên ảnh tổng hợp (vẽ bằng Kotlin thuần, không dùng java.awt vì Android unit test không có):
 * giấy ngả vàng + bóng đổ, các dòng "chữ" đen, con dấu đỏ, dấu giáp lai đỏ cắt ở mép phải, chữ ký mực xanh.
 */
class DocEnhancerTest {

    private val W = 1240
    private val H = 1754

    private fun synthetic(): DocEnhancer.Image {
        val px = IntArray(W * H)
        for (y in 0 until H) for (x in 0 until W) {
            val shade = 1f - 0.45f * (1f - x / W.toFloat())
            px[y * W + x] = DocEnhancer.argb((235 * shade).toInt(), (228 * shade).toInt(), (205 * shade).toInt())
        }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
            for (y in maxOf(0, y0) until minOf(H, y1)) for (x in maxOf(0, x0) until minOf(W, x1)) px[y * W + x] = c
        }
        fun ring(cx: Int, cy: Int, r: Float, th: Float, c: Int) {
            for (y in 0 until H) for (x in 0 until W) {
                if (abs(hypot((x - cx).toFloat(), (y - cy).toFloat()) - r) <= th / 2) px[y * W + x] = c
            }
        }
        val ink = DocEnhancer.argb(25, 25, 30)
        // 36 dòng chữ: chuỗi "từ" là các khối nét đứng/ngang
        var y = 112
        repeat(36) { line ->
            var x = 90
            var k = line
            while (x < 1100) {
                val wordLen = 30 + (k * 37 % 70)
                var cx = x
                while (cx < x + wordLen) { rect(cx, y, cx + 3, y + 24, ink); rect(cx, y + 20, cx + 12, y + 24, ink); cx += 15 }
                x += wordLen + 18; k++
            }
            y += 42
        }
        val red = DocEnhancer.argb(205, 40, 50)
        ring(850, 1400, 150f, 7f, red)
        ring(850, 1400, 115f, 3f, red)
        rect(770, 1385, 930, 1395, red)
        ring(W, 720, 120f, 7f, red) // dấu giáp lai
        val blue = DocEnhancer.argb(30, 60, 170)
        ring(400, 1410, 60f, 3f, blue)
        for (t in 0..280) { val xx = 280 + t; val yy = 1470 - t * 90 / 280; rect(xx, yy, xx + 2, yy + 3, blue) }
        return DocEnhancer.Image(px, W, H)
    }

    private fun rgb(img: DocEnhancer.Image, x: Int, y: Int): Triple<Int, Int, Int> {
        val c = img.px[y * img.w + x]
        return Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)
    }

    private fun redCount(img: DocEnhancer.Image, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var n = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            val (r, g, b) = rgb(img, x, y)
            if (r > 150 && r - g > 70 && r - b > 60) n++
        }
        return n
    }

    @Test
    fun whitenKeepsStampsAndWhitensPaper() {
        val src = synthetic()
        val origRed = redCount(src, 690, 1240, 1010, 1560)
        val origEdge = redCount(src, W - 130, 590, W, 850)
        assertTrue(origRed > 3000 && origEdge > 1000)
        for (mode in listOf(FilterMode.WHITEN, FilterMode.BW)) for (s in listOf(0f, 0.5f, 1f)) {
            val out = DocEnhancer.enhance(src, mode, s)
            val red = redCount(out, 690, 1240, 1010, 1560)
            val edge = redCount(out, W - 130, 590, W, 850)
            println("$mode s=$s: dau tron $red/$origRed, giap lai $edge/$origEdge")
            assertTrue("con dấu bị mất ($mode,$s): $red/$origRed", red >= origRed * 0.85)
            assertTrue("dấu giáp lai bị mất ($mode,$s): $edge/$origEdge", edge >= origEdge * 0.85)
            val (r, g, b) = rgb(out, 40, 60)
            assertTrue("nền chưa trắng: $r,$g,$b", r > 235 && g > 235 && b > 235)
            var dark = 0
            for (yy in 112..136) for (xx in 90..700) {
                val (rr, _, bb) = rgb(out, xx, yy)
                if (rr < 90 && abs(rr - bb) < 30) dark++
            }
            assertTrue("chữ bị mất ($mode,$s): $dark", dark > 1500)
            var blueN = 0
            for (yy in 1340..1480) for (xx in 270..570) {
                val (rr, _, bb) = rgb(out, xx, yy)
                if (bb - rr > 60) blueN++
            }
            assertTrue("chữ ký xanh bị mất ($mode,$s): $blueN", blueN > 300)
        }
    }

    @Test
    fun deskewDetectsAndFixesTilt() {
        val src = synthetic()
        assertEquals(0f, DocEnhancer.estimateSkew(src), 0.01f)
        for (tilt in listOf(-4f, -1.5f, 2.5f, 6f)) {
            val tilted = DocEnhancer.rotate(src, tilt)
            val est = DocEnhancer.estimateSkew(tilted)
            println("nghieng $tilt -> uoc luong $est")
            assertEquals("tilt $tilt", -tilt, est, 0.35f)
            assertEquals(0f, DocEnhancer.estimateSkew(DocEnhancer.rotate(tilted, est)), 0.35f)
        }
    }

    @Test
    fun rotate90Clockwise() {
        val px = IntArray(6) { -1 }
        px[0] = DocEnhancer.argb(255, 0, 0)
        val r = DocEnhancer.rotate90(DocEnhancer.Image(px, 3, 2), 1)
        assertEquals(2, r.w); assertEquals(3, r.h)
        assertEquals(DocEnhancer.argb(255, 0, 0), r.px[1])
        assertTrue(DocEnhancer.rotate90(r, 3).px.contentEquals(px))
    }

    @Test
    fun pdfIsWellFormed() {
        // nội dung JPEG giả: chỉ kiểm tra cấu trúc PDF (xref, số trang, khổ ngang/dọc)
        val fake = ByteArray(1000) { it.toByte() }
        val pages = listOf(
            PdfJpegWriter.JpegPage(fake, 1240, 1754),
            PdfJpegWriter.JpegPage(fake, 1754, 1240),
            PdfJpegWriter.JpegPage(fake, 800, 800),
        )
        val bytes = PdfJpegWriter.toBytes(pages)
        val s = String(bytes, Charsets.ISO_8859_1)
        assertTrue(s.startsWith("%PDF-1.4"))
        assertTrue(s.contains("/Count 3"))
        assertTrue(s.contains("/MediaBox [0 0 841.89 595.28]"))
        val xrefPos = s.substringAfterLast("startxref\n").substringBefore("\n").trim().toInt()
        assertTrue(s.startsWith("xref", xrefPos))
        val entries = s.substring(xrefPos).lines().drop(3).takeWhile { it.endsWith(" n ") }
        assertEquals(11, entries.size)
        entries.forEachIndexed { i, e ->
            assertTrue("obj ${i + 1}", s.startsWith("${i + 1} 0 obj", e.substring(0, 10).toInt()))
        }
    }
}
