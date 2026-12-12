package ru.glxyprog.podcast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import java.net.HttpURLConnection
import java.net.URL

/**
 * Общее состояние плеера. Звук играет в WebView внутри MainActivity,
 * а сервис лишь держит процесс живым и показывает системный плеер.
 */
object PlaybackHub {
    // Выполняет команду в WebView (задаётся из MainActivity)
    var controller: ((String, Long) -> Unit)? = null

    @Volatile
    var service: PlaybackService? = null

    var title = "Galaxy Progressive Podcast"
    var artist = "Galaxy Progressive"
    var album = "Galaxy Progressive"
    var playing = false
    var live = false
    var durationMs = 0L
    var positionMs = 0L
    var hasPrev = false
    var hasNext = false

    @Volatile
    var artwork: Bitmap? = null

    @Volatile
    var artworkUrl: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val cache = LruCache<String, Bitmap>(4)
    private var fallback: Bitmap? = null

    fun dispatch(action: String, arg: Long = 0L) {
        main.post { controller?.invoke(action, arg) }
    }

    fun reset() {
        playing = false
        live = false
        durationMs = 0L
        positionMs = 0L
        hasPrev = false
        hasNext = false
        artworkUrl = null
        artwork = null
    }

    /** Ставит обложку: сразу заглушка (иконка приложения), затем настоящая, когда скачается. */
    fun setArtwork(ctx: Context, url: String) {
        if (url == artworkUrl) return
        artworkUrl = url
        val cached = if (url.isNotEmpty()) cache.get(url) else null
        if (cached != null) {
            artwork = cached
            return
        }
        artwork = fallbackIcon(ctx)
        if (!url.startsWith("http")) return
        Thread {
            try {
                val bmp = download(url)
                if (bmp != null && url == artworkUrl) {
                    cache.put(url, bmp)
                    artwork = bmp
                    main.post { service?.refresh() }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun fallbackIcon(ctx: Context): Bitmap? {
        if (fallback == null) {
            try {
                val o = BitmapFactory.Options().apply { inScaled = false }
                fallback = BitmapFactory.decodeResource(ctx.applicationContext.resources, R.drawable.ic_launcher, o)
            } catch (_: Exception) {
            }
        }
        return fallback
    }

    private fun download(url: String): Bitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", "GalaxyProgApp")
            if (conn.responseCode != 200) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val scale = 512f / maxOf(raw.width, raw.height)
            return if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else raw
        } finally {
            conn.disconnect()
        }
    }
}

/** Кнопки в уведомлении: обрабатываются без открытия приложения. */
class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PLAY -> PlaybackHub.dispatch("play")
            ACTION_PAUSE -> PlaybackHub.dispatch("pause")
            ACTION_NEXT -> PlaybackHub.dispatch("next")
            ACTION_PREV -> PlaybackHub.dispatch("prev")
            ACTION_REW -> PlaybackHub.dispatch("seekby", -PlaybackService.REW_MS)
            ACTION_FFW -> PlaybackHub.dispatch("seekby", PlaybackService.FFW_MS)
            ACTION_DISMISS -> if (!PlaybackHub.playing) PlaybackHub.service?.stopSelf()
        }
    }

    companion object {
        const val ACTION_PLAY = "ru.glxyprog.podcast.PLAY"
        const val ACTION_PAUSE = "ru.glxyprog.podcast.PAUSE"
        const val ACTION_NEXT = "ru.glxyprog.podcast.NEXT"
        const val ACTION_PREV = "ru.glxyprog.podcast.PREV"
        const val ACTION_REW = "ru.glxyprog.podcast.REW"
        const val ACTION_FFW = "ru.glxyprog.podcast.FFW"
        const val ACTION_DISMISS = "ru.glxyprog.podcast.DISMISS"
    }
}

class PlaybackService : Service() {

