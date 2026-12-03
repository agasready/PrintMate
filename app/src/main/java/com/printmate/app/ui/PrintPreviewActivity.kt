package com.printmate.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.printmate.app.R
import com.printmate.app.databinding.ActivityPrintPreviewBinding
import com.printmate.app.databinding.ItemPreviewPageBinding
import com.printmate.app.engine.BitmapProcessor
import com.printmate.app.engine.PrinterTransportManager
import com.printmate.app.model.ColorMode
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PaperSize
import com.printmate.app.model.PrintJobRecord
import com.printmate.app.model.PrintSettings
import com.printmate.app.model.PrinterProtocol
import com.printmate.app.model.PrinterRepository
import com.printmate.app.model.ScaleMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class PrintPreviewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPrintPreviewBinding
    private lateinit var repo: PrinterRepository
    private var settings = PrintSettings()
    private val previewAdapter = PreviewPageAdapter()
    private var renderedPreviews: List<Bitmap> = emptyList()

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.all { it }
        if (granted) {
            executePrintJob()
        } else {
            Toast.makeText(
                this,
                "Izin Bluetooth (Nearby Devices) diperlukan untuk mencetak ke printer Bluetooth.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrintPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.title = PrintSessionStore.jobTitle

        repo = PrinterRepository(this)

        if (PrintSessionStore.sourceBitmaps.isEmpty()) {
            Toast.makeText(this, "No pages loaded", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        settings = settings.copy(
            paperSize = PrintSessionStore.suggestedPaperSize ?: repo.getDefaultPaperSize(),
            protocolOverride = repo.getDefaultProtocol()
        )

        setupPreviewPager()
        setupControls()

        binding.btnChangePrinter.setOnClickListener {
            startActivity(Intent(this, PrinterDiscoveryActivity::class.java))
        }
        binding.layoutPrinterBar.setOnClickListener {
            startActivity(Intent(this, PrinterDiscoveryActivity::class.java))
        }
        binding.btnPrintNow.setOnClickListener { executePrintJob() }

        regeneratePreviews()
    }

    override fun onResume() {
        super.onResume()
        val printer = repo.getSelectedPrinter()
        binding.tvActivePrinter.text = if (printer == null) {
            getString(R.string.no_printer_selected)
        } else {
            "${printer.name} (${printer.connectionType.label})"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        renderedPreviews.forEach { if (!it.isRecycled) it.recycle() }
        renderedPreviews = emptyList()
    }

    private fun setupPreviewPager() {
        binding.viewPager.adapter = previewAdapter
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePageCounter(position)
            }
        })
    }

    private fun setupControls() {
        binding.btnCopiesMinus.setOnClickListener {
            if (settings.copies > 1) {
                settings = settings.copy(copies = settings.copies - 1)
                binding.tvCopies.text = settings.copies.toString()
            }
        }
        binding.btnCopiesPlus.setOnClickListener {
            if (settings.copies < 99) {
                settings = settings.copy(copies = settings.copies + 1)
                binding.tvCopies.text = settings.copies.toString()
            }
        }

        binding.switchLandscape.setOnCheckedChangeListener { _, isChecked ->
            settings = settings.copy(landscape = isChecked)
            regeneratePreviews()
        }

        val papers = PaperSize.values()
        binding.spinnerPaperSize.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            papers.map { it.label }
        )
        binding.spinnerPaperSize.setSelection(papers.indexOf(settings.paperSize).coerceAtLeast(0))
        binding.spinnerPaperSize.onItemSelectedListener = simpleSelectListener { pos ->
            val picked = papers[pos]
            if (settings.paperSize != picked) {
                settings = settings.copy(paperSize = picked)
                repo.setDefaultPaperSize(picked)
                regeneratePreviews()
            }
        }

        val colors = ColorMode.values()
        binding.spinnerColorMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            colors.map { it.label }
        )
        binding.spinnerColorMode.onItemSelectedListener = simpleSelectListener { pos ->
            val picked = colors[pos]
            if (settings.colorMode != picked) {
                settings = settings.copy(colorMode = picked)
                regeneratePreviews()
            }
        }

        val scales = ScaleMode.values()
        binding.spinnerScaleMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            scales.map { it.label }
        )
        binding.spinnerScaleMode.onItemSelectedListener = simpleSelectListener { pos ->
            val picked = scales[pos]
            if (settings.scaleMode != picked) {
                settings = settings.copy(scaleMode = picked)
                regeneratePreviews()
            }
        }

        val protocols = PrinterProtocol.values()
        binding.spinnerProtocol.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            protocols.map { it.label }
        )
        binding.spinnerProtocol.setSelection(protocols.indexOf(settings.protocolOverride).coerceAtLeast(0))
        binding.spinnerProtocol.onItemSelectedListener = simpleSelectListener { pos ->
            val picked = protocols[pos]
            settings = settings.copy(protocolOverride = picked)
            repo.setDefaultProtocol(picked)
        }
    }

    private fun regeneratePreviews() {
        val currentSettings = settings
        val sources = PrintSessionStore.sourceBitmaps
        lifecycleScope.launch {
            val newPreviews = withContext(Dispatchers.Default) {
                sources.map { src ->
                    BitmapProcessor.renderPageForPreview(src, currentSettings, maxWidthPx = 720)
                }
            }
            val old = renderedPreviews
            renderedPreviews = newPreviews
            previewAdapter.submit(newPreviews)
            old.forEach { if (!it.isRecycled) it.recycle() }
            updatePageCounter(binding.viewPager.currentItem)
        }
    }

    private fun updatePageCounter(index: Int) {
        val total = renderedPreviews.size.coerceAtLeast(1)
        binding.tvPageCounter.text = "Page ${(index + 1).coerceAtMost(total)} / $total"
    }

    private fun executePrintJob() {
        val printer = repo.getSelectedPrinter()
        if (printer == null) {
            Toast.makeText(this, "Please select a printer first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, PrinterDiscoveryActivity::class.java))
            return
        }

        if (printer.connectionType == ConnectionType.BLUETOOTH && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val needConnect = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
            val needScan = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_SCAN
            ) != PackageManager.PERMISSION_GRANTED
            if (needConnect || needScan) {
                btPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN
                    )
                )
                return
            }
        }

        val finalSettings = settings.copy(pageRange = binding.etPageRange.text.toString().trim())
        val allSources = PrintSessionStore.sourceBitmaps
        val indices = BitmapProcessor.parsePageRange(finalSettings.pageRange, allSources.size)
        val selectedPages = indices.map { allSources[it] }

        binding.btnPrintNow.isEnabled = false
        binding.btnPrintNow.text = "Printing..."

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val targetPx = if (printer.connectionType == ConnectionType.BLUETOOTH) 800 else 1200
                val prepared = selectedPages.map {
                    BitmapProcessor.renderPageForPreview(it, finalSettings, maxWidthPx = targetPx)
                }
                try {
                    PrinterTransportManager.printBitmaps(
                        context = this@PrintPreviewActivity,
                        printer = printer,
                        pages = prepared,
                        settings = finalSettings,
                        jobTitle = PrintSessionStore.jobTitle
                    )
                } finally {
                    prepared.forEach { if (!it.isRecycled) it.recycle() }
                }
            }

            repo.addJobRecord(
                PrintJobRecord(
                    id = UUID.randomUUID().toString(),
                    title = PrintSessionStore.jobTitle,
                    printerName = printer.name,
                    pageCount = selectedPages.size,
                    copies = finalSettings.copies,
                    timestamp = System.currentTimeMillis(),
                    success = result.success,
                    message = result.message
                )
            )

            binding.btnPrintNow.isEnabled = true
            binding.btnPrintNow.text = getString(R.string.print_now)

            AlertDialog.Builder(this@PrintPreviewActivity)
                .setTitle(if (result.success) "Print Sent" else "Print Failed")
                .setMessage(result.message)
                .setPositiveButton("OK") { _, _ ->
                    if (result.success) finish()
                }
                .show()
        }
    }

    private fun simpleSelectListener(onSelect: (Int) -> Unit) =
        object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onSelect(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

    private class PreviewPageAdapter : RecyclerView.Adapter<PreviewPageAdapter.VH>() {
        private var pages: List<Bitmap> = emptyList()

        fun submit(list: List<Bitmap>) {
            pages = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val binding = ItemPreviewPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(binding)
        }

        override fun getItemCount(): Int = pages.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.binding.ivPagePreview.setImageBitmap(pages[position])
        }

        class VH(val binding: ItemPreviewPageBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
