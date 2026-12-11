package ru.glxyprog.podcast

import android.annotation.SuppressLint
import android.app.Activity
import android.widget.VideoView
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    // ====== НАСТРОЙКИ ======
    private val siteUrl = "https://glxyprog.ru/"
    private val siteHost = "glxyprog.ru"
    // Репозиторий, откуда берутся обновления: "логин/имя_репозитория"
    private val githubRepo = "userwithroot/glxyprog-app"
    // Если цвет шторки определился неверно — впишите свой, например "#0A0A1F"
    private val fixedColor = ""
    // Заставка с видео: файл app/src/main/res/raw/splash.mp4
    private val splashMuted = true          // false, если нужен звук
    private val splashBackground = "#000000" // цвет полей вокруг видео
    private val splashMaxMs = 6000L          // максимум, сколько показывать видео
    // =======================

    private lateinit var webView: WebView
    private lateinit var offlineView: LinearLayout
    private lateinit var splash: FrameLayout
    private var hasError = false
    private var splashShown = true
    private var startTime = 0L
    private var downloadId = -1L
    private var brandColor = Color.parseColor("#101018")
    private var videoDone = true
    private var pageReady = false

    private val cleanCss = "(function(){var s=document.createElement('style');" +
        "s.innerHTML='*{-webkit-tap-highlight-color:transparent!important;" +
        "-webkit-touch-callout:none;outline:none!important}';" +
        "document.head.appendChild(s);})()"

    private val detectColorJs = "(function(){" +
        "var m=document.querySelector('meta[name=theme-color]');" +
        "if(m&&m.content)return m.content;" +
        "var c=getComputedStyle(document.body).backgroundColor;" +
        "if(!c||c==='transparent'||c.indexOf('rgba(0, 0, 0, 0)')===0)" +
        "c=getComputedStyle(document.documentElement).backgroundColor;" +
        "return c;})()"

    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startTime = System.currentTimeMillis()

        // Цвет: заданный вручную -> сохранённый с прошлого запуска -> по умолчанию
        brandColor = when {
            fixedColor.isNotEmpty() -> Color.parseColor(fixedColor)
            else -> prefs.getInt("brand", brandColor)
        }
        applyBrandColor(brandColor)

        val density = resources.displayMetrics.density
        val root = FrameLayout(this)
        root.setBackgroundColor(brandColor)

        webView = WebView(this)
        webView.setBackgroundColor(brandColor)

        // Экран «нет интернета»
        offlineView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(brandColor)
            setPadding(64, 64, 64, 64)
            visibility = View.GONE
            isClickable = true
            addView(TextView(context).apply {
                text = "Для работы приложения необходимо интернет-соединение"
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
            })
            addView(
                Button(context).apply {
                    text = "Повторить"
                    setOnClickListener {
                        hasError = false
                        offlineView.visibility = View.GONE
                        webView.reload()
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 48 }
            )
        }

        // Загрузочный экран
        splash = FrameLayout(this).apply {
            setBackgroundColor(brandColor)
            isClickable = true
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            box.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_launcher)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams((140 * density).toInt(), (140 * density).toInt()))
            box.addView(TextView(context).apply {
                text = "GALAXY PROGRESSIVE"
                setTextColor(Color.WHITE)
                textSize = 18f
                letterSpacing = 0.15f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (20 * density).toInt() })
            addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }

        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(offlineView, FrameLayout.LayoutParams(-1, -1))
        root.addView(splash, FrameLayout.LayoutParams(-1, -1))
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

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                hasError = false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!hasError) {
                    offlineView.visibility = View.GONE
                    view?.evaluateJavascript(cleanCss, null)
                    if (fixedColor.isEmpty()) {
                        view?.evaluateJavascript(detectColorJs) { result -> onColorDetected(result) }
                    }
                    hideSplash()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    hasError = true
                    offlineView.visibility = View.VISIBLE
                    hideSplash()
                }
            }
        }

        // Приём события «загрузка обновления завершена»
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(onDownloaded, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(onDownloaded, filter)
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            splash.visibility = View.GONE
            splashShown = false
        } else {
            webView.loadUrl(siteUrl)
            setupSplashVideo()
            checkForUpdate()
        }
    }

    // ---------- Цвет шторки ----------

    private fun applyBrandColor(color: Int) {
        brandColor = color
        window.statusBarColor = color
        window.navigationBarColor = color
        val light = Color.luminance(color) > 0.5f
        var flags = window.decorView.systemUiVisibility
        flags = if (light) {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        } else {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }
        if (Build.VERSION.SDK_INT >= 26) {
            flags = if (light) {
                flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else {
                flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun onColorDetected(raw: String?) {
        if (raw == null) return
        val s = raw.trim('"')
        try {
            val color: Int? = if (s.startsWith("#")) {
                Color.parseColor(s)
            } else {
                val n = Regex("[0-9.]+").findAll(s).map { it.value.toDouble() }.toList()
                if (n.size >= 3 && (n.size < 4 || n[3] > 0.0)) {
                    Color.rgb(n[0].toInt(), n[1].toInt(), n[2].toInt())
                } else null
            }
            if (color != null) {
                prefs.edit().putInt("brand", color).apply()
                applyBrandColor(color)
                webView.setBackgroundColor(color)
                offlineView.setBackgroundColor(color)
            }
        } catch (_: Exception) {
        }
    }

    // ---------- Загрузочный экран ----------

        private fun hideSplash() {
        pageReady = true
        tryHideSplash()
    }

    private fun tryHideSplash() {
        if (!splashShown || !pageReady || !videoDone) return
        splashShown = false
        val wait = 900 - (System.currentTimeMillis() - startTime)
        splash.postDelayed({
            splash.animate().alpha(0f).setDuration(350).withEndAction {
                splash.visibility = View.GONE
            }.start()
        }, if (wait > 0) wait else 0)
    }

    private fun setupSplashVideo() {
        val resId = resources.getIdentifier("splash", "raw", packageName)
        if (resId == 0) return // видео нет — остаётся заставка с иконкой
        splash.removeAllViews()
        splash.setBackgroundColor(Color.parseColor(splashBackground))
        val video = VideoView(this)
        splash.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        videoDone = false
        video.setOnPreparedListener { mp ->
            if (splashMuted) mp.setVolume(0f, 0f)
        }
        video.setOnCompletionListener {
            videoDone = true
            tryHideSplash()
        }
        video.setOnErrorListener { _, _, _ ->
            videoDone = true
            tryHideSplash()
            true
        }
        video.setVideoURI(Uri.parse("android.resource://$packageName/$resId"))
        video.start()
        splash.postDelayed({
            videoDone = true
            tryHideSplash()
        }, splashMaxMs)
    }

    // ---------- Обновления через GitHub Releases ----------

    private fun currentVersionCode(): Int {
        val pi = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt()
        else @Suppress("DEPRECATION") pi.versionCode
    }

    private fun checkForUpdate() {
        Thread {
            try {
                val conn = URL("https://api.github.com/repos/$githubRepo/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "GalaxyProgApp")
                if (conn.responseCode != 200) return@Thread
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name").filter { it.isDigit() }.toIntOrNull()
                    ?: return@Thread
                if (latest <= currentVersionCode()) return@Thread
                val assets = json.getJSONArray("assets")
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name").endsWith(".apk")) {
                        apkUrl = a.getString("browser_download_url")
                        break
                    }
                }
                val url = apkUrl ?: return@Thread
                runOnUiThread { if (!isFinishing) showUpdateDialog(url) }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun showUpdateDialog(url: String) {
        AlertDialog.Builder(this)
            .setTitle("Доступно обновление")
            .setMessage("Вышла новая версия приложения. Обновить сейчас?")
            .setPositiveButton("Обновить") { _, _ -> startDownload(url) }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun startDownload(url: String) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this,
                "Разрешите установку из этого источника, затем перезапустите приложение",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        val file = File(getExternalFilesDir(null), "update.apk")
        if (file.exists()) file.delete()
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("Galaxy Progressive")
            .setDescription("Загрузка обновления")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(this, null, "update.apk")
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        downloadId = dm.enqueue(request)
        Toast.makeText(this, "Загрузка обновления…", Toast.LENGTH_SHORT).show()
    }

    private val onDownloaded = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != downloadId) return
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val c = dm.query(DownloadManager.Query().setFilterById(id))
            var ok = false
            if (c.moveToFirst()) {
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                ok = status == DownloadManager.STATUS_SUCCESSFUL
            }
            c.close()
            if (ok) installApk()
        }
    }

    private fun installApk() {
        val file = File(getExternalFilesDir(null), "update.apk")
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    // ---------- Системное ----------

    override fun onDestroy() {
        try { unregisterReceiver(onDownloaded) } catch (_: Exception) {}
        super.onDestroy()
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
