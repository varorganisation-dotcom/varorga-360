package fr.varorganisation.booth360

import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider

/**
 * Profils de vitesse (rampes) appliqués au rush.
 * Chaque segment = (début en fraction de la durée du rush, vitesse).
 * Vitesse < 1 = ralenti, > 1 = accéléré. Avec un rush à 120 i/s, un ralenti à 0,25 reste fluide (30 i/s).
 */
object SpeedProfiles {
    const val CLASSIQUE = "classique"
    const val DYNAMIQUE = "dynamique"
    const val RALENTI = "ralenti"
    const val NORMAL = "normal"

    val labels = linkedMapOf(
        CLASSIQUE to "Classique : normal, ralenti, normal",
        DYNAMIQUE to "Dynamique : accéléré et ralentis alternés",
        RALENTI to "Ralenti sur toute la vidéo",
        NORMAL to "Vitesse normale",
    )

    private fun segments(profile: String, fps: Int): List<Pair<Double, Float>> {
        // Ralenti adapté à la cadence réelle : on ne ralentit pas plus que ce que la cadence permet.
        val slow = when {
            fps >= 240 -> 0.2f
            fps >= 120 -> 0.3f
            fps >= 60 -> 0.5f
            else -> 0.6f
        }
        return when (profile) {
            DYNAMIQUE -> listOf(0.0 to 1.6f, 0.2 to slow, 0.5 to 1.6f, 0.7 to slow)
            RALENTI -> listOf(0.0 to slow)
            NORMAL -> listOf(0.0 to 1.0f)
            else -> listOf(0.0 to 1.0f, 0.25 to slow, 0.75 to 1.0f)
        }
    }

    fun provider(profile: String, fps: Int, clipDurationUs: Long): SpeedProvider {
        val segs = segments(profile, fps).map { (frac, speed) -> (frac * clipDurationUs).toLong() to speed }
        return object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float =
                segs.lastOrNull { it.first <= timeUs }?.second ?: segs.first().second

            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                segs.firstOrNull { it.first > timeUs }?.first ?: C.TIME_UNSET
        }
    }
}
