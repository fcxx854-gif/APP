package com.yemenchat.wasl

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

class WaslBackgroundService : Service() {

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private val seenKeys = Collections.synchronizedSet(HashSet<String>())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!WaslPrefs.isBgNotifEnabled(this) || WaslPrefs.getUid(this).isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = NotificationHelper.buildServiceNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NotificationHelper.SERVICE_NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.SERVICE_NOTIF_ID, notif)
        }

        if (running.compareAndSet(false, true)) {
            workerThread = Thread { listenLoop() }.apply { start() }
        }
        return START_STICKY
    }

    private fun listenLoop() {
        var backoffMs = 2000L
        while (running.get()) {
            if (!WaslPrefs.isBgNotifEnabled(this)) break
            val uid = WaslPrefs.getUid(this)
            val dbUrl = WaslPrefs.getDbUrl(this)
            if (uid.isBlank()) {
                Thread.sleep(5000)
                continue
            }
            if (WaslPrefs.isForeground(this)) {
                // WebView handles live events when open in foreground
                Thread.sleep(1500)
                continue
            }

            var conn: HttpURLConnection? = null
            try {
                val url = URL("$dbUrl/wasl_v2/events/$uid.json")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "text/event-stream")
                    connectTimeout = 15000
                    readTimeout = 65000
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    backoffMs = 2000L
                    val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                    var eventName = ""
                    val dataBuf = StringBuilder()

                    while (running.get() && !WaslPrefs.isForeground(this)) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("event:") -> eventName = line.substring(6).trim()
                            line.startsWith("data:") -> dataBuf.append(line.substring(5).trim())
                            line.isEmpty() -> {
                                val raw = dataBuf.toString()
                                dataBuf.setLength(0)
                                if ((eventName == "put" || eventName == "patch") && raw.isNotBlank() && raw != "null") {
                                    handleSseData(dbUrl, uid, raw)
                                }
                                eventName = ""
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }

            if (!running.get()) break
            try { Thread.sleep(backoffMs) } catch (_: InterruptedException) { break }
            backoffMs = (backoffMs * 2).coerceAtMost(20000L)
        }
        running.set(false)
    }

    private fun handleSseData(dbUrl: String, uid: String, rawJson: String) {
        try {
            val root = JSONObject(rawJson)
            val path = root.optString("path", "")
            val data = root.opt("data") ?: return
            if (data == JSONObject.NULL) return

            if (path == "/" && data is JSONObject) {
                val keys = data.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val ev = data.optJSONObject(k) ?: continue
                    processEvent(dbUrl, uid, k, ev)
                }
            } else if (path.startsWith("/") && data is JSONObject) {
                val k = path.removePrefix("/").substringBefore("/")
                if (k.isNotBlank()) processEvent(dbUrl, uid, k, data)
            }
        } catch (_: Exception) {}
    }

    private fun processEvent(dbUrl: String, uid: String, key: String, ev: JSONObject) {
        if (!seenKeys.add(key)) return
        if (seenKeys.size > 400) seenKeys.clear()

        val type = ev.optString("type", "")
        val payload = ev.optJSONObject("payload") ?: JSONObject()
        val ts = ev.optLong("ts", 0L)
        if (ts > 0L && System.currentTimeMillis() - ts > 120000L) {
            deleteEventAsync(dbUrl, uid, key)
            return
        }

        when (type) {
            "new_message" -> {
                val msg = payload.optJSONObject("message") ?: return
                val senderId = msg.optString("sender_id", "")
                if (senderId == uid) return
                val senderName = msg.optString("sender_name", "رسالة جديدة")
                val msgType = msg.optString("msg_type", "text")
                val content = when (msgType) {
                    "image" -> "📷 صورة"
                    "video" -> "🎥 فيديو"
                    "audio" -> "🎤 رسالة صوتية"
                    "file" -> "📎 ${msg.optString("media_name", "ملف")}"
                    "call" -> "📞 ${msg.optString("content", "مكالمة")}"
                    else -> msg.optString("content", "رسالة جديدة")
                }
                NotificationHelper.showHeadsUpMessage(this, senderName, content)
                deleteEventAsync(dbUrl, uid, key)
            }
            "call_signal" -> {
                val sigType = payload.optString("signal_type", "")
                val isVideo = payload.optBoolean("is_video", false)
                val fromUser = payload.optJSONObject("from_user")
                val callerName = fromUser?.optString("display_name", "مكالمة واردة") ?: "مكالمة واردة"
                if (sigType == "offer") {
                    WaslPrefs.savePendingCall(this, payload.toString())
                    NotificationHelper.startCallRing(this, callerName, isVideo)
                    deleteEventAsync(dbUrl, uid, key)
                } else if (sigType == "end" || sigType == "reject") {
                    WaslPrefs.savePendingCall(this, null)
                    NotificationHelper.stopCallRing(this)
                    deleteEventAsync(dbUrl, uid, key)
                }
            }
        }
    }

    private fun deleteEventAsync(dbUrl: String, uid: String, key: String) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$dbUrl/wasl_v2/events/$uid/$key.json")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                conn.responseCode
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }.start()
    }

    override fun onDestroy() {
        running.set(false)
        workerThread?.interrupt()
        super.onDestroy()
    }

    companion object {
        fun syncServiceState(ctx: Context) {
            val enabled = WaslPrefs.isBgNotifEnabled(ctx) && WaslPrefs.getUid(ctx).isNotBlank()
            val intent = Intent(ctx, WaslBackgroundService::class.java)
            if (enabled) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        ctx.startForegroundService(intent)
                    } else {
                        ctx.startService(intent)
                    }
                } catch (_: Exception) {}
            } else {
                try { ctx.stopService(intent) } catch (_: Exception) {}
            }
        }
    }
}
