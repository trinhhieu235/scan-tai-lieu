package vn.appscan.scanner.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Chế độ hiệu chỉnh trang. */
enum class FilterMode { ORIGINAL, WHITEN, BW }

/**
 * Lõi xử lý ảnh thuần Kotlin (không phụ thuộc Android) để có thể kiểm thử trên JVM.
 * Ảnh biểu diễn bằng mảng ARGB (0xAARRGGBB), kích thước w x h.
 *
 * Nguyên tắc giữ con dấu: trước khi làm trắng, tìm các điểm ảnh có màu rõ rệt
 * (đỏ, hồng, tím, xanh dương, xanh lá...) – đó là con dấu, dấu giáp lai, chữ ký mực xanh –
 * và giữ nguyên màu của chúng; chỉ các điểm ảnh xám/đen (chữ in, nền giấy) mới bị làm trắng.
 */
object DocEnhancer {

    class Image(val px: IntArray, val w: Int, val h: Int)

    // ------------------------------------------------------------------ public API

    /**
     * @param strength mức làm trắng 0..1 (0 = nhẹ, 1 = mạnh)
     */
    fun enhance(src: Image, mode: FilterMode, strength: Float = 0.5f): Image {
        if (mode == FilterMode.ORIGINAL) return Image(src.px.copyOf(), src.w, src.h)
        val s = strength.coerceIn(0f, 1f)
        val w = src.w
        val h = src.h
        val norm = normalizeIllumination(src)
        val stamp = colorMask(norm, w, h)

        val white = 245f - 60f * s
        val black = 20f + 40f * s
        val gamma = 1f + 0.6f * s
        val lut = IntArray(256) { v ->
            val t = ((v - black) / (white - black)).coerceIn(0f, 1f)
            (t.toDouble().pow(gamma.toDouble()) * 255.0).roundToInt().coerceIn(0, 255)
        }
        val thr = 185f - 40f * s
        val bwLut = IntArray(256) { v ->
            // ngưỡng mềm ±18 để chữ không bị răng cưa
            val t = ((v - (thr - 18f)) / 36f).coerceIn(0f, 1f)
            (t * 255f).roundToInt()
        }
        val stampGain = 255f / white

        val out = IntArray(w * h)
        val p = norm.px
        for (i in 0 until w * h) {
            val c = p[i]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            if (stamp[i]) {
                // giữ màu con dấu, chỉ nâng nền xung quanh cho đồng bộ
                out[i] = argb(
                    min(255, (r * stampGain).toInt()),
                    min(255, (g * stampGain).toInt()),
                    min(255, (b * stampGain).toInt())
                )
            } else {
                val l = luma(r, g, b)
                val v = if (mode == FilterMode.WHITEN) lut[l] else bwLut[l]
                out[i] = argb(v, v, v)
            }
        }
        return Image(out, w, h)
    }

    /**
     * Ước lượng góc nghiêng nhỏ của dòng chữ (độ). Xoay ảnh bằng [rotate] với chính góc này để làm thẳng.
     * Trả về 0 nếu không đủ chắc chắn.
     */
    fun estimateSkew(src: Image, maxAngle: Float = 8f, step: Float = 0.2f): Float {
        // thu nhỏ để chạy nhanh
        val scale = min(1f, 1000f / max(src.w, src.h))
        val img = if (scale < 1f) resize(src, (src.w * scale).toInt().coerceAtLeast(1), (src.h * scale).toInt().coerceAtLeast(1)) else src
        val norm = normalizeIllumination(img)
        val w = img.w
        val h = img.h
        // bỏ 5% viền để tránh mép giấy
        val mx = w / 20
        val my = h / 20
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        for (y in my until h - my) for (x in mx until w - mx) {
            val c = norm.px[y * w + x]
            if (luma((c shr 16) and 255, (c shr 8) and 255, c and 255) < 120) {
                xs.add(x); ys.add(y)
            }
        }
        if (xs.size < 300) return 0f
        val cx = w / 2f
        val cy = h / 2f
        val bins = IntArray(h * 2 + w * 2)
        val off = w + h / 2
        fun score(deg: Float): Double {
            val a = Math.toRadians(deg.toDouble())
            val sa = sin(a)
            val ca = cos(a)
            bins.fill(0)
            for (k in xs.indices) {
                val dx = xs[k] - cx
                val dy = ys[k] - cy
                val yr = (-dx * sa + dy * ca).toInt() + off
                if (yr in bins.indices) bins[yr]++
            }
            var s = 0.0
            for (v in bins) s += v.toDouble() * v
            return s
        }
        val s0 = score(0f)
        var best = 0f
        var bestS = s0
        var a = -maxAngle
        while (a <= maxAngle + 1e-3f) {
            val sc = score(a)
            if (sc > bestS) { bestS = sc; best = a }
            a += step
        }
        // tinh chỉnh quanh điểm tốt nhất
        var f = best - step
        while (f <= best + step) {
            val sc = score(f)
            if (sc > bestS) { bestS = sc; best = f }
            f += step / 4f
        }
        if (abs(best) < 0.3f || bestS < s0 * 1.05) return 0f
        return best
    }

