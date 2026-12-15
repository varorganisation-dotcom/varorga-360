@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package fr.varorganisation.booth360

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.media3.effect.BitmapOverlay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Effets animés posés sur la vidéo (paillettes, cœurs, smileys…).
 * Même calcul que docs/js/effets.js (aperçu du PC) : chaque particule est une fonction du temps,
 * dessinée dans un repère 1080 x 1920.
 */
object Particles {

    data class Effet(
        val id: String, val nom: String, val mvt: String = "", val forme: String = "",
        val n: Int = 0, val taille: Float = 0f, val couleurs: List<Int> = listOf(Color.WHITE),
        val emojis: List<String> = emptyList(), val v: Float = 0f,
    )

    private fun c(vararg hex: String) = hex.map { Color.parseColor(it) }
    private val OR = c("#FFD86B", "#F5C542", "#FFF1B8", "#E8B13A")
    private val ARGENT = c("#FFFFFF", "#E6EEF5", "#C9D6E2", "#F4F8FB")
    private val MULTI = c("#F2D43A", "#8CCB3E", "#2C9C9E", "#2E7BBF", "#E94F64", "#F08A24", "#B45CD6")
    private val ROSE = c("#E94F64", "#FF7A90", "#FF4D6D", "#FFB3C1", "#D7263D")

    val LISTE = listOf(
        Effet("aucun", "Aucun"),
        Effet("paillettes_or", "✨ Paillettes or", "scintille", "eclat", 70, 26f, OR, v = 0.5f),
        Effet("paillettes_argent", "✨ Paillettes argent", "scintille", "eclat", 70, 26f, ARGENT, v = 0.5f),
        Effet("pluie_or", "Pluie d'or", "tombe", "confetti", 70, 22f, OR, v = 0.22f),
        Effet("confettis", "🎊 Confettis", "tombe", "confetti", 65, 26f, MULTI, v = 0.2f),
        Effet("coeurs", "❤️ Cœurs", "monte", "coeur", 26, 60f, ROSE, v = 0.16f),
        Effet("smileys", "😀 Smileys", "monte", "emoji", 18, 80f, emojis = listOf("😀", "😍", "🥳", "😂", "😎", "🤩", "😘"), v = 0.14f),
        Effet("etoiles", "⭐ Étoiles", "scintille", "etoile", 34, 46f, OR + Color.WHITE, v = 0.4f),
        Effet("neige", "❄️ Neige", "tombe", "flocon", 90, 18f, listOf(Color.WHITE), v = 0.09f),
        Effet("bulles", "🫧 Bulles", "monte", "bulle", 24, 70f, listOf(Color.WHITE), v = 0.12f),
        Effet("petales", "🌹 Pétales de rose", "tombe", "petale", 34, 40f, ROSE, v = 0.13f),
        Effet("ballons", "🎈 Ballons", "monte", "emoji", 12, 110f, emojis = listOf("🎈"), v = 0.11f),
        Effet("musique", "🎵 Notes de musique", "monte", "emoji", 16, 76f, emojis = listOf("🎵", "🎶"), v = 0.15f),
        Effet("noel", "🎄 Noël", "tombe", "emoji", 18, 70f, emojis = listOf("❄️", "⭐", "🎄", "🎁", "❄️"), v = 0.1f),
        Effet("feux", "🎆 Feux d'artifice", "explose", "eclat", 5, 14f, MULTI + OR, v = 0.45f),
        Effet("lumieres", "Lumières de soirée", "flotte", "bokeh", 18, 150f, c("#F2D43A", "#2C9C9E", "#E94F64", "#8CCB3E", "#2E7BBF"), v = 0.05f),
    )

    fun find(id: String?): Effet? = LISTE.firstOrNull { it.id == id && it.mvt.isNotEmpty() }

