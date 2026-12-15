package fr.varorganisation.booth360

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale

/** Éditeur du minutage : barre colorée + liste des moments (type, durée). */
class TimelineEditor(private val ctx: Context, initial: List<Timeline.Block>, private val fps: () -> Int) {
    val blocks = initial.toMutableList()
    /** Prévenu quand le total des moments change (la durée de tournage suit). */
    var onTotalChanged: ((Float) -> Unit)? = null
    /** Boomerang activé : ajouté à la durée finale affichée. */
    var boomerang: () -> Boolean = { false }
    val view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val bar = BarView(ctx)
    private val summary = Ui.label(ctx, "", 13f)
    private val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    init {
        view.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 34)).apply { topMargin = Ui.dp(ctx, 8) })
        view.addView(summary)
        view.addView(rows)
        view.addView(Ui.button(ctx, "+ Ajouter un moment") {
            blocks += Timeline.Block(Timeline.NORMAL, 2f); refresh()
        })
        refresh()
    }

    fun set(list: List<Timeline.Block>) { blocks.clear(); blocks += list; refresh() }

    /** Met les moments à l'échelle d'une nouvelle durée de tournage. */
    fun fitTo(durationSec: Int) {
        val total = blocks.sumOf { it.sec.toDouble() }.toFloat()
        if (total <= 0f) return
        blocks.forEach { it.sec = ((it.sec * durationSec / total) * 2).let { v -> Math.round(v) / 2f }.coerceAtLeast(0.5f) }
        refresh()
    }

    private fun fmt(v: Float) = String.format(Locale.FRANCE, "%.1f", v).removeSuffix(",0")

    fun refresh() {
        bar.blocks = blocks.toList(); bar.invalidate()
        val total = blocks.sumOf { it.sec.toDouble() }.toFloat()
        val sortie = Timeline.outputSec(blocks, fps())
        summary.text = "Tournage : ${fmt(total)} s  →  vidéo d'environ ${fmt(sortie)} s" +
            (if (boomerang()) " + 2,5 s de boomerang = ${fmt(sortie + 2.5f)} s" else "") +
            " (à ${fps()} i/s, hors écrans de début et de fin)"
        onTotalChanged?.invoke(total)
        rows.removeAllViews()
        blocks.forEachIndexed { i, b ->
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(View(ctx).apply {
                background = GradientDrawable().apply { setColor(Timeline.colors[b.type] ?: Color.GRAY); cornerRadius = Ui.dp(ctx, 4).toFloat() }
            }, LinearLayout.LayoutParams(Ui.dp(ctx, 14), Ui.dp(ctx, 36)))
            row.addView(Button(ctx).apply {
                text = "${i + 1}. ${Timeline.names[b.type]} ▾"; isAllCaps = false; textSize = 14f
                setOnClickListener {
                    val keys = Timeline.names.keys.toList()
                    AlertDialog.Builder(ctx).setTitle("Moment ${i + 1}")
                        .setItems(keys.map { Timeline.names[it] }.toTypedArray()) { _, k -> b.type = keys[k]; refresh() }.show()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(small("−") { b.sec = (b.sec - 0.5f).coerceAtLeast(0.5f); refresh() })
            row.addView(TextView(ctx).apply { text = "${fmt(b.sec)} s"; textSize = 15f; gravity = Gravity.CENTER; minWidth = Ui.dp(ctx, 52) })
            row.addView(small("+") { b.sec = (b.sec + 0.5f).coerceAtMost(30f); refresh() })
            row.addView(small("✕") { if (blocks.size > 1) { blocks.removeAt(i); refresh() } })
            rows.addView(row)
        }
    }

    private fun small(t: String, onClick: () -> Unit) = Button(ctx).apply {
        text = t; textSize = 16f; minWidth = 0; minimumWidth = Ui.dp(ctx, 44)
        setOnClickListener { onClick() }
    }

    /** Barre de minutage : un segment coloré par moment, proportionnel à sa durée. */
    private class BarView(ctx: Context) : View(ctx) {
        var blocks: List<Timeline.Block> = emptyList()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 30f; setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }

        override fun onDraw(c: Canvas) {
            val total = blocks.sumOf { it.sec.toDouble() }.toFloat().takeIf { it > 0 } ?: return
            var x = 0f
            blocks.forEach { b ->
                val w = width * b.sec / total
                p.color = Timeline.colors[b.type] ?: Color.GRAY
                c.drawRoundRect(RectF(x + 2, 0f, x + w - 2, height.toFloat()), 10f, 10f, p)
                val label = Timeline.names[b.type]!!.take(if (w > 160) 12 else 1)
                c.drawText(label, x + w / 2, height / 2f + 10f, txt)
                x += w
            }
        }
    }
}

/** Galerie de filtres : vignettes appliquées sur une image de la dernière vidéo (ou une image d'exemple). */
class FilterGallery(private val ctx: Context, initial: String) {
    var selected = initial
    val view = HorizontalScrollView(ctx)
    /** Image d'exemple (dernière vidéo tournée, sinon dessin), partagée avec la galerie d'effets. */
    val sample: Bitmap by lazy { sampleBitmap() }
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val cells = mutableMapOf<String, LinearLayout>()

    init {
        view.addView(row)
        val sample = this.sample
        Filters.all.forEach { f ->
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                val p = Ui.dp(ctx, 4); setPadding(p, p, p, p)
                setOnClickListener { selected = f.id; highlight() }
            }
            cell.addView(ImageView(ctx).apply {
                setImageBitmap(sample); scaleType = ImageView.ScaleType.CENTER_CROP
                f.matrix?.let { colorFilter = ColorMatrixColorFilter(it) }
            }, LinearLayout.LayoutParams(Ui.dp(ctx, 84), Ui.dp(ctx, 140)))
            cell.addView(TextView(ctx).apply {
                text = f.name; textSize = 11f; gravity = Gravity.CENTER; maxWidth = Ui.dp(ctx, 88)
            })
            cells[f.id] = cell
            row.addView(cell)
        }
        highlight()
    }

    private fun highlight() {
        cells.forEach { (id, c) ->
            c.background = if (id == selected) GradientDrawable().apply {
                setStroke(Ui.dp(ctx, 3), Ui.BLEU); cornerRadius = Ui.dp(ctx, 8).toFloat()
            } else null
        }
    }

    private fun sampleBitmap(): Bitmap {
        Store.videos(ctx).firstOrNull { File(it.path).exists() }?.let { v ->
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(v.path)
                r.getScaledFrameAtTime(1_500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 270, 480)?.let { return it }
            } catch (_: Exception) { } finally { r.release() }
        }
        // Image d'exemple : dégradé coloré avec un « visage » stylisé
        val b = Bitmap.createBitmap(270, 480, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 270f, 480f, intArrayOf(Ui.JAUNE, 0xFFE8604C.toInt(), Ui.TURQUOISE, Ui.BLEU), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 270f, 480f, p)
        p.shader = null; p.color = 0xFFF1C7A5.toInt(); c.drawCircle(135f, 190f, 70f, p)
        p.color = 0xFF3B2A20.toInt(); c.drawArc(RectF(60f, 110f, 210f, 230f), 180f, 180f, true, p)
        p.color = 0xFFD0453B.toInt(); c.drawRect(70f, 280f, 200f, 480f, p)
        p.color = 0xFF8CCB3E.toInt(); c.drawCircle(50f, 420f, 30f, p)
        return b
    }
}

