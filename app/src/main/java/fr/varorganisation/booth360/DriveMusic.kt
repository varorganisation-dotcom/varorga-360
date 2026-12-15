package fr.varorganisation.booth360

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import java.util.concurrent.Executors

/** Choix d'une musique du dossier Drive VARORGA MP3 (via le serveur), téléchargée dans la réserve du téléphone. */
object DriveMusic {
    private val exec = Executors.newSingleThreadExecutor()

    fun pick(a: Activity, onAdded: (Track) -> Unit) {
        if (Store.apiSecret(a).isBlank()) { Toast.makeText(a, "Règle d'abord le code secret du Drive (Réglages).", Toast.LENGTH_LONG).show(); return }
        val attente = AlertDialog.Builder(a).setMessage("Lecture du dossier Drive…").setCancelable(false).show()
        exec.execute {
            val res = runCatching { Sync.api(a, "musiques.list").getJSONArray("musiques") }
            a.runOnUiThread {
                attente.dismiss()
                if (a.isFinishing) return@runOnUiThread
                val arr = res.getOrElse { Toast.makeText(a, "Drive inaccessible : ${it.message}", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val items = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optLong("taille") <= 25L * 1048576 }
                if (items.isEmpty()) { Toast.makeText(a, "Aucune musique dans le dossier Drive.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val labels = items.map { o ->
                    val d = o.optString("dossier"); (if (d.isNotBlank()) "[$d]  " else "") + o.optString("nom")
                }.toTypedArray()
                AlertDialog.Builder(a).setTitle("Musiques du Drive")
                    .setItems(labels) { _, i -> download(a, items[i].getString("id"), items[i].optString("nom"), onAdded) }
                    .setNegativeButton("Annuler", null).show()
            }
        }
    }

    private fun download(a: Activity, fileId: String, name: String, onAdded: (Track) -> Unit) {
        val attente = AlertDialog.Builder(a).setMessage("Téléchargement de « $name »…").setCancelable(false).show()
        exec.execute {
            val res = runCatching { Sync.downloadDriveTrack(a, fileId) }
            a.runOnUiThread {
                attente.dismiss()
                res.onSuccess { Toast.makeText(a, "♪ ${it.name} ajoutée", Toast.LENGTH_SHORT).show(); onAdded(it) }
                    .onFailure { Toast.makeText(a, "Téléchargement impossible : ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
}
