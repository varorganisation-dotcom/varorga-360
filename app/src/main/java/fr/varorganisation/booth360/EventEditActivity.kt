package fr.varorganisation.booth360

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/** Création / modification d'un événement. */
class EventEditActivity : AppCompatActivity() {

    private lateinit var ev: EventConfig
    private var pendingField: String? = null
    private val fileLabels = mutableMapOf<String, TextView>()

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val field = pendingField ?: return@registerForActivityResult
        if (uri != null) {
            val dest = File(Store.eventDir(this, ev.id), "$field.png")
            contentResolver.openInputStream(uri)?.use { input -> dest.outputStream().use { input.copyTo(it) } }
            when (field) {
                "overlay" -> ev.overlayPath = dest.absolutePath
                "intro" -> ev.introPath = dest.absolutePath
                "outro" -> ev.outroPath = dest.absolutePath
            }
            refreshFileLabels()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ev = Store.event(this, intent.getStringExtra("id")) ?: EventConfig()
        title = if (intent.hasExtra("id")) "Modifier l'événement" else "Nouvel événement"

        val (scroll, col) = Ui.column(this)

        col.addView(Ui.label(this, "Nom de l'événement"))
        val name = EditText(this).apply { setText(ev.name) }
        col.addView(name)

        col.addView(Ui.label(this, "Date (AAAA-MM-JJ)"))
        val date = EditText(this).apply { setText(ev.date); inputType = InputType.TYPE_CLASS_DATETIME }
        col.addView(date)

        // Durée de tournage
        val durLabel = Ui.label(this, "")
        col.addView(durLabel)
        val dur = SeekBar(this).apply {
            max = 10; progress = ev.durationSec - 5
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { durLabel.text = "Durée de tournage : ${p + 5} s" }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        durLabel.text = "Durée de tournage : ${ev.durationSec} s"
        col.addView(dur)

        // Compte à rebours
        val cdLabel = Ui.label(this, "Compte à rebours : ${ev.countdownSec} s")
        col.addView(cdLabel)
        val cd = SeekBar(this).apply {
            max = 10; progress = ev.countdownSec
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { cdLabel.text = "Compte à rebours : $p s" }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        col.addView(cd)

        // Profil de vitesse
        col.addView(Ui.label(this, "Effet de vitesse"))
        val profiles = RadioGroup(this)
        val profileIds = mutableMapOf<Int, String>()
        SpeedProfiles.labels.forEach { (key, label) ->
            val rb = RadioButton(this).apply { text = label; id = android.view.View.generateViewId() }
            profiles.addView(rb); profileIds[rb.id] = key
            if (key == ev.profile) rb.isChecked = true
        }
        col.addView(profiles)

        // Cadence
        col.addView(Ui.label(this, "Cadence demandée (repli automatique si le téléphone refuse)"))
        val fpsGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val fpsIds = mutableMapOf<Int, Int>()
        listOf(240, 120, 60, 30).forEach { f ->
            val rb = RadioButton(this).apply { text = "$f"; id = android.view.View.generateViewId() }
            fpsGroup.addView(rb); fpsIds[rb.id] = f
            if (f == ev.fps) rb.isChecked = true
        }
        col.addView(fpsGroup)

        val front = Switch(this).apply { text = "Caméra avant (selfie)"; isChecked = ev.frontCamera }
        col.addView(front)

        // Fichiers
        col.addView(Ui.label(this, "Images : format vertical 1080 x 1920 conseillé"))
        fileRow(col, "overlay", "Cadre / logo par-dessus la vidéo (PNG transparent)", "image/*")
        fileRow(col, "intro", "Image de début", "image/*")
        fileRow(col, "outro", "Image de fin", "image/*")
        refreshFileLabels()

        // Musique : un morceau de la réserve, choix sur la borne, ou aucune
        col.addView(Ui.label(this, "Musique de la vidéo"))
        val musicGroup = RadioGroup(this)
        val musicIds = mutableMapOf<Int, String>()
        val options = mutableListOf(
            MusicChoice.ON_BOOTH to "Choisie sur la borne à chaque vidéo",
            MusicChoice.NONE to "Pas de musique",
        )
        Store.tracks(this).forEach { options += it.id to "♪ ${it.name}" }
        options.forEach { (key, label) ->
            val rb = RadioButton(this).apply { text = label; id = android.view.View.generateViewId() }
            musicGroup.addView(rb); musicIds[rb.id] = key
            if (key == ev.music) rb.isChecked = true
        }
        if (musicGroup.checkedRadioButtonId == -1) (musicGroup.getChildAt(0) as RadioButton).isChecked = true
        col.addView(musicGroup)
        col.addView(Ui.label(this, "Les musiques s'ajoutent dans « Musiques en réserve » (10 max) depuis l'accueil.", 13f))

        col.addView(Ui.spacer(this))
        col.addView(Ui.button(this, "Enregistrer", primary = true) {
            ev.name = name.text.toString().trim().ifBlank { "Événement" }
            ev.date = date.text.toString().trim()
            ev.durationSec = dur.progress + 5
            ev.countdownSec = cd.progress
            ev.profile = profileIds[profiles.checkedRadioButtonId] ?: SpeedProfiles.CLASSIQUE
            ev.fps = fpsIds[fpsGroup.checkedRadioButtonId] ?: 120
            ev.frontCamera = front.isChecked
            ev.music = musicIds[musicGroup.checkedRadioButtonId] ?: MusicChoice.ON_BOOTH
            Store.saveEvent(this, ev)
            Store.setActiveEvent(this, ev.id)
            Toast.makeText(this, "Événement enregistré", Toast.LENGTH_SHORT).show()
            finish()
        })
        if (intent.hasExtra("id")) {
            col.addView(Ui.button(this, "Supprimer l'événement (les vidéos restent)") {
                AlertDialog.Builder(this).setMessage("Supprimer « ${ev.name} » ?")
                    .setPositiveButton("Supprimer") { _, _ -> Store.deleteEvent(this, ev.id); finish() }
                    .setNegativeButton("Annuler", null).show()
            })
        }
        setContentView(scroll)
    }

    private fun fileRow(col: android.widget.LinearLayout, field: String, label: String, mime: String) {
        val status = Ui.label(this, "", 13f)
        fileLabels[field] = status
        col.addView(Ui.button(this, label) { pendingField = field; picker.launch(mime) })
        col.addView(status)
        status.setOnLongClickListener {
            when (field) {
                "overlay" -> ev.overlayPath = null
                "intro" -> ev.introPath = null
                "outro" -> ev.outroPath = null
            }
            refreshFileLabels(); true
        }
    }

    private fun refreshFileLabels() {
        fun t(p: String?) = if (p != null) "   ✔ choisi (appui long ici pour retirer)" else "   aucun"
        fileLabels["overlay"]?.text = t(ev.overlayPath)
        fileLabels["intro"]?.text = t(ev.introPath)
        fileLabels["outro"]?.text = t(ev.outroPath)
    }
}
