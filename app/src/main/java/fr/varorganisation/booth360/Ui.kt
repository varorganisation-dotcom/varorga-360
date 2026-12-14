package fr.varorganisation.booth360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Petites aides pour construire les écrans en code (sans fichiers XML). */
object Ui {
    // Couleurs Var Organisation (tirées du logo)
    const val BLEU = 0xFF2E7BBF.toInt()
    const val BLEU_TEXTE = 0xFF5A9EB9.toInt()
    const val TURQUOISE = 0xFF2C9C9E.toInt()
    const val VERT = 0xFF8CCB3E.toInt()
    const val JAUNE = 0xFFF2D43A.toInt()

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** Dégradé du logo : jaune → vert → turquoise → bleu. */
    fun brandBackground(ctx: Context, radiusDp: Int) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(JAUNE, VERT, TURQUOISE, BLEU)
    ).apply { cornerRadius = dp(ctx, radiusDp).toFloat() }

    /** Logo complet Var Organisation en en-tête. */
    fun logo(ctx: Context) = android.widget.ImageView(ctx).apply {
        setImageResource(R.drawable.logo_complet)
        adjustViewBounds = true
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(ctx, 8) }
    }

    fun column(ctx: Context): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(ctx, 16)
            setPadding(p, p, p, p)
        }
        val scroll = ScrollView(ctx).apply { addView(col) }
        return scroll to col
    }

    /**
     * Affiche l'écran : en-tête maison (titre + retour) et marges pour la barre d'état,
     * la barre de navigation et le clavier (Android 15+ dessine l'appli bord à bord).
     */
    fun show(act: android.app.Activity, scroll: ScrollView, back: Boolean = true) {
        val col = scroll.getChildAt(0) as LinearLayout
        val t = act.title?.toString().orEmpty()
        if (back && t.isNotBlank()) {
            val head = TextView(act).apply {
                text = "‹  $t"
                textSize = 20f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                val p = dp(act, 14); setPadding(p, p, p, p)
                background = GradientDrawable().apply { setColor(BLEU); cornerRadius = dp(act, 10).toFloat() }
                setOnClickListener { act.finish() }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(act, 8) }
            }
            col.addView(head, 0)
        }
        scroll.clipToPadding = false
        scroll.isFillViewport = true
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                    androidx.core.view.WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        act.setContentView(scroll)
    }

    fun title(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 22f
        setTextColor(BLEU_TEXTE)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
    }

    fun label(ctx: Context, text: String, size: Float = 15f) = TextView(ctx).apply {
        this.text = text
        textSize = size
        setPadding(0, dp(ctx, 10), 0, dp(ctx, 4))
    }

    fun button(ctx: Context, text: String, primary: Boolean = false, onClick: () -> Unit) = Button(ctx).apply {
        this.text = text
        isAllCaps = false
        textSize = if (primary) 20f else 16f
        if (primary) {
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, 0x66000000)
            background = brandBackground(ctx, 12)
            minHeight = dp(ctx, 72)
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(ctx, 8) }
    }

    fun spacer(ctx: Context, h: Int = 16) = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(ctx, h))
    }

    fun center(v: TextView) = v.apply { gravity = Gravity.CENTER }

    /** QR code noir sur blanc. */
    fun qr(text: String, size: Int = 600): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }
}
