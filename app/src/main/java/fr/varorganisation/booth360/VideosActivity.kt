package fr.varorganisation.booth360

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Liste des vidéos du téléphone, avec leur état d'envoi. */
class VideosActivity : AppCompatActivity() {

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        title = "Vidéos"
        val (scroll, col) = Ui.column(this)
        val vids = Store.videos(this)
        val pending = vids.count { !it.uploaded }

        col.addView(Ui.button(this, "Envoyer maintenant ($pending en attente)", primary = true) {
            Uploader.schedule(this, now = true)
            Toast.makeText(this, "Envoi lancé dès que le réseau est disponible", Toast.LENGTH_LONG).show()
        })
        col.addView(Ui.button(this, "Actualiser") { render() })

        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE)
        vids.groupBy { "${it.eventDate}  ${it.eventName}" }.forEach { (event, list) ->
            col.addView(Ui.title(this, "$event (${list.size})"))
            list.forEach { v ->
                val state = when {
                    v.uploaded -> "✔ sur le Drive"
                    v.lastError != null -> "⏳ en attente (${v.lastError})"
                    else -> "⏳ en attente d'envoi"
                }
                col.addView(Ui.button(this, "${fmt.format(Date(v.createdAt))}  ·  ${v.id}\n$state") {
                    showVideo(v)
                })
            }
        }
        Ui.show(this, scroll)
    }

    private fun showVideo(v: VideoRecord) {
        val link = Store.guestLink(this, v.eventId, v.id)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ImageView(this@VideosActivity).apply { setImageBitmap(Ui.qr(link)) })
            addView(Ui.center(Ui.label(this@VideosActivity, link, 12f)))
        }
        AlertDialog.Builder(this).setTitle("Vidéo ${v.id}").setView(box)
            .setPositiveButton("Lire") { _, _ ->
                val f = File(v.path)
                if (!f.exists()) { Toast.makeText(this, "Fichier introuvable", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
            .setNegativeButton("Fermer", null).show()
    }
}
