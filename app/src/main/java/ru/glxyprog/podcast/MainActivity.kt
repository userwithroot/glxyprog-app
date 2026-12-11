package ru.glxyprog.podcast

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class MainActivity : Activity() {

    private val siteUrl = "https://glxyprog.ru/"
    private val siteHost = "glxyprog.ru"

    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var offlineView: LinearLayout
    private var hasError = false

    // Убирает синюю подсветку при нажатии и контекстное меню у ссылок
    private val cleanCss = "(function(){var s=document.createElement('style');" +
        "s.innerHTML='*{-webkit-tap-highlight-color:transparent!important;" +
        "-webkit-touch-callout:none;outline:none!important}';" +
        "document.head.appendChild(s);})()"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        webView = WebView(this)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }

        // Экран «нет интернета»
        offlineView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1B1340"))
            setPadding(64, 64, 64, 64)
            visibility = View.GONE
            isClickable = true
            val msg = TextView(context).apply {
                text = "Для работы приложения необходимо интернет-соединение"
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
            }
            val btn = Button(context).apply {
                text = "Повторить"
                setOnClickListener {
                    hasError = false
                    offlineView.visibility = View.GONE
                    webView.reload()
                }
            }
            addView(msg)
            addView(
                btn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 48 }
            )
        }

        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(progress, FrameLayout.LayoutParams(-1, 12))
        root.addView(offlineView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        webView.apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isLongClickable = false
            isHapticFeedbackEnabled = false
            setOnLongClickListener { true }
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            loadWithOverviewMode = true
            useWideViewPort = true
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri: Uri = request.url
                val host = uri.host ?: ""
                return if (host == siteHost || host.endsWith(".$siteHost")) {
                    false
                } else {
                    try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                hasError = false
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                if (!hasError) {
                    offlineView.visibility = View.GONE
                    view?.evaluateJavascript(cleanCss, null)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    hasError = true
                    progress.visibility = View.GONE
                    offlineView.visibility = View.VISIBLE
                }
            }
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(siteUrl)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
