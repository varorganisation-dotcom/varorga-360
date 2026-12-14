package fr.varorganisation.booth360

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Envoi des vidéos vers Google Drive :
 * 1) l'Apps Script ouvre une session d'envoi Drive (« init ») dans le dossier de l'événement,
 * 2) le téléphone envoie le fichier directement à Drive,
 * 3) l'Apps Script rend la vidéo visible par lien (« done »).
 * Le travail est relancé automatiquement par Android dès que le réseau revient.
 */
object Uploader {
    private const val WORK = "upload-videos"

    /** now = true : relance tout de suite (nouvelle vidéo, bouton « Envoyer maintenant »), même si un envoi attendait. */
    fun schedule(ctx: Context, now: Boolean = false) {
        val net = if (Store.wifiOnly(ctx)) NetworkType.UNMETERED else NetworkType.CONNECTED
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
            .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 20, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
    }

    /** Envoie une vidéo. Lève une exception en cas d'échec. */
    fun uploadOne(ctx: Context, v: VideoRecord): String {
        val api = Store.apiUrl(ctx)
        require(api.isNotBlank()) { "Adresse de l'API non réglée" }
        val file = File(v.path)
        require(file.exists()) { "Fichier introuvable" }

        // 1) Session d'envoi
        val init = postJson(api, JSONObject().apply {
            put("action", "init")
            put("secret", Store.apiSecret(ctx))
            put("eventId", v.eventId)
            put("eventName", v.eventName)
            put("eventDate", v.eventDate)
            put("videoId", v.id)
            put("size", file.length())
        })
        if (!init.optBoolean("ok")) throw Exception(init.optString("error", "init refusé"))
        val uploadUrl = init.getString("uploadUrl")

        // 2) Envoi du fichier à Drive
        val conn = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setFixedLengthStreamingMode(file.length())
            setRequestProperty("Content-Type", "video/mp4")
        }
        file.inputStream().use { input -> conn.outputStream.use { input.copyTo(it, 256 * 1024) } }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
        conn.disconnect()
        if (code !in 200..299) throw Exception("Drive a répondu $code")
        val fileId = JSONObject(body).getString("id")

        // 3) Partage par lien
        val done = postJson(api, JSONObject().apply {
            put("action", "done")
            put("secret", Store.apiSecret(ctx))
            put("fileId", fileId)
        })
        if (!done.optBoolean("ok")) throw Exception(done.optString("error", "done refusé"))
        return fileId
    }

    /** POST JSON vers l'Apps Script (qui répond par une redirection 302 qu'on suit en GET). */
    fun postJson(url: String, payload: JSONObject): JSONObject {
        var conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        var code = conn.responseCode
        var hops = 0
        while (code in 300..399 && hops < 5) {
            val loc = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = (URL(loc).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 60_000
            }
            code = conn.responseCode
            hops++
        }
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText() ?: ""
        conn.disconnect()
        if (code !in 200..299) throw Exception("API a répondu $code")
        return try { JSONObject(text) } catch (e: Exception) { throw Exception("Réponse API illisible") }
    }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        var failed = false
        for (v in Store.videos(ctx).filter { !it.uploaded }.reversed()) {
            try {
                val id = Uploader.uploadOne(ctx, v)
                v.uploaded = true
                v.driveFileId = id
                v.lastError = null
            } catch (e: Exception) {
                Log.w("UploadWorker", "échec ${v.id}", e)
                v.lastError = e.message
                failed = true
            }
            Store.saveVideo(ctx, v)
        }
        if (failed && runAttemptCount < 20) Result.retry() else Result.success()
    }
}
