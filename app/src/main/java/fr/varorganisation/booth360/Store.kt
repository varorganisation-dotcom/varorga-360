package fr.varorganisation.booth360

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Réglages d'un événement. Les images et la musique sont copiées dans le dossier de l'événement. */
data class EventConfig(
    var id: String = Ids.newId(8),
    var name: String = "Nouvel événement",
    var date: String = SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(Date()),
    var durationSec: Int = 10,          // durée de tournage (5 à 30 s) = total des moments du minutage
    var countdownSec: Int = 3,
    var profile: String = SpeedProfiles.CLASSIQUE,
    var fps: Int = 120,                 // 240, 120, 60 ou 30 (repli automatique si non supporté)
    var frontCamera: Boolean = true,    // caméra selfie par défaut (demande de David)
    var overlayPath: String? = null,    // cadre PNG transparent 1080x1920
    var introPath: String? = null,      // image de début 1080x1920
    var outroPath: String? = null,      // image de fin 1080x1920
    var music: String = MusicChoice.ON_BOOTH, // id d'un morceau de la réserve, "" = aucune, "borne" = choix sur la borne
    var introMs: Long = 2000,
    var outroMs: Long = 2500,
    var timeline: String = "",          // blocs de vitesse, ex. "N:2.5,R:5,N:2.5" (vide = profil)
    var filter: String = "aucun",       // filtre couleur (voir Filters)
    var effect: String = "aucun",       // effet animé : paillettes, cœurs… (voir Particles)
    var projets: JSONObject = JSONObject(), // projets de l'éditeur d'écrans sur le Drive : {"intro": id, "overlay": id, "outro": id}
    var boomerang: Boolean = false,     // rembobinage à la fin de la vidéo
    var text: String = "",              // texte incrusté (nom des mariés, hashtag…)
    var textDate: Boolean = false,      // ajoute la date de l'événement sous le texte
    var textTop: Boolean = false,       // texte en haut (sinon en bas)
    var guestChoice: Boolean = false,   // l'invité choisit son effet avant de tourner
    var attract: Boolean = true,        // écran d'attente après 30 s sans activité
    var updatedAt: Long = 0,            // dernière modification (synchronisation PC ↔ téléphone)
    var overlayId: String? = null,      // images sur le Drive (id de fichier), pour la synchronisation
    var introId: String? = null,
    var outroId: String? = null,
    var extras: JSONObject = JSONObject(), // réglages venus du web que l'appli ne connaît pas : conservés tels quels
) {
    /** Blocs de vitesse effectifs (ceux de l'événement, sinon ceux du profil). */
    fun blocks(): List<Timeline.Block> = Timeline.parse(timeline).ifEmpty { Timeline.preset(profile, durationSec) }

    fun toJson() = JSONObject(extras.toString()).apply {
        put("id", id); put("name", name); put("date", date)
        put("durationSec", durationSec); put("countdownSec", countdownSec)
        put("profile", profile); put("fps", fps); put("frontCamera", frontCamera); put("camV2", true)
        put("overlayPath", overlayPath); put("introPath", introPath)
        put("outroPath", outroPath); put("music", music)
        put("introMs", introMs); put("outroMs", outroMs)
        put("timeline", timeline); put("filter", filter); put("effect", effect); put("projets", JSONObject(projets.toString())); put("boomerang", boomerang)
        put("text", text); put("textDate", textDate); put("textTop", textTop)
        put("guestChoice", guestChoice); put("attract", attract)
        put("updatedAt", updatedAt)
        put("overlayId", overlayId); put("introId", introId); put("outroId", outroId)
    }

    companion object {
        private val KNOWN = setOf("id", "name", "date", "durationSec", "countdownSec", "profile", "fps", "frontCamera", "camV2",
            "overlayPath", "introPath", "outroPath", "music", "introMs", "outroMs", "timeline", "filter", "effect", "projets", "boomerang", "text",
            "textDate", "textTop", "guestChoice", "attract", "updatedAt", "overlayId", "introId", "outroId",
            "videoCount", "folderId", "stats", "fromFolder")

        fun fromJson(o: JSONObject) = EventConfig(
            id = o.getString("id"),
            name = o.optString("name", "Événement"),
            date = o.optString("date", ""),
            durationSec = o.optInt("durationSec", 10),
            countdownSec = o.optInt("countdownSec", 3),
            profile = o.optString("profile", SpeedProfiles.CLASSIQUE),
            fps = o.optInt("fps", 120),
            // Événements créés avant le passage à la caméra selfie par défaut : on bascule en selfie.
            frontCamera = if (o.has("camV2")) o.optBoolean("frontCamera", true) else true,
            overlayPath = o.optStringOrNull("overlayPath"),
            introPath = o.optStringOrNull("introPath"),
            outroPath = o.optStringOrNull("outroPath"),
            music = o.optString("music", MusicChoice.ON_BOOTH),
            introMs = o.optLong("introMs", 2000),
            outroMs = o.optLong("outroMs", 2500),
            timeline = o.optString("timeline", ""),
            filter = o.optString("filter", "aucun"),
            effect = o.optString("effect", "aucun"),
            projets = o.optJSONObject("projets") ?: JSONObject(),
            boomerang = o.optBoolean("boomerang", false),
            text = o.optString("text", ""),
            textDate = o.optBoolean("textDate", false),
            textTop = o.optBoolean("textTop", false),
            guestChoice = o.optBoolean("guestChoice", false),
            attract = o.optBoolean("attract", true),
            updatedAt = o.optLong("updatedAt", 0),
            overlayId = o.optStringOrNull("overlayId"),
            introId = o.optStringOrNull("introId"),
            outroId = o.optStringOrNull("outroId"),
            extras = JSONObject().also { x -> o.keys().forEach { k -> if (k !in KNOWN) x.put(k, o.get(k)) } },
        )
    }
}

