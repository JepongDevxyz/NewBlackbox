package top.niunaijun.blackboxa.view.clones

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.utils.DiagLog
import top.niunaijun.blackboxa.view.base.BaseActivity

/**
 * Round 6 (ported from the frozen Blacks-BlackBox fork, where this class
 * lived in the com.onebitmonochrome.blacksbbox app package): in-container
 * OAuth web login.
 *
 * When a cloned app starts an ACTION_VIEW to a Facebook/Meta login URL,
 * ActivityManagerCommonProxy rewrites the launch to this host activity
 * instead of letting it escape to the real browser (whose OAuth redirect
 * back can never reach the clone). The login runs in this WebView, inside
 * DevxyzClone. When the flow navigates to its redirect target (parsed
 * from the start URL's redirect_uri parameter, or any non-http scheme),
 * the result is delivered back: as the activity result when the clone
 * asked for one, otherwise by firing the redirect intent into the
 * caller's clone through the virtual ActivityManager.
 */
class OAuthWebActivity : BaseActivity() {

    private var webView: WebView? = null
    private var startUrl: String = ""
    private var redirectBase: String? = null
    private var userId: Int = 0
    private var forResult: Boolean = false
    private var callerPackage: String? = null
    private var delivered: Boolean = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Sign in"
        startUrl = intent.getStringExtra(EXTRA_URL) ?: ""
        userId = intent.getIntExtra(EXTRA_USER_ID, 0)
        forResult = intent.getBooleanExtra(EXTRA_FOR_RESULT, false)
        callerPackage = intent.getStringExtra(EXTRA_CALLER_PACKAGE)
        redirectBase = computeRedirectBase(startUrl)
        // 1.3.2: scheme+host only - the start URL query carries client
        // ids/state and must never land in the log whole.
        val startUri = try { Uri.parse(startUrl) } catch (t: Throwable) { null }
        DiagLog.log(
            "OAuthWeb start userId=" + userId + " forResult=" + forResult +
                " caller=" + callerPackage +
                " data=" + startUri?.scheme + "://" + startUri?.host +
                " redirectBase=" + redirectBase
        )

