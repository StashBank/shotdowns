package ua.svitlo.app.dtek

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.resume

/**
 * ДТЕК віддає графік лише з браузера: сторінка ставить cookie Imperva і CSRF.
 * WebView відкриває /ua/shutdowns і викликає той самий /ua/ajax, що й сайт.
 *
 * [headless]: WebView не вставлено в екран, для фонового оновлення.
 */
class DtekClient(context: Context, private val headless: Boolean = false) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val rawCache = HashMap<String, Pair<Long, JsonObject>>()
    private val attached = MutableStateFlow<WebView?>(null)
    private val showBrowserFlow = MutableStateFlow(false)

    @Volatile private var pageReady = false
    @Volatile private var openedAt = 0L
    @Volatile private var crashed = false
    @Volatile private var destroyed = false
    @Volatile private var mainFrameError: String? = null

    private val webViewFlow = MutableStateFlow(createWebView())

    val webView: StateFlow<WebView> = webViewFlow.asStateFlow()
    val showBrowser: StateFlow<Boolean> = showBrowserFlow.asStateFlow()

    fun markAttached(web: WebView) {
        if (web === webViewFlow.value) attached.value = web
    }

    fun invalidate() {
        pageReady = false
        showBrowserFlow.value = true
    }

    fun destroy() {
        destroyed = true
        pending.values.forEach { it.cancel() }
        pending.clear()
        dispose(webViewFlow.value)
    }

    private fun dispose(web: WebView) {
        try {
            (web.parent as? ViewGroup)?.removeView(web)
            web.removeJavascriptInterface(BRIDGE)
            web.stopLoading()
            web.destroy()
        } catch (e: Exception) {
            Log.w(TAG, "destroy", e)
        }
    }

    /**
     * Android може вбити процес WebView, поки застосунок згорнутий. Старий екземпляр
     * після цього вже не відповість, тому замінюємо його новим.
     */
    private fun replaceWebView(old: WebView) {
        if (destroyed || old !== webViewFlow.value) return
        Log.w(TAG, "WebView не відповідає, створюю новий")
        pageReady = false
        showBrowserFlow.value = false
        try {
            webViewFlow.value = createWebView()
        } catch (e: Exception) {
            Log.e(TAG, "WebView", e)
            crashed = true
            return
        }
        dispose(old)
        pending.values.forEach { it.completeExceptionally(DtekException(RESTARTED)) }
        pending.clear()
    }

    suspend fun fetchStreets(): JsonObject = ajax("getStreets", emptyMap())

    suspend fun street(city: String, street: String, fresh: Boolean): JsonObject {
        val key = city.trim() + "\u0000" + street.trim()
        val now = System.currentTimeMillis()
        if (!fresh) {
            val hit = rawCache[key]
            if (hit != null && now - hit.first < RAW_TTL_MS) return hit.second
        }
        val updateFact = FACT_TIME.format(Instant.now())
        val payload = ajax(
            "getHomeNum",
            mapOf("city" to city.trim(), "street" to street.trim(), "updateFact" to updateFact),
        )
        if (rawCache.size > 20) rawCache.clear()
        rawCache[key] = System.currentTimeMillis() to payload
        return payload
    }

    private suspend fun ajax(method: String, fields: Map<String, String>): JsonObject = mutex.withLock {
        var last = "невідома помилка"
        var pageFailed = false
        repeat(2) { attempt ->
            try {
                ensurePage(force = attempt > 0)
                return postAjax(method, fields)
            } catch (e: TimeoutCancellationException) {
                last = "час очікування вичерпано"
                pageReady = false
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: DtekException) {
                last = e.message ?: last
                pageFailed = e is DtekPageException
                if (e.message?.startsWith("ДТЕК не відкрився") == true ||
                    e.message?.startsWith("Браузер застосунку") == true
                ) {
                    throw e
                }
                pageReady = false
            } catch (e: Exception) {
                last = e.message ?: e.toString()
                pageReady = false
            }
        }
        if ("Incapsula" in last || "_Incapsula" in last) {
            showBrowserFlow.value = true
            throw DtekException("ДТЕК закрив доступ. Пройдіть перевірку у вікні браузера.")
        }
        val message = "ДТЕК не відповів: ${last.take(180)}"
        throw if (pageFailed) DtekPageException(message) else DtekException(message)
    }

    private suspend fun postAjax(method: String, fields: Map<String, String>): JsonObject {
        if (destroyed) throw DtekException("Браузер застосунку зупинився. Закрийте Світло і відкрийте знову.")
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred
        val requestJson = buildJsonObject {
            put("method", method)
            putJsonObject("fields") {
                fields.forEach { (key, value) -> put(key, value) }
            }
        }.toString().replace("<", "\\u003c")
        val script = ajaxScript(requestJson, quotedJsString(id))
        try {
            withContext(Dispatchers.Main.immediate) {
                webViewFlow.value.evaluateJavascript(script, null)
            }
            val body = try {
                withTimeout(AJAX_TIMEOUT_MS) { deferred.await() }
            } catch (e: TimeoutCancellationException) {
                throw DtekException("ДТЕК не відповів вчасно")
            }
            val env = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: throw DtekException("ДТЕК повернув незрозумілу відповідь")
            val payload = env.child("json")
            if (env["ok"].flag(false) && payload != null && payload["result"].flag(true)) return payload
            val snippet = env.text("text") ?: payload?.toString()?.take(180) ?: "порожня відповідь"
            throw DtekException(snippet.take(180))
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun ensurePage(force: Boolean) {
        if (crashed || destroyed) {
            throw DtekException("Браузер застосунку зупинився. Закрийте Світло і відкрийте знову.")
        }
        if (!headless) {
            try {
                withTimeout(ATTACH_TIMEOUT_MS) { attached.first { it != null && it === webViewFlow.value } }
            } catch (e: TimeoutCancellationException) {
                throw DtekException("Браузер застосунку ще не готовий")
            }
        }
        if (!force && pageReady && System.currentTimeMillis() - openedAt < SESSION_MS) {
            val snap = try {
                readPage()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (snap != null && snap.token.isNotEmpty() && goodHost(snap.href)) {
                showBrowserFlow.value = false
                return
            }
        }
        mainFrameError = null
        val web = webViewFlow.value
        withContext(Dispatchers.Main.immediate) { web.loadUrl(PAGE) }
        awaitToken(web)
    }

    private suspend fun awaitToken(web: WebView) {
        val started = System.currentTimeMillis()
        var reloadedOnScreen = false
        var silent = 0
        while (System.currentTimeMillis() - started < if (reloadedOnScreen) CHALLENGE_TIMEOUT_MS else PAGE_TIMEOUT_MS) {
            if (crashed || destroyed) {
                throw DtekException("Браузер застосунку зупинився. Закрийте Світло і відкрийте знову.")
            }
            val snap = try {
                readPage()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Exception) {
                PageSnap("", "", false)
            }
            if (web !== webViewFlow.value) throw DtekPageException(RESTARTED)
            if (snap == null) {
                if (++silent < MAX_SILENT_PROBES) continue
                withContext(Dispatchers.Main.immediate) { replaceWebView(web) }
                throw DtekPageException(RESTARTED)
            }
            silent = 0
            if (snap.token.isNotEmpty() && goodHost(snap.href)) {
                pageReady = true
                openedAt = System.currentTimeMillis()
                showBrowserFlow.value = false
                withContext(Dispatchers.Main.immediate) { CookieManager.getInstance().flush() }
                return
            }
            mainFrameError?.let { throw DtekPageException("сторінка не завантажилась, $it") }
            val waited = System.currentTimeMillis() - started
            if (snap.challenge && !reloadedOnScreen) {
                reloadedOnScreen = true
                showBrowserFlow.value = true
                withContext(Dispatchers.Main.immediate) {
                    kotlinx.coroutines.delay(300)
                    web.loadUrl(PAGE)
                }
            } else if (snap.challenge || waited >= 8_000) {
                showBrowserFlow.value = true
            }
            kotlinx.coroutines.delay(400)
        }
        showBrowserFlow.value = true
        throw DtekPageException("ДТЕК не відкрився. Пройдіть перевірку у вікні або спробуйте ще раз.")
    }

    /** null, якщо WebView не відповів на запит. */
    private suspend fun readPage(): PageSnap? {
        val raw = withTimeoutOrNull(PROBE_TIMEOUT_MS) { eval(PAGE_PROBE) } ?: return null
        val obj = parseJsJson(raw) as? JsonObject ?: return PageSnap("", "", false)
        return PageSnap(
            token = obj.text("token").orEmpty(),
            href = obj.text("href").orEmpty(),
            challenge = obj["challenge"].flag(false),
        )
    }

    private suspend fun eval(script: String): String = withContext(Dispatchers.Main.immediate) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            webViewFlow.value.evaluateJavascript(script) { value ->
                if (cont.isActive) cont.resume(value ?: "null")
            }
        }
    }

    private fun goodHost(href: String): Boolean =
        href.contains("dtek-krem.com.ua") && !href.contains("Incapsula", ignoreCase = true)

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        if ((appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        return WebView(appContext).apply {
            cookies.setAcceptThirdPartyCookies(this, true)
            setBackgroundColor(android.graphics.Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = settings.userAgentString
                .replace("; wv", "")
                .replace("Version/4.0 ", "")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                settings.isAlgorithmicDarkeningAllowed = false
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                settings.forceDark = WebSettings.FORCE_DARK_OFF
            }
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return request.url?.scheme?.lowercase() != "https"
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) {
                        mainFrameError = error.description?.toString()?.take(120)
                        Log.w(TAG, "main frame ${error.errorCode} $mainFrameError")
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    replaceWebView(view)
                    return true
                }
            }
            addJavascriptInterface(Bridge(), BRIDGE)
            // Без розміру сторінка вважала б, що вікно 0×0.
            if (headless) layout(0, 0, 1080, 1920)
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun onResult(id: String, body: String) {
            if (destroyed || id.isEmpty() || body.length > 3_000_000) return
            pending.remove(id)?.complete(body)
        }
    }

    private data class PageSnap(val token: String, val href: String, val challenge: Boolean)

    private companion object {
        const val TAG = "Svitlo"
        const val RESTARTED = "вікно ДТЕК перезапущено"
        const val BRIDGE = "Svitlo"
        const val PAGE = "https://www.dtek-krem.com.ua/ua/shutdowns"
        const val SESSION_MS = 30 * 60 * 1000L
        const val RAW_TTL_MS = 10 * 60 * 1000L
        const val PAGE_TIMEOUT_MS = 60_000L
        const val CHALLENGE_TIMEOUT_MS = 120_000L
        const val PROBE_TIMEOUT_MS = 5_000L
        const val MAX_SILENT_PROBES = 3
        const val AJAX_TIMEOUT_MS = 30_000L
        const val ATTACH_TIMEOUT_MS = 20_000L
        val FACT_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(KYIV)
        val PAGE_PROBE = """
            (function(){
              var meta = document.querySelector('meta[name="csrf-token"]');
              var token = meta && meta.content ? meta.content : "";
              var href = String(location.href || "");
              var title = String(document.title || "");
              var bodyText = document.body ? String(document.body.innerText || "").slice(0, 500) : "";
              var frame = document.querySelector('iframe[src*="Incapsula"], iframe[src*="_Incapsula_Resource"]');
              var challenge = token.length === 0 && (
                !!frame ||
                /incapsula|imperva/i.test(title) ||
                /incapsula|imperva/i.test(bodyText) ||
                /Incapsula|imperva/i.test(href)
              );
              return JSON.stringify({token: token, href: href, challenge: challenge});
            })();
        """.trimIndent()
    }
}
