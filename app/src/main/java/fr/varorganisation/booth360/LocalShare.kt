package fr.varorganisation.booth360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Partage sans internet : le téléphone sert les vidéos sur le wifi (le sien ou celui du lieu).
 * L'invité scanne le QR « wifi » puis le QR « vidéo » et télécharge sa vidéo directement depuis la borne.
 */
object LocalShare {
    const val PORT = 8080

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private var appCtx: Context? = null
    private var logoPng: ByteArray? = null

    // Wifi créé par le téléphone (« point d'accès local »)
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    var hotspotSsid: String? = null; private set
    var hotspotPass: String? = null; private set

    // ---------------- Serveur ----------------

    @Synchronized
    fun startServer(ctx: Context) {
        appCtx = ctx.applicationContext
        if (server != null) return
        try {
            val s = ServerSocket(PORT)
            server = s
            Thread {
                while (!s.isClosed) {
                    try {
                        val c = s.accept()
                        pool.execute { handle(c) }
                    } catch (_: Exception) { }
                }
            }.apply { isDaemon = true; start() }
            Store.log(ctx, "Partage wifi : serveur démarré sur le port $PORT")
        } catch (e: Exception) {
            Store.log(ctx, "Partage wifi : serveur impossible (${e.message})")
        }
    }

    @Synchronized
    fun stop() {
        try { server?.close() } catch (_: Exception) { }
        server = null
        try { reservation?.close() } catch (_: Exception) { }
        reservation = null; hotspotSsid = null; hotspotPass = null
    }

    // ---------------- Wifi créé par le téléphone ----------------

    @Suppress("DEPRECATION")
    fun startHotspot(ctx: Context, onDone: (Boolean, String) -> Unit) {
        if (reservation != null) { onDone(true, "déjà actif"); return }
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        try {
            wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                    reservation = r
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        val conf = r.softApConfiguration
                        hotspotSsid = if (android.os.Build.VERSION.SDK_INT >= 33) conf.wifiSsid?.toString()?.trim('"') else conf.ssid
                        hotspotPass = conf.passphrase
                    } else {
                        hotspotSsid = r.wifiConfiguration?.SSID
                        hotspotPass = r.wifiConfiguration?.preSharedKey
                    }
                    Store.log(ctx, "Wifi de la borne créé : $hotspotSsid")
                    onDone(true, hotspotSsid ?: "")
                }

