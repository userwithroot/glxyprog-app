package ru.glxyprog.podcast

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.content.pm.PackageManager
import android.webkit.JavascriptInterface
import android.graphics.drawable.GradientDrawable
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
    // =======================

    private lateinit var webView: WebView
    private lateinit var offlineView: LinearLayout
    private lateinit var splash: FrameLayout
    private var hasError = false
    private var splashShown = true
    private var startTime = 0L
    private var downloadId = -1L
    private var brandColor = Color.parseColor("#101018")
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

    // Системный медиаплеер Android для HTML5 audio на сайте
    private lateinit var mediaSession: MediaSession
    private var audioPlaying = false
    private var audioTitle = "Galaxy Progressive Podcast"
    private var audioArtist = "V.V.F."
    private var audioAlbum = "Galaxy Progressive"
    private var audioDuration = 0L
    private var audioPosition = 0L
    private var pendingMediaAction: String? = null
    private val mediaNotificationId = 7311
    private val mediaChannelId = "glxyprog_media"

    private val audioWatcherJs = """
        (function() {
          if (window.__gpAudioWatcherInstalled) return;
          window.__gpAudioWatcherInstalled = true;
          var activeAudio = null;
          var known = new WeakSet();
          function clean(v) { return (v || '').replace(/\s+/g, ' ').trim().slice(0, 180); }
          function attach(a) {
            if (!a || known.has(a)) return;
            known.add(a);
            ['play','pause','ended','loadedmetadata','timeupdate','durationchange'].forEach(function(ev) {
              a.addEventListener(ev, function() {
                if (ev === 'play') activeAudio = a;
                if (!activeAudio) activeAudio = a;
                if (window.AndroidAudio && window.AndroidAudio.onAudioEvent) {
                  var card = a.closest('[data-title], article, li, .episode, .track, .player') || a.parentElement;
                  var heading = card && card.querySelector('h1,h2,h3,[class*=title],[data-title]');
                  var title = clean(a.getAttribute('data-title') || (card && card.getAttribute('data-title')) ||
                    (heading && heading.textContent) || a.getAttribute('title') ||
                    (document.querySelector('meta[property="og:title"]') || {}).content || document.title || 'Galaxy Progressive Podcast');
                  var artist = clean(a.getAttribute('data-artist') || (card && card.getAttribute('data-artist')) ||
                    (document.querySelector('meta[name="author"]') || {}).content || 'Galaxy Progressive Podcast');
                  var img = card && card.querySelector('img');
                  var artwork = (img && (img.currentSrc || img.src)) ||
                    ((document.querySelector('meta[property="og:image"]') || {}).content || '');
                  window.AndroidAudio.onAudioEvent(JSON.stringify({
                    event: ev, title: title, artist: artist, artwork: artwork,
                    playing: !a.paused && !a.ended,
                    duration: isFinite(a.duration) ? Math.round(a.duration * 1000) : 0,
                    position: Math.round((a.currentTime || 0) * 1000),
                    index: Array.prototype.indexOf.call(document.querySelectorAll('audio'), a)
                  }));
                }
              });
            });
            if (!a.paused && !a.ended) activeAudio = a;
          }
          function scan(root) {
            if (root && root.matches && root.matches('audio')) attach(root);
            if (root && root.querySelectorAll) root.querySelectorAll('audio').forEach(attach);
          }
          scan(document);
          new MutationObserver(function(records) {
            records.forEach(function(r) { r.addedNodes.forEach(scan); });
          }).observe(document.documentElement, {childList:true, subtree:true});
          window.__gpMediaControl = function(action) {
            var a = activeAudio;
            if (!a || !document.contains(a)) a = document.querySelector('audio');
            if (!a) return;
            if (action === 'play') { var p = a.play(); if (p && p.catch) p.catch(function(){}); }
            else if (action === 'pause') a.pause();
            else if (a.paused) { var p2 = a.play(); if (p2 && p2.catch) p2.catch(function(){}); }
            else a.pause();
          };
        })();
    """.trimIndent()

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
        webView.addJavascriptInterface(AudioBridge(), "AndroidAudio")
        setupMediaSession()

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
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = 24f * density
                    setColor(Color.TRANSPARENT)
                }
                clipToOutline = true
            }, LinearLayout.LayoutParams((140 * density).toInt(), (140 * density).toInt()))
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
                    view?.evaluateJavascript(audioWatcherJs, null)
                    if (fixedColor.isEmpty()) {
                        view?.evaluateJavascript(detectColorJs) { result -> onColorDetected(result) }
                    }
                    hideSplash()
                    runPendingMediaAction()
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
            handleMediaIntent(intent)
            checkForUpdate()
        }
    }

    // ---------- Системный аудиоплеер ----------

    private inner class AudioBridge {
        @JavascriptInterface
        fun onAudioEvent(payload: String) {
            runOnUiThread {
                try {
                    val data = JSONObject(payload)
                    val event = data.optString("event")
                    audioTitle = data.optString("title", audioTitle).ifBlank { audioTitle }
                    audioArtist = data.optString("artist", audioArtist).ifBlank { audioArtist }
                    audioDuration = data.optLong("duration", audioDuration)
                    audioPosition = data.optLong("position", audioPosition)
                    audioPlaying = data.optBoolean("playing", audioPlaying)
                    updateMediaMetadata()
                    updatePlaybackState()
                    if (event == "play" || event == "pause" || event == "ended") {
                        if (event == "play") {
                            mediaSession.isActive = true
                            requestNotificationPermissionIfNeeded()
                        }
                        updateMediaNotification()
                    }
                } catch (_: Exception) { }
            }
        }
    }

    private fun setupMediaSession() {
        mediaSession = MediaSession(this, "GalaxyProgressiveMediaSession")
        mediaSession.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        mediaSession.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { controlWebAudio("play") }
            override fun onPause() { controlWebAudio("pause") }
            override fun onStop() { controlWebAudio("pause") }
        })
        updateMediaMetadata()
        updatePlaybackState()
    }

    private fun controlWebAudio(action: String) {
        if (!::webView.isInitialized) {
            pendingMediaAction = action
            return
        }
        webView.post {
            webView.evaluateJavascript("if(window.__gpMediaControl)window.__gpMediaControl('$action');", null)
        }
    }

    private fun runPendingMediaAction() {
        val action = pendingMediaAction ?: return
        pendingMediaAction = null
        controlWebAudio(action)
    }

    private fun updateMediaMetadata() {
        if (!::mediaSession.isInitialized) return
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, audioTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, audioArtist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, audioAlbum)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, audioDuration)
            .build()
        mediaSession.setMetadata(metadata)
    }

    private fun updatePlaybackState() {
        if (!::mediaSession.isInitialized) return
        val state = if (audioPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(state, audioPosition, if (audioPlaying) 1f else 0f)
                .build()
        )
    }

    private fun createMediaPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            this.action = action
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(this, requestCode, intent, flags)
    }

    private fun updateMediaNotification() {
        if (!::mediaSession.isInitialized) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!audioPlaying && audioPosition == 0L) {
            manager.cancel(mediaNotificationId)
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(mediaChannelId, "Воспроизведение", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, mediaChannelId)
            else Notification.Builder(this)
        val toggleAction = if (audioPlaying) "media_pause" else "media_play"
        val toggleIcon = if (audioPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(audioTitle)
            .setContentText(audioArtist)
            .setContentIntent(createMediaPendingIntent("media_open", 7314))
            .setOngoing(audioPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(toggleIcon, if (audioPlaying) "Пауза" else "Продолжить", createMediaPendingIntent(toggleAction, 7312))
            .setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0))
            .build()
        try { manager.notify(mediaNotificationId, notification) } catch (_: SecurityException) { }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7313)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7313 && grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            updateMediaNotification()
        }
    }

    private fun handleMediaIntent(intent: Intent?) {
        when (intent?.action) {
            "media_play" -> pendingMediaAction = "play"
            "media_pause" -> pendingMediaAction = "pause"
            "media_open" -> { }
        }
        if (pageReady && webViewReady()) runPendingMediaAction()
    }

    private fun webViewReady(): Boolean = ::webView.isInitialized

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMediaIntent(intent)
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
        if (!splashShown || !pageReady) return
        splashShown = false
        val wait = 900 - (System.currentTimeMillis() - startTime)
        splash.postDelayed({
            splash.animate().alpha(0f).setDuration(350).withEndAction {
                splash.visibility = View.GONE
            }.start()
        }, if (wait > 0) wait else 0)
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
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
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