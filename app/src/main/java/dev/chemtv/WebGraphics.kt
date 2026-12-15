package dev.chemtv

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Publishers serve their graphics to real browsers but refuse plain HTTP clients.
 * This loads each article page in a hidden WebView (a real Chromium), finds the TOC /
 * graphical-abstract image, and fetches it from inside the page.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebGraphics(ctx: Context, host: ViewGroup) {
    private val main = Handler(Looper.getMainLooper())
    private val web = WebView(ctx).apply {
        alpha = 0f
        isFocusable = false
        isFocusableInTouchMode = false
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.loadsImagesAutomatically = true
        settings.userAgentString = DESKTOP_UA
        webViewClient = WebViewClient()
    }
    private var pending: ((ByteArray?) -> Unit)? = null

    init {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(Bridge(), "ChemTV")
        host.addView(web, 0, FrameLayout.LayoutParams(1280, 800))
    }

    inner class Bridge {
        @JavascriptInterface
        fun done(dataUrl: String) {
            val bytes = try {
                Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
            } catch (e: Exception) { null }
            main.post { finish(bytes) }
        }

        @JavascriptInterface
        fun fail(reason: String) {
            Log.w(FeedRepository.TAG, "web graphic failed: $reason")
            main.post { finish(null) }
        }
    }

    private fun finish(bytes: ByteArray?) {
        val cb = pending ?: return
        pending = null
        main.removeCallbacksAndMessages(null)
        web.stopLoading()
        cb(bytes)
    }

    /** Must be called on the main thread. Returns image bytes or null after ~35 s. */
    suspend fun fetch(paper: Paper): ByteArray? = suspendCancellableCoroutine { cont ->
        pending = { bytes -> if (cont.isActive) cont.resume(bytes) }
        cont.invokeOnCancellation { main.post { pending = null; main.removeCallbacksAndMessages(null) } }
        val known = paper.imageRemote ?: ""
        val script = PICK_JS.replace("__KNOWN__", known.replace("'", "%27"))
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                if (pending == null) return
                tries++
                web.evaluateJavascript(script) { result ->
                    if (tries == 1 || tries % 5 == 0) Log.i(FeedRepository.TAG, "graphic: poll $tries '${web.title}' -> $result")
                    // "found" = fetch in flight; "none" = not on this page (yet); keep polling.
                    if (result?.contains("found") != true && tries < 22) main.postDelayed(this, 1500)
                    else if (result?.contains("found") != true) finish(null)
                }
            }
        }
        main.postDelayed({ finish(null) }, 40_000)
        web.loadUrl(articleUrl(paper))
        main.postDelayed(poll, 3000)
    }

    fun destroy() {
        main.removeCallbacksAndMessages(null)
        pending = null
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    private fun articleUrl(p: Paper): String = when {
        p.doi.startsWith("10.1021/") -> "https://pubs.acs.org/doi/${p.doi}"
        p.doi.startsWith("10.1002/") -> "https://onlinelibrary.wiley.com/doi/${p.doi}"
        else -> "https://doi.org/${p.doi}"
    }

    companion object {
        const val DESKTOP_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_5) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        private val PICK_JS = """
            (function () {
              if (window.__chemtvBusy) return 'found';
              if (/just a moment|attention required|verify/i.test(document.title)) return 'none';
              var src = '__KNOWN__';
              if (!src) {
                var imgs = Array.prototype.slice.call(document.images);
                var pick = imgs.find(function (i) {
                  var s = i.currentSrc || i.src || '', a = i.alt || '';
                  return /asset\/images\/(large|medium)|-gra-0001|\/toc|graphical/i.test(s) ||
                         /abstract image|toc graphic|graphical abstract/i.test(a);
                });
                if (pick) src = pick.currentSrc || pick.src;
                if (!src) {
                  var m = document.querySelector('meta[property="og:image"]');
                  if (m && m.content && !/cover|logo|default|placeholder/i.test(m.content)) src = m.content;
                }
              }
              if (!src) return 'none';
              window.__chemtvBusy = true;
              fetch(src, { credentials: 'include' })
                .then(function (r) { if (!r.ok) throw ('HTTP ' + r.status); return r.blob(); })
                .then(function (b) {
                  if (!/^image\//.test(b.type) && b.type) throw ('type ' + b.type);
                  var fr = new FileReader();
                  fr.onload = function () { ChemTV.done(fr.result); };
                  fr.readAsDataURL(b);
                })
                .catch(function (e) { ChemTV.fail(String(e) + ' ' + src); });
              return 'found';
            })();
        """.trimIndent()
    }
}
