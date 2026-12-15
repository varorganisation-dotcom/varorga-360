package fr.varorganisation.booth360

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Synchronisation des événements entre le téléphone et le back-office web (via l'Apps Script).
 * Règle simple : pour chaque événement, la version modifiée le plus récemment gagne.
 * Les images (cadre, début, fin) passent par le dossier Drive de l'événement.
 */
object Sync {
    private val running = AtomicBoolean(false)
    /** Vrai pendant une synchronisation. */
    val isRunning get() = running.get()
    /** Écran prévenu à la fin de chaque synchronisation (l'accueil). */
    @Volatile var listener: ((Boolean, String) -> Unit)? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val CHAMPS = listOf("overlay", "intro", "outro")

    /** Lance une synchronisation en arrière-plan ; onDone(message) sur le fil principal. */
    fun start(ctx: Context, onDone: ((Boolean, String) -> Unit)? = null) {
        val app = ctx.applicationContext
        if (Store.apiSecret(app).isBlank()) { onDone?.invoke(false, "code secret du Drive non réglé"); return }
        if (!running.compareAndSet(false, true)) { onDone?.invoke(false, "synchronisation déjà en cours"); return }
        exec.execute {
            val res = try {
                true to run(app)
            } catch (e: Exception) {
                Store.log(app, "Synchronisation en échec : ${e.message}")
                false to (e.message ?: "erreur")
            } finally {
                running.set(false)
            }
            val heure = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.FRANCE).format(java.util.Date())
            Store.setSyncMessage(app, (if (res.first) "✔ " else "✖ Échec : ") + res.second + " ($heure)")
            main.post { onDone?.invoke(res.first, res.second); listener?.invoke(res.first, res.second) }
        }
    }

    /** Appel au serveur (à faire hors du fil principal). */
    fun api(ctx: Context, action: String, fill: JSONObject.() -> Unit = {}) = call(ctx, action, fill)

    /** Télécharge une musique du Drive dans la réserve du téléphone. */
    fun downloadDriveTrack(ctx: Context, fileId: String): Track {
        Store.track(ctx, "drive:$fileId")?.let { return it }
        val r = call(ctx, "musique.get") { put("fileId", fileId) }
        return Store.addDriveTrack(ctx, fileId, r.optString("nom", "Musique du Drive"), Base64.decode(r.getString("data"), Base64.DEFAULT))
    }

    private fun call(ctx: Context, action: String, fill: JSONObject.() -> Unit = {}): JSONObject {
        val r = Uploader.postJson(Store.apiUrl(ctx), JSONObject().apply {
            put("action", action); put("secret", Store.apiSecret(ctx)); fill()
        })
        if (!r.optBoolean("ok")) throw Exception(r.optString("error", "refus du serveur"))
        return r
    }

    private fun run(ctx: Context): String {
        var sent = 0; var received = 0; var removed = 0

        // 1) Suppressions faites sur le téléphone
        for (id in Store.pendingDeletes(ctx)) {
            call(ctx, "events.delete") { put("id", id) }
            Store.clearDeleted(ctx, id)
        }

        // 2) État du serveur
        val arr: JSONArray = call(ctx, "events.list").getJSONArray("events")
        val server = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { !it.optBoolean("fromFolder") }.associateBy { it.getString("id") }
        val local = Store.events(ctx)

        // 3) Événements du téléphone : envoi, mise à jour ou suppression
        for (ev in local) {
            val s = server[ev.id]
            val sAt = s?.optLong("updatedAt", 0) ?: -1
            when {
                s != null && s.optBoolean("deleted") && sAt >= ev.updatedAt -> {
                    Store.deleteEvent(ctx, ev.id); removed++
                }
                s == null || ev.updatedAt > sAt -> { push(ctx, ev); sent++ }
                sAt > ev.updatedAt -> { apply(ctx, s, ev); received++ }
            }
        }

        // 4) Événements créés sur le PC
        val localIds = local.map { it.id }.toSet()
        for ((id, s) in server) {
            if (id in localIds || s.optBoolean("deleted")) continue
            apply(ctx, s, null); received++
        }

        // 5) Musiques du Drive choisies sur le PC : téléchargées pour marcher sans réseau
        for (ev in Store.events(ctx)) {
            val sMusic = server[ev.id]?.optString("music", "") ?: ""
            if (sMusic.startsWith("drive:") && ev.music != sMusic && server[ev.id]?.optLong("updatedAt", 0) == ev.updatedAt) {
                ev.music = sMusic; Store.saveEvent(ctx, ev, touch = false)   // perdue par une ancienne version de l'appli
            }
            if (!ev.music.startsWith("drive:")) continue
            try { downloadDriveTrack(ctx, ev.music.removePrefix("drive:")) }
            catch (e: Exception) { Store.log(ctx, "Musique du Drive non téléchargée (${ev.name}) : ${e.message}") }
        }

        Store.setLastSync(ctx, System.currentTimeMillis())
        val msg = "Synchronisé : $sent envoyé(s), $received reçu(s)" + if (removed > 0) ", $removed supprimé(s)" else ""
        Store.log(ctx, msg)
        return msg
    }

    /** Envoie un événement du téléphone (et ses images si elles ont changé). */
    private fun push(ctx: Context, ev: EventConfig) {
        if (ev.updatedAt == 0L) ev.updatedAt = System.currentTimeMillis() // événement créé avant la synchronisation
        fun upload(field: String, path: String?): String? {
            val f = path?.let { File(it) }?.takeIf { it.exists() } ?: return null
            val data = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
            return call(ctx, "asset.put") {
                put("eventId", ev.id); put("eventName", ev.name); put("eventDate", ev.date)
                put("field", field); put("mime", "image/png"); put("data", data)
            }.getString("fileId")
        }
        if (ev.overlayPath != null && ev.overlayId == null) ev.overlayId = upload("overlay", ev.overlayPath)
        if (ev.introPath != null && ev.introId == null) ev.introId = upload("intro", ev.introPath)
        if (ev.outroPath != null && ev.outroId == null) ev.outroId = upload("outro", ev.outroPath)
        // Projets de l'éditeur d'écrans (calques), pour les retrouver et les modifier sur le PC
        for (f in CHAMPS) {
            val pf = Store.projetFile(ctx, ev.id, f)
            if (!pf.exists()) { ev.projets.remove(f); continue }
            if (ev.projets.optString(f, "").isNotBlank()) continue
            val data = Base64.encodeToString(pf.readBytes(), Base64.NO_WRAP)
            ev.projets.put(f, call(ctx, "asset.put") {
                put("eventId", ev.id); put("eventName", ev.name); put("eventDate", ev.date)
                put("field", "projet$f"); put("mime", "application/json"); put("data", data)
            }.getString("fileId"))
        }
        val json = ev.toJson().apply { remove("overlayPath"); remove("introPath"); remove("outroPath") }
        call(ctx, "events.save") { put("event", json) }
        Store.saveEvent(ctx, ev, touch = false)
    }

    /** Applique sur le téléphone la version du serveur (images téléchargées si elles ont changé). */
    private fun apply(ctx: Context, s: JSONObject, old: EventConfig?) {
        val ev = EventConfig.fromJson(s)
        fun image(field: String, newId: String?, oldId: String?, oldPath: String?): String? {
            if (newId == null) return null
            if (newId == oldId && oldPath != null && File(oldPath).exists()) return oldPath
            val r = call(ctx, "asset.get") { put("fileId", newId) }
            val dest = File(Store.eventDir(ctx, ev.id), "$field.png")
            dest.writeBytes(Base64.decode(r.getString("data"), Base64.DEFAULT))
            return dest.absolutePath
        }
        ev.overlayPath = image("overlay", ev.overlayId, old?.overlayId, old?.overlayPath)
        ev.introPath = image("intro", ev.introId, old?.introId, old?.introPath)
        ev.outroPath = image("outro", ev.outroId, old?.outroId, old?.outroPath)
        for (f in CHAMPS) {
            val id = ev.projets.optString(f, "")
            val pf = Store.projetFile(ctx, ev.id, f)
            if (id.isBlank()) { pf.delete(); continue }
            if (old != null && old.projets.optString(f, "") == id && pf.exists()) continue
            val r = call(ctx, "asset.get") { put("fileId", id) }
            pf.writeBytes(Base64.decode(r.getString("data"), Base64.DEFAULT))
        }
        // Musique du Drive choisie sur le PC : téléchargée tout de suite dans la réserve du téléphone
        if (ev.music.startsWith("drive:")) {
            try { downloadDriveTrack(ctx, ev.music.removePrefix("drive:")) }
            catch (e: Exception) { Store.log(ctx, "Musique du Drive non téléchargée (${ev.name}) : ${e.message}") }
        } else {
            // Un morceau qui n'existe que sur un autre téléphone : on garde celui d'avant, sinon « sur la borne ».
            if (old != null && ev.music != MusicChoice.NONE && ev.music != MusicChoice.ON_BOOTH && Store.track(ctx, ev.music) == null) ev.music = old.music
            if (ev.music != MusicChoice.NONE && ev.music != MusicChoice.ON_BOOTH && Store.track(ctx, ev.music) == null) ev.music = MusicChoice.ON_BOOTH
        }
        Store.saveEvent(ctx, ev, touch = false)
    }
}
