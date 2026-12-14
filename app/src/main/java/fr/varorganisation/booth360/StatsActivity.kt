package fr.varorganisation.booth360

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Statistiques de fin de soirée : vidéos, envois, vues et téléchargements sur la borne, vidéos par heure. */
class StatsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ev = Store.event(this, intent.getStringExtra("id")) ?: run { finish(); return }
        title = "Statistiques"
        val (scroll, col) = Ui.column(this)

        val vids = Store.videos(this).filter { it.eventId == ev.id }.sortedBy { it.createdAt }
        val hour = SimpleDateFormat("HH'h'", Locale.FRANCE)
        val time = SimpleDateFormat("HH:mm", Locale.FRANCE)
        val perHour = vids.groupBy { hour.format(Date(it.createdAt)) }
        val sizeMb = vids.sumOf { File(it.path).takeIf { f -> f.exists() }?.length() ?: 0L } / 1_000_000

        val report = buildString {
            appendLine("${ev.name} (${ev.date})")
            appendLine()
            appendLine("Vidéos tournées : ${vids.size}")
            appendLine("Envoyées sur le Drive : ${vids.count { it.uploaded }}")
            appendLine("Vues sur le wifi de la borne : ${Store.stat(this@StatsActivity, ev.id, "vues")}")
            appendLine("Téléchargements sur la borne : ${Store.stat(this@StatsActivity, ev.id, "telechargements")}")
            if (vids.isNotEmpty()) {
                appendLine("Première vidéo : ${time.format(Date(vids.first().createdAt))}")
                appendLine("Dernière vidéo : ${time.format(Date(vids.last().createdAt))}")
                val best = perHour.maxByOrNull { it.value.size }
                if (best != null) appendLine("Heure la plus active : ${best.key} (${best.value.size} vidéos)")
            }
            appendLine("Place utilisée : $sizeMb Mo")
            if (perHour.isNotEmpty()) {
                appendLine()
                appendLine("Vidéos par heure :")
                val max = perHour.values.maxOf { it.size }
                perHour.forEach { (h, l) -> appendLine("$h  ${"█".repeat(maxOf(1, l.size * 20 / max))}  ${l.size}") }
            }
            appendLine()
            appendLine("Var Organisation · VarOrga 360")
        }

        col.addView(Ui.title(this, ev.name))
        col.addView(Ui.label(this, report).apply { typeface = android.graphics.Typeface.MONOSPACE; textSize = 14f })
        col.addView(Ui.button(this, "Envoyer ce bilan (mail, WhatsApp…)", primary = true) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Bilan photobooth 360 : ${ev.name}")
                putExtra(Intent.EXTRA_TEXT, report)
            }, "Envoyer le bilan"))
        })
        Ui.show(this, scroll)
    }
}
