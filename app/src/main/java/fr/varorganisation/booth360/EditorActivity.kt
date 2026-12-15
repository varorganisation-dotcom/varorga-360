package fr.varorganisation.booth360

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Éditeur d'écrans par calques (écran de début, cadre, écran de fin).
 * C'est la même page que dans l'espace organisateur du PC (docs/editeur), rangée dans l'appli :
 * elle marche sans réseau. Le détourage passe par ML Kit (Google Play services).
 */
class EditorActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var eventId: String
    private lateinit var champ: String
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val segmenter by lazy {
        SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
    }

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        fileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        eventId = intent.getStringExtra("id") ?: run { finish(); return }
        champ = intent.getStringExtra("champ") ?: "intro"
        val ev = Store.event(this, eventId) ?: run { finish(); return }

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClientCompat() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = cb
                    picker.launch("image/*")
                    return true
                }
            }
            addJavascriptInterface(Pont(), "VarOrga")
        }
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        }
        setContentView(web)

        val q = "champ=${Uri.encode(champ)}&nom=${Uri.encode(ev.name)}&date=${Uri.encode(ev.date)}"
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html?$q")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { web.evaluateJavascript("window.retour && retour()", null) }
        })

        // Lance tout de suite le téléchargement du module de détourage (une seule fois, internet nécessaire)
        try { segmenter.process(InputImage.fromBitmap(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), 0)) } catch (_: Exception) { }
    }

    private fun projetFile() = Store.projetFile(this, eventId, champ)

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    /** Fonctions appelées par la page de l'éditeur (window.VarOrga). */
    inner class Pont {
        @JavascriptInterface
        fun charger(): String = projetFile().takeIf { it.exists() }?.readText() ?: ""

        /** Image déjà choisie pour cet écran (sans projet) : elle devient le premier calque. */
        @JavascriptInterface
        fun imageActuelle(): String {
            if (projetFile().exists()) return ""
            val ev = Store.event(this@EditorActivity, eventId) ?: return ""
            val p = when (champ) { "overlay" -> ev.overlayPath; "intro" -> ev.introPath; else -> ev.outroPath }
            val f = p?.let { File(it) }?.takeIf { it.exists() } ?: return ""
            return "data:image/png;base64," + Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
        }

        @JavascriptInterface
        fun enregistrer(pngBase64: String, projet: String) {
            val ctx = this@EditorActivity
            val ev = Store.event(ctx, eventId) ?: return
            val png = File(Store.eventDir(ctx, eventId), "$champ.png")
            png.writeBytes(Base64.decode(pngBase64, Base64.DEFAULT))
            projetFile().writeText(projet)
            when (champ) {
                "overlay" -> { ev.overlayPath = png.absolutePath; ev.overlayId = null }
                "intro" -> { ev.introPath = png.absolutePath; ev.introId = null }
                else -> { ev.outroPath = png.absolutePath; ev.outroId = null }
            }
            ev.projets.remove(champ) // le projet sera renvoyé au Drive à la synchronisation
            Store.saveEvent(ctx, ev)
            runOnUiThread {
                Sync.start(ctx)
                Toast.makeText(ctx, "Écran enregistré", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

        @JavascriptInterface
        fun fermer() = runOnUiThread { finish() }

        /** Adresse du serveur et code secret : la page s'en sert pour la banque d'images Magnific. */
        @JavascriptInterface
        fun acces(): String = JSONObject().apply {
            put("url", Store.apiUrl(this@EditorActivity)); put("secret", Store.apiSecret(this@EditorActivity))
        }.toString()

        /** Détourage automatique : renvoie l'image sans fond à la page (detourResultat). */
        @JavascriptInterface
        fun detourer(id: String, dataUrl: String) {
            val bytes = Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp == null) { js("detourResultat(${JSONObject.quote(id)}, '', 'image illisible')"); return }
            segmenter.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { r ->
                    val fg = r.foregroundBitmap
                    if (fg == null) { js("detourResultat(${JSONObject.quote(id)}, '', 'aucun sujet trouvé sur la photo')"); return@addOnSuccessListener }
                    val out = ByteArrayOutputStream()
                    fg.compress(Bitmap.CompressFormat.PNG, 100, out)
                    val res = "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    js("detourResultat(${JSONObject.quote(id)}, ${JSONObject.quote(res)})")
                }
                .addOnFailureListener { e ->
                    Store.log(this@EditorActivity, "Détourage en échec : ${e.message}")
                    val msg = "première utilisation : l'outil se télécharge (internet nécessaire), réessaie dans une minute"
                    js("detourResultat(${JSONObject.quote(id)}, '', ${JSONObject.quote(msg)})")
                }
        }
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}
