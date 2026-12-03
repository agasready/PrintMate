package com.printmate.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.printmate.app.databinding.ActivityWebPrintBinding

class WebPrintActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWebPrintBinding

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWebPrintBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }

        binding.webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) binding.etUrl.setText(url)
            }
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.progressWeb.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                binding.progressWeb.progress = newProgress
            }
        }

        binding.btnGo.setOnClickListener { loadUrlFromBar() }
        binding.etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                loadUrlFromBar()
                true
            } else false
        }

        binding.btnCaptureWeb.setOnClickListener { captureWebViewAndPreview() }

        loadUrlFromBar()
    }

    private fun loadUrlFromBar() {
        var url = binding.etUrl.text.toString().trim()
        if (url.isEmpty()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        binding.webView.loadUrl(url)
    }

    private fun captureWebViewAndPreview() {
        val w = binding.webView.width
        val h = binding.webView.height
        if (w <= 0 || h <= 0) {
            Toast.makeText(this, "Page not ready yet", Toast.LENGTH_SHORT).show()
            return
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        binding.webView.draw(canvas)

        val title = binding.webView.title?.take(40).orEmpty().ifBlank { "Web Page" }
        PrintSessionStore.setPages(title, listOf(bmp))
        startActivity(Intent(this, PrintPreviewActivity::class.java))
    }
}
