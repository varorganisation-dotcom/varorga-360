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
        setContentView(scroll)
    }
}