    private const val W = 1080f
    private const val H = 1920f
    private fun hasard(i: Int, k: Int): Float { val x = sin(i * 127.1 + k * 311.7) * 43758.5453; return (x - floor(x)).toFloat() }
    private fun frac(x: Float) = x - floor(x)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private fun eclat(cv: Canvas, x: Float, y: Float, s: Float, col: Int, a: Float) {
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = col; paint.alpha = (a * 255).toInt().coerceIn(0, 255)
        path.reset()
        path.moveTo(x, y - s); path.quadTo(x, y, x + s, y); path.quadTo(x, y, x, y + s)
        path.quadTo(x, y, x - s, y); path.quadTo(x, y, x, y - s)
        cv.drawPath(path, paint)
        paint.alpha = (a * 0.35f * 255).toInt().coerceIn(0, 255)
        cv.drawCircle(x, y, s * 0.45f, paint)
    }

    private fun etoile(cv: Canvas, x: Float, y: Float, s: Float, col: Int, a: Float, rot: Float) {
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = col; paint.alpha = (a * 255).toInt().coerceIn(0, 255)
        path.reset()
        for (k in 0 until 10) {
            val r = if (k % 2 == 1) s * 0.45f else s
            val an = rot + k * PI.toFloat() / 5 - PI.toFloat() / 2
            if (k == 0) path.moveTo(x + r * cos(an), y + r * sin(an)) else path.lineTo(x + r * cos(an), y + r * sin(an))
        }
        path.close(); cv.drawPath(path, paint)
    }

    private fun coeur(cv: Canvas, x: Float, y: Float, s: Float, col: Int, a: Float, rot: Float) {
        cv.save(); cv.translate(x, y); cv.rotate(rot * 180f / PI.toFloat())
        paint.style = Paint.Style.FILL; paint.shader = null; paint.color = col; paint.alpha = (a * 255).toInt().coerceIn(0, 255)
        path.reset(); path.moveTo(0f, s * 0.35f)
        path.cubicTo(-s * 0.9f, -s * 0.25f, -s * 0.45f, -s * 0.95f, 0f, -s * 0.45f)
        path.cubicTo(s * 0.45f, -s * 0.95f, s * 0.9f, -s * 0.25f, 0f, s * 0.35f)
        cv.drawPath(path, paint); cv.restore()
    }

