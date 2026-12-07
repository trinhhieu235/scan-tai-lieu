package vn.appscan.scanner

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import vn.appscan.scanner.core.FilterMode
import vn.appscan.scanner.core.PdfJpegWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private val analyzer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private lateinit var scanner: GmsDocumentScanner
    private lateinit var preview: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var emptyHint: TextView
    private lateinit var pageInfo: TextView
    private lateinit var thumbs: LinearLayout
    private lateinit var modeGroup: RadioGroup
    private lateinit var strength: SeekBar
    private lateinit var strengthRow: View
    private lateinit var straighten: CheckBox
    private lateinit var controls: View
    private lateinit var btnExport: Button

    private var pendingPdf: List<PdfJpegWriter.JpegPage>? = null
    private var bindingUi = false
    private var renderSeq = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        scanner = GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)       // cho phép lấy ảnh có sẵn trong thư viện
                .setPageLimit(100)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                // BASE: tự nhận mép + kéo 4 góc thủ công + xoay/sắp xếp, KHÔNG dùng bộ lọc của Google
                // (bộ lọc của app tự làm để giữ con dấu)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE)
                .build()
        )

        preview = findViewById(R.id.preview)
        progress = findViewById(R.id.progress)
        emptyHint = findViewById(R.id.emptyHint)
        pageInfo = findViewById(R.id.pageInfo)
        thumbs = findViewById(R.id.thumbs)
        modeGroup = findViewById(R.id.modeGroup)
        strength = findViewById(R.id.strength)
        strengthRow = findViewById(R.id.strengthRow)
        straighten = findViewById(R.id.straighten)
        controls = findViewById(R.id.controls)
        btnExport = findViewById(R.id.btnExport)

        findViewById<Button>(R.id.btnScan).setOnClickListener { startScan() }
        btnExport.setOnClickListener { exportPdf() }
        findViewById<Button>(R.id.btnRotateLeft).setOnClickListener { rotateCurrent(270) }
        findViewById<Button>(R.id.btnRotateRight).setOnClickListener { rotateCurrent(90) }
        findViewById<Button>(R.id.btnDelete).setOnClickListener { deleteCurrent() }
        findViewById<Button>(R.id.btnApplyAll).setOnClickListener { applyToAll() }

        modeGroup.setOnCheckedChangeListener { _, id ->
            if (bindingUi) return@setOnCheckedChangeListener
            val p = currentPage() ?: return@setOnCheckedChangeListener
            p.mode = when (id) {
                R.id.modeOriginal -> FilterMode.ORIGINAL
                R.id.modeBw -> FilterMode.BW
                else -> FilterMode.WHITEN
            }
            bindControls(); refresh()
        }
        strength.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {
                val p = currentPage() ?: return
                p.strength = sb.progress / 100f
                refresh()
            }
        })
        straighten.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            currentPage()?.autoStraighten = checked
            refresh()
        }
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdown()
        analyzer.shutdown()
    }

    // ------------------------------------------------------------------ chụp

    private fun startScan() {
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { sender: IntentSender ->
                try {
                    startIntentSenderForResult(sender, REQ_SCAN, null, 0, 0, 0)
                } catch (e: IntentSender.SendIntentException) {
                    toast(getString(R.string.scan_error, e.message))
                }
            }
            .addOnFailureListener { e -> toast(getString(R.string.scan_error, e.message)) }
    }

    @Deprecated("Dùng API cũ để không phụ thuộc AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_SCAN -> if (resultCode == RESULT_OK) {
                val uris = GmsDocumentScanningResult.fromActivityResultIntent(data)?.pages?.map { it.imageUri }.orEmpty()
                importPages(uris)
            }
            REQ_CREATE_PDF -> {
                val pages = pendingPdf
                pendingPdf = null
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null && pages != null) writePdfToUri(uri, pages)
            }
        }
    }

    private fun importPages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        setBusy(true)
        worker.execute {
            val dir = File(filesDir, "originals").apply { mkdirs() }
            val added = ArrayList<Page>()
            for (u in uris) {
                try {
                    val id = UUID.randomUUID().toString()
                    val f = File(dir, "$id.jpg")
                    // sao chép nguyên vẹn ảnh gốc; ảnh này không bao giờ bị sửa
                    contentResolver.openInputStream(u)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
                    added.add(Page(id, f))
                } catch (e: Exception) {
                    main.post { toast(getString(R.string.import_error, e.message)) }
                }
            }
            main.post {
                val first = Session.pages.size
                Session.pages.addAll(added)
                if (added.isNotEmpty()) Session.current = first
                refresh()
            }
            main.post { setBusy(false) }
            analyzer.execute {
                for (p in added) {
                    try { ImagePipeline.analyze(p) } catch (e: Exception) { p.analyzed = true }
                    main.post { refresh() }
                }
            }
        }
    }

    // ------------------------------------------------------------------ chỉnh trang

    private fun currentPage(): Page? = Session.pages.getOrNull(Session.current)

    private fun rotateCurrent(deg: Int) {
        val p = currentPage() ?: return
        p.userRotation = (p.userRotation + deg) % 360
        refresh()
    }

    private fun deleteCurrent() {
        val p = currentPage() ?: return
        AlertDialog.Builder(this)
            .setMessage(R.string.confirm_delete)
            .setPositiveButton(R.string.delete) { _, _ ->
                // chỉ xóa bản sao trong bộ nhớ app, không đụng tới ảnh trong thư viện của người dùng
                Session.pages.remove(p)
                p.originalFile.delete()
                Session.current = Session.current.coerceAtMost(Session.pages.size - 1).coerceAtLeast(0)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyToAll() {
        val p = currentPage() ?: return
        for (o in Session.pages) {
            o.mode = p.mode; o.strength = p.strength; o.autoStraighten = p.autoStraighten
        }
        toast(getString(R.string.applied_all))
        refresh()
    }

    // ------------------------------------------------------------------ hiển thị

    private fun refresh() {
        val pages = Session.pages
        val has = pages.isNotEmpty()
        emptyHint.visibility = if (has) View.GONE else View.VISIBLE
        controls.visibility = if (has) View.VISIBLE else View.GONE
        btnExport.isEnabled = has
        pageInfo.text = if (has) getString(R.string.page_info, Session.current + 1, pages.size) else ""
        bindControls()
        rebuildThumbs()
        val p = currentPage()
        if (p == null) { preview.setImageDrawable(null); return }
        loadInto(p, PREVIEW_SIDE, preview, ++renderSeq)
    }

    private fun bindControls() {
        val p = currentPage() ?: return
        bindingUi = true
        modeGroup.check(
            when (p.mode) {
                FilterMode.ORIGINAL -> R.id.modeOriginal
                FilterMode.WHITEN -> R.id.modeWhiten
                FilterMode.BW -> R.id.modeBw
            }
        )
        strength.progress = (p.strength * 100).toInt()
        strengthRow.visibility = if (p.mode == FilterMode.ORIGINAL) View.GONE else View.VISIBLE
        straighten.isChecked = p.autoStraighten
        bindingUi = false
    }

    private fun rebuildThumbs() {
        thumbs.removeAllViews()
        val size = (resources.displayMetrics.density * 72).toInt()
        Session.pages.forEachIndexed { i, p ->
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, (size * 1.35f).toInt()).apply { setMargins(6, 6, 6, 6) }
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(if (i == Session.current) Color.parseColor("#1E88E5") else Color.parseColor("#DDDDDD"))
                setPadding(4, 4, 4, 4)
                contentDescription = getString(R.string.page_info, i + 1, Session.pages.size)
                setOnClickListener { Session.current = i; refresh() }
            }
            thumbs.addView(iv)
            loadInto(p, THUMB_SIDE, iv, null)
        }
    }

    private fun loadInto(p: Page, side: Int, target: ImageView, seq: Int?) {
        val key = p.renderKey(side)
        cache.get(key)?.let { target.setImageBitmap(it); return }
        if (seq != null) progress.visibility = View.VISIBLE
        worker.execute {
            val bmp = try { ImagePipeline.render(p, side) } catch (e: Exception) { null }
            main.post {
                if (bmp != null) cache.put(key, bmp)
                if (seq == null || seq == renderSeq) {
                    if (bmp != null) target.setImageBitmap(bmp)
                    if (seq != null) progress.visibility = View.GONE
                }
            }
        }
    }

    private fun setBusy(b: Boolean) {
        progress.visibility = if (b) View.VISIBLE else View.GONE
        btnExport.isEnabled = !b && Session.pages.isNotEmpty()
    }

    // ------------------------------------------------------------------ xuất PDF

    private fun exportPdf() {
        val pages = Session.pages.toList()
        if (pages.isEmpty()) return
        if (pages.any { !it.analyzed }) { toast(getString(R.string.wait_analyze)); return }
        setBusy(true)
        val name = "Scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".pdf"
        worker.execute {
            try {
                val rendered = PdfSaver.renderPages(pages) { i, n -> main.post { pageInfo.text = getString(R.string.exporting, i, n) } }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val uri = PdfSaver.saveToDownloads(this, name, rendered)
                    main.post { setBusy(false); refresh(); onSaved(uri, name) }
                } else {
                    main.post {
                        setBusy(false); refresh()
                        pendingPdf = rendered
                        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_TITLE, name)
                        }
                        startActivityForResult(intent, REQ_CREATE_PDF)
                    }
                }
            } catch (e: Throwable) {
                main.post { setBusy(false); refresh(); toast(getString(R.string.export_error, e.message)) }
            }
        }
    }

    private fun writePdfToUri(uri: Uri, pages: List<PdfJpegWriter.JpegPage>) {
        setBusy(true)
        worker.execute {
            try {
                contentResolver.openOutputStream(uri)!!.use { PdfSaver.write(pages, it) }
                main.post { setBusy(false); onSaved(uri, uri.lastPathSegment ?: "PDF") }
            } catch (e: Exception) {
                main.post { setBusy(false); toast(getString(R.string.export_error, e.message)) }
            }
        }
    }

    private fun onSaved(uri: Uri, name: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.saved_title)
            .setMessage(getString(R.string.saved_message, PdfSaver.OUTPUT_FOLDER, name))
            .setPositiveButton(R.string.open) { _, _ ->
                startSafely(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
            .setNeutralButton(R.string.share) { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startSafely(Intent.createChooser(send, getString(R.string.share)))
            }
            .setNegativeButton(R.string.new_doc) { _, _ -> newDocument() }
            .show()
    }

    private fun newDocument() {
        for (p in Session.pages) p.originalFile.delete()
        Session.pages.clear()
        Session.current = 0
        cache.evictAll()
        refresh()
    }

    private fun startSafely(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast(getString(R.string.no_app)) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_SCAN = 1
        private const val REQ_CREATE_PDF = 2
        private const val PREVIEW_SIDE = 1600
        private const val THUMB_SIDE = 240
    }
}
