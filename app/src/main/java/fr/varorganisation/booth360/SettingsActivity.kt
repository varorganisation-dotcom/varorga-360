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

        col.addView(Ui.spacer(this))
        col.addView(Ui.button(this, "Enregistrer", primary = true) {
            Store.saveSettings(this, api.text.toString(), secret.text.toString(), gallery.text.toString(), wifi.isChecked)
            Uploader.schedule(this)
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
        setContentView(scroll)
    }
}