/** Galerie des effets animés : grand aperçu animé + liste des effets. */
class EffectGallery(private val ctx: Context, initial: String, private val sample: Bitmap) {
    var selected = initial
    val view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val preview = object : View(ctx) {
        private val t0 = System.nanoTime()
        private val dst = RectF()
        override fun onDraw(c: Canvas) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            c.drawBitmap(sample, null, dst, null)
            Particles.find(selected)?.let { e ->
                c.save(); c.scale(width / 1080f, height / 1920f)
                Particles.draw(c, e, (System.nanoTime() - t0) / 1e9f)
                c.restore()
                postInvalidateOnAnimation()
            }
        }
    }
    private val chips = mutableMapOf<String, TextView>()

    init {
        view.addView(preview, LinearLayout.LayoutParams(Ui.dp(ctx, 150), Ui.dp(ctx, 266)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val scroll = HorizontalScrollView(ctx)
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        Particles.LISTE.forEach { e ->
            val chip = TextView(ctx).apply {
                text = e.nom; textSize = 14f
                val p = Ui.dp(ctx, 10); setPadding(p, p / 2, p, p / 2)
                setOnClickListener { selected = e.id; highlight(); preview.invalidate() }
            }
            chips[e.id] = chip
            grid.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(Ui.dp(ctx, 3), Ui.dp(ctx, 6), Ui.dp(ctx, 3), Ui.dp(ctx, 6)) })
        }
        scroll.addView(grid)
        view.addView(scroll)
        highlight()
    }

    private fun highlight() {
        chips.forEach { (id, c) ->
            val on = id == selected
            c.setTextColor(if (on) Color.WHITE else Ui.BLEU)
            c.background = GradientDrawable().apply {
                cornerRadius = Ui.dp(ctx, 16).toFloat()
                if (on) setColor(Ui.BLEU) else setStroke(Ui.dp(ctx, 1), Ui.BLEU)
            }
        }
    }
}
