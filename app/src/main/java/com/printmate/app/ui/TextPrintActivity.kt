package com.printmate.app.ui

import android.content.Intent
import android.os.Bundle
import android.text.Layout
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.printmate.app.databinding.ActivityTextPrintBinding
import com.printmate.app.engine.BitmapProcessor
import com.printmate.app.model.PaperSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TextPrintActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTextPrintBinding

    private val paperChoices = listOf(
        PaperSize.A6,
        PaperSize.A4,
        PaperSize.A5,
        PaperSize.THERMAL_58MM,
        PaperSize.THERMAL_80MM,
        PaperSize.THERMAL_A6
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTextPrintBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.spinnerTextPaper.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            paperChoices.map { it.label }
        )

        binding.btnSampleReceipt.setOnClickListener {
            val now = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())
            binding.etTextContent.setText(
                """
                ================================
                      TOKO PRINTMATE JAYA
                  Jl. Teknologi No. 88, Jakarta
                ================================
                Tanggal : $now
                Kasir   : Admin
                --------------------------------
                1x Kopi Susu Gula Aren   22.000
                2x Roti Bakar Coklat     30.000
                1x Teh Tarik Dingin      15.000
                --------------------------------
                TOTAL                 Rp 67.000
                TUNAI                 Rp 70.000
                KEMBALI               Rp  3.000
                ================================
                    Terima Kasih Sudah Belanja!
                """.trimIndent()
            )
            binding.spinnerTextPaper.setSelection(1) // 58mm Thermal
        }

        binding.btnPreviewText.setOnClickListener {
            val text = binding.etTextContent.text.toString()
            if (text.isBlank()) {
                Toast.makeText(this, "Please type some text first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val paper = paperChoices[binding.spinnerTextPaper.selectedItemPosition]
            val fontSize = 10f + binding.seekFontSize.progress
            val align = if (binding.cbCenter.isChecked) {
                Layout.Alignment.ALIGN_CENTER
            } else {
                Layout.Alignment.ALIGN_NORMAL
            }
            val pages = BitmapProcessor.renderTextToBitmaps(
                text = text,
                fontSizeSp = fontSize,
                bold = binding.cbBold.isChecked,
                align = align,
                thermalWidthPx = paper.thermalDotsWidth
            )
            PrintSessionStore.setPages("Text Document", pages, paper)
            startActivity(Intent(this, PrintPreviewActivity::class.java))
        }
    }
}