    /** Xoay ảnh quanh tâm theo góc (độ), giữ nguyên kích thước, phần trống tô trắng. Nội suy song tuyến. */
    fun rotate(src: Image, deg: Float): Image {
        if (abs(deg) < 1e-3f) return src
        val w = src.w
        val h = src.h
        val a = Math.toRadians(deg.toDouble())
        val sa = sin(a).toFloat()
        val ca = cos(a).toFloat()
        val cx = (w - 1) / 2f
        val cy = (h - 1) / 2f
        val out = IntArray(w * h)
        val p = src.px
        for (y in 0 until h) {
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val sx = ca * dx - sa * dy + cx
                val sy = sa * dx + ca * dy + cy
                out[y * w + x] = sampleBilinear(p, w, h, sx, sy)
            }
        }
        return Image(out, w, h)
    }

    /** Xoay 90° theo chiều kim đồng hồ `times` lần. */
    fun rotate90(src: Image, times: Int): Image {
        var t = ((times % 4) + 4) % 4
        var cur = src
        while (t-- > 0) {
            val w = cur.w
            val h = cur.h
            val out = IntArray(w * h)
            val p = cur.px
            // dst kích thước h x w ; dst(x', y') = src(x = y', y = h-1-x')
            for (yy in 0 until w) for (xx in 0 until h) {
                out[yy * h + xx] = p[(h - 1 - xx) * w + yy]
            }
            cur = Image(out, h, w)
        }
        return cur
    }

    fun resize(src: Image, nw: Int, nh: Int): Image {
        val out = IntArray(nw * nh)
        val fx = src.w.toFloat() / nw
        val fy = src.h.toFloat() / nh
        for (y in 0 until nh) for (x in 0 until nw) {
            out[y * nw + x] = sampleBilinear(src.px, src.w, src.h, (x + 0.5f) * fx - 0.5f, (y + 0.5f) * fy - 0.5f)
        }
        return Image(out, nw, nh)
    }

    // ------------------------------------------------------------------ internals

    /**
     * Cân bằng sáng: ước lượng màu nền giấy theo từng ô (trung bình các điểm sáng nhất),
     * làm mượt rồi chia từng điểm ảnh cho nền -> nền giấy thành trắng, bóng đổ bị khử,
     * màu con dấu được giữ đúng tỉ lệ.
     */
    fun normalizeIllumination(src: Image): Image {
        val w = src.w
        val h = src.h
        val p = src.px
        val bs = max(16, min(w, h) / 30)
        val gw = ceil(w / bs.toFloat()).toInt()
        val gh = ceil(h / bs.toFloat()).toInt()
        val bgR = FloatArray(gw * gh)
        val bgG = FloatArray(gw * gh)
        val bgB = FloatArray(gw * gh)
        val bgL = FloatArray(gw * gh)
        val hist = IntArray(256)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            hist.fill(0)
            val x0 = gx * bs; val x1 = min(w, x0 + bs)
            val y0 = gy * bs; val y1 = min(h, y0 + bs)
            var n = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val c = p[y * w + x]
                hist[luma((c shr 16) and 255, (c shr 8) and 255, c and 255)]++
                n++
            }
            // ngưỡng 85% sáng nhất
            var acc = 0
            var t = 255
            val target = (n * 0.15).toInt().coerceAtLeast(1)
            while (t > 0) { acc += hist[t]; if (acc >= target) break; t-- }
            var sr = 0L; var sg = 0L; var sb = 0L; var k = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val c = p[y * w + x]
                val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                if (luma(r, g, b) >= t) { sr += r; sg += g; sb += b; k++ }
            }
            val i = gy * gw + gx
            k = max(1, k)
            bgR[i] = sr / k.toFloat(); bgG[i] = sg / k.toFloat(); bgB[i] = sb / k.toFloat()
            bgL[i] = 0.299f * bgR[i] + 0.587f * bgG[i] + 0.114f * bgB[i]
        }
        // ô quá tối (ảnh lớn, mảng đen) coi là không tin cậy -> lấp bằng ô lân cận
        val sorted = bgL.sortedArray()
        val median = sorted[sorted.size / 2]
        val valid = BooleanArray(gw * gh) { bgL[it] >= median * 0.55f }
        repeat(gw + gh) {
            var changed = false
            for (gy in 0 until gh) for (gx in 0 until gw) {
                val i = gy * gw + gx
                if (valid[i]) continue
                var r = 0f; var g = 0f; var b = 0f; var k = 0
                for ((dx, dy) in NEIGH4) {
                    val nx = gx + dx; val ny = gy + dy
                    if (nx !in 0 until gw || ny !in 0 until gh) continue
                    val j = ny * gw + nx
                    if (valid[j]) { r += bgR[j]; g += bgG[j]; b += bgB[j]; k++ }
                }
                if (k > 0) {
                    bgR[i] = r / k; bgG[i] = g / k; bgB[i] = b / k
                    valid[i] = true; changed = true
                }
            }
            if (!changed) return@repeat
        }
        for (i in valid.indices) if (!valid[i]) { bgR[i] = median; bgG[i] = median; bgB[i] = median }
        repeat(2) { boxBlur3(bgR, gw, gh); boxBlur3(bgG, gw, gh); boxBlur3(bgB, gw, gh) }

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val gyf = ((y + 0.5f) / bs - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val gy0 = gyf.toInt(); val gy1 = min(gh - 1, gy0 + 1); val fy = gyf - gy0
            for (x in 0 until w) {
                val gxf = ((x + 0.5f) / bs - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val gx0 = gxf.toInt(); val gx1 = min(gw - 1, gx0 + 1); val fx = gxf - gx0
                val br = bil(bgR, gw, gx0, gx1, gy0, gy1, fx, fy).coerceAtLeast(8f)
                val bg = bil(bgG, gw, gx0, gx1, gy0, gy1, fx, fy).coerceAtLeast(8f)
                val bb = bil(bgB, gw, gx0, gx1, gy0, gy1, fx, fy).coerceAtLeast(8f)
                val c = p[y * w + x]
                val r = min(255, (((c shr 16) and 255) * 255f / br).toInt())
                val g = min(255, (((c shr 8) and 255) * 255f / bg).toInt())
                val b = min(255, ((c and 255) * 255f / bb).toInt())
                out[y * w + x] = argb(r, g, b)
            }
        }
        return Image(out, w, h)
    }

    /**
     * Mặt nạ vùng có màu cần giữ (con dấu, dấu giáp lai, chữ ký mực màu).
     * - "mạnh": độ bão hòa cao, tập trung đủ dày (lọc nhiễu lẻ tẻ, viền màu JPEG quanh chữ đen)
     * - "yếu": màu nhạt hơn nhưng nằm sát vùng mạnh (rìa nét dấu, chỗ mực mờ)
     * Loại trừ dải vàng/nâu nhạt (ố giấy, bóng đèn vàng).
     */
    fun colorMask(img: Image, w: Int, h: Int): BooleanArray {
        val p = img.px
        val strong = IntArray(w * h)
        val weak = BooleanArray(w * h)
        for (i in 0 until w * h) {
            val c = p[i]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            val chroma = mx - mn
            if (chroma < 22) continue
            val hue = hue(r, g, b, mx, chroma)
            if (hue in 38f..72f) continue // vàng
            weak[i] = true
            if (chroma >= 50 && mx >= 70) strong[i] = 1
        }
        // mật độ điểm "mạnh" trong cửa sổ 5x5
        val dense = boxSum(strong, w, h, 2)
        val seed = IntArray(w * h) { if (strong[it] == 1 && dense[it] >= 6) 1 else 0 }
        val near = boxSum(seed, w, h, 3)
        return BooleanArray(w * h) { weak[it] && near[it] > 0 }
    }

    // ------------------------------------------------------------------ helpers

    private val NEIGH4 = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    fun luma(r: Int, g: Int, b: Int): Int = (r * 77 + g * 150 + b * 29) shr 8

    fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun hue(r: Int, g: Int, b: Int, mx: Int, chroma: Int): Float {
        val h = when (mx) {
            r -> ((g - b).toFloat() / chroma).let { if (it < 0) it + 6f else it }
            g -> (b - r).toFloat() / chroma + 2f
            else -> (r - g).toFloat() / chroma + 4f
        }
        return h * 60f
    }

    private fun bil(a: FloatArray, gw: Int, x0: Int, x1: Int, y0: Int, y1: Int, fx: Float, fy: Float): Float {
        val top = a[y0 * gw + x0] * (1 - fx) + a[y0 * gw + x1] * fx
        val bot = a[y1 * gw + x0] * (1 - fx) + a[y1 * gw + x1] * fx
        return top * (1 - fy) + bot * fy
    }

    private fun boxBlur3(a: FloatArray, w: Int, h: Int) {
        val t = a.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f; var k = 0
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx; val ny = y + dy
                if (nx in 0 until w && ny in 0 until h) { s += t[ny * w + nx]; k++ }
            }
            a[y * w + x] = s / k
        }
    }

    /** Tổng trong cửa sổ (2r+1)^2 bằng ảnh tích phân. */
    private fun boxSum(m: IntArray, w: Int, h: Int, r: Int): IntArray {
        val iw = w + 1
        val ii = IntArray(iw * (h + 1))
        for (y in 0 until h) {
            var row = 0
            for (x in 0 until w) {
                row += m[y * w + x]
                ii[(y + 1) * iw + x + 1] = ii[y * iw + x + 1] + row
            }
        }
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r); val x1 = min(w, x + r + 1)
                out[y * w + x] = ii[y1 * iw + x1] - ii[y0 * iw + x1] - ii[y1 * iw + x0] + ii[y0 * iw + x0]
            }
        }
        return out
    }

    private fun sampleBilinear(p: IntArray, w: Int, h: Int, sx: Float, sy: Float): Int {
        if (sx < -0.5f || sy < -0.5f || sx > w - 0.5f || sy > h - 0.5f) return -1 // trắng
        val x0 = sx.toInt().coerceIn(0, w - 1)
        val y0 = sy.toInt().coerceIn(0, h - 1)
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val fx = (sx - x0).coerceIn(0f, 1f)
        val fy = (sy - y0).coerceIn(0f, 1f)
        val c00 = p[y0 * w + x0]; val c10 = p[y0 * w + x1]
        val c01 = p[y1 * w + x0]; val c11 = p[y1 * w + x1]
        fun ch(sh: Int): Int {
            val a = ((c00 shr sh) and 255) * (1 - fx) + ((c10 shr sh) and 255) * fx
            val b = ((c01 shr sh) and 255) * (1 - fx) + ((c11 shr sh) and 255) * fx
            return (a * (1 - fy) + b * fy + 0.5f).toInt().coerceIn(0, 255)
        }
        return argb(ch(16), ch(8), ch(0))
    }
}
