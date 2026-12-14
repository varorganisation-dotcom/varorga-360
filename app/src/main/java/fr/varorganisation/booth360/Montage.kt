@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package fr.varorganisation.booth360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableSet
import java.io.File

/**
 * Montage de la vidéo finale avec Media3 Transformer :
 * [image de début] + [rush avec rampe de vitesse + cadre] + [image de fin], format vertical 1080x1920,
 * musique en boucle sur toute la durée.
 * À appeler depuis le thread principal.
 */
class Montage(private val ctx: Context) {

    private var transformer: Transformer? = null
    private val main = Handler(Looper.getMainLooper())

    fun run(
        ev: EventConfig,
        rush: File,
        rushFps: Int,
        musicPath: String?,
        out: File,
        onProgress: (Int) -> Unit,
        onDone: (Boolean, String?) -> Unit,
    ) = runAttempt(ev, rush, rushFps, musicPath, out, onProgress, onDone, withSpeed = true)

    private fun runAttempt(
        ev: EventConfig,
        rush: File,
        rushFps: Int,
        musicPath: String?,
        out: File,
        onProgress: (Int) -> Unit,
        onDone: (Boolean, String?) -> Unit,
        withSpeed: Boolean,
    ) {
        val frame = Presentation.createForWidthAndHeight(W, H, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)

        // --- Rush ---
        val clipEffects = mutableListOf<Effect>(frame)
        loadBitmap(ev.overlayPath)?.let { bmp ->
            val scaled = Bitmap.createScaledBitmap(bmp, W, H, true)
            val overlay = BitmapOverlay.createStaticBitmapOverlay(scaled, StaticOverlaySettings.Builder().build())
            clipEffects += OverlayEffect(ImmutableList.of<TextureOverlay>(overlay))
        }
        val rushDurationUs = durationUs(rush)
        val clipBuilder = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(rush)))
            // Pas de setRemoveAudio(true) : le rush n'a pas de piste son et la séquence est « vidéo seule ».
            .setEffects(Effects(emptyList(), clipEffects))
            .setFrameRate(30) // Media3 1.10+ : cadence maximale de sortie (fichier plus léger)
        if (withSpeed) clipBuilder.setSpeed(SpeedProfiles.provider(ev.profile, rushFps, rushDurationUs))
        val clip = clipBuilder.build()

        // --- Séquence vidéo ---
        val items = mutableListOf<EditedMediaItem>()
        imageItem(ev.introPath, ev.introMs, frame)?.let { items += it }
        items += clip
        imageItem(ev.outroPath, ev.outroMs, frame)?.let { items += it }

        val videoSeq = EditedMediaItemSequence.Builder(ImmutableSet.of(C.TRACK_TYPE_VIDEO))
            .addItems(items)
            .build()

        val sequences = mutableListOf(videoSeq)
        musicPath?.takeIf { File(it).exists() }?.let { music ->
            val audio = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(File(music)))).build()
            sequences += EditedMediaItemSequence.withAudioFrom(listOf(audio))
                .buildUpon()
                .setIsLooping(true)
                .build()
        }

        val composition = Composition.Builder(sequences).build()

        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(10_000_000).build()
                    )
                    .build()
            )
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    onDone(true, null)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null
                    val detail = buildString {
                        append(exportException.errorCodeName)
                        var c: Throwable? = exportException
                        while (c != null) { append(" | ").append(c.javaClass.simpleName).append(": ").append(c.message); c = c.cause }
                    }
                    Store.log(ctx, "Montage (${if (withSpeed) "avec" else "sans"} effet de vitesse) en échec : $detail")
                    out.delete()
                    if (withSpeed) {
                        // Secours : on produit quand même la vidéo, sans effet de vitesse.
                        main.post { runAttempt(ev, rush, rushFps, musicPath, out, onProgress, onDone, withSpeed = false) }
                    } else {
                        onDone(false, detail)
                    }
                }
            })
            .build()
        transformer = t
        out.parentFile?.mkdirs()
        t.start(composition, out.absolutePath)

        // Suivi de la progression
        val holder = ProgressHolder()
        main.post(object : Runnable {
            override fun run() {
                val cur = transformer ?: return
                if (cur.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                main.postDelayed(this, 300)
            }
        })
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
    }

    private fun imageItem(path: String?, ms: Long, frame: Presentation): EditedMediaItem? {
        if (path == null || !File(path).exists() || ms <= 0) return null
        val media = MediaItem.Builder().setUri(Uri.fromFile(File(path))).setImageDurationMs(ms).build()
        return EditedMediaItem.Builder(media)
            .setFrameRate(30)
            .setEffects(Effects(emptyList(), listOf<Effect>(frame)))
            .build()
    }

    private fun loadBitmap(path: String?): Bitmap? =
        path?.takeIf { File(it).exists() }?.let { BitmapFactory.decodeFile(it) }

    private fun durationUs(f: File): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.absolutePath)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 10_000) * 1000
        } finally {
            r.release()
        }
    }

    companion object {
        const val W = 1080
        const val H = 1920
    }
}
