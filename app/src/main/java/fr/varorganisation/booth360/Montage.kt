@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package fr.varorganisation.booth360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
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
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors

/** Ce que l'invité (ou l'événement) demande pour cette vidéo. */
data class RenderOptions(val blocks: List<Timeline.Block>, val boomerang: Boolean)

/**
 * Montage de la vidéo finale avec Media3 Transformer :
 * [image de début] + [rush : minutage des vitesses, filtre, cadre, texte] (+ rembobinage) + [image de fin],
 * format vertical 1080x1920, musique en boucle sur toute la durée.
 * À appeler depuis le thread principal.
 */
class Montage(private val ctx: Context) {

    private var transformer: Transformer? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false

    // Taille et débit : calculés pour chaque vidéo (limite de poids, voir sizeFor)
    private var W = 1080
    private var H = 1920
    private var bitrate = 5_000_000
    private var audioBitrate = 128_000
    private var maxBytes = 4_000_000L

    /**
     * Règle le débit pour que la vidéo tienne sous la limite (4 Mo par défaut).
     * Sous 3 Mbit/s, on passe en 720 x 1280 : l'image reste plus nette qu'en 1080 trop compressé.
     */
    private fun sizeFor(ev: EventConfig, opts: RenderOptions, rushFps: Int, hasMusic: Boolean, factor: Double) {
        val q = Store.quality(ctx)
        if (q == "haute") { W = 1080; H = 1920; bitrate = 10_000_000; audioBitrate = 128_000; return }
        maxBytes = when (q) { "1mo" -> 1_000_000L; "2mo" -> 2_000_000L; else -> 4_000_000L }
        audioBitrate = if (maxBytes <= 2_000_000L) 64_000 else 128_000
        var sec = Timeline.outputSec(opts.blocks, rushFps).toDouble()
        if (opts.boomerang) sec += BOOMERANG_FRAMES / 30.0
        if (ev.introPath != null) sec += ev.introMs / 1000.0
        if (ev.outroPath != null) sec += ev.outroMs / 1000.0
        val audio = if (hasMusic) audioBitrate + 10_000 else 0
        val budgetBits = maxBytes * 8 * 0.85 * factor    // marge : l'encodeur dépasse parfois sa consigne
        bitrate = ((budgetBits / sec.coerceAtLeast(3.0)) - audio).toInt().coerceIn(200_000, 5_000_000)
        // Moins de débit = image plus petite, sinon elle se remplit de pavés
        when {
            bitrate < 1_200_000 -> { W = 540; H = 960 }
            bitrate < 3_000_000 -> { W = 720; H = 1280 }
            else -> { W = 1080; H = 1920 }
        }
        Store.log(ctx, "Vidéo prévue : ${"%.1f".format(sec)} s, ${W}x$H, ${bitrate / 1000} kbit/s")
    }

    fun run(
        ev: EventConfig,
        opts: RenderOptions,
        rush: File,
        rushFps: Int,
        musicPath: String?,
        out: File,
        onProgress: (Int) -> Unit,
        onDone: (Boolean, String?) -> Unit,
    ) {
        val hasMusic = musicPath != null && File(musicPath).exists()
        sizeFor(ev, opts, rushFps, hasMusic, 1.0)
        runOnce(ev, opts, rush, rushFps, musicPath, out, onProgress) { ok, err ->
            // Trop lourde malgré tout : on recommence une fois avec un débit plus bas.
            if (ok && Store.quality(ctx) != "haute" && out.length() > maxBytes && !cancelled) {
                Store.log(ctx, "Vidéo trop lourde (${out.length() / 1024} Ko), nouvelle compression")
                sizeFor(ev, opts, rushFps, hasMusic, maxBytes.toDouble() / out.length() * 0.9)
                runOnce(ev, opts, rush, rushFps, musicPath, out, onProgress, onDone)
            } else onDone(ok, err)
        }
    }

    private fun runOnce(
        ev: EventConfig,
        opts: RenderOptions,
        rush: File,
        rushFps: Int,
        musicPath: String?,
        out: File,
        onProgress: (Int) -> Unit,
        onDone: (Boolean, String?) -> Unit,
    ) {
        if (opts.boomerang) {
            runBoomerang(ev, opts, rush, rushFps, musicPath, out, onProgress) { ok, err ->
                if (ok || cancelled) onDone(ok, err)
                else {
                    Store.log(ctx, "Boomerang en échec ($err), vidéo refaite sans boomerang")
                    runSimple(ev, opts, rush, rushFps, musicPath, out, onProgress, onDone, withSpeed = true)
                }
            }
        } else {
            runSimple(ev, opts, rush, rushFps, musicPath, out, onProgress, onDone, withSpeed = true)
        }
    }

