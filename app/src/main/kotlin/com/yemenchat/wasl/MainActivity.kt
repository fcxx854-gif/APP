package com.yemenchat.wasl

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback
        fileUploadCallback = null
        if (callback == null) return@registerForActivityResult
        if (result.resultCode == RESULT_OK && result.data != null) {
            val data = result.data!!
            val clipData = data.clipData
            if (clipData != null && clipData.itemCount > 0) {
                val uris = Array(clipData.itemCount) { i -> clipData.getItemAt(i).uri }
                callback.onReceiveValue(uris)
            } else if (data.data != null) {
                callback.onReceiveValue(arrayOf(data.data!!))
            } else {
                callback.onReceiveValue(null)
            }
        } else {
            callback.onReceiveValue(null)
        }
    }

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val req = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (req != null) {
            grantWebPermissionsIfReady(req)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NotificationHelper.ensureChannels(this)

        webView = WebView(this)
        setContentView(webView)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host ?: ""
                if (host.endsWith("yemenchat-v2.web.app") || host.endsWith("firebaseapp.com")) {
                    return false
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                deliverPendingCallIfAny()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    grantWebPermissionsIfReady(request)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val intent = try {
                    fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                } catch (_: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    fileUploadCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        requestInitialPermissions()
        webView.loadUrl(WaslPrefs.WEB_APP_URL)
    }

    private fun grantWebPermissionsIfReady(request: PermissionRequest) {
        val needed = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isNotEmpty()) {
            pendingWebPermissionRequest = request
            runtimePermLauncher.launch(needed.toTypedArray())
        } else {
            request.grant(request.resources)
        }
    }

    private fun requestInitialPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            runtimePermLauncher.launch(missing.toTypedArray())
        }
        maybeAskBatteryOptimization()
    }

    private fun maybeAskBatteryOptimization() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (!WaslPrefs.isBgNotifEnabled(this) || WaslPrefs.wasBatteryAsked(this)) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) return

        WaslPrefs.markBatteryAsked(this)
        AlertDialog.Builder(this)
            .setTitle("إشعارات الخلفية الفورية")
            .setMessage("لوصول إشعارات الرسائل والمكالمات حتى عند إغلاق التطبيق من التطبيقات المستخدمة مؤخراً، يُنصح بالسماح للتطبيق بالعمل بدون قيود البطارية.")
            .setPositiveButton("سماح") { _, _ -> openBatteryOptimizationSettings() }
            .setNegativeButton("لاحقاً", null)
            .show()
    }

    private fun openBatteryOptimizationSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {}
            }
        }
    }

    private fun deliverPendingCallIfAny() {
        val raw = WaslPrefs.popPendingCall(this) ?: return
        val safeJson = raw.replace("\\", "\\\\").replace("'", "\\'")
        webView.evaluateJavascript(
            "try{if(window.WaslHandlePendingCall){window.WaslHandlePendingCall(JSON.parse('$safeJson'));}}catch(e){}",
            null
        )
    }

    override fun onResume() {
        super.onResume()
        WaslPrefs.setForeground(this, true)
        webView.onResume()
        deliverPendingCallIfAny()
    }

    override fun onPause() {
        WaslPrefs.setForeground(this, false)
        webView.onPause()
        WaslBackgroundService.syncServiceState(this)
        super.onPause()
    }

    override fun onDestroy() {
        WaslPrefs.setForeground(this, false)
        WaslBackgroundService.syncServiceState(this)
        super.onDestroy()
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun syncSession(uid: String, token: String, dbUrl: String, displayName: String) {
            WaslPrefs.saveSession(this@MainActivity, uid, token, dbUrl, displayName)
            WaslBackgroundService.syncServiceState(this@MainActivity)
            if (uid.isNotBlank() && WaslPrefs.isBgNotifEnabled(this@MainActivity)) {
                WaslKeepAliveWorker.schedule(this@MainActivity)
            }
        }

        @JavascriptInterface
        fun showNotification(title: String, body: String) {
            NotificationHelper.showHeadsUpMessage(this@MainActivity, title, body)
        }

        @JavascriptInterface
        fun startCallRing(callerName: String, isVideo: Boolean, chatId: Long) {
            NotificationHelper.startCallRing(this@MainActivity, callerName, isVideo)
        }

        @JavascriptInterface
        fun stopCallRing() {
            NotificationHelper.stopCallRing(this@MainActivity)
        }

        @JavascriptInterface
        fun isBackgroundNotificationsEnabled(): Boolean {
            return WaslPrefs.isBgNotifEnabled(this@MainActivity)
        }

        @JavascriptInterface
        fun setBackgroundNotificationsEnabled(enabled: Boolean) {
            WaslPrefs.setBgNotifEnabled(this@MainActivity, enabled)
            WaslBackgroundService.syncServiceState(this@MainActivity)
            if (enabled) {
                WaslKeepAliveWorker.schedule(this@MainActivity)
            }
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    if (enabled) "تم تفعيل إشعارات الخلفية ✅" else "تم إيقاف إشعارات الخلفية",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        @JavascriptInterface
        fun openBatterySettings() {
            runOnUiThread { openBatteryOptimizationSettings() }
        }
    }
}