/** Une musique de la réserve. */
data class Track(val id: String, val name: String, val path: String)

/** Choix de musique d'un événement : aucune, un morceau de la réserve, ou choix sur la borne. */
object MusicChoice {
    const val NONE = ""
    const val ON_BOOTH = "borne"
}

/** Une vidéo finale enregistrée sur le téléphone. */
data class VideoRecord(
    val id: String,
    val eventId: String,
    val eventName: String,
    val eventDate: String,
    val path: String,
    val createdAt: Long,
    var uploaded: Boolean = false,
    var driveFileId: String? = null,
    var lastError: String? = null,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("eventId", eventId); put("eventName", eventName)
        put("eventDate", eventDate); put("path", path); put("createdAt", createdAt)
        put("uploaded", uploaded); put("driveFileId", driveFileId); put("lastError", lastError)
    }

    companion object {
        fun fromJson(o: JSONObject) = VideoRecord(
            id = o.getString("id"),
            eventId = o.getString("eventId"),
            eventName = o.optString("eventName"),
            eventDate = o.optString("eventDate"),
            path = o.getString("path"),
            createdAt = o.optLong("createdAt"),
            uploaded = o.optBoolean("uploaded"),
            driveFileId = o.optStringOrNull("driveFileId"),
            lastError = o.optStringOrNull("lastError"),
        )
    }
}

fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).ifBlank { null }

object Ids {
    private const val CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    fun newId(n: Int) = (1..n).map { CHARS.random() }.joinToString("")
}

