package com.tvaccountmanager

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private lateinit var web: WebView
    private lateinit var driver: WebDriver

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val script = assets.open("automation.js").bufferedReader().use { it.readText() }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true          // Google 계정 페이지는 JS 필수
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            // User-Agent 는 변경하지 않는다: Google 의 내장 브라우저 차단을 우회하지 않기 위함.
            // 비밀번호 입력란에 앱이 접근하지 않으며, addJavascriptInterface 도 사용하지 않는다.
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                    val u = req.url
                    if (u.scheme == "https" && isGoogleHost(u.host)) return false
                    // Google 외 사이트는 앱 내에서 열지 않고 외부 브라우저로
                    runCatching { openInChrome(u.toString()) }
                    return true
                }
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {}
                override fun onPageFinished(view: WebView, url: String) {
                    driver.onPageFinished(url)
                }
            }
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        driver = WebDriver(web, script)
        vm.attach(driver)

        setContent {
            App(vm = vm, webView = web, openInChrome = ::openInChrome, loadInWebView = { web.loadUrl(it) })
        }
    }

    fun openInChrome(url: String) {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, Uri.parse(url))
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        vm.attach(null)
        web.destroy()
        super.onDestroy()
    }

    companion object {
        private val allowed = listOf("google.com", "google.co.kr", "gstatic.com", "googleusercontent.com", "youtube.com", "googleapis.com")
        fun isGoogleHost(host: String?): Boolean {
            val h = host?.lowercase() ?: return false
            return allowed.any { h == it || h.endsWith(".$it") }
        }
    }
}