        val wv = WebView(this)
        webView = wv
        wv.settings.javaScriptEnabled = true
        // 1.3.2: drop the "; wv" WebView marker from the UA - several
        // auth hosts (Google above all) refuse embedded-WebView agents
        // outright; the plain Chrome UA is what a Custom Tab presents.
        try {
            val ua = wv.settings.userAgentString
            if (ua != null && ua.contains("; wv)")) {
                wv.settings.userAgentString = ua.replace("; wv)", ")")
            }
            android.webkit.CookieManager.getInstance()
                .setAcceptThirdPartyCookies(wv, true)
        } catch (t: Throwable) {
            DiagLog.log("OAuthWeb ua/cookie setup failed: $t")
        }
        wv.settings.domStorageEnabled = true
        wv.settings.javaScriptCanOpenWindowsAutomatically = true
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val url = request.url?.toString() ?: return false
                if (isCompletion(url)) {
                    deliver(url)
                    return true
                }
                return false
            }

            @Deprecated("Deprecated in API 24")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (isCompletion(url)) {
                    deliver(url)
                    return true
                }
                return false
            }
        }
        setContentView(wv)
        if (startUrl.isNotEmpty()) {
            wv.loadUrl(startUrl)
        }
    }

    private fun computeRedirectBase(url: String): String? {
        return try {
            val r = Uri.parse(url).getQueryParameter("redirect_uri") ?: return null
            val ru = Uri.parse(r)
            val scheme = ru.scheme ?: return null
            val host = ru.host
            // 1.3.2: scheme+host+PATH. Host-only matched every page on
            // the auth host (e.g. any facebook.com navigation), so the
            // flow "completed" with a wrong URL before login finished.
            val path = ru.path ?: ""
            if (host != null) "$scheme://$host$path" else "$scheme:"
        } catch (t: Throwable) {
            null
        }
    }

    private fun isCompletion(url: String): Boolean {
        val scheme = try {
            Uri.parse(url).scheme?.lowercase()
        } catch (t: Throwable) {
            null
        } ?: return false
        if (scheme == "about" || scheme == "data" || scheme == "javascript"
            || scheme == "blob"
        ) {
            return false
        }
        if (scheme == "http" || scheme == "https") {
            // Web navigation completes ONLY on the exact redirect_uri
            // (scheme+host+path) the SDK asked for - never on a bare
            // auth-host page.
            val base = redirectBase ?: return false
            val noQuery = url.substringBefore('?').substringBefore('#')
            return noQuery == base || noQuery == "$base/"
        }
        // Any custom scheme (fb<appid>://, com.googleusercontent...:/,
        // tiktok/vk/moonton schemes, intent://) is the SDK redirect.
        return true
    }

    private fun deliver(url: String) {
        if (delivered) {
            return
        }
        delivered = true
        // DevxyzClone 1.1.6 (STUDY-WEB-ROUTE §3.2): pre-flight line at
        // deliver() entry - the redirect's scheme/host/path only, never
        // the query or fragment (the access token travels there).
        // deliver() itself performs no resolution: below it hands a
        // bare ACTION_VIEW intent to the virtual ActivityManager,
        // which resolves it server-side; a resolve-null drop there is
        // now logged by ActivityStack ("startActivityLocked DROP
        // resolve-null"), so this line plus that one bracket the seam.
        val redir = try {
            Uri.parse(url)
        } catch (t: Throwable) {
            null
        }
        DiagLog.log(
            "OAuthWeb deliver userId=" + userId + " forResult=" + forResult +
                " caller=" + callerPackage +
                " scheme=" + redir?.scheme + " host=" + redir?.host +
                " path=" + redir?.path
        )
        // 1.3.2: no full-URL completion line - the redirect query/
        // fragment carries the access token / auth code.
        val redirectUri = unwrapIntentUri(url)
        if (forResult) {
            val data = Intent().apply { this.data = redirectUri }
            setResult(RESULT_OK, data)
            finish()
        } else {
            try {
                // 1.3.2 return seam: BROWSABLE category + explicit caller
                // package, so virtual resolution lands on the exact clone
                // app that started the login instead of whichever virtual
                // activity claims the scheme first (or none).
                val back = Intent(Intent.ACTION_VIEW, redirectUri)
                back.addCategory(Intent.CATEGORY_BROWSABLE)
                val caller = callerPackage
                if (!caller.isNullOrEmpty()) {
                    back.setPackage(caller)
                }
                BlackBoxCore.getBActivityManager().startActivity(back, userId)
            } catch (t: Throwable) {
                DiagLog.log("OAuthWeb deliver-into-clone failed: $t")
            }
            finish()
        }
    }

    @Deprecated("Deprecated in API 33")
    override fun onBackPressed() {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return
        }
        DiagLog.log("OAuthWeb cancelled by user")
        setResult(RESULT_CANCELED)
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // intent://host/path#Intent;scheme=fb123;...;end wraps the real
    // redirect scheme; guests cannot resolve the wrapper, so unwrap to
    // the inner data URI before delivering.
    private fun unwrapIntentUri(url: String): Uri {
        return try {
            if (url.startsWith("intent:", ignoreCase = true)) {
                val parsed = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                parsed.data ?: Uri.parse(url)
            } else {
                Uri.parse(url)
            }
        } catch (t: Throwable) {
            Uri.parse(url)
        }
    }

    companion object {
        const val EXTRA_URL = "oauth_url"
        const val EXTRA_USER_ID = "oauth_user_id"
        const val EXTRA_FOR_RESULT = "oauth_for_result"
        const val EXTRA_CALLER_PACKAGE = "oauth_caller_package"
    }
}