/** Stockage local (fichiers JSON dans la mémoire de l'appli). Thread-safe grossièrement via synchronized. */
object Store {
    private fun eventsFile(ctx: Context) = File(ctx.filesDir, "events.json")
    private fun videosFile(ctx: Context) = File(ctx.filesDir, "videos.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("booth360", Context.MODE_PRIVATE)

    fun eventDir(ctx: Context, eventId: String) = File(ctx.filesDir, "events/$eventId").apply { mkdirs() }
    /** Projet de l'éditeur d'écrans (calques) pour intro, overlay ou outro. */
    fun projetFile(ctx: Context, eventId: String, champ: String) = File(eventDir(ctx, eventId), "projet-$champ.json")

    /** Dossier des vidéos : stockage de l'appli sur le téléphone (Android/data/fr.varorganisation.booth360/files/Movies). */
    fun videoDir(ctx: Context, eventId: String) =
        File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), eventId).apply { mkdirs() }

    fun tmpDir(ctx: Context) = File(ctx.cacheDir, "rush").apply { mkdirs() }

    // ---------- Événements ----------
    @Synchronized
    fun events(ctx: Context): MutableList<EventConfig> {
        val f = eventsFile(ctx)
        if (!f.exists()) return mutableListOf()
        val arr = JSONArray(f.readText())
        return (0 until arr.length()).map { EventConfig.fromJson(arr.getJSONObject(it)) }.toMutableList()
    }

    /** Enregistre un événement. touch = modifié ici (sinon : version reçue du serveur, on garde sa date). */
    @Synchronized
    fun saveEvent(ctx: Context, ev: EventConfig, touch: Boolean = true) {
        if (touch) ev.updatedAt = System.currentTimeMillis()
        val list = events(ctx)
        val i = list.indexOfFirst { it.id == ev.id }
        if (i >= 0) list[i] = ev else list.add(0, ev)
        eventsFile(ctx).writeText(JSONArray(list.map { it.toJson() }).toString())
    }

    @Synchronized
    fun deleteEvent(ctx: Context, id: String) {
        val list = events(ctx).filter { it.id != id }
        eventsFile(ctx).writeText(JSONArray(list.map { it.toJson() }).toString())
        if (activeEventId(ctx) == id) setActiveEvent(ctx, null)
    }

    /** Suppression faite sur le téléphone, à transmettre au serveur à la prochaine synchronisation. */
    fun markDeleted(ctx: Context, id: String) {
        val set = prefs(ctx).getStringSet("deletedEvents", emptySet())!!.toMutableSet()
        set += id
        prefs(ctx).edit().putStringSet("deletedEvents", set).apply()
    }
    fun pendingDeletes(ctx: Context): Set<String> = prefs(ctx).getStringSet("deletedEvents", emptySet())!!.toSet()
    fun clearDeleted(ctx: Context, id: String) {
        val set = pendingDeletes(ctx).toMutableSet(); set -= id
        prefs(ctx).edit().putStringSet("deletedEvents", set).apply()
    }

    fun lastSync(ctx: Context) = prefs(ctx).getLong("lastSync", 0)
    fun setLastSync(ctx: Context, t: Long) = prefs(ctx).edit().putLong("lastSync", t).apply()
    /** Résultat de la dernière synchronisation, affiché sur l'accueil. */
    fun syncMessage(ctx: Context) = prefs(ctx).getString("syncMsg", "") ?: ""
    fun setSyncMessage(ctx: Context, m: String) = prefs(ctx).edit().putString("syncMsg", m).apply()

    fun event(ctx: Context, id: String?) = events(ctx).firstOrNull { it.id == id }

    /** Copie d'un événement (réglages + images), pour repartir d'un modèle. */
    fun duplicateEvent(ctx: Context, src: EventConfig): EventConfig {
        val copy = EventConfig.fromJson(src.toJson()).apply { id = Ids.newId(8); name = "${src.name} (copie)" }
        val from = eventDir(ctx, src.id); val to = eventDir(ctx, copy.id)
        from.listFiles()?.forEach { it.copyTo(File(to, it.name), overwrite = true) }
        fun move(p: String?) = p?.let { File(to, File(it).name).absolutePath }
        copy.overlayPath = move(src.overlayPath); copy.introPath = move(src.introPath); copy.outroPath = move(src.outroPath)
        saveEvent(ctx, copy)
        return copy
    }

    // ---------- Statistiques (vues et téléchargements sur le wifi de la borne) ----------
    fun countStat(ctx: Context, eventId: String, key: String) {
        val k = "stat_${eventId}_$key"
        prefs(ctx).edit().putInt(k, prefs(ctx).getInt(k, 0) + 1).apply()
    }
    fun stat(ctx: Context, eventId: String, key: String) = prefs(ctx).getInt("stat_${eventId}_$key", 0)

    fun activeEventId(ctx: Context): String? = prefs(ctx).getString("activeEvent", null)
    fun setActiveEvent(ctx: Context, id: String?) = prefs(ctx).edit().putString("activeEvent", id).apply()

    // ---------- Vidéos ----------
    @Synchronized
    fun videos(ctx: Context): MutableList<VideoRecord> {
        val f = videosFile(ctx)
        if (!f.exists()) return mutableListOf()
        val arr = JSONArray(f.readText())
        return (0 until arr.length()).map { VideoRecord.fromJson(arr.getJSONObject(it)) }.toMutableList()
    }

    @Synchronized
    fun saveVideo(ctx: Context, v: VideoRecord) {
        val list = videos(ctx)
        val i = list.indexOfFirst { it.id == v.id }
        if (i >= 0) list[i] = v else list.add(0, v)
        videosFile(ctx).writeText(JSONArray(list.map { it.toJson() }).toString())
    }

    // ---------- Bibliothèque de musiques (10 max, stockées sur le téléphone, utilisables sans réseau) ----------
    const val MAX_TRACKS = 10
    private fun musicFile(ctx: Context) = File(ctx.filesDir, "music.json")
    fun musicDir(ctx: Context) = File(ctx.filesDir, "music").apply { mkdirs() }

    @Synchronized
    fun tracks(ctx: Context): MutableList<Track> {
        val f = musicFile(ctx)
        if (!f.exists()) return mutableListOf()
        val arr = JSONArray(f.readText())
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .map { Track(it.getString("id"), it.getString("name"), it.getString("path")) }
            .filter { File(it.path).exists() }.toMutableList()
    }

    @Synchronized
    fun saveTracks(ctx: Context, list: List<Track>) {
        musicFile(ctx).writeText(JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("path", it.path)
        }).toString())
    }

    fun track(ctx: Context, id: String?) = tracks(ctx).firstOrNull { it.id == id }

    /** Range une musique venue du Drive (id "drive:<idFichier>") dans la réserve. */
    @Synchronized
    fun addDriveTrack(ctx: Context, fileId: String, name: String, bytes: ByteArray): Track {
        val id = "drive:$fileId"
        tracks(ctx).firstOrNull { it.id == id }?.let { return it }
        val dest = File(musicDir(ctx), "drive-" + fileId.replace(Regex("[^A-Za-z0-9_-]"), "") + ".audio")
        dest.writeBytes(bytes)
        val t = Track(id, name, dest.absolutePath)
        saveTracks(ctx, tracks(ctx) + t)
        return t
    }

    // ---------- Journal des erreurs (pour le dépannage) ----------
    private fun logFile(ctx: Context) = File(ctx.filesDir, "journal.txt")

    @Synchronized
    fun log(ctx: Context, msg: String) {
        val f = logFile(ctx)
        val line = SimpleDateFormat("dd/MM HH:mm:ss", Locale.FRANCE).format(Date()) + "  " + msg + "\n"
        f.appendText(line)
        if (f.length() > 200_000) f.writeText(f.readText().takeLast(100_000))
        android.util.Log.i("VarOrga360", msg)
    }

    fun readLog(ctx: Context): String = logFile(ctx).takeIf { it.exists() }?.readText()?.lines()?.takeLast(80)?.joinToString("\n") ?: "(vide)"

    fun clearLog(ctx: Context) { logFile(ctx).delete() }

    /** Le téléphone a refusé le tournage en haute vitesse : on ne réessaie plus (réactivable dans les réglages). */
    // Mémorisé avec le numéro de version : une nouvelle version de l'appli retente le ralenti.
    private fun appVersion(ctx: Context): Long =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    fun highSpeedBroken(ctx: Context) = prefs(ctx).getLong("hsBrokenVersion", -1) == appVersion(ctx)
    fun setHighSpeedBroken(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putLong("hsBrokenVersion", if (v) appVersion(ctx) else -1).apply()

    // ---------- Réglages généraux ----------
    /** Serveur Drive (Apps Script de var.organisation, déployé le 14/12/2026). Le code secret, lui, se tape dans l'appli. */
    const val DEFAULT_API = "https://script.google.com/macros/s/AKfycbwTLKB7v1MijjqMQTldPtqE9DmVUsUZhzCXhSLouBL-EUght4OFHztI3JwZhDy3nCLx8A/exec"
    const val DEFAULT_GALLERY = "https://varorganisation-dotcom.github.io/varorga-360/"

    /** Adresse de l'API Apps Script (…/exec). */
    fun apiUrl(ctx: Context) = (prefs(ctx).getString("apiUrl", "") ?: "").ifBlank { DEFAULT_API }
    /** Code secret partagé avec l'Apps Script. */
    fun apiSecret(ctx: Context) = prefs(ctx).getString("apiSecret", "") ?: ""
    /** Adresse de la galerie web (celle mise dans les QR codes). */
    fun galleryUrl(ctx: Context) = prefs(ctx).getString("galleryUrl", DEFAULT_GALLERY) ?: DEFAULT_GALLERY
    /** Envoi uniquement en wifi (sinon wifi + 4G/5G). */
    fun wifiOnly(ctx: Context) = prefs(ctx).getBoolean("wifiOnly", false)

    /** Son pendant le tournage : "video" (la musique de la vidéo), "spotify" (lecteur du téléphone), "aucun". */
    fun liveSound(ctx: Context) = prefs(ctx).getString("liveSound", "video") ?: "video"
    fun setLiveSound(ctx: Context, v: String) = prefs(ctx).edit().putString("liveSound", v).apply()

    /** Qualité de la vidéo finale : "haute", "standard" (défaut) ou "legere". */
    fun quality(ctx: Context) = prefs(ctx).getString("quality", "2mo") ?: "2mo"
    fun setQuality(ctx: Context, q: String) = prefs(ctx).edit().putString("quality", q).apply()

    /** Code de verrouillage de la borne (vide = pas de verrouillage). */
    fun lockCode(ctx: Context) = prefs(ctx).getString("lockCode", "") ?: ""
    /** Partage invités : "auto" (galerie si internet, sinon wifi de la borne), "local", "internet". */
    fun shareMode(ctx: Context) = prefs(ctx).getString("shareMode", "auto") ?: "auto"
    /** Wifi de la borne : "auto" (le téléphone crée son wifi), "partage" (partage de connexion), "lieu". */
    fun wifiMode(ctx: Context) = prefs(ctx).getString("wifiMode", "auto") ?: "auto"
    fun wifiName(ctx: Context) = prefs(ctx).getString("wifiName", "") ?: ""
    fun wifiPass(ctx: Context) = prefs(ctx).getString("wifiPass", "") ?: ""

    fun saveBoothSettings(ctx: Context, lock: String, share: String, wifi: String, name: String, pass: String) {
        prefs(ctx).edit().putString("lockCode", lock.trim()).putString("shareMode", share)
            .putString("wifiMode", wifi).putString("wifiName", name.trim()).putString("wifiPass", pass).apply()
    }

    fun saveSettings(ctx: Context, api: String, secret: String, gallery: String, wifiOnly: Boolean) {
        prefs(ctx).edit()
            .putString("apiUrl", api.trim())
            .putString("apiSecret", secret.trim())
            .putString("galleryUrl", gallery.trim().ifBlank { DEFAULT_GALLERY })
            .putBoolean("wifiOnly", wifiOnly)
            .apply()
    }

    fun guestLink(ctx: Context, eventId: String, videoId: String): String {
        val base = galleryUrl(ctx)
        val sep = if (base.contains("?")) "&" else "?"
        return "${base}${sep}e=$eventId&v=$videoId"
    }

    fun eventLink(ctx: Context, eventId: String): String {
        val base = galleryUrl(ctx)
        val sep = if (base.contains("?")) "&" else "?"
        return "${base}${sep}e=$eventId"
    }
}