    private lateinit var session: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private var foreground = false
    private val idleStop = Runnable { stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PlaybackHub.service = this
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Воспроизведение", NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        session = MediaSession(this, "GalaxyProgressiveMediaSession")
        session.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = PlaybackHub.dispatch("play")
            override fun onPause() = PlaybackHub.dispatch("pause")
            override fun onStop() = PlaybackHub.dispatch("pause")
            override fun onSkipToNext() = PlaybackHub.dispatch("next")
            override fun onSkipToPrevious() = PlaybackHub.dispatch("prev")
            override fun onSeekTo(pos: Long) = PlaybackHub.dispatch("seek", pos)
            override fun onFastForward() = PlaybackHub.dispatch("seekby", FFW_MS)
            override fun onRewind() = PlaybackHub.dispatch("seekby", -REW_MS)
            override fun onCustomAction(action: String, extras: Bundle?) {
                when (action) {
                    "rew" -> PlaybackHub.dispatch("seekby", -REW_MS)
                    "ffw" -> PlaybackHub.dispatch("seekby", FFW_MS)
                }
            }
        })
        session.isActive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateMetadata()
        updateState()
        goForeground(buildNotification())
        return START_NOT_STICKY
    }

    /** Полное обновление: метаданные, состояние и уведомление. */
    fun refresh() {
        updateMetadata()
        updateState()
        val n = buildNotification()
        if (PlaybackHub.playing) {
            handler.removeCallbacks(idleStop)
            if (!foreground) goForeground(n) else notifySafe(n)
        } else {
            if (foreground) {
                try {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } catch (_: Exception) {
                }
                foreground = false
            }
            notifySafe(n)
            handler.removeCallbacks(idleStop)
            handler.postDelayed(idleStop, IDLE_STOP_MS)
        }
    }

    private fun goForeground(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, n)
            }
            foreground = true
        } catch (_: Exception) {
            foreground = false
            notifySafe(n)
        }
    }

    private fun notifySafe(n: Notification) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
        } catch (_: SecurityException) {
        }
    }

    // ---------- MediaSession ----------

    private fun updateMetadata() {
        val h = PlaybackHub
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, h.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, h.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, h.album)
            .putLong(
                MediaMetadata.METADATA_KEY_DURATION,
                if (h.live || h.durationMs <= 0L) -1L else h.durationMs
            )
        val art = h.artwork
        if (art != null) {
            md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
            md.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
        }
        session.setMetadata(md.build())
    }

    /** Лёгкое обновление: только позиция и состояние (для перемотки и ползунка). */
    fun updateState() {
        val h = PlaybackHub
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (!h.live) actions = actions or PlaybackState.ACTION_SEEK_TO
        if (h.hasPrev) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (h.hasNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT

        val state = if (h.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val position = if (h.live) PlaybackState.PLAYBACK_POSITION_UNKNOWN else h.positionMs
        val sb = PlaybackState.Builder()
            .setActions(actions)
            .setState(state, position, if (h.playing) 1f else 0f, SystemClock.elapsedRealtime())
        if (!h.live) {
            sb.addCustomAction(
                PlaybackState.CustomAction.Builder("rew", "−15 с", R.drawable.gp_ic_rew).build()
            )
            sb.addCustomAction(
                PlaybackState.CustomAction.Builder("ffw", "+30 с", R.drawable.gp_ic_ffw).build()
            )
        }
        session.setPlaybackState(sb.build())
    }

    // ---------- Уведомление ----------

    private fun broadcast(action: String, code: Int): PendingIntent {
        val i = Intent(this, MediaActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            this, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun act(icon: Int, title: String, action: String, code: Int): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(this, icon), title, broadcast(action, code)).build()

    private fun contentIntent(): PendingIntent {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildNotification(): Notification {
        val h = PlaybackHub
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
        else Notification.Builder(this)

        val compact = ArrayList<Int>()
        var idx = 0
        if (h.hasPrev) {
            b.addAction(act(R.drawable.gp_ic_prev, "Назад", MediaActionReceiver.ACTION_PREV, 1))
            compact.add(idx)
            idx++
        }
        if (!h.live) {
            b.addAction(act(R.drawable.gp_ic_rew, "−15 с", MediaActionReceiver.ACTION_REW, 2))
            idx++
        }
        if (h.playing) {
            b.addAction(act(R.drawable.gp_ic_pause, "Пауза", MediaActionReceiver.ACTION_PAUSE, 3))
        } else {
            b.addAction(act(R.drawable.gp_ic_play, "Играть", MediaActionReceiver.ACTION_PLAY, 4))
        }
        compact.add(idx)
        idx++
        if (!h.live) {
            b.addAction(act(R.drawable.gp_ic_ffw, "+30 с", MediaActionReceiver.ACTION_FFW, 5))
            idx++
        }
        if (h.hasNext) {
            b.addAction(act(R.drawable.gp_ic_next, "Дальше", MediaActionReceiver.ACTION_NEXT, 6))
            compact.add(idx)
            idx++
        }

        b.setSmallIcon(R.drawable.gp_ic_stat)
        b.setContentTitle(h.title)
        b.setContentText(h.artist)
        b.setLargeIcon(h.artwork)
        b.setContentIntent(contentIntent())
        b.setDeleteIntent(broadcast(MediaActionReceiver.ACTION_DISMISS, 9))
        b.setOngoing(h.playing)
        b.setOnlyAlertOnce(true)
        b.setShowWhen(false)
        b.setVisibility(Notification.VISIBILITY_PUBLIC)
        b.setCategory(Notification.CATEGORY_TRANSPORT)
        b.setStyle(
            Notification.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(*compact.toIntArray())
        )
        return b.build()
    }

    // ---------- Жизненный цикл ----------

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        PlaybackHub.service = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        try {
            getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        } catch (_: Exception) {
        }
        session.isActive = false
        session.release()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 7311
        const val CHANNEL_ID = "glxyprog_media"
        const val REW_MS = 15_000L
        const val FFW_MS = 30_000L
        private const val IDLE_STOP_MS = 15 * 60 * 1000L
    }
}
