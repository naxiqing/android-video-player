package com.videoplayer.local

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.videoplayer.local.databinding.ActivityWebBinding

/** 外链查看页：直接调用系统 WebView，不内置任何浏览器内核。 */
class WebActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWebBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DisplayRefresh.lockToMaxRefreshRate(this)
        DynamicColors.applyToActivityIfAvailable(this)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        binding = ActivityWebBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val tappableBottom = insets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom
            view.setPadding(bars.left, 0, bars.right, 0)
            binding.topBar.updatePadding(top = bars.top)
            // 手势导航（小白条）时网页延伸到其后方保持沉浸；三键导航时给底部让出空间
            binding.webContainer.updatePadding(bottom = if (tappableBottom > 0) bars.bottom else 0)
            insets
        }
        binding.webView.setBackgroundColor(
            MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        )

        setupWebView()
        setupToolbar()
        setupBackHandling()

        val url = normalizeUrl(intent.getStringExtra(EXTRA_URL) ?: intent.dataString)
        if (url == null) {
            Toast.makeText(this, R.string.link_invalid, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        binding.webTitle.text = url
        binding.webView.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.webView
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                binding.webTitle.text = url ?: binding.webTitle.text
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url ?: return false
                val scheme = target.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") {
                    return false // 网页链接留在 WebView 内打开
                }
                openExternal(target) // 其他协议交给系统处理
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.webProgress.progress = newProgress
                binding.webProgress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    binding.webTitle.text = title
                }
            }
        }
    }

    private fun setupToolbar() {
        binding.btnWebBack.setOnClickListener {
            if (binding.webView.canGoBack()) {
                binding.webView.goBack()
            } else {
                finish()
            }
        }
        binding.btnWebRefresh.setOnClickListener { binding.webView.reload() }
        binding.btnWebOpenExternal.setOnClickListener {
            binding.webView.url?.let { openExternal(Uri.parse(it)) }
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.webView.canGoBack()) {
                    binding.webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cannot_open_link, Toast.LENGTH_SHORT).show()
        }
    }

    private fun normalizeUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val candidate = if (text.contains("://")) text else "https://$text"
        val scheme = Uri.parse(candidate).scheme?.lowercase()
        return if (scheme == "http" || scheme == "https") candidate else null
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.webView.stopLoading()
            binding.webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"

        fun createIntent(context: Context, url: String): Intent =
            Intent(context, WebActivity::class.java).putExtra(EXTRA_URL, url)
    }
}