    // ---------------- Montage en une passe ----------------

    private fun runSimple(
        ev: EventConfig, opts: RenderOptions, rush: File, rushFps: Int, musicPath: String?, out: File,
        onProgress: (Int) -> Unit, onDone: (Boolean, String?) -> Unit, withSpeed: Boolean,
    ) {
        val frame = presentation()
        val items = mutableListOf<EditedMediaItem>()
        imageItem(ev.introPath, ev.introMs, frame, ev.effect)?.let { items += it }
        items += clipItem(ev, opts, rush, rushFps, withSpeed)
        imageItem(ev.outroPath, ev.outroMs, frame, ev.effect)?.let { items += it }

        export(composition(items, musicPath), out, onProgress) { ok, err ->
            when {
                ok || cancelled -> onDone(ok, err)
                withSpeed -> {
                    Store.log(ctx, "Montage avec effets de vitesse en échec : $err. Secours sans vitesse.")
                    runSimple(ev, opts, rush, rushFps, musicPath, out, onProgress, onDone, withSpeed = false)
                }
                else -> onDone(false, err)
            }
        }
    }

    // ---------------- Boomerang : passe 1 (clip), images à l'envers, passe 2 (assemblage) ----------------

    private fun runBoomerang(
        ev: EventConfig, opts: RenderOptions, rush: File, rushFps: Int, musicPath: String?, out: File,
        onProgress: (Int) -> Unit, onDone: (Boolean, String?) -> Unit,
    ) {
        val work = File(ctx.cacheDir, "boomerang").apply { deleteRecursively(); mkdirs() }
        val clipFile = File(work, "clip.mp4")
        val clipSeq = listOf(clipItem(ev, opts, rush, rushFps, withSpeed = true))
        export(composition(clipSeq, null), clipFile, { p -> onProgress(p * 6 / 10) }) { ok, err ->
            if (!ok) { onDone(false, "passe 1 : $err"); return@export }
            Executors.newSingleThreadExecutor().execute {
                val frames = try { reverseFrames(clipFile, work) } catch (e: Exception) { emptyList() }
                main.post {
                    if (cancelled) return@post
                    if (frames.isEmpty()) { onDone(false, "images du rembobinage illisibles"); return@post }
                    onProgress(75)
                    val frame = presentation()
                    val items = mutableListOf<EditedMediaItem>()
                    imageItem(ev.introPath, ev.introMs, frame, ev.effect)?.let { items += it }
                    items += EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(clipFile)))
                        .setEffects(Effects(emptyList(), listOf<Effect>(frame))).build()
                    frames.forEach { f -> imageItem(f.absolutePath, FRAME_MS, frame)?.let { items += it } }
                    imageItem(ev.outroPath, ev.outroMs, frame, ev.effect)?.let { items += it }
                    export(composition(items, musicPath), out, { p -> onProgress(75 + p / 4) }) { ok2, err2 ->
                        work.deleteRecursively()
                        onDone(ok2, err2?.let { "passe 2 : $it" })
                    }
                }
            }
        }
    }

    /** Extrait les dernières images du clip (2,5 s max) et les renvoie dans l'ordre inverse. */
    private fun reverseFrames(clip: File, dir: File): List<File> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(clip.absolutePath)
            val count = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: return emptyList()
            val n = minOf(count - 1, BOOMERANG_FRAMES)
            if (n < 5) return emptyList()
            val start = count - 1 - n
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.RGB_565 }
            val files = mutableListOf<File>()
            var i = start
            while (i < count - 1 && !cancelled) {
                val batch = minOf(8, count - 1 - i)
                val bmps = r.getFramesAtIndex(i, batch, params)
                bmps.forEachIndexed { k, b ->
                    val f = File(dir, String.format(Locale.US, "f%04d.jpg", i + k))
                    f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    b.recycle()
                    files += f
                }
                i += batch
            }
            return files.reversed()
        } finally {
            r.release()
        }
    }

    // ---------------- Briques ----------------

    private fun presentation() = Presentation.createForWidthAndHeight(W, H, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)

    private fun clipItem(ev: EventConfig, opts: RenderOptions, rush: File, rushFps: Int, withSpeed: Boolean): EditedMediaItem {
        val effects = mutableListOf<Effect>(presentation())
        Filters.media3(ev.filter)?.let { effects += it }
        // Effet animé (paillettes, cœurs…) sous le cadre, puis cadre + texte par-dessus
        val overlays = mutableListOf<TextureOverlay>()
        Particles.find(ev.effect)?.let { overlays += Particles.Overlay(it, W, H) }
        overlayBitmap(ev)?.let { bmp -> overlays += BitmapOverlay.createStaticBitmapOverlay(bmp, StaticOverlaySettings.Builder().build()) }
        if (overlays.isNotEmpty()) effects += OverlayEffect(ImmutableList.copyOf(overlays))
        val b = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(rush)))
            // Pas de setRemoveAudio(true) : le rush n'a pas de piste son et la séquence est « vidéo seule ».
            .setEffects(Effects(emptyList(), effects))
            .setFrameRate(30) // Media3 1.10+ : cadence maximale de sortie
        if (withSpeed) b.setSpeed(Timeline.provider(opts.blocks, rushFps, durationUs(rush)))
        return b.build()
    }

    /** Cadre PNG + texte de l'événement, réunis dans une seule image transparente 1080x1920. */
    private fun overlayBitmap(ev: EventConfig): Bitmap? {
        val frameBmp = ev.overlayPath?.takeIf { File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
        val lines = mutableListOf<String>()
        if (ev.text.isNotBlank()) lines += ev.text.trim()
        if (ev.textDate) lines += prettyDate(ev.date)
        if (frameBmp == null && lines.isEmpty()) return null

        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        frameBmp?.let { c.drawBitmap(Bitmap.createScaledBitmap(it, W, H, true), 0f, 0f, null) }
        // Le texte est dessiné en coordonnées 1080 x 1920, mis à l'échelle de la vidéo
        c.scale(W / 1080f, H / 1920f)
        val W = 1080; val H = 1920
        if (lines.isNotEmpty()) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                setShadowLayer(10f, 0f, 3f, Color.argb(200, 0, 0, 0))
            }
            val sizes = lines.mapIndexed { i, _ -> if (i == 0 && ev.text.isNotBlank()) 76f else 52f }
            val lineH = sizes.map { it * 1.3f }
            val block = lineH.sum()
            var y = if (ev.textTop) 170f else H - 170f - block
            lines.forEachIndexed { i, l ->
                p.textSize = sizes[i]
                // Réduit la taille si le texte dépasse la largeur
                while (p.measureText(l) > W - 120 && p.textSize > 30f) p.textSize -= 2f
                y += lineH[i]
                c.drawText(l, W / 2f, y - lineH[i] * 0.25f, p)
            }
        }
        return bmp
    }

    private fun prettyDate(iso: String): String = try {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).parse(iso)
        SimpleDateFormat("d MMMM yyyy", Locale.FRANCE).format(d!!)
    } catch (_: Exception) { iso }

    private fun composition(items: List<EditedMediaItem>, musicPath: String?): Composition {
        val videoSeq = EditedMediaItemSequence.Builder(ImmutableSet.of(C.TRACK_TYPE_VIDEO)).addItems(items).build()
        val sequences = mutableListOf(videoSeq)
        musicPath?.takeIf { File(it).exists() }?.let { music ->
            val audio = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(File(music)))).build()
            sequences += EditedMediaItemSequence.withAudioFrom(listOf(audio)).buildUpon().setIsLooping(true).build()
        }
        return Composition.Builder(sequences).build()
    }

    private fun export(composition: Composition, out: File, onProgress: (Int) -> Unit, onDone: (Boolean, String?) -> Unit) {
        val t = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).setiFrameIntervalSeconds(2f).build())
                    .setRequestedAudioEncoderSettings(androidx.media3.transformer.AudioEncoderSettings.Builder().setBitrate(audioBitrate).build())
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
                    out.delete()
                    onDone(false, detail)
                }
            })
            .build()
        transformer = t
        out.parentFile?.mkdirs()
        t.start(composition, out.absolutePath)

        val holder = ProgressHolder()
        main.post(object : Runnable {
            override fun run() {
                val cur = transformer ?: return
                if (cur !== t) return
                if (cur.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                main.postDelayed(this, 300)
            }
        })
    }

    fun cancel() {
        cancelled = true
        transformer?.cancel()
        transformer = null
    }

    private fun imageItem(path: String?, ms: Long, frame: Presentation, effect: String? = null): EditedMediaItem? {
        if (path == null || !File(path).exists() || ms <= 0) return null
        val media = MediaItem.Builder().setUri(Uri.fromFile(File(path))).setImageDurationMs(ms).build()
        val effects = mutableListOf<Effect>(frame)
        Particles.find(effect)?.let { effects += OverlayEffect(ImmutableList.of<TextureOverlay>(Particles.Overlay(it, W, H))) }
        return EditedMediaItem.Builder(media)
            .setFrameRate(30)
            .setEffects(Effects(emptyList(), effects))
            .build()
    }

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
        const val FRAME_MS = 34L          // une image à 30 i/s
        const val BOOMERANG_FRAMES = 75   // 2,5 s rembobinées
    }
}
