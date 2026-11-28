package com.yvibe.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.net.HttpURLConnection
import java.net.URL

/** Keeps the video playing in the background and shows the media notification. */
class PlaybackService : Service() {

    class State(
        val title: String, val artist: String, val art: String,
        val playing: Boolean, val pos: Long, val dur: Long
    )

    companion object {
        private const val CH = "yvibe_playback"
        private const val ID = 7

        @Volatile var instance: PlaybackService? = null
        @Volatile var last: State? = null
        @Volatile var controller: ((String, Long) -> Unit)? = null

        val playing: Boolean get() = instance != null && last?.playing == true

        fun push(ctx: Context, s: State) {
            last = s
            val i = instance
            if (i != null) i.render(s)
            else ctx.startForegroundService(Intent(ctx, PlaybackService::class.java))
        }

        fun stop(ctx: Context) {
            last = null
            ctx.stopService(Intent(ctx, PlaybackService::class.java))
        }
    }

    private lateinit var session: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private var art: Bitmap? = null
    private var artUrl = ""
    private var wake: PowerManager.WakeLock? = null
    private var everFg = false
    private var isFg = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CH, "Playback", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)

        session = MediaSession(this, "YVIBE")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { controller?.invoke("play", 0) }
            override fun onPause() { controller?.invoke("pause", 0) }
            override fun onStop() { controller?.invoke("pause", 0) }
            override fun onSkipToNext() { controller?.invoke("next", 0) }
            override fun onSkipToPrevious() { controller?.invoke("prev", 0) }
            override fun onSeekTo(pos: Long) { controller?.invoke("seek", pos) }
        })
        session.isActive = true

        val pm = getSystemService(PowerManager::class.java)
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yvibe:play").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val a = intent?.action
        if (a == null) {
            render(last ?: State("YVIBE", "", "", false, 0, 0))
        } else {
            controller?.invoke(a, 0)
        }
        return START_NOT_STICKY
    }

    fun render(s: State) {
        if (s.art != artUrl) {
            artUrl = s.art
            art = null
            if (s.art.isNotEmpty()) loadArt(s.art)
        }
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, s.dur)
        art?.let { md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(md.build())

        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    s.pos, if (s.playing) 1f else 0f
                )
                .build()
        )

        val n = build(s)
        if (s.playing || !everFg) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(ID, n)
            }
            everFg = true
            isFg = true
        } else {
            if (isFg) {
                stopForeground(STOP_FOREGROUND_DETACH)
                isFg = false
            }
            getSystemService(NotificationManager::class.java).notify(ID, n)
        }
        if (s.playing) wake?.acquire(6 * 60 * 60 * 1000L) else if (wake?.isHeld == true) wake?.release()
    }

    private fun build(s: State): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        fun act(icon: Int, label: String, action: String): Notification.Action {
            val pi = PendingIntent.getService(
                this, action.hashCode(),
                Intent(this, PlaybackService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
        }
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(if (s.title.isEmpty()) "YVIBE" else s.title)
            .setContentText(s.artist)
            .setContentIntent(open)
            .setOngoing(s.playing)
            .setShowWhen(false)
            .setColor(0xFF7C3AED.toInt())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(act(R.drawable.ic_prev, "Previous", "prev"))
            .addAction(
                if (s.playing) act(R.drawable.ic_pause, "Pause", "pause")
                else act(R.drawable.ic_play, "Play", "play")
            )
            .addAction(act(R.drawable.ic_next, "Next", "next"))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        art?.let { b.setLargeIcon(it) }
        return b.build()
    }

    private fun loadArt(url: String) {
        Thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                val raw = BitmapFactory.decodeStream(c.inputStream)
                c.disconnect()
                if (raw != null) {
                    val m = maxOf(raw.width, raw.height)
                    val bmp = if (m > 512) {
                        val f = 512f / m
                        Bitmap.createScaledBitmap(raw, (raw.width * f).toInt(), (raw.height * f).toInt(), true)
                    } else raw
                    handler.post {
                        if (artUrl == url) {
                            art = bmp
                            last?.let { render(it) }
                        }
                    }
                }
            } catch (e: Exception) {
            }
        }.start()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        if (wake?.isHeld == true) wake?.release()
        session.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(ID)   // also removes a paused (detached) one
        super.onDestroy()
    }
}
