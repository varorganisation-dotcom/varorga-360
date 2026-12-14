package fr.varorganisation.booth360

import android.os.Bundle
import android.widget.EditText
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Réglages généraux : adresse de l'API Apps Script, code secret, adresse de la galerie. */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Réglages"
        val (scroll, col) = Ui.column(this)

        col.addView(Ui.label(this, "Adresse de l'API (Apps Script, se termine par /exec)"))
        val api = EditText(this).apply { setText(Store.apiUrl(this@SettingsActivity)) }
        col.addView(api)

        col.addView(Ui.label(this, "Code secret (le même que dans l'Apps Script)"))
        val secret = EditText(this).apply { setText(Store.apiSecret(this@SettingsActivity)) }
        col.addView(secret)

        col.addView(Ui.label(this, "Adresse de la galerie (mise dans les QR codes)"))
        val gallery = EditText(this).apply { setText(Store.galleryUrl(this@SettingsActivity)) }
        col.addView(gallery)

        val wifi = Switch(this).apply {
            text = "Envoyer uniquement en wifi (sinon wifi, 4G et 5G)"
            isChecked = Store.wifiOnly(this@SettingsActivity)
        }
        col.addView(wifi)

        col.addView(Ui.label(this, "Son pendant le tournage (entendu sur place)"))
        val liveValues = listOf("video", "spotify", "aucun")
        val liveNames = listOf(
            "La musique choisie pour la vidéo",
            "Spotify (ou autre lecteur) : lecture au début, pause à la fin",
            "Aucun son"
        )
        val live = android.widget.RadioGroup(this)
        liveNames.forEachIndexed { i, n ->
            live.addView(android.widget.RadioButton(this).apply {
                id = 1000 + i; text = n
                isChecked = Store.liveSound(this@SettingsActivity) == liveValues[i]
            })
        }
        col.addView(live)
        col.addView(Ui.label(this, "Pour Spotify : lance une fois ta playlist téléchargée puis mets-la en pause avant d'ouvrir la borne.", 12f))

        fun radios(values: List<String>, names: List<String>, current: String, base: Int): android.widget.RadioGroup {
            val g = android.widget.RadioGroup(this)
            names.forEachIndexed { i, n ->
                g.addView(android.widget.RadioButton(this).apply { id = base + i; text = n; isChecked = current == values[i] })
            }
            return g
        }

        // Qualité de la vidéo
        col.addView(Ui.title(this, "Qualité de la vidéo"))
        col.addView(Ui.label(this, "Poids maximum d'une vidéo : la qualité s'adapte à la durée. Tourne la même scène avec chaque réglage pour comparer.", 13f))
        val qValues = listOf("1mo", "2mo", "standard", "haute")
        val quality = radios(qValues, listOf(
            "1 Mo : très rapide à télécharger, image très compressée (540p)",
            "2 Mo : rapide, image correcte sur téléphone (540p à 720p)",
            "4 Mo : bien net (720p), conseillé",
            "Qualité maximale : environ 20 Mo, long à télécharger"), Store.quality(this), 4000)
        col.addView(quality)

        // Partage avec les invités
        col.addView(Ui.title(this, "Partage avec les invités"))
        val shareValues = listOf("auto", "local", "internet")
        val share = radios(shareValues, listOf(
            "Automatique : galerie internet si le réseau marche, sinon wifi de la borne",
            "Toujours le wifi de la borne (sans internet)",
            "Toujours la galerie internet"), Store.shareMode(this), 2000)
        col.addView(share)

        col.addView(Ui.label(this, "Wifi de la borne"))
        val wifiValues = listOf("auto", "partage", "lieu")
        val wifiMode = radios(wifiValues, listOf(
            "Le téléphone crée son wifi tout seul (recommandé sans réseau)",
            "Mon partage de connexion (je l'allume moi-même)",
            "Le wifi du lieu"), Store.wifiMode(this), 3000)
        col.addView(wifiMode)
        col.addView(Ui.label(this, "Nom et mot de passe du wifi (pour le QR « 1. Wifi », sauf mode automatique)", 13f))
        val wName = EditText(this).apply { hint = "Nom du wifi"; setText(Store.wifiName(this@SettingsActivity)) }
        val wPass = EditText(this).apply { hint = "Mot de passe"; setText(Store.wifiPass(this@SettingsActivity)) }
        col.addView(wName); col.addView(wPass)

        col.addView(Ui.title(this, "Verrouillage de la borne"))
        col.addView(Ui.label(this, "Code à 4 chiffres pour quitter la borne (vide = pas de verrouillage). " +
            "Active aussi « Épinglage d'application » dans les réglages Android › Sécurité pour bloquer les boutons du téléphone.", 13f))
        val lock = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Code"; setText(Store.lockCode(this@SettingsActivity))
        }
        col.addView(lock)

        col.addView(Ui.spacer(this))
        col.addView(Ui.button(this, "Enregistrer", primary = true) {
            Store.setQuality(this, qValues.getOrElse(quality.checkedRadioButtonId - 4000) { "standard" })
            Store.saveBoothSettings(this, lock.text.toString(),
                shareValues.getOrElse(share.checkedRadioButtonId - 2000) { "auto" },
                wifiValues.getOrElse(wifiMode.checkedRadioButtonId - 3000) { "auto" },
                wName.text.toString(), wPass.text.toString())
            Store.saveSettings(this, api.text.toString(), secret.text.toString(), gallery.text.toString(), wifi.isChecked)
            val sel = live.checkedRadioButtonId - 1000
            if (sel in liveValues.indices) Store.setLiveSound(this, liveValues[sel])
            Uploader.schedule(this, now = true)
            Toast.makeText(this, "Réglages enregistrés", Toast.LENGTH_SHORT).show()
            finish()
        })
        col.addView(Ui.spacer(this, 24))
        col.addView(Ui.title(this, "Dépannage"))
        if (Store.highSpeedBroken(this)) {
            col.addView(Ui.label(this, "Le ralenti haute vitesse est désactivé (le téléphone l'a refusé).", 13f))
            col.addView(Ui.button(this, "Réessayer le ralenti haute vitesse") {
                Store.setHighSpeedBroken(this, false)
                Toast.makeText(this, "Le ralenti sera réessayé au prochain lancement de la borne", Toast.LENGTH_LONG).show()
            })
        }
        col.addView(Ui.button(this, "Voir le journal des erreurs") {
            val text = android.widget.TextView(this).apply {
                text = Store.readLog(this@SettingsActivity)
                textSize = 11f
                setTextIsSelectable(true)
                val p = Ui.dp(this@SettingsActivity, 12); setPadding(p, p, p, p)
            }
            android.app.AlertDialog.Builder(this).setTitle("Journal")
                .setView(android.widget.ScrollView(this).apply { addView(text) })
                .setPositiveButton("Fermer", null)
                .setNeutralButton("Effacer") { _, _ -> Store.clearLog(this) }
                .show()
        })
        Ui.show(this, scroll)
    }
}
