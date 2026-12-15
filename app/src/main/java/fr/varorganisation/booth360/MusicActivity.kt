package fr.varorganisation.booth360

import android.app.AlertDialog
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/** Réserve de 10 musiques copiées dans l'appli : utilisables sans réseau. */
class MusicActivity : AppCompatActivity() {

    private var player: MediaPlayer? = null

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) addTrack(uri)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onPause() {
        super.onPause()
        stop()
    }

    private fun render() {
        title = "Musiques"
        val (scroll, col) = Ui.column(this)
        val tracks = Store.tracks(this)
        col.addView(Ui.label(this,
            "${tracks.size} / ${Store.MAX_TRACKS} musiques en réserve. Elles sont copiées dans l'appli et marchent sans réseau. " +
                "Ajoute des MP3 ou M4A depuis le téléphone (téléchargés, ou depuis Google Drive)."))
        if (tracks.size < Store.MAX_TRACKS) {
            col.addView(Ui.button(this, "☁ Ajouter depuis le Drive (VARORGA MP3)", primary = true) { fromDrive() })
            col.addView(Ui.button(this, "+ Ajouter une musique du téléphone") { picker.launch("audio/*") })
        }
        if (player != null) col.addView(Ui.button(this, "■ Arrêter l'écoute") { stop(); render() })

        tracks.forEachIndexed { i, t ->
            col.addView(Ui.button(this, "${i + 1}.  ♪  ${t.name}") {
                AlertDialog.Builder(this).setTitle(t.name)
                    .setItems(arrayOf("Écouter", "Renommer", "Supprimer")) { _, which ->
                        when (which) {
                            0 -> play(t)
                            1 -> rename(t)
                            2 -> delete(t)
                        }
                    }.show()
            })
        }
        Ui.show(this, scroll)
    }

    private fun addTrack(uri: Uri) {
        val list = Store.tracks(this)
        if (list.size >= Store.MAX_TRACKS) return
        var name = "Musique ${list.size + 1}"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0).substringBeforeLast('.')
        }
        val id = Ids.newId(6)
        val dest = File(Store.musicDir(this), "$id.audio")
        try {
            contentResolver.openInputStream(uri)?.use { input -> dest.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            Toast.makeText(this, "Copie impossible : ${e.message}", Toast.LENGTH_LONG).show(); return
        }
        list += Track(id, name, dest.absolutePath)
        Store.saveTracks(this, list)
        render()
    }

    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Liste les musiques du dossier Drive VARORGA MP3 (via le serveur) et en télécharge une. */
    private fun fromDrive() {
        if (Store.apiSecret(this).isBlank()) { Toast.makeText(this, "Règle d'abord le code secret du Drive (Réglages).", Toast.LENGTH_LONG).show(); return }
        val attente = AlertDialog.Builder(this).setMessage("Lecture du dossier Drive…").setCancelable(false).show()
        exec.execute {
            val res = runCatching { Sync.api(this, "musiques.list").getJSONArray("musiques") }
            runOnUiThread {
                attente.dismiss()
                val arr = res.getOrElse { Toast.makeText(this, "Drive inaccessible : ${it.message}", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val items = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optLong("taille") <= 25L * 1048576 }
                if (items.isEmpty()) { Toast.makeText(this, "Aucune musique dans le dossier Drive.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                val labels = items.map { o ->
                    val d = o.optString("dossier"); (if (d.isNotBlank()) "[$d]  " else "") + o.optString("nom")
                }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Musiques du Drive")
                    .setItems(labels) { _, i -> download(items[i].getString("id"), items[i].optString("nom")) }
                    .setNegativeButton("Annuler", null).show()
            }
        }
    }

    private fun download(fileId: String, name: String) {
        if (Store.tracks(this).size >= Store.MAX_TRACKS) { Toast.makeText(this, "Réserve pleine (${Store.MAX_TRACKS} max) : supprime une musique.", Toast.LENGTH_LONG).show(); return }
        val attente = AlertDialog.Builder(this).setMessage("Téléchargement de « $name »…").setCancelable(false).show()
        exec.execute {
            val res = runCatching { Sync.downloadDriveTrack(this, fileId) }
            runOnUiThread {
                attente.dismiss()
                res.onSuccess { Toast.makeText(this, "♪ ${it.name} ajoutée", Toast.LENGTH_SHORT).show(); render() }
                    .onFailure { Toast.makeText(this, "Téléchargement impossible : ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun rename(t: Track) {
        val input = android.widget.EditText(this).apply { setText(t.name) }
        AlertDialog.Builder(this).setTitle("Nom de la musique").setView(input)
            .setPositiveButton("OK") { _, _ ->
                val list = Store.tracks(this).map { if (it.id == t.id) it.copy(name = input.text.toString().trim().ifBlank { t.name }) else it }
                Store.saveTracks(this, list); render()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun delete(t: Track) {
        stop()
        File(t.path).delete()
        Store.saveTracks(this, Store.tracks(this).filter { it.id != t.id })
        render()
    }

    private fun play(t: Track) {
        stop()
        player = MediaPlayer().apply { setDataSource(t.path); prepare(); start() }
        render()
    }

    private fun stop() {
        player?.release(); player = null
    }
}
