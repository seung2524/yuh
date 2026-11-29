package com.mirrorview

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast

/**
 * x.com 을 WebView 로 띄우고 WebView 자체를 좌우(선택 시 상하)로 뒤집어 보여주는 앱.
 *
 * View.scaleX = -1 로 뒤집으면 Android 가 터치 좌표도 같은 행렬로 역변환해 주기 때문에
 * 화면에 보이는 위치를 그대로 누르면 됩니다. (스크롤·탭·입력 모두 정상 동작)
 */
class MirrorActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var toggle: TextView

    private var mirrorX = true
    private var mirrorY = false

    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val prefs by lazy { getSharedPreferences("mirror", MODE_PRIVATE) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mirrorX = prefs.getBoolean(KEY_X, true)
        mirrorY = prefs.getBoolean(KEY_Y, false)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.setSupportMultipleWindows(false)
            webViewClient = Client()
            webChromeClient = Chrome()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        root.addView(webView, FrameLayout.LayoutParams(MATCH, MATCH))

        toggle = TextView(this).apply {
            text = "⇆"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x99000000.toInt())
                setStroke(dp(1), 0x66FFFFFF)
            }
            setOnClickListener { setMirror(!mirrorX, mirrorY) }
            setOnLongClickListener { showMenu(it); true }
        }
        root.addView(toggle, FrameLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            setMargins(dp(12), dp(12), dp(12), dp(88))
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // targetSdk 35 는 edge-to-edge 가 강제되므로 상태바·내비바·키보드만큼 여백을 줌
            root.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
                insets
            }
        }

        setContentView(root)
        applyMirror()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(intent?.data?.toString() ?: HOME)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.data?.let { webView.loadUrl(it.toString()) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            fullscreenView != null -> exitFullscreen()
            webView.canGoBack() -> webView.goBack()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        } else {
            @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        }
    }

    // ---------- 반전 ----------

    private fun setMirror(x: Boolean, y: Boolean) {
        mirrorX = x
        mirrorY = y
        prefs.edit().putBoolean(KEY_X, x).putBoolean(KEY_Y, y).apply()
        applyMirror()
        Toast.makeText(this, if (x) "좌우반전 켜짐" else "좌우반전 꺼짐", Toast.LENGTH_SHORT).show()
    }

    private fun applyMirror() {
        val sx = if (mirrorX) -1f else 1f
        val sy = if (mirrorY) -1f else 1f
        webView.scaleX = sx
        webView.scaleY = sy
        fullscreenView?.let { it.scaleX = sx; it.scaleY = sy }
        toggle.alpha = if (mirrorX || mirrorY) 1f else 0.5f
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, if (mirrorX) "좌우반전 끄기" else "좌우반전 켜기")
            menu.add(0, 2, 1, if (mirrorY) "상하반전 끄기" else "상하반전 켜기")
            menu.add(0, 3, 2, "새로고침")
            menu.add(0, 4, 3, "홈으로")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> setMirror(!mirrorX, mirrorY)
                    2 -> setMirror(mirrorX, !mirrorY)
                    3 -> webView.reload()
                    4 -> webView.loadUrl(HOME)
                }
                true
            }
        }.show()
    }

    // ---------- WebView ----------

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme ?: return true
            if (scheme == "http" || scheme == "https") {
                if (isInternal(uri.host)) return false
                // 트윗 속 외부 링크는 일반 브라우저로
                openExternal(Intent(Intent.ACTION_VIEW, uri))
                return true
            }
            if (scheme == "intent") {
                runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }
                    .getOrNull()?.let { openExternal(it) }
                return true
            }
            openExternal(Intent(Intent.ACTION_VIEW, uri))
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        // 동영상 전체화면도 같은 반전 적용
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (fullscreenView != null) { callback.onCustomViewHidden(); return }
            fullscreenView = view
            fullscreenCallback = callback
            root.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
            toggle.bringToFront()
            applyMirror()
        }

        override fun onHideCustomView() = exitFullscreen()

        // 사진 첨부(트윗 작성)용 파일 선택
        override fun onShowFileChooser(
            webView: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            return try {
                @Suppress("DEPRECATION")
                startActivityForResult(params.createIntent(), REQ_FILE)
                true
            } catch (e: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    private fun exitFullscreen() {
        val v = fullscreenView ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
    }

    private fun openExternal(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "열 수 있는 앱이 없어요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val HOME = "https://x.com/home"
        private const val KEY_X = "mirror_x"
        private const val KEY_Y = "mirror_y"
        private const val REQ_FILE = 1001
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        private val INTERNAL_HOSTS = listOf(
            "x.com", "twitter.com", "twimg.com", "t.co", "periscope.tv", "pscp.tv",
            // 로그인 과정에서 쓰이는 도메인
            "appleid.apple.com", "accounts.google.com", "challenges.cloudflare.com", "arkoselabs.com",
        )

        fun isInternal(host: String?): Boolean {
            if (host == null) return false
            return INTERNAL_HOSTS.any { host == it || host.endsWith(".$it") }
        }
    }
}
