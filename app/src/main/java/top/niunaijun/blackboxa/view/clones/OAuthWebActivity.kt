package top.niunaijun.blackboxa.view.clones

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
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
 * from the start URL's redirect_uri parameter, or an app-specific custom
 * scheme), the result is delivered back: as the activity result when the
 * clone asked for one, otherwise by firing the redirect intent into the
 * caller's clone through the virtual ActivityManager.
 *
 * 1.3.4: dedicated :oauth process (manifest) + per-caller WebView data
 * directory suffix so cookies are isolated per clone; delivery is a
 * logged ladder over startActivityWithResult return codes instead of
 * silent fire-and-forget; completion is tightened to the expected
 * redirect scheme/host (generic fb://, market://, tel: links on the
 * login page no longer "complete" the flow); popups, JS dialogs, page
 * errors and SSL errors are handled and DiagLogged (scheme+host only,
 * never a full URL - tokens travel in the query/fragment).
 */
class OAuthWebActivity : BaseActivity() {

    private var rootLayout: FrameLayout? = null
    private var webView: WebView? = null
    private var popupWebView: WebView? = null
    private var startUrl: String = ""
    private var redirectBase: String? = null
    private var redirectScheme: String? = null
    private var redirectHost: String? = null
    private var redirectPath: String? = null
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
        computeRedirectBase(startUrl)
        // 1.3.2: scheme+host only - the start URL query carries client
        // ids/state and must never land in the log whole.
        val startUri = try { Uri.parse(startUrl) } catch (t: Throwable) { null }
        DiagLog.log(
            "OAuthWeb start userId=" + userId + " forResult=" + forResult +
                " caller=" + callerPackage +
                " process=" + processName() +
                " data=" + startUri?.scheme + "://" + startUri?.host +
                " redirectBase=" + redirectBase
        )

        // 1.3.4 cookie isolation: suffix must be set before the first
        // WebView is created in this (:oauth) process.
        applyDataDirectorySuffix()

