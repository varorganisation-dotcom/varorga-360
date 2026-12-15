package fr.varorganisation.booth360

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** Accueil : choix de l'événement actif, lancement de la borne, vidéos, réglages. */
class MainActivity : AppCompatActivity() {

    override fun onResume() {
        super.onResume()
        // Fin de n'importe quelle synchronisation : message et accueil mis à jour
        Sync.listener = { ok, msg ->
            if (!isFinishing) {
                android.widget.Toast.makeText(this, (if (ok) "✔ " else "✖ ") + msg, android.widget.Toast.LENGTH_LONG).show()
                render()
            }
        }
        // Synchronisation automatique avec le back-office (au plus toutes les 2 minutes)
        if (System.currentTimeMillis() - Store.lastSync(this) > 120_000) Sync.start(this)
        render()
        Uploader.schedule(this)
    }

    override fun onPause() {
        super.onPause()
        Sync.listener = null
    }

    private fun render() {
        val (scroll, col) = Ui.column(this)
        val events = Store.events(this)
        var active = Store.event(this, Store.activeEventId(this))
        if (active == null && events.isNotEmpty()) {
            active = events.first(); Store.setActiveEvent(this, active.id)
        }

        col.addView(Ui.logo(this))
        col.addView(Ui.center(Ui.title(this, "VarOrga 360")))

        if (active == null) {
            col.addView(Ui.label(this, "Aucun événement. Crée le premier pour commencer."))
        } else {
            col.addView(Ui.label(this, "Événement actif", 13f))
            col.addView(Ui.title(this, "${active.name}  (${active.date})"))
            col.addView(Ui.label(this,
                "Tournage ${active.durationSec} s · ${active.blocks().joinToString(" › ") { Timeline.names[it.type]!! }} · ${active.fps} i/s demandés" +
                    (if (active.boomerang) " · boomerang" else "") + " · filtre ${Filters.byId(active.filter).name}",
                13f))
            col.addView(Ui.button(this, "▶  LANCER LA BORNE", primary = true) {
                startActivity(Intent(this, BoothActivity::class.java))
            })
            col.addView(Ui.button(this, "Modifier cet événement") {
                startActivity(Intent(this, EventEditActivity::class.java).putExtra("id", active.id))
            })
            col.addView(Ui.button(this, "Dupliquer cet événement (modèle)") {
                val copy = Store.duplicateEvent(this, active)
                Store.setActiveEvent(this, copy.id)
                startActivity(Intent(this, EventEditActivity::class.java).putExtra("id", copy.id))
            })
            col.addView(Ui.button(this, "QR code de la galerie de l'événement") {
                showEventQr(active)
            })
            col.addView(Ui.button(this, "Statistiques de l'événement") {
                startActivity(Intent(this, StatsActivity::class.java).putExtra("id", active.id))
            })
        }

        col.addView(Ui.button(this, "Nouvel événement") {
            startActivity(Intent(this, EventEditActivity::class.java))
        })
        if (events.isNotEmpty()) {
            col.addView(Ui.button(this, "Mes événements (${events.size})") {
                val names = events.map { "${it.date}  ${it.name}" }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Événement actif")
                    .setItems(names) { _, i -> Store.setActiveEvent(this, events[i].id); render() }
                    .show()
            })
        }

        col.addView(Ui.button(this, if (Sync.isRunning) "⟳  Synchronisation en cours…" else "⟳  Synchroniser avec le PC") {
            if (Sync.isRunning) {
                android.widget.Toast.makeText(this, "Synchronisation déjà en cours : un message s'affichera à la fin.", android.widget.Toast.LENGTH_LONG).show()
            } else {
                android.widget.Toast.makeText(this, "Synchronisation…", android.widget.Toast.LENGTH_SHORT).show()
                Sync.start(this)
                render()
            }
        })
        if (Sync.isRunning) col.addView(Ui.label(this, "Téléchargement des réglages, écrans et musiques depuis le PC… (jusqu'à une minute)", 13f))
        Store.syncMessage(this).takeIf { it.isNotBlank() }?.let { col.addView(Ui.label(this, "Dernière synchronisation : $it", 13f)) }
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        col.addView(Ui.label(this, "Version de l'appli : $version", 12f))

        val vids = Store.videos(this)
        val pending = vids.count { !it.uploaded }
        col.addView(Ui.spacer(this))
        col.addView(Ui.button(this, "Vidéos (${vids.size}, dont $pending à envoyer)") {
            startActivity(Intent(this, VideosActivity::class.java))
        })
        col.addView(Ui.button(this, "Musiques en réserve (${Store.tracks(this).size} / ${Store.MAX_TRACKS})") {
            startActivity(Intent(this, MusicActivity::class.java))
        })
        col.addView(Ui.button(this, "Réglages (Drive, partage, verrouillage)") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        if (Store.apiSecret(this).isBlank()) {
            col.addView(Ui.label(this, "⚠ Tape le code secret du Drive dans Réglages pour activer l'envoi.", 13f))
        }
        Ui.show(this, scroll, back = false)
    }

    private fun showEventQr(ev: EventConfig) {
        val link = Store.eventLink(this, ev.id)
        val img = ImageView(this).apply { setImageBitmap(Ui.qr(link)) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(img)
            addView(Ui.center(Ui.label(this@MainActivity, link, 12f)))
        }
        AlertDialog.Builder(this).setTitle("Galerie : ${ev.name}").setView(box)
            .setPositiveButton("Fermer", null).show()
    }
}
