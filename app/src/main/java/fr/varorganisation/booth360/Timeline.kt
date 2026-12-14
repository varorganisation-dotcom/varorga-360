package fr.varorganisation.booth360

import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import java.util.Locale

/**
 * Minutage des effets de vitesse : une suite de blocs (type + secondes de tournage).
 * Les blocs sont mis à l'échelle sur la durée réelle du rush.
 * Format texte : "N:2.5,R:5,A:1.5,N:1"
 */
object Timeline {
    const val NORMAL = "N"
    const val RALENTI = "R"
    const val LEGER = "L"
    const val ACCELERE = "A"

    data class Block(var type: String, var sec: Float)

    val names = linkedMapOf(
        NORMAL to "Normal",
        RALENTI to "Ralenti",
        LEGER to "Ralenti léger",
        ACCELERE to "Accéléré",
    )

    /** Couleurs de la barre de minutage. */
    val colors = mapOf(
        NORMAL to Ui.TURQUOISE,
        RALENTI to Ui.BLEU,
        LEGER to 0xFF7FB2DE.toInt(),
        ACCELERE to Ui.JAUNE,
    )

    fun parse(s: String): List<Block> = s.split(",").mapNotNull { part ->
        val kv = part.trim().split(":")
        if (kv.size != 2) return@mapNotNull null
        val sec = kv[1].toFloatOrNull() ?: return@mapNotNull null
        if (kv[0] !in names || sec <= 0f) null else Block(kv[0], sec)
    }

    fun format(blocks: List<Block>) = blocks.filter { it.sec > 0f }
        .joinToString(",") { "${it.type}:${String.format(Locale.US, "%.1f", it.sec)}" }

    /** Minutage tiré d'un profil (Classique, Dynamique…). */
    fun preset(profile: String, durationSec: Int): List<Block> {
        val d = durationSec.toFloat()
        return when (profile) {
            SpeedProfiles.DYNAMIQUE -> listOf(Block(ACCELERE, d * .2f), Block(RALENTI, d * .3f), Block(ACCELERE, d * .2f), Block(RALENTI, d * .3f))
            SpeedProfiles.RALENTI -> listOf(Block(RALENTI, d))
            SpeedProfiles.NORMAL -> listOf(Block(NORMAL, d))
            else -> listOf(Block(NORMAL, d * .25f), Block(RALENTI, d * .5f), Block(NORMAL, d * .25f))
        }
    }

    /** Vitesse d'un bloc : le ralenti dépend de la cadence réellement filmée. */
    fun speed(type: String, fps: Int): Float {
        val slow = when {
            fps >= 240 -> 0.2f
            fps >= 120 -> 0.3f
            fps >= 60 -> 0.5f
            else -> 0.6f
        }
        return when (type) {
            RALENTI -> slow
            LEGER -> maxOf(slow, 0.6f)
            ACCELERE -> 2.0f
            else -> 1.0f
        }
    }

    /** Durée finale estimée (secondes) pour un tournage de cette cadence. */
    fun outputSec(blocks: List<Block>, fps: Int) = blocks.sumOf { (it.sec / speed(it.type, fps)).toDouble() }.toFloat()

    fun provider(blocks: List<Block>, fps: Int, clipDurationUs: Long): SpeedProvider {
        val total = blocks.sumOf { it.sec.toDouble() }.takeIf { it > 0 } ?: 1.0
        var acc = 0.0
        val segs = blocks.map { b ->
            val start = (acc / total * clipDurationUs).toLong()
            acc += b.sec
            start to speed(b.type, fps)
        }.ifEmpty { listOf(0L to 1f) }
        return object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float =
                segs.lastOrNull { it.first <= timeUs }?.second ?: segs.first().second

            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                segs.firstOrNull { it.first > timeUs }?.first ?: C.TIME_UNSET
        }
    }
}
