package vn.appscan.scanner

import vn.appscan.scanner.core.FilterMode
import java.io.File

/**
 * Một trang tài liệu. [originalFile] là ảnh gốc sau khi căn mép – KHÔNG bao giờ bị ghi đè;
 * mọi chỉnh sửa (xoay, làm trắng) chỉ là tham số và được áp dụng khi hiển thị/xuất.
 */
class Page(val id: String, val originalFile: File) {
    /** Góc tự xoay 0/90/180/270 (chiều kim đồng hồ) do nhận dạng hướng chữ. */
    @Volatile var autoRotation = 0
    /** Góc làm thẳng nhỏ (độ). */
    @Volatile var skewDeg = 0f
    /** Góc người dùng tự xoay thêm 0/90/180/270. */
    @Volatile var userRotation = 0
    @Volatile var mode = FilterMode.WHITEN
    @Volatile var strength = 0.5f
    @Volatile var autoStraighten = true
    @Volatile var analyzed = false

    val totalRotation: Int get() = (autoRotation + userRotation) % 360

    fun renderKey(maxSide: Int) =
        "$id|$totalRotation|${if (autoStraighten) skewDeg else 0f}|$mode|$strength|$maxSide"
}

/** Phiên làm việc hiện tại – giữ qua việc tạo lại Activity. */
object Session {
    val pages = ArrayList<Page>()
    var current = 0
}
