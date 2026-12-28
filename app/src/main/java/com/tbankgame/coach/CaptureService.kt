package com.tbankgame.coach

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service (mediaProjection) that captures the screen, runs
 * on-device OCR (ML Kit, bundled model), detects the board/hand with
 * [BoardDetector], asks [GameEngine] for the best move and pushes the
 * result into the overlay via [CoachRuntime] + [OverlayController].
 *
 * Frames are analysed one at a time (~1 fps is plenty for a turn-based game)
 * and analysis is skipped while the overlay is paused.
 */
class CaptureService : Service() {

    companion object {
        private const val TAG = "CaptureService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "coach_capture"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "com.tbankgame.coach.ACTION_STOP"

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, CaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    private val analyzing = AtomicBoolean(false)
    private var recognizer: TextRecognizer? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        started = true

        CoachRuntime.manualMode = false
        CoachRuntime.capturePaused = false
        CoachRuntime.lastLayout = LayoutConfig.load(this)

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (resultData == null) {
            Log.e(TAG, "Missing MediaProjection data")
            stopSelf()
            return START_NOT_STICKY
        }

        val thread = HandlerThread("coach-capture").also { it.start() }
        handlerThread = thread
        captureHandler = Handler(thread.looper)

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = manager.getMediaProjection(resultCode, resultData)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, captureHandler)

        recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

        setupCapture(mp)

        CoachRuntime.bodyText = "Анализирую экран… Откройте матч и сделайте ход."
        CoachRuntime.detailText = ""
        mainHandler.post {
            OverlayController.show(this@CaptureService)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Т-тренер карт",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Подсказки лучшего хода поверх экрана матча" }
            manager.createNotificationChannel(channel)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Т-тренер карт работает")
            .setContentText("Анализирую экран и ищу лучший ход")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
    }

    private fun setupCapture(mp: MediaProjection) {
        val metrics = resources.displayMetrics
        // Real size incl. system bars area; the game draws full-screen.
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val densityDpi = metrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (e: Exception) {
                null
            } ?: return@setOnImageAvailableListener
            if (CoachRuntime.capturePaused || analyzing.get()) {
                image.close()
                return@setOnImageAvailableListener
            }
            val bitmap = try {
                imageToBitmap(image)
            } catch (e: Exception) {
                Log.e(TAG, "Frame conversion failed", e)
                null
            } finally {
                image.close()
            }
            if (bitmap == null) return@setOnImageAvailableListener
            analyzing.set(true)
            analyzeBitmap(bitmap)
        }, captureHandler)

        virtualDisplay = mp.createVirtualDisplay(
            "TbankCoach",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val buffer: ByteBuffer = plane.buffer
        val rowStride = plane.rowStride
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (rowStride == width * 4) {
            buffer.rewind()
            bitmap.copyPixelsFromBuffer(buffer)
        } else {
            val rowBytes = ByteArray(width * 4)
            val pixels = IntArray(width * height)
            buffer.rewind()
            for (y in 0 until height) {
                buffer.position(y * rowStride)
                buffer.get(rowBytes, 0, width * 4)
                for (x in 0 until width) {
                    val o = x * 4
                    val r = rowBytes[o].toInt() and 0xFF
                    val g = rowBytes[o + 1].toInt() and 0xFF
                    val b = rowBytes[o + 2].toInt() and 0xFF
                    val a = rowBytes[o + 3].toInt() and 0xFF
                    pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        }
        return bitmap
    }

    private fun analyzeBitmap(bitmap: Bitmap) {
        val client = recognizer
        if (client == null) {
            analyzing.set(false)
            bitmap.recycle()
            return
        }
        if (bitmap.width > bitmap.height) {
            analyzing.set(false)
            bitmap.recycle()
            mainHandler.post {
                CoachRuntime.recommendation = null
                CoachRuntime.bodyText = "Поверните телефон вертикально — помощник работает в книжной ориентации."
                CoachRuntime.detailText = ""
                OverlayController.updateFromRuntime(this@CaptureService)
            }
            return
        }
        val input = InputImage.fromBitmap(bitmap, 0)
        client.process(input)
            .addOnSuccessListener(ocrExecutor) { visionText: Text ->
                try {
                    handleOcrResult(bitmap, visionText)
                } catch (e: Exception) {
                    Log.e(TAG, "OCR handling failed", e)
                } finally {
                    analyzing.set(false)
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
            .addOnFailureListener(ocrExecutor) { e ->
                Log.e(TAG, "OCR failed", e)
                analyzing.set(false)
                if (!bitmap.isRecycled) bitmap.recycle()
            }
    }

    private fun handleOcrResult(bitmap: Bitmap, visionText: Text) {
        val tokens = mutableListOf<OcrToken>()
        val fullText = StringBuilder()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                fullText.append(line.text).append('\n')
                for (element in line.elements) {
                    val box = element.boundingBox ?: continue
                    tokens.add(
                        OcrToken(
                            text = element.text,
                            centerX = box.centerX().toFloat(),
                            centerY = box.centerY().toFloat(),
                            width = box.width().toFloat(),
                            height = box.height().toFloat()
                        )
                    )
                }
            }
        }

        val layout = LayoutConfig.load(this)
        val detection = BoardDetector.analyze(bitmap, tokens, fullText.toString(), layout)

        mainHandler.post {
            CoachRuntime.lastLayout = layout
            CoachRuntime.ourTurn = detection.ourTurn
            CoachRuntime.handCount = detection.handLayoutCount.coerceIn(1, 3)
            CoachRuntime.handSlotOfIndex = detection.hand.map { it.slot }

            val stats = "На поле занято клеток: ${detection.occupiedCells}; карт в руке распознано: ${detection.hand.size}"
            CoachRuntime.detailText = (listOf(stats) + detection.warnings).joinToString("\n")

            when {
                detection.occupiedCells == 0 -> {
                    CoachRuntime.recommendation = null
                    CoachRuntime.bodyText =
                        "Экран матча не найден. Откройте матч: поле 3x3, внизу ваши карты."
                }
                detection.hand.isEmpty() -> {
                    CoachRuntime.recommendation = null
                    CoachRuntime.bodyText =
                        "Вижу поле, но не читаю карты внизу. Подвиньте калибровку «Рука» на главном экране или введите позицию кнопкой ✎."
                }
                detection.emptyCells == 0 -> {
                    CoachRuntime.recommendation = null
                    CoachRuntime.bodyText = "Поле заполнено — матч окончен."
                }
                else -> {
                    val handCards = detection.hand.map { it.numbers }
                    val rec = GameEngine.recommend(
                        detection.board,
                        handCards,
                        detection.seenEnemyCards
                    )
                    CoachRuntime.recommendation = rec
                    if (rec == null) {
                        CoachRuntime.bodyText = "Ходов сейчас нет (поле заполнено или рука пуста)."
                    }
                }
            }
            if (!OverlayController.isShowing()) {
                OverlayController.show(this@CaptureService)
            } else {
                OverlayController.updateFromRuntime(this@CaptureService)
            }
        }
    }

    override fun onDestroy() {
        started = false
        OverlayController.hide(this)
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { projection?.stop() }
        runCatching { recognizer?.close() }
        runCatching { ocrExecutor.shutdownNow() }
        runCatching { handlerThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        projection = null
        recognizer = null
        super.onDestroy()
    }
}
