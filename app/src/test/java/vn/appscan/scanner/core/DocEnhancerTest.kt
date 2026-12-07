package vn.appscan.scanner.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Kiểm thử lõi trên ảnh tổng hợp: giấy ngả vàng + bóng đổ, chữ đen, con dấu đỏ,
 * dấu giáp lai đỏ cắt ở mép phải, chữ ký mực xanh.
 */
class DocEnhancerTest {

    private val outDir: File? = System.getProperty("outDir")?.let { File(it).apply { mkdirs() } }

    private fun synthetic(w: Int = 1240, h: Int = 1754): BufferedImage {
        val bi = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = bi.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        // giấy ngả vàng + bóng đổ gradient từ trái sang phải
        for (x in 0 until w) {
            val shade = 1f - 0.45f * (1f - x / w.toFloat())
            g.color = Color((235 * shade).toInt(), (228 * shade).toInt(), (205 * shade).toInt())
            g.drawLine(x, 0, x, h)
        }
        g.color = Color(25, 25, 30)
        g.font = Font("Serif", Font.PLAIN, 30)
        var y = 140
        repeat(36) { i ->
            g.drawString("Dong van ban so ${i + 1}: CONG HOA XA HOI CHU NGHIA VIET NAM doc lap", 90, y)
            y += 42
        }
        // con dấu đỏ tròn
        g.color = Color(205, 40, 50)
        g.stroke = BasicStroke(7f)
        g.drawOval(700, 1250, 300, 300)
        g.stroke = BasicStroke(3f)
        g.drawOval(735, 1285, 230, 230)
        g.font = Font("SansSerif", Font.BOLD, 34)
        g.drawString("UBND XA", 770, 1410)
        // dấu giáp lai: nửa con dấu ở mép phải
        g.stroke = BasicStroke(7f)
        g.drawOval(w - 120, 600, 240, 240)
        // chữ ký mực xanh
        g.color = Color(30, 60, 170)
        g.stroke = BasicStroke(3f)
        g.drawArc(300, 1350, 200, 120, 10, 300)
        g.drawLine(280, 1470, 560, 1380)
        g.dispose()
        return bi
    }

    private fun toImage(bi: BufferedImage): DocEnhancer.Image {
        val px = IntArray(bi.width * bi.height)
        bi.getRGB(0, 0, bi.width, bi.height, px, 0, bi.width)
        return DocEnhancer.Image(px, bi.width, bi.height)
    }

    private fun toBi(img: DocEnhancer.Image): BufferedImage {
        val bi = BufferedImage(img.w, img.h, BufferedImage.TYPE_INT_RGB)
        bi.setRGB(0, 0, img.w, img.h, img.px, 0, img.w)
        return bi
    }

    private fun save(img: DocEnhancer.Image, name: String) {
        outDir?.let { ImageIO.write(toBi(img), "png", File(it, name)) }
    }