        val root = FrameLayout(this)
        rootLayout = root
        val wv = createWebView()
        webView = wv
        root.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        if (startUrl.isNotEmpty()) {
            wv.loadUrl(startUrl)
        }
    }

    private fun processName(): String {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.app.Application.getProcessName() ?: "unknown"
            } else {
                "unknown"
            }
        } catch (t: Throwable) {
            "unknown"
        }
    }

    /**
     * Per-caller cookie/data isolation. setDataDirectorySuffix may be
     * called only once per process and only before any WebView exists;
     * the :oauth process can outlive one login, so a second login for a
     * different clone in the same process cannot re-suffix. That case is
     * DiagLogged loudly (isolation NOT guaranteed for that login) rather
     * than silently sharing the first clone's cookie jar.
     */
    private fun applyDataDirectorySuffix() {
        if (Build.VERSION.SDK_INT < 28) {
            DiagLog.log("OAuthWeb dataDirSuffix skipped sdk=" + Build.VERSION.SDK_INT)
            return
        }
        val caller = callerPackage?.takeIf { it.isNotEmpty() } ?: "unknown"
        val sanitized = caller.replace(Regex("[^A-Za-z0-9_]"), "_").take(48)
        val desired = "oauth_u" + userId + "_" + sanitized
        val applied = sSuffixApplied
        if (applied == desired) {
            DiagLog.log("OAuthWeb dataDirSuffix already-applied suffix=" + desired)
            return
        }
        if (applied != null) {
            DiagLog.log(
                "OAuthWeb dataDirSuffix MISMATCH applied=" + applied +
                    " desired=" + desired +
                    " -> cookie isolation NOT guaranteed for this login" +
                    " (oauth process reused)"
            )
            return
        }
        try {
            WebView.setDataDirectorySuffix(desired)
            sSuffixApplied = desired
            DiagLog.log("OAuthWeb dataDirSuffix applied suffix=" + desired)
        } catch (t: Throwable) {
            // IllegalStateException: a WebView already exists in this
            // process (suffix was set, or the default dir is in use).
            sSuffixApplied = "preexisting-unknown"
            DiagLog.log(
                "OAuthWeb dataDirSuffix FAILED desired=" + desired +
                    " err=" + t +
                    " -> cookie isolation NOT guaranteed for this login"
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        // 1.3.2: drop the "; wv" WebView marker from the UA - several
        // auth hosts (Google above all) refuse embedded-WebView agents
        // outright; the plain Chrome UA is what a Custom Tab presents.
        try {
            val ua = wv.settings.userAgentString
            if (ua != null && ua.contains("; wv)")) {
                wv.settings.userAgentString = ua.replace("; wv)", ")")
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        } catch (t: Throwable) {
            DiagLog.log("OAuthWeb ua/cookie setup failed: $t")
        }
        wv.settings.domStorageEnabled = true
        wv.settings.javaScriptCanOpenWindowsAutomatically = true
        wv.settings.setSupportMultipleWindows(true)
        wv.webViewClient = makeWebViewClient()
        wv.webChromeClient = makeWebChromeClient()
        return wv
    }

    private fun makeWebViewClient(): WebViewClient {
        return object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val url = request.url?.toString() ?: return false
                return handleNavigation(url)
            }

            @Deprecated("Deprecated in API 24")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                return handleNavigation(url)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url == null) {
                    return
                }
                // 1.3.4: completion can also arrive as a page load that
                // shouldOverrideUrlLoading never sees (redirect chain,
                // form POST result). Check here too; scheme+host+path
                // only in the log.
                val uri = try { Uri.parse(url) } catch (t: Throwable) { null }
                DiagLog.log(
                    "OAuthWeb pageStarted scheme=" + uri?.scheme +
                        " host=" + uri?.host + " path=" + uri?.path
                )
                if (isCompletion(url)) {
                    try {
                        view.stopLoading()
                    } catch (t: Throwable) {
                        // deliver() below still runs
                    }
                    deliver(url)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                val url = request.url?.toString() ?: return
                handleReceivedError(url, request.isForMainFrame, error.errorCode)
            }

            @Deprecated("Deprecated in API 23")
            override fun onReceivedError(
                view: WebView,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                @Suppress("DEPRECATION")
                super.onReceivedError(view, errorCode, description, failingUrl)
                if (failingUrl != null) {
                    handleReceivedError(failingUrl, true, errorCode)
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request.isForMainFrame) {
                    DiagLog.log(
                        "OAuthWeb httpError status=" + errorResponse.statusCode +
                            " host=" + request.url?.host
                    )
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError
            ) {
                // 1.3.4: never proceed blindly past a TLS failure on a
                // login page. Log host + primary error and cancel; the
                // user can back out instead of typing credentials into
                // an unverified endpoint.
                DiagLog.log(
                    "OAuthWeb sslError primary=" + error.primaryError +
                        " host=" + try {
                            Uri.parse(error.url ?: "").host
                        } catch (t: Throwable) {
                            null
                        } + " -> cancel"
                )
                handler.cancel()
            }
        }
    }

    /**
     * Returns true when the WebView must not load [url] itself
     * (completion delivered, or a non-web scheme blocked so the flow
     * cannot escape the container to fb://, market://, tel:, ...).
     */
    private fun handleNavigation(url: String): Boolean {
        if (isCompletion(url)) {
            deliver(url)
            return true
        }
        val scheme = try {
            Uri.parse(url).scheme?.lowercase()
        } catch (t: Throwable) {
            null
        }
        if (scheme != null && scheme != "http" && scheme != "https" &&
            scheme != "about" && scheme != "data" && scheme != "blob" &&
            scheme != "javascript"
        ) {
            val uri = try { Uri.parse(url) } catch (t: Throwable) { null }
            DiagLog.log(
                "OAuthWeb blocked non-completion scheme=" + scheme +
                    " host=" + uri?.host
            )
            return true
        }
        return false
    }

    private fun handleReceivedError(url: String, isMainFrame: Boolean, errorCode: Int) {
        val uri = try { Uri.parse(url) } catch (t: Throwable) { null }
        val scheme = uri?.scheme?.lowercase()
        DiagLog.log(
            "OAuthWeb receivedError code=" + errorCode +
                " mainFrame=" + isMainFrame +
                " scheme=" + scheme + " host=" + uri?.host
        )
        // A redirect to the SDK's custom scheme surfaces here as
        // ERR_UNKNOWN_URL_SCHEME when shouldOverrideUrlLoading was
        // bypassed. Attempt delivery for a real completion target;
        // generic schemes (fb://, market://, tel:) stay blocked.
        if (isMainFrame && scheme != null && scheme != "http" && scheme != "https") {
            if (isCompletion(url)) {
                DiagLog.log("OAuthWeb receivedError custom-scheme completion -> deliver")
                deliver(url)
            } else {
                DiagLog.log(
                    "OAuthWeb receivedError custom-scheme NOT completion scheme=" +
                        scheme + " -> no delivery"
                )
            }
        }
    }

    private fun makeWebChromeClient(): WebChromeClient {
        return object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean {
                // 1.3.4: auth flows open popups (window.open) for the
                // provider login; without this the popup silently never
                // appears and login stalls. The child shares the same
                // client logic, so a completion inside the popup still
                // delivers.
                DiagLog.log(
                    "OAuthWeb createWindow isDialog=" + isDialog +
                        " isUserGesture=" + isUserGesture
                )
                return try {
                    val child = createWebView()
                    popupWebView = child
                    rootLayout?.addView(
                        child,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    val transport = resultMsg.obj as WebView.WebViewTransport
                    transport.webView = child
                    resultMsg.sendToTarget()
                    true
                } catch (t: Throwable) {
                    DiagLog.log("OAuthWeb createWindow failed: $t")
                    false
                }
            }

            override fun onCloseWindow(window: WebView) {
                DiagLog.log("OAuthWeb closeWindow")
                try {
                    rootLayout?.removeView(window)
                    if (window === popupWebView) {
                        popupWebView = null
                    }
                    window.destroy()
                } catch (t: Throwable) {
                    DiagLog.log("OAuthWeb closeWindow failed: $t")
                }
            }

            override fun onJsAlert(
                view: WebView,
                url: String?,
                message: String?,
                result: JsResult
            ): Boolean {
                DiagLog.log("OAuthWeb jsAlert host=" + hostOf(url))
                AlertDialog.Builder(this@OAuthWebActivity)
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(
                view: WebView,
                url: String?,
                message: String?,
                result: JsResult
            ): Boolean {
                DiagLog.log("OAuthWeb jsConfirm host=" + hostOf(url))
                AlertDialog.Builder(this@OAuthWebActivity)
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult
            ): Boolean {
                DiagLog.log("OAuthWeb jsPrompt host=" + hostOf(url))
                val input = EditText(this@OAuthWebActivity)
                input.setText(defaultValue ?: "")
                AlertDialog.Builder(this@OAuthWebActivity)
                    .setMessage(message ?: "")
                    .setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result.confirm(input.text.toString())
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }
        }
    }

    private fun hostOf(url: String?): String? {
        if (url == null) {
            return null
        }
        return try {
            Uri.parse(url).host
        } catch (t: Throwable) {
            null
        }
    }

    private fun computeRedirectBase(url: String) {
        redirectBase = null
        redirectScheme = null
        redirectHost = null
        redirectPath = null
        try {
            val start = Uri.parse(url)
            var r: String? = null
            for (param in REDIRECT_PARAMS) {
                r = start.getQueryParameter(param)
                if (!r.isNullOrEmpty()) {
                    break
                }
            }
            if (r.isNullOrEmpty()) {
                return
            }
            val ru = Uri.parse(r)
            val scheme = ru.scheme?.lowercase() ?: return
            val host = ru.host?.lowercase()
            // 1.3.2: scheme+host+PATH. Host-only matched every page on
            // the auth host (e.g. any facebook.com navigation), so the
            // flow "completed" with a wrong URL before login finished.
            val path = ru.path ?: ""
            redirectScheme = scheme
            redirectHost = host
            redirectPath = path
            redirectBase = if (host != null) "$scheme://$host$path" else "$scheme:$path"
        } catch (t: Throwable) {
            redirectBase = null
            redirectScheme = null
            redirectHost = null
            redirectPath = null
        }
    }

    private fun isCompletion(url: String): Boolean {
        // intent:// wraps the real redirect; judge the inner URI.
        val effective = unwrapIntentUri(url)
        val scheme = effective.scheme?.lowercase() ?: return false
        if (scheme == "about" || scheme == "data" || scheme == "javascript" ||
            scheme == "blob" || scheme == "file" || scheme == "content"
        ) {
            return false
        }
        val expectedScheme = redirectScheme
        if (expectedScheme != null && scheme == expectedScheme) {
            val expectedHost = redirectHost
            if (expectedHost != null &&
                !expectedHost.equals(effective.host, ignoreCase = true)
            ) {
                return false
            }
            val expectedPath = redirectPath ?: ""
            if (expectedPath.isEmpty() || expectedPath == "/") {
                return true
            }
            val path = effective.path ?: ""
            return path == expectedPath || path == "$expectedPath/" ||
                path.startsWith("$expectedPath/")
        }
        if (scheme == "http" || scheme == "https") {
            // Web navigation completes ONLY on the exact redirect_uri
            // the SDK asked for - never on a bare auth-host page.
            return false
        }
        // Custom scheme that is not the expected redirect scheme.
        // 1.3.4 tightening: generic app/link schemes that merely appear
        // on login pages (fb://, market://, tel:, mailto:, ...) never
        // complete the flow. App-specific schemes still do: fb<appid>://
        // (Facebook SDK), reverse-domain schemes such as
        // com.googleusercontent.apps.<id>:/ (Google), and a scheme equal
        // to the caller package.
        if (scheme in GENERIC_SCHEMES) {
            return false
        }
        if (isAppSpecificScheme(scheme)) {
            return true
        }
        // Unknown custom scheme: complete only when no expected redirect
        // is known at all (legacy SDKs whose start URL carries no
        // redirect_uri); when the expected redirect IS known, an
        // unrelated scheme is not the completion.
        return expectedScheme == null
    }

    private fun isAppSpecificScheme(scheme: String): Boolean {
        if (scheme.length > 2 && scheme.startsWith("fb") &&
            scheme.substring(2).all { it.isDigit() }
        ) {
            return true
        }
        val caller = callerPackage?.lowercase()
        if (!caller.isNullOrEmpty() && scheme == caller) {
            return true
        }
        // Reverse-domain scheme (contains a dot): com.example.app,
        // com.googleusercontent.apps.<id>, etc.
        return scheme.contains('.')
    }

    private fun deliver(url: String) {
        if (delivered) {
            return
        }
        delivered = true
        // DevxyzClone 1.1.6 (STUDY-WEB-ROUTE §3.2): pre-flight line at
        // deliver() entry - the redirect's scheme/host/path only, never
        // the query or fragment (the access token travels there).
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
        try {
            CookieManager.getInstance().flush()
        } catch (t: Throwable) {
            DiagLog.log("OAuthWeb cookie flush failed: $t")
        }
        // 1.3.2: no full-URL completion line - the redirect query/
        // fragment carries the access token / auth code.
        val redirectUri = unwrapIntentUri(url)
        if (forResult) {
            val data = Intent().apply { this.data = redirectUri }
            setResult(RESULT_OK, data)
            DiagLog.log("OAuthWeb deliver via setResult RESULT_OK")
            finish()
            return
        }
        // 1.3.4 delivery ladder: never silent fire-and-forget. Each
        // attempt uses startActivityWithResult and logs its return code
        // (negative = virtual AMS refused / resolve-null drop; the
        // Integer.MIN_VALUE sentinel means outcome unknown, in which
        // case we stop instead of risking a double delivery).
        //   1. package + BROWSABLE (exact clone, browsable filter)
        //   2. package only       (clone filter without BROWSABLE)
        //   3. no package         (any virtual activity claiming it)
        val caller = callerPackage?.takeIf { it.isNotEmpty() }
        val attempts = ArrayList<Pair<String, Intent>>()
        if (caller != null) {
            attempts.add(
                "package+browsable" to Intent(Intent.ACTION_VIEW, redirectUri).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    setPackage(caller)
                }
            )
            attempts.add(
                "package-only" to Intent(Intent.ACTION_VIEW, redirectUri).apply {
                    setPackage(caller)
                }
            )
        }
        attempts.add(
            "no-package" to Intent(Intent.ACTION_VIEW, redirectUri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
        )
        var deliveredOk = false
        for ((label, back) in attempts) {
            val rc = try {
                BlackBoxCore.getBActivityManager().startActivityWithResult(back, userId)
            } catch (t: Throwable) {
                DiagLog.log(
                    "OAuthWeb deliver attempt=" + label + " exception=" + t
                )
                Int.MIN_VALUE
            }
            DiagLog.log(
                "OAuthWeb deliver attempt=" + label + " rc=" + rc +
                    " caller=" + caller + " userId=" + userId
            )
            if (rc >= 0) {
                deliveredOk = true
                break
            }
            if (rc == Int.MIN_VALUE) {
                DiagLog.log(
                    "OAuthWeb deliver attempt=" + label +
                        " outcome-unknown -> stop ladder (no double delivery)"
                )
                break
            }
        }
        if (!deliveredOk) {
            DiagLog.log(
                "OAuthWeb deliver FAILED all attempts caller=" + caller +
                    " userId=" + userId + " scheme=" + redirectUri.scheme +
                    " host=" + redirectUri.host
            )
            setResult(RESULT_CANCELED)
        }
        finish()
    }

    @Deprecated("Deprecated in API 33")
    override fun onBackPressed() {
        val popup = popupWebView
        if (popup != null) {
            if (popup.canGoBack()) {
                popup.goBack()
                return
            }
            try {
                rootLayout?.removeView(popup)
                popup.destroy()
            } catch (t: Throwable) {
                DiagLog.log("OAuthWeb popup close on back failed: $t")
            }
            popupWebView = null
            return
        }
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

    override fun onDestroy() {
        try {
            CookieManager.getInstance().flush()
        } catch (t: Throwable) {
            // best effort only
        }
        try {
            popupWebView?.destroy()
        } catch (t: Throwable) {
            // best effort only
        }
        popupWebView = null
        try {
            webView?.destroy()
        } catch (t: Throwable) {
            // best effort only
        }
        webView = null
        super.onDestroy()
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

        private val REDIRECT_PARAMS = arrayOf(
            "redirect_uri", "redirect_url", "return_url",
            "callback_url", "oauth_callback"
        )

        // Generic schemes that appear as ordinary links on login pages;
        // they are never an SDK redirect completion.
        private val GENERIC_SCHEMES = setOf(
            "fb", "market", "tel", "sms", "smsto", "mailto", "geo",
            "whatsapp", "android-app", "chrome", "intent"
        )

        // Suffix actually applied in this process (null = none yet).
        @Volatile
        private var sSuffixApplied: String? = null
    }
}
