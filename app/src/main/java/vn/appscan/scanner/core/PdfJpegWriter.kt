package vn.appscan.scanner.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.min

/**
 * Ghi PDF nhiều trang, mỗi trang là 1 ảnh JPEG nhúng trực tiếp (DCTDecode) -> file nhỏ,
 * không nén lại ảnh. Trang khổ A4 (dọc/ngang theo ảnh), ảnh được canh giữa, giữ đúng tỉ lệ.
 */
class PdfJpegWriter(private val out: OutputStream) {

    class JpegPage(val jpeg: ByteArray, val widthPx: Int, val heightPx: Int)

    private val offsets = ArrayList<Long>()
    private var pos = 0L

    private fun write(b: ByteArray) { out.write(b); pos += b.size }
    private fun write(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))

    private fun beginObj(num: Int) {
        while (offsets.size < num) offsets.add(0L)
        offsets[num - 1] = pos
        write("$num 0 obj\n")
    }

    fun write(pages: List<JpegPage>) {
        require(pages.isNotEmpty()) { "Không có trang nào" }
        // 1 = Catalog, 2 = Pages, rồi mỗi trang 3 object: Page, Content, Image
        write("%PDF-1.4\n")
        write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        val n = pages.size
        val kids = (0 until n).joinToString(" ") { "${3 + it * 3} 0 R" }
        beginObj(1); write("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        beginObj(2); write("<< /Type /Pages /Kids [$kids] /Count $n >>\nendobj\n")
        pages.forEachIndexed { i, p ->
            val pageObj = 3 + i * 3
            val contObj = pageObj + 1
            val imgObj = pageObj + 2
            val landscape = p.widthPx > p.heightPx
            val pw = if (landscape) A4_H else A4_W
            val ph = if (landscape) A4_W else A4_H
            val scale = min(pw / p.widthPx, ph / p.heightPx)
            val dw = p.widthPx * scale
            val dh = p.heightPx * scale
            val dx = (pw - dw) / 2
            val dy = (ph - dh) / 2
            beginObj(pageObj)
            write("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(pw)} ${f(ph)}] " +
                "/Resources << /XObject << /Im$i $imgObj 0 R >> >> /Contents $contObj 0 R >>\nendobj\n")
            val content = "q ${f(dw)} 0 0 ${f(dh)} ${f(dx)} ${f(dy)} cm /Im$i Do Q\n".toByteArray(Charsets.ISO_8859_1)
            beginObj(contObj)
            write("<< /Length ${content.size} >>\nstream\n"); write(content); write("endstream\nendobj\n")
            beginObj(imgObj)
            write("<< /Type /XObject /Subtype /Image /Width ${p.widthPx} /Height ${p.heightPx} " +
                "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n")
            write(p.jpeg); write("\nendstream\nendobj\n")
        }
        val xref = pos
        val count = offsets.size + 1
        val sb = StringBuilder("xref\n0 $count\n0000000000 65535 f \n")
        for (o in offsets) sb.append(String.format("%010d 00000 n \n", o))
        write(sb.toString())
        write("trailer\n<< /Size $count /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    private fun f(v: Float) = String.format(java.util.Locale.US, "%.2f", v)

    companion object {
        const val A4_W = 595.28f
        const val A4_H = 841.89f

        fun toBytes(pages: List<JpegPage>): ByteArray {
            val bos = ByteArrayOutputStream()
            PdfJpegWriter(bos).write(pages)
            return bos.toByteArray()
        }
    }
}
