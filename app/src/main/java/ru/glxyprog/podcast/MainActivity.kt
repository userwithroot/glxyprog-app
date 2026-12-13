package ru.glxyprog.podcast

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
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
    // Через сколько мс заставка исчезнет в любом случае (защита от «зависания»)
    private val splashMaxMs = 6000L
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
    private var scriptsInjected = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private var pendingAudio: JSONObject? = null
    private val applyPendingAudio = Runnable {
        pendingAudio?.let { applyAudioState(it) }
        pendingAudio = null
    }

    private val cleanCss = "(function(){if(document.getElementById('gp-clean'))return;" +
        "var s=document.createElement('style');s.id='gp-clean';" +
        "s.innerHTML='*{-webkit-tap-highlight-color:transparent!important;" +
        "-webkit-touch-callout:none;outline:none!important}';" +
        "(document.head||document.documentElement).appendChild(s);})()"

    private val detectColorJs = "(function(){" +
        "var m=document.querySelector('meta[name=theme-color]');" +
        "if(m&&m.content)return m.content;" +
        "var c=getComputedStyle(document.body).backgroundColor;" +
        "if(!c||c==='transparent'||c.indexOf('rgba(0, 0, 0, 0)')===0)" +
        "c=getComputedStyle(document.documentElement).backgroundColor;" +
        "return c;})()"

    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    // Скрипт следит за <audio> на сайте, сообщает приложению о состоянии
    // и принимает команды: play, pause, toggle, seek, seekby, next, prev
    private val audioWatcherJs = """
        (function() {
          if (window.__gpAudioWatcherInstalled) return;
          window.__gpAudioWatcherInstalled = true;
          var active = null;
          var known = new WeakSet();
          var lastSync = 0;

          function clean(v) { return (v || '').replace(/\s+/g, ' ').trim().slice(0, 180); }
          function abs(u) { try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; } }
          function srcOf(a) { return a.currentSrc || a.src || ''; }
          function isLive(a) {
            var d = a.duration;
            return d === Infinity || (isNaN(d) && /\/listen\//i.test(srcOf(a)));
          }
          function tracks() {
            return Array.prototype.filter.call(document.querySelectorAll('audio'), function(x) {
              return (srcOf(x) || x.querySelector('source')) && !isLive(x);
            });
          }
          function findCard(a) {
            var c = a.closest('[data-title], article, li, .episode, .track, .player, .card, .item');
            if (c) return c;
            var n = a.parentElement, best = a.parentElement;
            for (var i = 0; i < 6 && n && n !== document.body; i++) {
              if (n.querySelectorAll('audio').length > 1) break;
              best = n; n = n.parentElement;
            }
            return best;
          }
          function pickImage(card) {
            if (!card) return '';
            var imgs = card.querySelectorAll('img');
            var fallback = '';
            for (var i = 0; i < imgs.length; i++) {
              var im = imgs[i];
              var s = im.currentSrc || im.src || '';
              if (!s || /^data:/.test(s)) continue;
              var tag = (s + ' ' + (im.alt || '') + ' ' + (im.className || '')).toLowerCase();
              if (/logo|icon|avatar|lastfm/.test(tag)) continue;
              if (/cover|artwork|thumb|poster|episode/.test(tag)) return s;
              if (!fallback) fallback = s;
            }
            return fallback;
          }
          function metaContent(sel) { var m = document.querySelector(sel); return m ? m.content : ''; }
          function titleOf(a, card) {
            var h = card && card.querySelector('h1,h2,h3,h4,[class*=title],[data-title]');
            return clean(a.getAttribute('data-title') ||
              (card && card.getAttribute && card.getAttribute('data-title')) ||
              (h && h.textContent) || a.getAttribute('title') ||
              metaContent('meta[property="og:title"]') || document.title || 'Galaxy Progressive Podcast');
          }
          function report(ev, a) {
            if (!window.AndroidAudio || !window.AndroidAudio.onAudioEvent) return;
            var card = findCard(a);
            var live = isLive(a);
            var list = tracks();
            var idx = list.indexOf(a);
            var art = pickImage(card) || metaContent('meta[property="og:image"]');
            var artist = clean(a.getAttribute('data-artist') ||
              (card && card.getAttribute && card.getAttribute('data-artist')) ||
              metaContent('meta[name="author"]') || 'Galaxy Progressive Podcast');
            window.AndroidAudio.onAudioEvent(JSON.stringify({
              event: ev,
              title: titleOf(a, card),
              artist: artist,
              artwork: abs(art),
              playing: !a.paused && !a.ended,
              live: live,
              duration: (isFinite(a.duration) && a.duration > 0) ? Math.round(a.duration * 1000) : 0,
              position: Math.round((a.currentTime || 0) * 1000),
              hasPrev: !live,
              hasNext: !live && idx >= 0 && idx < list.length - 1
            }));
          }
          function attach(a) {
            if (!a || known.has(a)) return;
            known.add(a);
            ['play', 'pause', 'ended', 'loadedmetadata', 'durationchange', 'seeked', 'ratechange'].forEach(function(ev) {
              a.addEventListener(ev, function() {
                if (ev === 'play') active = a;
                if (!active) active = a;
                if (a !== active) return;
                report(ev, a);
              });
            });
            a.addEventListener('timeupdate', function() {
              if (a !== active) return;
              var now = Date.now();
              if (now - lastSync < 5000) return;
              lastSync = now;
              report('sync', a);
            });
            if (!a.paused && !a.ended) { active = a; report('play', a); }
          }
          function scan(root) {
            if (root && root.matches && root.matches('audio')) attach(root);
            if (root && root.querySelectorAll) root.querySelectorAll('audio').forEach(attach);
          }
          function safePlay(a) {
            try { var p = a.play(); if (p && p.catch) p.catch(function() {}); } catch (e) {}
          }
          function go(cur, delta) {
            var list = tracks();
            var i = list.indexOf(cur);
            var t = i >= 0 ? list[i + delta] : null;
            if (!t) return false;
            attach(t);
            active = t;
            try { cur.pause(); } catch (e) {}
            safePlay(t);
            return true;
          }

          // Ловим и «невидимые» плееры, созданные через new Audio()
          try {
            var origPlay = HTMLMediaElement.prototype.play;
            HTMLMediaElement.prototype.play = function() {
              if (this instanceof HTMLAudioElement) attach(this);
              return origPlay.apply(this, arguments);
            };
          } catch (e) {}

          scan(document);
          new MutationObserver(function(records) {
            records.forEach(function(r) { r.addedNodes.forEach(scan); });
          }).observe(document.documentElement, {childList: true, subtree: true});

          window.__gpMediaControl = function(action, arg) {
            var a = active;
            if (!a) a = document.querySelector('audio');
            if (!a) return;
            var d = a.duration;
            switch (action) {
              case 'play': safePlay(a); break;
              case 'pause': a.pause(); break;
              case 'toggle': if (a.paused) safePlay(a); else a.pause(); break;
              case 'seek':
                if (isFinite(d)) a.currentTime = Math.max(0, Math.min(d, (arg || 0) / 1000));
                break;
              case 'seekby':
                if (isFinite(d)) a.currentTime = Math.max(0, Math.min(d - 0.5, a.currentTime + (arg || 0) / 1000));
                break;
              case 'next':
                if (isFinite(d)) go(a, 1);
                break;
              case 'prev':
                if (!isFinite(d)) break;
                if (a.currentTime > 5 || !go(a, -1)) a.currentTime = 0;
                break;
            }
          };
        })();
    """.trimIndent()

    private fun isAllowedAuthOrSiteHost(host: String): Boolean {
        val h = host.lowercase()
        return h == siteHost ||
            h.endsWith(".$siteHost") ||
            h == "yandex.ru" ||
            h.endsWith(".yandex.ru") ||
            h == "ya.ru" ||
            h.endsWith(".ya.ru")
    }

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

        // Разрешаем куки для авторизации и сохранения сессии в WebView
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        // Команды из системного плеера -> в сайт
        PlaybackHub.controller = { action, arg -> controlWebAudio(action, arg) }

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
            // Убираем маркер "; wv" из User-Agent, чтобы Яндекс ID не блокировал вход из WebView
            userAgentString = userAgentString.replace("; wv)", ")").replace(" wv)", ")")
        }

        // Скачивание выпусков из WebView с передачей кук сессии
        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            try {
                val cookies = CookieManager.getInstance().getCookie(url) ?: ""
                val fileName = URLUtilGuessFileName(url, contentDisposition, mimeType)
                val req = DownloadManager.Request(Uri.parse(url))
                    .setTitle(fileName)
                    .setDescription("Galaxy Progressive Podcast")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                if (cookies.isNotEmpty()) {
                    req.addRequestHeader("Cookie", cookies)
                }
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(req)
                Toast.makeText(this, "Скачивание началось…", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                }
            }
        }

        // Прогресс загрузки: убираем заставку, не дожидаясь «хвостов» (медленные картинки,
        // сторонние скрипты), которые могут задерживать onPageFinished на десятки секунд
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 60 && !scriptsInjected && !hasError) {
                    scriptsInjected = true
                    injectScripts(view)
                }
                if (newProgress >= 75 && !hasError) hideSplash()
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri: Uri = request.url
                val host = uri.host ?: ""
                return if (isAllowedAuthOrSiteHost(host)) {
                    false
                } else {
                    try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                hasError = false
                scriptsInjected = false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                if (!hasError) {
                    offlineView.visibility = View.GONE
                    injectScripts(view)
                    scriptsInjected = true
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
                if (request?.isForMainFrame == true) showOffline()
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                showOffline()
            }
        }

        // Приём события «загрузка обновления завершена»
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(onDownloaded, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(onDownloaded, filter)
        }

        var freshStart = true
        if (savedInstanceState != null) {
            val restored = webView.restoreState(savedInstanceState)
            if (restored != null) {
                splash.visibility = View.GONE
                splashShown = false
                freshStart = false
            }
        }
        if (freshStart) {
            webView.loadUrl(siteUrl)
            checkForUpdate()
            // Страховка: что бы ни случилось с загрузкой, заставка исчезнет
            splash.postDelayed({ hideSplash() }, splashMaxMs)
        }
    }

    private fun URLUtilGuessFileName(url: String, contentDisposition: String?, mimeType: String?): String {
        val cdMatch = contentDisposition?.let { Regex("filename=\"?([^\";]+)\"?").find(it)?.groupValues?.get(1) }
        if (!cdMatch.isNullOrBlank()) return cdMatch
        val cleanPath = Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() } ?: "episode.mp3"
        return if (cleanPath.contains(".")) cleanPath else "$cleanPath.mp3"
    }

    private fun injectScripts(view: WebView?) {
        view?.evaluateJavascript(cleanCss, null)
        view?.evaluateJavascript(audioWatcherJs, null)
    }

    private fun showOffline() {
        hasError = true
        offlineView.visibility = View.VISIBLE
        hideSplash()
    }

    // ---------- Системный плеер ----------

    private inner class AudioBridge {
        @JavascriptInterface
        fun onAudioEvent(payload: String) {
            runOnUiThread {
                try {
                    handleAudioEvent(JSONObject(payload))
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleAudioEvent(d: JSONObject) {
        val playing = d.optBoolean("playing", false)
        uiHandler.removeCallbacks(applyPendingAudio)
        if (!playing && PlaybackHub.playing) {
            // Возможно, это переключение выпуска: ждём, не начнётся ли следующий
            pendingAudio = d
            uiHandler.postDelayed(applyPendingAudio, 450)
        } else {
            pendingAudio = null
            applyAudioState(d)
        }
    }

    private fun applyAudioState(d: JSONObject) {
        val h = PlaybackHub
        val event = d.optString("event")
        val playing = d.optBoolean("playing", false)
        val title = d.optString("title", "").ifBlank { h.title }
        val artist = d.optString("artist", "").ifBlank { h.artist }
        val live = d.optBoolean("live", false)
        val duration = d.optLong("duration", 0L)
        val hasPrev = d.optBoolean("hasPrev", false)
        val hasNext = d.optBoolean("hasNext", false)
        val artwork = d.optString("artwork", "")

        val changed = playing != h.playing || title != h.title || artist != h.artist ||
            live != h.live || duration != h.durationMs ||
            hasPrev != h.hasPrev || hasNext != h.hasNext || artwork != h.artworkUrl

        h.title = title
        h.artist = artist
        h.live = live
        h.durationMs = duration
        h.hasPrev = hasPrev
        h.hasNext = hasNext
        h.positionMs = d.optLong("position", 0L)
        h.playing = playing
        if (artwork != h.artworkUrl) h.setArtwork(this, artwork)

        if (playing) {
            ensureServiceRunning()
            if (event == "play") requestNotificationPermissionIfNeeded()
        }
        val s = h.service
        if (s != null) {
            if (changed) s.refresh() else s.updateState()
        }
    }

    private fun ensureServiceRunning() {
        if (PlaybackHub.service != null) return
        val i = Intent(this, PlaybackService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (_: Exception) {
        }
    }

    private fun controlWebAudio(action: String, arg: Long = 0L) {
        if (!::webView.isInitialized) return
        webView.post {
            webView.evaluateJavascript(
                "if(window.__gpMediaControl)window.__gpMediaControl('$action',$arg);", null
            )
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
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
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            PlaybackHub.service?.refresh()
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
        if (!splashShown || !pageReady) return
        splashShown = false
        val wait = 900 - (System.currentTimeMillis() - startTime)
        splash.postDelayed({ fadeOutSplash() }, if (wait > 0) wait else 0)
    }

    private fun fadeOutSplash() {
        splash.animate().cancel()
        splash.animate().alpha(0f).setDuration(350).withEndAction {
            splash.visibility = View.GONE
        }.start()
        // Страховка: если анимация была прервана (например, приложение свернули)
        splash.postDelayed({ splash.visibility = View.GONE }, 800)
    }

    override fun onResume() {
        super.onResume()
        if (!splashShown && splash.visibility == View.VISIBLE && splash.alpha < 1f) {
            splash.visibility = View.GONE
        }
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
        uiHandler.removeCallbacksAndMessages(null)
        PlaybackHub.controller = null
        if (isFinishing) {
            // Приложение закрыто: останавливаем звук, сервис и уведомление
            try {
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.loadUrl("about:blank")
                webView.destroy()
            } catch (_: Exception) {
            }
            stopService(Intent(this, PlaybackService::class.java))
            PlaybackHub.reset()
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            webView.canGoBack() -> webView.goBack()
            // Если играет — сворачиваем, а не закрываем, чтобы звук не прервался
            PlaybackHub.playing -> moveTaskToBack(true)
            else -> super.onBackPressed()
        }
    }
}
