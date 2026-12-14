package fr.varorganisation.booth360

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File

/**
 * Écran de la borne :
 * aperçu caméra plein écran → compte à rebours → tournage → montage → vidéo + QR code → retour à l'aperçu.
 * Démarrage par le gros bouton ou par une télécommande Bluetooth (touches volume).
 */
class BoothActivity : AppCompatActivity() {

    private enum class State { STARTING, READY, COUNTDOWN, RECORDING, PROCESSING, RESULT }

    private lateinit var ev: EventConfig
    private var camera: CameraRecorder? = null
    private val main = Handler(Looper.getMainLooper())
    private var state = State.STARTING
    private var montage: Montage? = null

    private lateinit var root: FrameLayout
    private lateinit var texture: TextureView
    private lateinit var bigText: TextView
    private lateinit var info: TextView
    private lateinit var startBtn: Button
    private lateinit var musicBtn: Button
    private var boothTrackId: String? = null   // musique choisie sur la borne
    private lateinit var choiceBox: LinearLayout
    private lateinit var attractBox: FrameLayout
    private lateinit var attractVideo: VideoView
    private lateinit var wifiBox: LinearLayout
    private lateinit var wifiQr: ImageView
    private lateinit var wifiLabel: TextView
    private lateinit var resultLabel: TextView
    private var renderOpts: RenderOptions? = null
    private val idle = Handler(Looper.getMainLooper())
    private var lockStarted = false
    private lateinit var resultBox: LinearLayout
    private lateinit var resultVideo: VideoView
    private lateinit var resultQr: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val e = Store.event(this, Store.activeEventId(this))
        if (e == null) { finish(); return }
        ev = e
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        hideSystemBars()
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = exitBooth()
        })
        startLocalShare()
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        if (texture.isAvailable) openCamera() else texture.surfaceTextureListener = surfaceListener
        if (Store.lockCode(this).isNotBlank() && !lockStarted) {
            lockStarted = true
            try { startLockTask() } catch (e: Exception) { Store.log(this, "Épinglage impossible : ${e.message}") }
        }
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacksAndMessages(null)
        idle.removeCallbacksAndMessages(null)
        if (state == State.RECORDING) { stopLiveSound(); camera?.stopRecording() }
        camera?.close()
        camera = null
        if (state != State.PROCESSING && state != State.RESULT) state = State.STARTING
    }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, perms, res)
        if (rc == 2) {
            if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) startHotspot()
            else Toast.makeText(this, "Sans cette autorisation, le téléphone ne peut pas créer son wifi", Toast.LENGTH_LONG).show()
            return
        }
        if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            if (texture.isAvailable) openCamera() else texture.surfaceTextureListener = surfaceListener
        } else {
            Toast.makeText(this, "La caméra est nécessaire", Toast.LENGTH_LONG).show(); finish()
        }
    }

    // ---------------- Interface ----------------

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        texture = TextureView(this)
        root.addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        bigText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 140f; gravity = Gravity.CENTER
            setShadowLayer(12f, 0f, 0f, Color.BLACK)
        }
        root.addView(bigText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            val p = Ui.dp(this@BoothActivity, 12); setPadding(p, p * 3, p, p)
        }
        root.addView(info, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        startBtn = Button(this).apply {
            text = "●  DÉMARRER"
            textSize = 26f
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1f, 0x66000000)
            background = Ui.brandBackground(this@BoothActivity, 40)
            setOnClickListener { startSequence() }
        }
        val bp = FrameLayout.LayoutParams(Ui.dp(this, 280), Ui.dp(this, 90), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bp.bottomMargin = Ui.dp(this, 48)
        root.addView(startBtn, bp)

        // Choix de la musique sur la borne (si l'événement le prévoit)
        boothTrackId = Store.tracks(this).firstOrNull()?.id
        musicBtn = Button(this).apply {
            isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = Ui.dp(this@BoothActivity, 24).toFloat() }
            setOnClickListener { chooseMusic() }
        }
        val mp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        mp.bottomMargin = Ui.dp(this, 150)
        root.addView(musicBtn, mp)
        updateMusicBtn()

        // Écran résultat : vidéo en boucle + QR code
        resultBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        resultVideo = VideoView(this)
        resultBox.addView(resultVideo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            val p = Ui.dp(this@BoothActivity, 12); setPadding(p, p, p, p)
        }
        wifiBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE }
        wifiQr = ImageView(this)
        wifiLabel = TextView(this).apply { textSize = 12f; setTextColor(Color.BLACK); gravity = Gravity.CENTER }
        wifiBox.addView(TextView(this).apply { text = "1. Wifi"; textSize = 15f; setTextColor(Ui.BLEU); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        wifiBox.addView(wifiQr, LinearLayout.LayoutParams(Ui.dp(this, 130), Ui.dp(this, 130)))
        wifiBox.addView(wifiLabel)
        bottom.addView(wifiBox)
        val qrCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; val p = Ui.dp(this@BoothActivity, 8); setPadding(p, 0, 0, 0) }
        resultLabel = TextView(this).apply { textSize = 15f; setTextColor(Ui.BLEU); setTypeface(typeface, android.graphics.Typeface.BOLD) }
        resultQr = ImageView(this)
        qrCol.addView(resultLabel)
        qrCol.addView(resultQr, LinearLayout.LayoutParams(Ui.dp(this, 130), Ui.dp(this, 130)))
        bottom.addView(qrCol)
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val p = Ui.dp(this@BoothActivity, 12); setPadding(p, 0, 0, 0) }
        right.addView(TextView(this).apply {
            text = "Scannez pour récupérer votre vidéo"; textSize = 16f; setTextColor(Color.BLACK)
        })
        right.addView(Button(this).apply {
            text = "Nouvelle vidéo"; isAllCaps = false; textSize = 18f
            setOnClickListener { backToReady() }
        })
        bottom.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        resultBox.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(resultBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Choix de l'effet par l'invité
        choiceBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(0xCC000000.toInt()); visibility = View.GONE
            val p = Ui.dp(this@BoothActivity, 32); setPadding(p, p, p, p)
            isClickable = true
        }
        choiceBox.addView(TextView(this).apply {
            text = "Choisis ton effet"; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, 0, 0, Ui.dp(this@BoothActivity, 16))
        })
        guestOptions().forEach { (label, opts) ->
            choiceBox.addView(Button(this).apply {
                text = label; textSize = 22f; isAllCaps = false; setTextColor(Color.WHITE)
                setShadowLayer(4f, 0f, 1f, 0x66000000)
                background = Ui.brandBackground(this@BoothActivity, 20)
                setOnClickListener { chooseAndStart(opts) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 78)).apply { topMargin = Ui.dp(this@BoothActivity, 12) })
        }
        root.addView(choiceBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Écran d'attente : les vidéos de la soirée en boucle
        attractBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        attractVideo = VideoView(this)
        attractBox.addView(attractVideo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        attractBox.addView(ImageView(this).apply {
            setImageResource(R.drawable.logo_complet); adjustViewBounds = true
            setBackgroundColor(0xEEFFFFFF.toInt()); val p = Ui.dp(this@BoothActivity, 10); setPadding(p, p, p, p)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        val call = TextView(this).apply {
            text = "Touchez l'écran\npour votre vidéo 360 !"; textSize = 30f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setShadowLayer(4f, 0f, 1f, 0x66000000)
            background = Ui.brandBackground(this@BoothActivity, 24)
            val p = Ui.dp(this@BoothActivity, 18); setPadding(p, p, p, p)
        }
        attractBox.addView(call, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = Ui.dp(this@BoothActivity, 60) })
        android.animation.ObjectAnimator.ofPropertyValuesHolder(call,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.08f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.08f)).apply {
            duration = 900; repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE; start()
        }
        root.addView(attractBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        setContentView(root)
        setStartVisible(false)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun setStartVisible(v: Boolean) {
        if (v) scheduleAttract() else idle.removeCallbacksAndMessages(null)
        startBtn.visibility = if (v) View.VISIBLE else View.GONE
        musicBtn.visibility = if (v && ev.music == MusicChoice.ON_BOOTH) View.VISIBLE else View.GONE
    }

    private fun updateMusicBtn() {
        val t = Store.track(this, boothTrackId)
        musicBtn.text = if (t != null) "  ♪  ${t.name}  ▾  " else "  ♪  Sans musique  ▾  "
    }

    private fun chooseMusic() {
        val tracks = Store.tracks(this)
        val names = (listOf("Sans musique") + tracks.map { "♪ ${it.name}" }).toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Musique de la vidéo")
            .setItems(names) { _, i -> boothTrackId = if (i == 0) null else tracks[i - 1].id; updateMusicBtn() }
            .show()
    }

    /** Musique à utiliser pour cette vidéo. */
    private fun currentMusicPath(): String? = when (ev.music) {
        MusicChoice.NONE -> null
        MusicChoice.ON_BOOTH -> Store.track(this, boothTrackId)?.path
        else -> Store.track(this, ev.music)?.path
    }

    /** Remplit l'écran avec l'aperçu (recadré, sans déformation). Le flux caméra est vertical après rotation. */
    private fun fitPreview() {
        val m = camera?.mode ?: return
        val vw = texture.width.toFloat(); val vh = texture.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val contentRatio = m.size.height.toFloat() / m.size.width   // ex. 1080/1920 (vertical)
        val viewRatio = vw / vh
        val matrix = Matrix()
        if (viewRatio > contentRatio) matrix.setScale(1f, viewRatio / contentRatio, vw / 2, vh / 2)
        else matrix.setScale(contentRatio / viewRatio, 1f, vw / 2, vh / 2)
        if (ev.frontCamera) matrix.postScale(-1f, 1f, vw / 2, vh / 2) // effet miroir pour la caméra avant
        texture.setTransform(matrix)
    }

    // ---------------- Caméra ----------------

    private val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = openCamera()
        override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = fitPreview()
        override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
        override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
    }

    private fun openCamera() {
        if (camera != null) return
        val cam = CameraRecorder(this)
        camera = cam
        info.text = "Ouverture de la caméra…"
        cam.open(texture.surfaceTexture!!, ev.frontCamera, ev.fps, !Store.highSpeedBroken(this),
            onReady = { mode ->
                main.post {
                    fitPreview()
                    info.text = "${ev.name} · $mode · ${ev.durationSec} s"
                    if (state != State.RESULT && state != State.PROCESSING) {
                        state = State.READY; setStartVisible(true)
                    }
                }
            },
            onError = { msg -> main.post { info.text = msg; Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } })
    }

    // ---------------- Séquence ----------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Télécommande Bluetooth type « selfie » : elle envoie volume +.
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_CAMERA) {
            if (attractBox.visibility == View.VISIBLE) { hideAttract(); return true }
            if (choiceBox.visibility == View.VISIBLE) { chooseAndStart(guestOptions().first().second); return true }
            when (state) {
                State.READY -> startSequence()
                State.RESULT -> backToReady()
                else -> {}
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun startSequence() {
        if (state != State.READY) return
        if (ev.guestChoice) {
            setStartVisible(false)
            choiceBox.visibility = View.VISIBLE
            return
        }
        chooseAndStart(RenderOptions(ev.blocks(), ev.boomerang))
    }

    /** Effets proposés à l'invité (le premier est aussi celui de la télécommande). */
    private fun guestOptions(): List<Pair<String, RenderOptions>> = listOf(
        "⭐  Effet de la soirée" to RenderOptions(ev.blocks(), ev.boomerang),
        "🐢  Ralenti" to RenderOptions(Timeline.preset(SpeedProfiles.RALENTI, ev.durationSec), false),
        "⚡  Dynamique" to RenderOptions(Timeline.preset(SpeedProfiles.DYNAMIQUE, ev.durationSec), false),
        "🔁  Boomerang" to RenderOptions(ev.blocks(), true),
    )

    private fun chooseAndStart(opts: RenderOptions) {
        choiceBox.visibility = View.GONE
        if (state != State.READY) return
        renderOpts = opts
        state = State.COUNTDOWN
        setStartVisible(false)
        countdown(ev.countdownSec)
    }

    // ---------------- Écran d'attente ----------------

    private fun scheduleAttract() {
        idle.removeCallbacksAndMessages(null)
        if (ev.attract) idle.postDelayed({ if (state == State.READY && choiceBox.visibility != View.VISIBLE) showAttract() }, 30_000)
    }

    private var attractList: List<String> = emptyList()
    private var attractIndex = 0

    private fun showAttract() {
        attractList = Store.videos(this).filter { it.eventId == ev.id && File(it.path).exists() }.take(10).map { it.path }
        attractBox.visibility = View.VISIBLE
        attractIndex = 0
        playNextAttract()
    }

    private fun playNextAttract() {
        if (attractList.isEmpty() || attractBox.visibility != View.VISIBLE) return
        attractVideo.setVideoPath(attractList[attractIndex % attractList.size])
        attractVideo.setOnPreparedListener { it.setVolume(0f, 0f) }
        attractVideo.setOnCompletionListener { attractIndex++; playNextAttract() }
        attractVideo.setOnErrorListener { _, _, _ -> attractIndex++; true }
        attractVideo.start()
    }

    private fun hideAttract() {
        attractVideo.stopPlayback()
        attractBox.visibility = View.GONE
        scheduleAttract()
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.action == android.view.MotionEvent.ACTION_DOWN) {
            if (attractBox.visibility == View.VISIBLE) { hideAttract(); return true }
            if (state == State.READY) scheduleAttract()
        }
        return super.dispatchTouchEvent(e)
    }

    // ---------------- Verrouillage ----------------

    private fun exitBooth() {
        val code = Store.lockCode(this)
        if (code.isBlank()) { finish(); return }
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Code"
        }
        android.app.AlertDialog.Builder(this).setTitle("Quitter la borne").setView(input)
            .setPositiveButton("OK") { _, _ ->
                if (input.text.toString() == code) {
                    try { stopLockTask() } catch (_: Exception) { }
                    finish()
                } else Toast.makeText(this, "Code incorrect", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annuler", null).show()
    }

    // ---------------- Partage sans internet ----------------

    private fun needsLocal(): Boolean = when (Store.shareMode(this)) {
        "local" -> true
        "internet" -> false
        else -> !(LocalShare.online(this) && Store.apiUrl(this).isNotBlank())
    }

    private fun startLocalShare() {
        if (Store.shareMode(this) == "internet") return
        LocalShare.startServer(this)
        if (Store.wifiMode(this) == "auto" && needsLocal() && LocalShare.hotspotSsid == null) {
            val perm = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
            if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) startHotspot()
            else ActivityCompat.requestPermissions(this, arrayOf(perm), 2)
        }
    }

    private fun startHotspot() {
        LocalShare.startHotspot(this) { ok, msg ->
            if (ok) Toast.makeText(this, "Wifi de la borne : $msg", Toast.LENGTH_LONG).show()
            else Toast.makeText(this, "Wifi de la borne impossible : $msg", Toast.LENGTH_LONG).show()
        }
    }

    private fun countdown(n: Int) {
        if (state != State.COUNTDOWN) return
        if (n <= 0) { bigText.text = ""; record(); return }
        bigText.text = "$n"
        main.postDelayed({ countdown(n - 1) }, 1000)
    }

    private fun record() {
        val cam = camera ?: return
        val rush = File(Store.tmpDir(this), "rush.mp4").apply { delete() }
        try {
            cam.startRecording(rush)
            Store.log(this, "Tournage démarré en ${cam.mode}")
            startLiveSound()
        } catch (e: Exception) {
            takeFailed("Le tournage n'a pas pu démarrer : ${e.javaClass.simpleName} ${e.message}")
            return
        }
        state = State.RECORDING
        val start = System.currentTimeMillis()
        val total = ev.durationSec * 1000L
        main.post(object : Runnable {
            override fun run() {
                if (state != State.RECORDING) return
                val left = total - (System.currentTimeMillis() - start)
                if (left <= 0) { stopAndProcess(rush); return }
                info.text = "● ENREGISTREMENT  ${(left / 1000) + 1} s"
                main.postDelayed(this, 200)
            }
        })
    }

    private fun stopAndProcess(rush: File) {
        val cam = camera ?: return
        val fps = cam.mode?.fps ?: 30
        stopLiveSound()
        val ok = cam.stopRecording()
        if (!ok || !rush.exists() || rush.length() < 1000) {
            takeFailed("Le fichier vidéo est vide ou illisible (taille ${rush.length()} octets).")
            return
        }
        Store.log(this, "Rush OK : ${rush.length() / 1024} Ko en ${cam.mode}")
        state = State.PROCESSING
        bigText.textSize = 40f
        bigText.text = "Montage…"
        info.text = ""

        val videoId = Ids.newId(10)
        val out = File(Store.videoDir(this, ev.id), "$videoId.mp4")
        val m = Montage(this)
        montage = m
        m.run(ev, renderOpts ?: RenderOptions(ev.blocks(), ev.boomerang), rush, fps, currentMusicPath(), out,
            onProgress = { p -> bigText.text = "Montage… $p %" },
            onDone = { success, err ->
                montage = null
                bigText.textSize = 140f; bigText.text = ""
                if (success) {
                    val rec = VideoRecord(videoId, ev.id, ev.name, ev.date, out.absolutePath, System.currentTimeMillis())
                    Store.saveVideo(this, rec)
                    Uploader.schedule(this, now = true)
                    showResult(rec)
                } else {
                    Store.log(this, "Montage en échec : $err")
                    showError("Le montage a échoué", "$err\n\nLe tournage, lui, a fonctionné (${camera?.mode}). Envoie une capture de cet écran.")
                    backToReady()
                }
            })
    }

    /** Échec du tournage : si c'était en ralenti, on repasse en mode normal automatiquement. */
    private fun takeFailed(detail: String) {
        val mode = camera?.mode
        Store.log(this, "Échec du tournage en $mode : $detail")
        state = State.STARTING
        if (mode?.highSpeed == true) {
            Store.setHighSpeedBroken(this, true)
            camera?.close(); camera = null
            showError("Ralenti refusé par le téléphone",
                "Le téléphone n'a pas accepté le tournage en $mode.\nL'appli repasse en mode normal (60 ou 30 i/s). Réessaie.\n\nDétail : $detail")
            openCamera()
        } else {
            showError("Le tournage a échoué", "Mode : $mode\n\n$detail\n\nEnvoie une capture de cet écran.")
            backToReady()
        }
    }

    private fun showError(title: String, msg: String) {
        android.app.AlertDialog.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton("OK", null).show()
    }

    private fun showResult(rec: VideoRecord) {
        state = State.RESULT
        val local = if (needsLocal()) LocalShare.videoUrl(rec.id) else null
        if (local != null) {
            resultQr.setImageBitmap(Ui.qr(local))
            resultLabel.text = "2. Vidéo"
            val w = LocalShare.wifiQr(this)
            if (w != null) {
                wifiQr.setImageBitmap(Ui.qr(w.first))
                wifiLabel.text = w.second
                wifiBox.visibility = View.VISIBLE
            } else wifiBox.visibility = View.GONE
        } else {
            resultQr.setImageBitmap(Ui.qr(Store.guestLink(this, rec.eventId, rec.id)))
            resultLabel.text = "Ma vidéo"
            wifiBox.visibility = View.GONE
        }
        resultBox.visibility = View.VISIBLE
        resultVideo.setVideoPath(rec.path)
        resultVideo.setOnPreparedListener { it.isLooping = true; it.setVolume(1f, 1f) }
        resultVideo.start()
        // Retour automatique à l'aperçu après 60 s
        main.postDelayed({ if (state == State.RESULT) backToReady() }, 60_000)
    }

    private fun backToReady() {
        main.removeCallbacksAndMessages(null)
        resultVideo.stopPlayback()
        resultBox.visibility = View.GONE
        bigText.textSize = 140f; bigText.text = ""
        if (camera?.mode != null) {
            state = State.READY
            setStartVisible(true)
            info.text = "${ev.name} · ${camera?.mode} · ${ev.durationSec} s"
        } else {
            state = State.STARTING
        }
    }

    private var livePlayer: android.media.MediaPlayer? = null

    /** Son entendu sur place pendant le tournage (pas enregistré : la vidéo reçoit sa musique au montage). */
    private fun startLiveSound() {
        try {
            when (Store.liveSound(this)) {
                "video" -> currentMusicPath()?.let { p ->
                    livePlayer = android.media.MediaPlayer().apply {
                        setDataSource(p); isLooping = true; prepare(); start()
                    }
                }
                "spotify" -> mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
            }
        } catch (e: Exception) {
            Store.log(this, "Son du tournage impossible : ${e.message}")
        }
    }

    private fun stopLiveSound() {
        try {
            livePlayer?.let { it.stop(); it.release() }
            livePlayer = null
            if (Store.liveSound(this) == "spotify") mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
        } catch (_: Exception) { }
    }

    private fun mediaKey(code: Int) {
        val am = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
    }

    override fun onDestroy() {
        idle.removeCallbacksAndMessages(null)
        if (isFinishing) LocalShare.stop()
        stopLiveSound()
        montage?.cancel()
        super.onDestroy()
    }
}
