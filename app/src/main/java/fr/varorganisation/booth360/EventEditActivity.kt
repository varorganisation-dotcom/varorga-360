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
    private var durationListener: ((Int) -> Unit)? = null

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val field = pendingField ?: return@registerForActivityResult
        if (uri != null) {
            val dest = File(Store.eventDir(this, ev.id), "$field.png")
            contentResolver.openInputStream(uri)?.use { input -> dest.outputStream().use { input.copyTo(it) } }
            when (field) {
                "overlay" -> { ev.overlayPath = dest.absolutePath; ev.overlayId = null }
                "intro" -> { ev.introPath = dest.absolutePath; ev.introId = null }
                "outro" -> { ev.outroPath = dest.absolutePath; ev.outroId = null }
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
                override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) {
                    durLabel.text = "Durée de tournage : ${p + 5} s"
                    durationListener?.invoke(p + 5)
                }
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

        // Minutage des effets de vitesse
        col.addView(Ui.title(this, "Effets de vitesse"))
        col.addView(Ui.label(this, "Découpe le tournage en moments : normal, ralenti, accéléré… dans l'ordre que tu veux. Modèles rapides :", 13f))
        val timelineEditor = TimelineEditor(this, ev.blocks().map { Timeline.Block(it.type, it.sec) }) { ev.fps }
        val presets = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        listOf(SpeedProfiles.CLASSIQUE to "Classique", SpeedProfiles.DYNAMIQUE to "Dynamique",
            SpeedProfiles.RALENTI to "Tout ralenti", SpeedProfiles.NORMAL to "Normal").forEach { (k, n) ->
            presets.addView(android.widget.Button(this).apply {
                text = n; isAllCaps = false; textSize = 12f
                setOnClickListener { ev.profile = k; timelineEditor.set(Timeline.preset(k, dur.progress + 5)) }
            }, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        col.addView(presets)
        col.addView(timelineEditor.view)
        durationListener = { d -> timelineEditor.fitTo(d) }

        val boomerang = Switch(this).apply { text = "Boomerang : la fin de la vidéo se rembobine (2,5 s)"; isChecked = ev.boomerang }
        col.addView(boomerang)
        val guestChoice = Switch(this).apply { text = "L'invité choisit son effet avant de tourner"; isChecked = ev.guestChoice }
        col.addView(guestChoice)

        // Filtres
        col.addView(Ui.title(this, "Filtre couleur"))
        val filterGallery = FilterGallery(this, ev.filter)
        col.addView(filterGallery.view)

        // Texte incrusté
        col.addView(Ui.title(this, "Texte sur la vidéo"))
        col.addView(Ui.label(this, "Ex. « Julie & Marc », « Gala Rotary 2026 », #soiréeVarOrga (laisser vide = pas de texte)", 13f))
        val textField = EditText(this).apply { setText(ev.text) }
        col.addView(textField)
        val textDate = Switch(this).apply { text = "Ajouter la date de l'événement"; isChecked = ev.textDate }
        col.addView(textDate)
        val textTop = Switch(this).apply { text = "Texte en haut (sinon en bas)"; isChecked = ev.textTop }
        col.addView(textTop)

        col.addView(Ui.title(this, "Borne"))
        val attract = Switch(this).apply { text = "Écran d'attente animé après 30 s sans activité"; isChecked = ev.attract }
        col.addView(attract)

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
            ev.timeline = Timeline.format(timelineEditor.blocks)
            ev.boomerang = boomerang.isChecked
            ev.guestChoice = guestChoice.isChecked
            ev.filter = filterGallery.selected
            ev.text = textField.text.toString().trim()
            ev.textDate = textDate.isChecked
            ev.textTop = textTop.isChecked
            ev.attract = attract.isChecked
            ev.fps = fpsIds[fpsGroup.checkedRadioButtonId] ?: 120
            ev.frontCamera = front.isChecked
            ev.music = musicIds[musicGroup.checkedRadioButtonId] ?: MusicChoice.ON_BOOTH
            Store.saveEvent(this, ev)
            Store.setActiveEvent(this, ev.id)
            Sync.start(this)
            Toast.makeText(this, "Événement enregistré", Toast.LENGTH_SHORT).show()
            finish()
        })
        if (intent.hasExtra("id")) {
            col.addView(Ui.button(this, "Supprimer l'événement (les vidéos restent)") {
                AlertDialog.Builder(this).setMessage("Supprimer « ${ev.name} » ?")
                    .setPositiveButton("Supprimer") { _, _ -> Store.deleteEvent(this, ev.id); Store.markDeleted(this, ev.id); Sync.start(this); finish() }
                    .setNegativeButton("Annuler", null).show()
            })
        }
        Ui.show(this, scroll)
    }

    private fun fileRow(col: android.widget.LinearLayout, field: String, label: String, mime: String) {
        val status = Ui.label(this, "", 13f)
        fileLabels[field] = status
        col.addView(Ui.button(this, label) { pendingField = field; picker.launch(mime) })
        col.addView(status)
        status.setOnLongClickListener {
            when (field) {
                "overlay" -> { ev.overlayPath = null; ev.overlayId = null }
                "intro" -> { ev.introPath = null; ev.introId = null }
                "outro" -> { ev.outroPath = null; ev.outroId = null }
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