    private fun rgb(img: DocEnhancer.Image, x: Int, y: Int): Triple<Int, Int, Int> {
        val c = img.px[y * img.w + x]
        return Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)
    }

    /** Đếm điểm "đỏ rõ" trong vùng con dấu. */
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
        val src = toImage(synthetic())
        save(src, "0_goc.png")
        val origRed = redCount(src, 690, 1240, 1010, 1560)
        val origEdge = redCount(src, src.w - 130, 590, src.w, 850)
        for (mode in listOf(FilterMode.WHITEN, FilterMode.BW)) {
            for (s in listOf(0f, 0.5f, 1f)) {
                val out = DocEnhancer.enhance(src, mode, s)
                save(out, "1_${mode.name.lowercase()}_$s.png")
                val red = redCount(out, 690, 1240, 1010, 1560)
                val edge = redCount(out, out.w - 130, 590, out.w, 850)
                println("$mode s=$s: dau tron ${red}/$origRed, giap lai ${edge}/$origEdge")
                assertTrue("con dấu bị mất ($mode,$s): $red/$origRed", red >= origRed * 0.85)
                assertTrue("dấu giáp lai bị mất ($mode,$s): $edge/$origEdge", edge >= origEdge * 0.85)
                // nền giấy chỗ tối nhất (bóng đổ, trái) phải thành trắng
                val (r, g, b) = rgb(out, 40, 60)
                assertTrue("nền chưa trắng: $r,$g,$b", r > 235 && g > 235 && b > 235)
                // chữ đen vẫn đen và không bị nhuộm màu
                var dark = 0
                for (y in 112..146) for (x in 90..700) {
                    val (rr, gg, bb) = rgb(out, x, y)
                    if (rr < 90 && abs(rr - bb) < 30) dark++
                }
                assertTrue("chữ bị mất ($mode,$s): $dark", dark > 1500)
                // chữ ký xanh giữ màu
                var blue = 0
                for (y in 1340..1480) for (x in 270..570) {
                    val (rr, _, bb) = rgb(out, x, y)
                    if (bb - rr > 60) blue++
                }
                assertTrue("chữ ký xanh bị mất ($mode,$s): $blue", blue > 500)
            }
        }
    }

    @Test
    fun deskewDetectsAndFixesTilt() {
        val src = toImage(synthetic())
        for (tilt in listOf(-4f, -1.5f, 2.5f, 6f)) {
            val tilted = DocEnhancer.rotate(src, tilt)
            val est = DocEnhancer.estimateSkew(tilted)
            println("nghiêng $tilt -> ước lượng $est")
            // xoay ảnh nghiêng theo góc ước lượng phải đưa về ~0
            assertEquals("tilt $tilt", -tilt, est, 0.35f)
            val fixed = DocEnhancer.rotate(tilted, est)
            assertEquals(0f, DocEnhancer.estimateSkew(fixed), 0.35f)
            if (tilt == 2.5f) { save(tilted, "2_nghieng.png"); save(DocEnhancer.enhance(fixed, FilterMode.WHITEN), "2_da_lam_thang.png") }
        }
        assertEquals(0f, DocEnhancer.estimateSkew(src), 0.01f)
    }

    @Test
    fun rotate90Clockwise() {
        // ảnh 3x2: điểm (0,0) đỏ -> sau xoay phải 90° nằm ở góc trên phải
        val px = IntArray(6) { -1 }
        px[0] = DocEnhancer.argb(255, 0, 0)
        val r = DocEnhancer.rotate90(DocEnhancer.Image(px, 3, 2), 1)
        assertEquals(2, r.w); assertEquals(3, r.h)
        assertEquals(DocEnhancer.argb(255, 0, 0), r.px[1])
        val back = DocEnhancer.rotate90(r, 3)
        assertTrue(back.px.contentEquals(px))
    }

    @Test
    fun pdfIsWellFormed() {
        val pages = listOf(FilterMode.ORIGINAL, FilterMode.WHITEN, FilterMode.BW).map { m ->
            val img = DocEnhancer.enhance(toImage(synthetic()), m, 0.5f)
            val bos = ByteArrayOutputStream()
            ImageIO.write(toBi(img), "jpg", bos)
            PdfJpegWriter.JpegPage(bos.toByteArray(), img.w, img.h)
        } + run {
            // trang ngang
            val img = DocEnhancer.rotate90(toImage(synthetic()), 1)
            val bos = ByteArrayOutputStream(); ImageIO.write(toBi(img), "jpg", bos)
            PdfJpegWriter.JpegPage(bos.toByteArray(), img.w, img.h)
        }
        val bytes = PdfJpegWriter.toBytes(pages)
        outDir?.let { File(it, "3_mau.pdf").writeBytes(bytes) }
        val s = String(bytes, Charsets.ISO_8859_1)
        assertTrue(s.startsWith("%PDF-1.4"))
        assertTrue(s.contains("/Count 4"))
        // kiểm tra bảng xref trỏ đúng vị trí object
        val xrefPos = s.substringAfterLast("startxref\n").substringBefore("\n").trim().toInt()
        assertTrue(s.startsWith("xref", xrefPos))
        val entries = s.substring(xrefPos).lines().drop(3).takeWhile { it.endsWith(" n ") }
        entries.forEachIndexed { i, e ->
            val off = e.substring(0, 10).toInt()
            assertTrue("obj ${i + 1}", s.startsWith("${i + 1} 0 obj", off))
        }
    }
}
