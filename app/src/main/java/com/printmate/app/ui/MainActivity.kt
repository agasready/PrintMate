package com.printmate.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Layout
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.printmate.app.R
import com.printmate.app.databinding.ActivityMainBinding
import com.printmate.app.databinding.ItemJobHistoryBinding
import com.printmate.app.engine.BitmapProcessor
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrintJobRecord
import com.printmate.app.model.PrinterRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: PrinterRepository
    private val historyAdapter = JobHistoryAdapter()

    private val pickImagesLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) loadImagesAndPreview(uris)
    }

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) loadPdfAndPreview(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = PrinterRepository(this)

        binding.rvHistory.layoutManager = LinearLayoutManager(this)
        binding.rvHistory.adapter = historyAdapter

        val openDiscovery = View.OnClickListener {
            startActivity(Intent(this, PrinterDiscoveryActivity::class.java))
        }
        binding.cardPrinter.setOnClickListener(openDiscovery)
        binding.btnSelectPrinter.setOnClickListener(openDiscovery)

        binding.cardPhotos.setOnClickListener {
            pickImagesLauncher.launch("image/*")
        }

        binding.cardPdf.setOnClickListener {
            pickPdfLauncher.launch(arrayOf("application/pdf"))
        }

        binding.cardWeb.setOnClickListener {
            startActivity(Intent(this, WebPrintActivity::class.java))
        }

        binding.cardText.setOnClickListener {
            startActivity(Intent(this, TextPrintActivity::class.java))
        }

        binding.btnTestPage.setOnClickListener {
            launchTestPagePreview()
        }

        binding.btnSystemPrintSettings.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
            }.onFailure {
                Toast.makeText(this, "Open Android Settings > Connected Devices > Printing", Toast.LENGTH_LONG).show()
            }
        }

        binding.tvClearHistory.setOnClickListener {
            repo.clearRecentJobs()
            refreshUi()
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val printer = repo.getSelectedPrinter()
        if (printer == null) {
            binding.tvPrinterName.text = getString(R.string.no_printer_selected)
            binding.tvPrinterDetail.text = getString(R.string.tap_to_select_printer)
            binding.btnSelectPrinter.text = getString(R.string.select_printer)
            binding.ivPrinterIcon.setImageResource(R.drawable.ic_printer)
        } else {
            binding.tvPrinterName.text = printer.name
            binding.tvPrinterDetail.text = "${printer.connectionType.label} • ${printer.displayAddress()}"
            binding.btnSelectPrinter.text = getString(R.string.change_printer)
            binding.ivPrinterIcon.setImageResource(
                when (printer.connectionType) {
                    ConnectionType.WIFI -> R.drawable.ic_wifi
                    ConnectionType.USB -> R.drawable.ic_usb
                    ConnectionType.BLUETOOTH -> R.drawable.ic_bluetooth
                }
            )
        }

        val jobs = repo.getRecentJobs()
        historyAdapter.submit(jobs)
        binding.tvEmptyHistory.visibility = if (jobs.isEmpty()) View.VISIBLE else View.GONE
        binding.tvClearHistory.visibility = if (jobs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun handleIncomingIntent(intent: Intent) {
        val action = intent.action ?: return
        val type = intent.type ?: ""
        when (action) {
            Intent.ACTION_SEND -> {
                if (type.startsWith("image/")) {
                    val uri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                    if (uri != null) loadImagesAndPreview(listOf(uri))
                } else if (type == "application/pdf") {
                    val uri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                    if (uri != null) loadPdfAndPreview(uri)
                } else if (type == "text/plain") {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                    if (text.isNotBlank()) {
                        val pages = BitmapProcessor.renderTextToBitmaps(
                            text = text,
                            fontSizeSp = 15f,
                            bold = false,
                            align = Layout.Alignment.ALIGN_NORMAL
                        )
                        PrintSessionStore.setPages("Shared Text", pages)
                        startActivity(Intent(this, PrintPreviewActivity::class.java))
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (type.startsWith("image/")) {
                    val uris = getParcelableUriList(intent, Intent.EXTRA_STREAM)
                    if (uris.isNotEmpty()) loadImagesAndPreview(uris)
                }
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                val resolvedType = type.ifBlank { contentResolver.getType(uri).orEmpty() }
                when {
                    resolvedType == "application/pdf" || uri.toString().lowercase().endsWith(".pdf") -> {
                        loadPdfAndPreview(uri)
                    }
                    resolvedType.startsWith("image/") -> {
                        loadImagesAndPreview(listOf(uri))
                    }
                    else -> {
                        // Fallback: try opening as PDF
                        loadPdfAndPreview(uri)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
    }

    private fun loadImagesAndPreview(uris: List<Uri>) {
        Toast.makeText(this, "Loading ${uris.size} image(s)...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val bitmaps = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri -> decodeScaledBitmap(uri, 1600) }
            }
            if (bitmaps.isEmpty()) {
                Toast.makeText(this@MainActivity, "Could not load selected image(s)", Toast.LENGTH_SHORT).show()
                return@launch
            }
            PrintSessionStore.setPages("Photos (${bitmaps.size})", bitmaps)
            startActivity(Intent(this@MainActivity, PrintPreviewActivity::class.java))
        }
    }

    private fun loadPdfAndPreview(uri: Uri) {
        Toast.makeText(this, "Rendering PDF pages...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val pages = withContext(Dispatchers.IO) {
                val out = mutableListOf<Bitmap>()
                runCatching {
                    contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            val maxPages = minOf(renderer.pageCount, 30)
                            for (i in 0 until maxPages) {
                                renderer.openPage(i).use { page ->
                                    val scale = (1200f / page.width.coerceAtLeast(1)).coerceIn(1f, 2.5f)
                                    val w = (page.width * scale).toInt()
                                    val h = (page.height * scale).toInt()
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    val canvas = Canvas(bmp)
                                    canvas.drawColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                    out.add(bmp)
                                }
                            }
                        }
                    }
                }
                out
            }
            if (pages.isEmpty()) {
                Toast.makeText(this@MainActivity, "Failed to open PDF file", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "PDF Document"
            PrintSessionStore.setPages(name, pages)
            startActivity(Intent(this@MainActivity, PrintPreviewActivity::class.java))
        }
    }

    private fun decodeScaledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun launchTestPagePreview() {
        val bmp = Bitmap.createBitmap(1000, 1400, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val border = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(40f, 40f, 960f, 1360f, border)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(21, 101, 192)
            textSize = 64f
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText("PrintMate Test Page", 90f, 160f, titlePaint)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 34f
        }
        val printer = repo.getSelectedPrinter()
        val lines = listOf(
            "Date: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()),
            "Printer: " + (printer?.name ?: "Not selected"),
            "Connection: " + (printer?.connectionType?.label ?: "-"),
            "Protocol: " + (printer?.effectiveProtocol()?.label ?: "-"),
            "",
            "Color & Grayscale Calibration Bars:"
        )
        var y = 250f
        lines.forEach {
            canvas.drawText(it, 90f, y, bodyPaint)
            y += 52f
        }

        val colors = listOf(Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE)
        val barW = 820f / colors.size
        val barPaint = Paint()
        colors.forEachIndexed { idx, c ->
            barPaint.color = c
            canvas.drawRect(90f + idx * barW, y + 20f, 90f + (idx + 1) * barW - 8f, y + 180f, barPaint)
        }

        y += 260f
        canvas.drawText("If you can read this clearly, your printer is ready!", 90f, y, bodyPaint)

        PrintSessionStore.setPages("PrintMate Test Page", listOf(bmp))
        startActivity(Intent(this, PrintPreviewActivity::class.java))
    }

    private class JobHistoryAdapter : RecyclerView.Adapter<JobHistoryAdapter.VH>() {
        private var items: List<PrintJobRecord> = emptyList()
        private val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

        fun submit(list: List<PrintJobRecord>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val binding = ItemJobHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(binding)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.tvJobTitle.text = item.title
            holder.binding.tvJobSubtitle.text =
                "${item.printerName} • ${item.pageCount}p x${item.copies} • ${fmt.format(Date(item.timestamp))}"
            holder.binding.tvJobStatus.text = if (item.success) "Printed" else "Failed"
            holder.binding.tvJobStatus.setTextColor(
                ContextCompat.getColor(
                    holder.itemView.context,
                    if (item.success) R.color.status_connected else R.color.status_disconnected
                )
            )
        }

        class VH(val binding: ItemJobHistoryBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