                override fun onFailed(reason: Int) {
                    val why = when (reason) {
                        ERROR_INCOMPATIBLE_MODE -> "le partage de connexion est déjà allumé"
                        ERROR_TETHERING_DISALLOWED -> "le téléphone l'interdit"
                        ERROR_NO_CHANNEL -> "pas de canal wifi libre"
                        else -> "code $reason"
                    }
                    Store.log(ctx, "Wifi de la borne impossible : $why")
                    onDone(false, why)
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Store.log(ctx, "Wifi de la borne impossible : ${e.message}")
            onDone(false, e.message ?: "erreur")
        }
    }

    // ---------------- Adresses et QR ----------------

    /** Adresse IP du téléphone sur le réseau local (wifi créé, partage de connexion ou wifi du lieu). */
    fun ip(): String? {
        val all = try { NetworkInterface.getNetworkInterfaces().toList() } catch (_: Exception) { emptyList() }
        val cands = all.filter { it.isUp && !it.isLoopback }.flatMap { ni ->
            ni.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { ni.name to it.hostAddress!! }
        }
        // Priorité : point d'accès (ap / swlan), puis wifi, puis le reste (on évite les données mobiles « rmnet »)
        return cands.sortedBy { (n, _) ->
            when {
                n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap") -> 0
                n.startsWith("wlan") -> 1
                n.startsWith("rmnet") || n.startsWith("ccmni") -> 9
                else -> 5
            }
        }.firstOrNull()?.second
    }

    fun videoUrl(id: String): String? = ip()?.let { "http://$it:$PORT/v/$id" }
    fun eventUrl(): String? = ip()?.let { "http://$it:$PORT/" }

    /** Texte du QR « rejoindre le wifi » (format standard reconnu par Android et iPhone). */
    fun wifiQr(ctx: Context): Pair<String, String>? {
        val (ssid, pass) = when {
            hotspotSsid != null -> hotspotSsid!! to (hotspotPass ?: "")
            Store.wifiMode(ctx) != "auto" && Store.wifiName(ctx).isNotBlank() -> Store.wifiName(ctx) to Store.wifiPass(ctx)
            else -> return null
        }
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")
        val type = if (pass.isBlank()) "nopass" else "WPA"
        return "WIFI:T:$type;S:${esc(ssid)};P:${esc(pass)};;" to ssid
    }

    /** Le téléphone a-t-il vraiment internet en ce moment ? */
    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    // ---------------- Pages web ----------------

    private fun handle(sock: Socket) {
        sock.use { s ->
            try {
                s.soTimeout = 15_000
                val input = BufferedInputStream(s.getInputStream())
                val reqLine = readLine(input) ?: return
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = reqLine.split(" ")
                if (parts.size < 2) return
                val path = URLDecoder.decode(parts[1].substringBefore("?"), "UTF-8")
                val out = s.getOutputStream()
                val ctx = appCtx ?: return
                when {
                    path == "/" || path == "/e" -> html(out, eventPage(ctx))
                    path.startsWith("/v/") -> {
                        val v = video(ctx, path.removePrefix("/v/")) ?: return notFound(out)
                        Store.countStat(ctx, v.eventId, "vues")
                        html(out, videoPage(v))
                    }
                    path.startsWith("/f/") -> {
                        val v = video(ctx, path.removePrefix("/f/").removeSuffix(".mp4")) ?: return notFound(out)
                        file(out, File(v.path), headers["range"], false)
                    }
                    path.startsWith("/d/") -> {
                        val v = video(ctx, path.removePrefix("/d/").removeSuffix(".mp4")) ?: return notFound(out)
                        if (headers["range"] == null) Store.countStat(ctx, v.eventId, "telechargements")
                        file(out, File(v.path), headers["range"], true)
                    }
                    path == "/logo.png" -> bytes(out, "image/png", logo(ctx))
                    else -> notFound(out)
                }
                out.flush()
            } catch (_: Exception) { }
        }
    }

    private fun video(ctx: Context, id: String) = Store.videos(ctx).firstOrNull { it.id == id && File(it.path).exists() }

    private fun readLine(i: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun head(out: OutputStream, code: String, type: String, len: Long, extra: String = "") {
        out.write(("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: $len\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n$extra\r\n").toByteArray())
    }

    private fun html(out: OutputStream, body: String) {
        val b = body.toByteArray(Charsets.UTF_8)
        head(out, "200 OK", "text/html; charset=utf-8", b.size.toLong()); out.write(b)
    }

    private fun bytes(out: OutputStream, type: String, b: ByteArray) { head(out, "200 OK", type, b.size.toLong()); out.write(b) }

    private fun notFound(out: OutputStream) {
        val b = page("Introuvable", "<p>Cette vidéo n'existe pas sur la borne.</p><p><a class=btn href='/'>Toutes les vidéos</a></p>").toByteArray()
        head(out, "404 Not Found", "text/html; charset=utf-8", b.size.toLong()); out.write(b)
    }

    /** Envoi d'un fichier, avec prise en charge des « Range » (indispensable pour l'iPhone). */
    private fun file(out: OutputStream, f: File, range: String?, attachment: Boolean) {
        val len = f.length()
        var start = 0L; var end = len - 1
        val partial = range?.startsWith("bytes=") == true
        if (partial) {
            val r = range!!.removePrefix("bytes=").split(",")[0].split("-")
            start = r[0].toLongOrNull() ?: 0L
            end = r.getOrNull(1)?.toLongOrNull()?.coerceAtMost(len - 1) ?: (len - 1)
        }
        val n = end - start + 1
        val disp = if (attachment) "Content-Disposition: attachment; filename=\"VarOrga360-${f.nameWithoutExtension}.mp4\"\r\n" else ""
        head(out, if (partial) "206 Partial Content" else "200 OK", "video/mp4", n,
            "Accept-Ranges: bytes\r\n" + (if (partial) "Content-Range: bytes $start-$end/$len\r\n" else "") + disp)
        f.inputStream().use { input ->
            input.skip(start)
            val buf = ByteArray(64 * 1024)
            var left = n
            while (left > 0) {
                val k = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (k <= 0) break
                out.write(buf, 0, k); left -= k
            }
        }
    }

    private fun logo(ctx: Context): ByteArray = logoPng ?: run {
        val bmp = BitmapFactory.decodeResource(ctx.resources, R.drawable.logo_complet)
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        bos.toByteArray().also { logoPng = it }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(title: String, body: String) = """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(title)} · VarOrga 360</title>
<style>
body{margin:0;font-family:system-ui,sans-serif;background:#fff;color:#234;text-align:center}
header{padding:14px;border-bottom:4px solid;border-image:linear-gradient(90deg,#F2D43A,#8CCB3E,#2C9C9E,#2E7BBF) 1}
header img{max-width:220px;height:auto}
h1{color:#5A9EB9;font-size:22px;margin:16px 12px 8px}
video{width:92%;max-width:480px;border-radius:14px;background:#000}
.btn{display:inline-block;margin:14px 8px;padding:16px 26px;border-radius:14px;color:#fff;font-weight:bold;font-size:18px;
text-decoration:none;background:linear-gradient(90deg,#F2D43A,#8CCB3E,#2C9C9E,#2E7BBF);text-shadow:0 1px 3px rgba(0,0,0,.4)}
.tip{color:#678;font-size:14px;margin:6px 18px 24px}
.grid{display:flex;flex-wrap:wrap;justify-content:center;gap:10px;padding:10px}
.grid a{display:block;width:44%;max-width:200px;color:#2E7BBF;font-size:13px;text-decoration:none}
.grid video{width:100%}
</style></head><body><header><img src="/logo.png" alt="Var Organisation"></header>$body</body></html>"""

    private fun videoPage(v: VideoRecord) = page(v.eventName, """
<h1>${esc(v.eventName)}</h1>
<video src="/f/${v.id}.mp4" controls autoplay muted loop playsinline></video><br>
<a class="btn" href="/d/${v.id}.mp4" download>⬇ Télécharger ma vidéo</a>
<p class="tip">Sur iPhone : touchez « Télécharger », puis ouvrez la vidéo et choisissez Partager › Enregistrer la vidéo.<br>
Sur Android : la vidéo arrive dans vos téléchargements.</p>
<p><a href="/">Voir toutes les vidéos de la soirée</a></p>""")

    private fun eventPage(ctx: Context): String {
        val evId = Store.activeEventId(ctx)
        val vids = Store.videos(ctx).filter { it.eventId == evId && File(it.path).exists() }.take(60)
        val name = vids.firstOrNull()?.eventName ?: Store.event(ctx, evId)?.name ?: "VarOrga 360"
        val items = vids.joinToString("") {
            "<a href=\"/v/${it.id}\"><video src=\"/f/${it.id}.mp4#t=0.5\" preload=\"metadata\" muted playsinline></video></a>"
        }
        return page(name, "<h1>${esc(name)}</h1><div class=grid>${items.ifEmpty { "<p>Pas encore de vidéo.</p>" }}</div>")
    }
}
