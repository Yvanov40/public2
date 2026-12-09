package fr.trame

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val main = Handler(Looper.getMainLooper())
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pendingSave: Pair<Int, ByteArray>? = null
    private var pendingOpen: Int? = null

    private companion object {
        const val HOST = "appassets.androidplatform.net"
        const val REQ_FILE = 1
        const val REQ_SAVE = 2
        const val REQ_OPEN = 3
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF0B0B10.toInt())
        web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // Bord à bord (Android 15) : la page reste sous la barre d'état et au-dessus du clavier
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val s = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                v.setPadding(s.left, s.top, s.right, s.bottom)
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
                @Suppress("DEPRECATION")
                ins.consumeSystemWindowInsets()
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/app/") { path ->
                if (path == "" || path == "index.html") WebResourceResponse("text/html", "utf-8", Web.page(this)) else null
            }
            .build()

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (_: Exception) {}
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(p.createIntent(), REQ_FILE); true
                } catch (_: Exception) { fileCb = null; false }
            }
        }
        web.addJavascriptInterface(Bridge(), "TrameAndroid")
        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl("https://$HOST/app/index.html")
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.trameBack?trameBack():false") { r ->
            @Suppress("DEPRECATION")
            if (r != "true") super.onBackPressed()
        }
    }

    private fun reply(id: Int, ok: Boolean, json: String) = main.post {
        web.evaluateJavascript("window.__trameCb&&__trameCb($id,$ok,$json)", null)
    }
    private fun fail(id: Int, e: Exception) = reply(id, false, JSONObject.quote(e.message ?: "erreur"))

    inner class Bridge {
        @JavascriptInterface
        fun info(): String = JSONObject()
            .put("platform", "android")
            .put("shell", BuildConfig.SHELL)
            .put("web", Web.version(this@MainActivity))
            .toString()

        @JavascriptInterface
        fun checkUpdate(id: Int) { thread {
            try { reply(id, true, Web.check(this@MainActivity).toString()) } catch (e: Exception) { fail(id, e) }
        } }

        @JavascriptInterface
        fun applyWeb(id: Int) { thread {
            try {
                Web.apply(this@MainActivity)
                reply(id, true, "true")
                main.postDelayed({ web.reload() }, 300)
            } catch (e: Exception) { fail(id, e) }
        } }

        @JavascriptInterface
        fun installApp(id: Int) { thread {
            try {
                val apk = SelfUpdate.download(this@MainActivity)
                SelfUpdate.install(this@MainActivity, apk)
                reply(id, true, JSONObject().put("message", "Installation de la nouvelle version…").toString())
            } catch (e: Exception) { fail(id, e) }
        } }

        @JavascriptInterface
        fun saveFile(id: Int, name: String, text: String) = save(id, name, text.toByteArray(), "application/octet-stream")

        /** Fichier binaire (PDF formulaire) transmis en base64. */
        @JavascriptInterface
        fun saveBin(id: Int, name: String, b64: String, mime: String) {
            val bytes = try { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) } catch (e: Exception) { fail(id, e); return }
            save(id, name, bytes, mime)
        }

        private fun save(id: Int, name: String, bytes: ByteArray, mime: String) { main.post {
            pendingSave = id to bytes
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, name)
            @Suppress("DEPRECATION")
            try { startActivityForResult(i, REQ_SAVE) } catch (e: Exception) { pendingSave = null; fail(id, e) }
        } }

        @JavascriptInterface
        fun openFile(id: Int) { main.post {
            pendingOpen = id
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            @Suppress("DEPRECATION")
            try { startActivityForResult(i, REQ_OPEN) } catch (e: Exception) { pendingOpen = null; fail(id, e) }
        } }

        /** PDF A4 : fenêtre d'impression d'Android, choisir « Enregistrer au format PDF ». */
        @JavascriptInterface
        fun printPdf(id: Int, name: String, landscape: Boolean) { main.post {
            try {
                val pm = getSystemService(PrintManager::class.java)
                val a4 = PrintAttributes.MediaSize.ISO_A4
                val attrs = PrintAttributes.Builder()
                    .setMediaSize(if (landscape) a4.asLandscape() else a4.asPortrait())
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()
                pm.print(name.removeSuffix(".pdf"), web.createPrintDocumentAdapter(name), attrs)
                reply(id, true, "true")
            } catch (e: Exception) { fail(id, e) }
        } }

        @JavascriptInterface
        fun copy(text: String) {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Trame", text))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(req, res, data)
        val uri = if (res == RESULT_OK) data?.data else null
        when (req) {
            REQ_FILE -> { fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data)); fileCb = null }
            REQ_SAVE -> {
                val (id, bytes) = pendingSave ?: return
                pendingSave = null
                if (uri == null) { reply(id, true, "false"); return }
                try {
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                    reply(id, true, "true")
                } catch (e: Exception) { fail(id, e) }
            }
            REQ_OPEN -> {
                val id = pendingOpen ?: return
                pendingOpen = null
                if (uri == null) { reply(id, true, "null"); return }
                thread {
                    try {
                        val t = contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                        reply(id, true, JSONObject.quote(t))
                    } catch (e: Exception) { fail(id, e) }
                }
            }
        }
    }
}
