@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package fr.varorganisation.booth360

import android.graphics.ColorMatrix
import androidx.media3.effect.RgbMatrix

/**
 * Galerie de filtres couleur. Chaque filtre est une matrice de couleurs Android (4 x 5),
 * utilisée à la fois pour les vignettes de la galerie et pour le montage (Media3).
 */
object Filters {
    data class Filter(val id: String, val name: String, val matrix: ColorMatrix?)

    private fun sat(s: Float) = ColorMatrix().apply { setSaturation(s) }

    private fun contrast(c: Float, m: ColorMatrix = ColorMatrix()): ColorMatrix {
        val t = (1f - c) * 128f
        return ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f))
            .apply { preConcat(m) }
    }

    private fun tint(r: Float, g: Float, b: Float, m: ColorMatrix = ColorMatrix()) =
        ColorMatrix(floatArrayOf(r, 0f, 0f, 0f, 0f, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f)).apply { preConcat(m) }

    private fun offset(o: Float, m: ColorMatrix = ColorMatrix()) =
        ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, o, 0f, 1f, 0f, 0f, o, 0f, 0f, 1f, 0f, o, 0f, 0f, 0f, 1f, 0f)).apply { preConcat(m) }

    private val sepia = ColorMatrix(floatArrayOf(
        .393f, .769f, .189f, 0f, 0f,
        .349f, .686f, .168f, 0f, 0f,
        .272f, .534f, .131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f))

    val all = listOf(
        Filter("aucun", "Naturel", null),
        Filter("nb", "Noir et blanc", sat(0f)),
        Filter("nbcontraste", "Noir et blanc contrasté", contrast(1.4f, sat(0f))),
        Filter("sepia", "Sépia", sepia),
        Filter("vintage", "Vintage", contrast(0.85f, tint(1.08f, 1.0f, 0.85f, sat(0.6f)))),
        Filter("vif", "Couleurs vives", contrast(1.15f, sat(1.6f))),
        Filter("cine", "Cinéma", contrast(1.25f, tint(0.95f, 1.0f, 1.08f, sat(0.8f)))),
        Filter("chaud", "Chaud (coucher de soleil)", tint(1.15f, 1.02f, 0.85f)),
        Filter("froid", "Froid (hiver)", tint(0.88f, 1.0f, 1.18f)),
        Filter("pastel", "Pastel", offset(25f, contrast(0.85f, sat(0.7f)))),
        Filter("doré", "Doré (gala)", contrast(1.1f, tint(1.18f, 1.05f, 0.75f, sat(0.9f)))),
        Filter("rose", "Rose (mariage)", tint(1.1f, 0.95f, 1.05f, offset(8f))),
    )

    fun byId(id: String) = all.firstOrNull { it.id == id } ?: all.first()

    /** Conversion vers Media3 : matrice 4 x 4 par colonnes, décalages en 0..1. */
    fun media3(id: String): RgbMatrix? {
        val cm = byId(id).matrix?.array ?: return null
        val m = FloatArray(16)
        for (row in 0..2) {
            for (col in 0..2) m[col * 4 + row] = cm[row * 5 + col]
            m[12 + row] = cm[row * 5 + 4] / 255f
        }
        m[15] = 1f
        return object : RgbMatrix {
            override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean) = m
        }
    }
}