    /** Dessine l'effet au temps t (secondes) sur un canvas déjà mis à l'échelle 1080 x 1920. */
    @Synchronized
    fun draw(cv: Canvas, e: Effet, t: Float) {
        for (i in 0 until e.n) {
            fun r(k: Int) = hasard(i + 1, k)
            val taille = e.taille * (0.6f + r(7) * 0.8f)
            val couleur = e.couleurs[(r(9) * e.couleurs.size).toInt().coerceIn(0, e.couleurs.size - 1)]
            var x = r(3) * W; var y = r(4) * H; var a = 1f
            val p = frac(t * e.v * (0.7f + r(1) * 0.6f) + r(2))
            when (e.mvt) {
                "tombe" -> { y = -80 + p * (H + 160); x += sin(t * (0.6f + r(5)) + r(6) * 6.28f) * 40 }
                "monte" -> { y = H + 100 - p * (H + 200); x += sin(t * (0.8f + r(5)) + r(6) * 6.28f) * 50; a = min(1f, min(p * 5, (1 - p) * 5)) }
                "scintille" -> { y += p * 120; a = sin(PI.toFloat() * frac(t * (0.6f + r(5)) + r(6))).pow(2) }
                "flotte" -> { x += sin(t * 0.3f + r(5) * 6.28f) * 120; y += cos(t * 0.25f + r(6) * 6.28f) * 120; a = 0.18f + 0.12f * sin(t + r(8) * 6.28f) }
            }
            val rot = t * (r(8) - 0.5f) * 4
            if (e.mvt == "explose") {
                val cycle = floor(t * e.v + r(2)).toInt()
                val cx = 140 + hasard(i + cycle * 13, 21) * (W - 280)
                val cy = 220 + hasard(i + cycle * 13, 22) * (H * 0.5f)
                val c2 = e.couleurs[(hasard(i + cycle * 13, 23) * e.couleurs.size).toInt().coerceIn(0, e.couleurs.size - 1)]
                for (k in 0 until 26) {
                    val an = k / 26f * 6.2832f; val d = p * (260 + hasard(k, i) * 80)
                    eclat(cv, cx + cos(an) * d, cy + sin(an) * d + p * p * 140, e.taille * (1 - p * 0.5f), c2, max(0f, 1 - p * 1.1f))
                }
                continue
            }
            when (e.forme) {
                "eclat" -> eclat(cv, x, y, taille, couleur, a)
                "etoile" -> etoile(cv, x, y, taille, couleur, a, rot * 0.3f)
                "coeur" -> coeur(cv, x, y, taille, couleur, a * 0.9f, sin(t + i) * 0.3f)
                "confetti" -> {
                    cv.save(); cv.translate(x, y); cv.rotate(rot * 180f / PI.toFloat()); cv.scale(1f, cos(t * 3 + i).let { if (abs(it) < 0.05f) 0.05f else it })
                    paint.style = Paint.Style.FILL; paint.shader = null; paint.color = couleur; paint.alpha = (a * 255).toInt().coerceIn(0, 255)
                    cv.drawRect(-taille / 2, -taille / 4, taille / 2, taille / 4, paint); cv.restore()
                }
                "flocon" -> { paint.style = Paint.Style.FILL; paint.shader = null; paint.color = couleur; paint.alpha = 217; cv.drawCircle(x, y, taille / 2, paint) }
                "bulle" -> {
                    paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f; paint.color = Color.WHITE
                    paint.alpha = (a * 0.8f * 217).toInt().coerceIn(0, 255); cv.drawCircle(x, y, taille / 2, paint)
                    paint.style = Paint.Style.FILL; paint.alpha = (a * 0.8f * 140).toInt().coerceIn(0, 255)
                    cv.drawCircle(x - taille * 0.17f, y - taille * 0.17f, taille * 0.09f, paint)
                }
                "petale" -> {
                    cv.save(); cv.translate(x, y); cv.rotate(rot * 180f / PI.toFloat())
                    paint.style = Paint.Style.FILL; paint.shader = null; paint.color = couleur; paint.alpha = 230
                    val ry = taille / 4 * abs(cos(t * 2 + i)) + 4
                    cv.drawOval(RectF(-taille / 2, -ry, taille / 2, ry), paint); cv.restore()
                }
                "bokeh" -> {
                    paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.alpha = (a * 255).toInt().coerceIn(0, 255)
                    paint.shader = RadialGradient(x, y, taille, couleur, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, taille, paint); paint.shader = null
                }
                "emoji" -> {
                    paint.style = Paint.Style.FILL; paint.shader = null; paint.color = Color.BLACK
                    paint.alpha = (a * 255).toInt().coerceIn(0, 255); paint.textSize = taille; paint.textAlign = Paint.Align.CENTER
                    cv.save(); cv.translate(x, y); cv.rotate(sin(t * 1.3f + i) * 0.25f * 180f / PI.toFloat())
                    val em = e.emojis[(r(9) * e.emojis.size).toInt().coerceIn(0, e.emojis.size - 1)]
                    cv.drawText(em, 0f, taille * 0.35f, paint); cv.restore()
                }
            }
        }
        paint.alpha = 255
    }

    /** Incrustation Media3 redessinée à chaque image de la vidéo. */
    class Overlay(private val effet: Effet, private val w: Int, private val h: Int) : BitmapOverlay() {
        private val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val cv = Canvas(bmp)
        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            bmp.eraseColor(Color.TRANSPARENT)
            cv.save(); cv.scale(w / W, h / H)
            draw(cv, effet, presentationTimeUs / 1_000_000f)
            cv.restore()
            return bmp
        }
    }
}
