package fr.varorganisation.booth360

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import java.io.File
import java.util.concurrent.Executor

/**
 * Caméra en Camera2 :
 * - essaie d'abord une session « haute vitesse » (120 ou 240 i/s) pour le ralenti,
 * - sinon repli sur une session normale (60 ou 30 i/s).
 * L'aperçu reste affiché en permanence ; l'enregistrement utilise une surface persistante
 * pour pouvoir enchaîner les prises sans recréer la session.
 */
class CameraRecorder(private val ctx: Context) {

    data class Mode(val size: Size, val fps: Int, val highSpeed: Boolean) {
        override fun toString() = "${size.width}x${size.height} ${fps} i/s" + if (highSpeed) " (ralenti)" else ""
    }

    private val manager = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var recSurface: Surface? = null
    private var previewSurface: Surface? = null
    private var orientationHint = 90

    var mode: Mode? = null
        private set
    var isRecording = false
        private set

    /** Ouvre la caméra et démarre l'aperçu. onReady(mode) ou onError(message) sur le thread caméra. */
    @SuppressLint("MissingPermission")
    fun open(
        texture: SurfaceTexture,
        front: Boolean,
        wantedFps: Int,
        allowHighSpeed: Boolean,
        onReady: (Mode) -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
            } ?: manager.cameraIdList.first()
            val chars = manager.getCameraCharacteristics(id)
            orientationHint = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            val candidates = buildModes(chars, wantedFps).filter { allowHighSpeed || !it.highSpeed }
            Store.log(ctx, "Caméra $id, modes possibles : $candidates")

            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    tryModes(cam, texture, candidates, 0, onReady, onError)
                }
                override fun onDisconnected(cam: CameraDevice) { cam.close(); device = null }
                override fun onError(cam: CameraDevice, error: Int) {
                    cam.close(); device = null
                    onError("Erreur caméra ($error)")
                }
            }, handler)
        } catch (e: Exception) {
            onError("Caméra indisponible : ${e.message}")
        }
    }

    /** Liste des modes à essayer, du meilleur au plus sûr. */
    private fun buildModes(chars: CameraCharacteristics, wantedFps: Int): List<Mode> {
        val modes = mutableListOf<Mode>()
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return listOf(Mode(Size(1920, 1080), 30, false))
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList() ?: emptyList()
        val hs = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)

        if (hs && wantedFps >= 120) {
            val sizes = map.highSpeedVideoSizes.sortedByDescending { it.width * it.height }
            for (target in listOf(wantedFps, 120).distinct().filter { it <= wantedFps }) {
                for (s in sizes) {
                    if (s.width * s.height > 1920 * 1080) continue
                    val ok = map.getHighSpeedVideoFpsRangesFor(s).any { it.lower == target && it.upper == target }
                    if (ok) modes += Mode(s, target, true)
                }
            }
        }
        val aeRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
        if (wantedFps >= 60 && aeRanges.any { it.upper >= 60 }) modes += Mode(Size(1920, 1080), 60, false)
        modes += Mode(Size(1920, 1080), 30, false)
        return modes.distinct()
    }

    private fun tryModes(
        cam: CameraDevice, texture: SurfaceTexture, modes: List<Mode>, index: Int,
        onReady: (Mode) -> Unit, onError: (String) -> Unit,
    ) {
        if (index >= modes.size) { onError("Aucun mode vidéo n'a fonctionné"); return }
        val m = modes[index]
        try {
            texture.setDefaultBufferSize(m.size.width, m.size.height)
            previewSurface?.release()
            val preview = Surface(texture).also { previewSurface = it }

            recSurface?.release()
            val persistent = MediaCodec.createPersistentInputSurface().also { recSurface = it }
            // Prépare une fois un enregistreur « à blanc » pour configurer la surface persistante.
            val dummy = File(Store.tmpDir(ctx), "init.mp4")
            newRecorder(m, persistent, dummy).release()
            dummy.delete()

            val outputs = listOf(OutputConfiguration(preview), OutputConfiguration(persistent))
            val type = if (m.highSpeed) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR
            val config = SessionConfiguration(type, outputs, executor, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    mode = m
                    try {
                        repeat(previewOnly = true)
                        onReady(m)
                    } catch (e: Exception) {
                        Log.w(TAG, "Aperçu impossible en $m", e)
                        tryModes(cam, texture, modes, index + 1, onReady, onError)
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    Store.log(ctx, "Session refusée en $m")
                    tryModes(cam, texture, modes, index + 1, onReady, onError)
                }
            })
            cam.createCaptureSession(config)
        } catch (e: Exception) {
            Store.log(ctx, "Mode $m impossible : ${e.javaClass.simpleName} ${e.message}")
            tryModes(cam, texture, modes, index + 1, onReady, onError)
        }
    }

    private fun repeat(previewOnly: Boolean) {
        val cam = device ?: return
        val s = session ?: return
        val m = mode ?: return
        val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(previewSurface!!)
            // En haute vitesse, beaucoup de téléphones exigent que la surface d'enregistrement
            // reçoive les images en permanence (sinon le fichier reste vide).
            if (!previewOnly || m.highSpeed) addTarget(recSurface!!)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(if (m.highSpeed) m.fps else m.fps, m.fps))
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }.build()
        if (s is CameraConstrainedHighSpeedCaptureSession) {
            s.setRepeatingBurst(s.createHighSpeedRequestList(req), null, handler)
        } else {
            s.setRepeatingRequest(req, null, handler)
        }
    }

    private fun newRecorder(m: Mode, surface: Surface, out: File): MediaRecorder {
        return MediaRecorder(ctx).apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(out.absolutePath)
            setVideoEncodingBitRate(if (m.highSpeed) 50_000_000 else 20_000_000)
            setVideoFrameRate(m.fps)
            setCaptureRate(m.fps.toDouble())
            setVideoSize(m.size.width, m.size.height)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setOrientationHint(orientationHint)
            setInputSurface(surface)
            prepare()
        }
    }

    /** Démarre l'enregistrement du rush dans [out]. */
    fun startRecording(out: File) {
        val m = mode ?: throw IllegalStateException("Caméra pas prête")
        val r = newRecorder(m, recSurface!!, out)
        recorder = r
        if (!m.highSpeed) repeat(previewOnly = false)
        r.start()
        isRecording = true
    }

    /** Arrête l'enregistrement. Renvoie true si le fichier est valide. */
    fun stopRecording(): Boolean {
        val r = recorder ?: return false
        recorder = null
        isRecording = false
        val ok = try { r.stop(); true } catch (e: Exception) {
            Store.log(ctx, "Arrêt de l'enregistrement en échec ($mode) : ${e.javaClass.simpleName} ${e.message}")
            false
        }
        r.release()
        if (mode?.highSpeed != true) {
            try { repeat(previewOnly = true) } catch (e: Exception) { Log.w(TAG, "aperçu", e) }
        }
        return ok
    }

    fun close() {
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        recSurface?.release(); recSurface = null
        previewSurface?.release(); previewSurface = null
        thread.quitSafely()
    }

    companion object { private const val TAG = "CameraRecorder" }
}
