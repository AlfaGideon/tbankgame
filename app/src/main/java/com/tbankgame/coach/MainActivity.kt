package com.tbankgame.coach

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * Main screen: explains the game rules, asks for the two permissions
 * (overlay + screen capture), offers manual/demo modes and calibration.
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var demoResultView: TextView
    private lateinit var demoShowButton: Button
    private var layoutConfig: LayoutConfig = LayoutConfig()

    companion object {
        private const val REQUEST_PROJECTION = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layoutConfig = LayoutConfig.load(this)
        CoachRuntime.lastLayout = layoutConfig

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(24f))
            setBackgroundColor(Color.parseColor("#1D0733"))
        }

        root.addView(titleText("Т-тренер карт", 24f, "#FFEB3B"))
        root.addView(bodyText(
            "Помощник для игры на поле 3×3: смотрит экран матча, " +
                "выбирает лучшую из ваших карт внизу и показывает, в какую клетку её ставить " +
                "(жёлтая рамка на карте и на клетке + подпись «СЮДА»). Запасные варианты — в маленькой панели."
        ))

        root.addView(sectionTitle("Правила игры (по скриншотам и справке в игре)"))
        root.addView(bodyText(
            "• Поле 3×3. Вы и соперник по очереди кладёте по 1 карте в пустую клетку.\n" +
                "• В начале матча у каждого 3 случайные карты из своей колоды из 8 карт; " +
                "после каждой выложенной карты игра даёт ещё 1.\n" +
                "• На каждой карте число на каждой грани (верх/право/низ/лево). " +
                "Новая карта захватывает соседнюю карту соперника, если её число на общей грани строго больше.\n" +
                "• Безопасность хода: помощник специально ищет клетку, откуда вашу карту не смогут выбить следующим ходом соперника — с сильными гранями к пустым клеткам, в идеале в углу.\n" +
                "• Уже лежащая карта не захватывает карту, которую соперник только что положил рядом.\n" +
                "• Редкость: обычные — зелёные, редкие — синие, эпические — фиолетовые; чем выше редкость, тем больше числа.\n" +
                "• Побеждает тот, у кого в конце матча больше своих клеток."
        ))

        root.addView(sectionTitle("Разрешения"))
        statusView = bodyText("")
        root.addView(statusView)

        root.addView(bigButton("1) Разрешить показ поверх игры", "#FF6F00") {
            if (Settings.canDrawOverlays(this)) {
                toast("Разрешение на оверлей уже выдано")
            } else {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        })
        root.addView(bigButton("2) Включить помощника (захват экрана)", "#7B1FA2") {
            startCaptureFlow()
        })
        root.addView(bigButton("Остановить помощника", "#37474F") {
            stopService(Intent(this, CaptureService::class.java))
            stopService(Intent(this, OverlayService::class.java))
            CoachRuntime.recommendation = null
            CoachRuntime.capturePaused = false
            toast("Помощник остановлен")
        })

        root.addView(sectionTitle("Если OCR не читает экран"))
        root.addView(bodyText(
            "Захват экрана Android разрешает заново при каждом запуске помощника — это нормально. " +
                "Если числа читаются плохо, подвигайте калибровку ниже или используйте ручной режим: " +
                "введите поле и карты с цифр — подсветка появится без захвата экрана."
        ))
        root.addView(bigButton("Ручной ввод позиции", "#1565C0") {
            startActivity(Intent(this, ManualActivity::class.java))
        })

        root.addView(sectionTitle("Демо: позиция 6:2 со скриншота"))
        root.addView(bodyText(
            "На поле уже почти всё занято, внизу — лук, тигр и магический шар (5/5/5/5), " +
                "пуста клетка «низ-справа». Правильно: шар в эту клетку — он захватит карту соперника сверху (5 > 3), счёт станет 8:1."
        ))
        root.addView(bigButton("Посчитать демо-позицию", "#2E7D32") {
            ManualState.save(this, ManualState.demoBoard(), ManualState.demoHand())
            OverlayService.refreshFromManual(this)
            val rec = CoachRuntime.recommendation
            demoResultView.text = rec?.explanation ?: "Не удалось посчитать демо."
            demoResultView.visibility = View.VISIBLE
            demoShowButton.visibility = View.VISIBLE
        })
        demoResultView = bodyText("").apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#A5D6A7"))
        }
        root.addView(demoResultView)
        demoShowButton = bigButton("Показать подсветку демо поверх игры", "#EF6C00") {
            if (!Settings.canDrawOverlays(this)) {
                toast("Сначала выдайте разрешение «поверх других приложений» (шаг 1)")
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                OverlayService.refreshFromManual(this)
                startService(Intent(this, OverlayService::class.java))
                toast("Подсказка наложена. Переключитесь в игру — там жёлтые рамки.")
                moveTaskToBack(true)
            }
        }.apply { visibility = View.GONE }
        root.addView(demoShowButton)

        root.addView(sectionTitle("Калибровка сетки (если рамки не совпадают)"))
        root.addView(bodyText("Сдвиг в тысячных долях экрана. Обычно не требуется: сетка настроена по скриншотам 1080×2400."))
        root.addView(calibrationRow("Поле: влево–вправо", layoutConfig.boardShiftX) { v ->
            layoutConfig = layoutConfig.withShifts(v, layoutConfig.boardShiftY, layoutConfig.handShiftX, layoutConfig.handShiftY)
            persistLayout()
        })
        root.addView(calibrationRow("Поле: вверх–вниз", layoutConfig.boardShiftY) { v ->
            layoutConfig = layoutConfig.withShifts(layoutConfig.boardShiftX, v, layoutConfig.handShiftX, layoutConfig.handShiftY)
            persistLayout()
        })
        root.addView(calibrationRow("Рука: влево–вправо", layoutConfig.handShiftX) { v ->
            layoutConfig = layoutConfig.withShifts(layoutConfig.boardShiftX, layoutConfig.boardShiftY, v, layoutConfig.handShiftY)
            persistLayout()
        })
        root.addView(calibrationRow("Рука: вверх–вниз", layoutConfig.handShiftY) { v ->
            layoutConfig = layoutConfig.withShifts(layoutConfig.boardShiftX, layoutConfig.boardShiftY, layoutConfig.handShiftX, v)
            persistLayout()
        })

        root.addView(sectionTitle("Как работает помощник"))
        root.addView(bodyText(
            "1) Выдаёте разрешение на захват экрана только для этого приложения.\n" +
                "2) Открываете матч. Помощник читает числа на гранях карт (OCR на устройстве, интернет не нужен) " +
                "и цвет рамки: синяя — ваша карта, красная — соперника.\n" +
                "3) Для каждой вашей карты и каждой пустой клетки он считает: сколько карт захватит ход, " +
                "какой счёт станет, и не сможет ли соперник следующим ходом захватить у вас ещё больше. " +
                "Лучший ход подсвечивается жёлтым, два запасных пишутся в панели.\n" +
                "4) Решение о ходе всегда принимаете вы — помощник ничего не нажимает сам."
        ))
        root.addView(bodyText(
            "Важно: играйте честно и по правилам сервиса. Подсказки могут ошибаться, если OCR не прочитал " +
                "какое-то число, — тогда панель честно предупредит, а самые надёжные цифры даёт ручной режим."
        ))

        val scroll = ScrollView(this).apply {
            addView(root)
            setBackgroundColor(Color.parseColor("#1D0733"))
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        if (!::statusView.isInitialized) return
        val overlay = Settings.canDrawOverlays(this)
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        statusView.text =
            "Поверх других приложений: ${if (overlay) "✅ разрешено" else "❌ не разрешено (шаг 1)"}\n" +
                "Уведомления: ${if (notif) "✅ разрешено" else "⚠️ можно разрешить для строки состояния"}\n" +
                "Захват экрана: спрашивается Android при каждом запуске помощника (шаг 2)."
    }

    private fun startCaptureFlow() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Сначала шаг 1: разрешение «поверх других приложений»")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        launchProjectionRequest()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            refreshStatus()
            launchProjectionRequest()
        }
    }

    private fun launchProjectionRequest() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PROJECTION) return
        if (resultCode == Activity.RESULT_OK && data != null) {
            val intent = CaptureService.startIntent(this, resultCode, data)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            toast("Помощник включён. Откройте матч — подсказка появится поверх игры.")
            moveTaskToBack(true)
        } else {
            toast("Захват экрана не разрешён — помощник не запущен")
        }
    }

    private fun persistLayout() {
        LayoutConfig.save(this, layoutConfig)
        CoachRuntime.lastLayout = layoutConfig
        if (OverlayController.isShowing()) {
            OverlayController.show(this)
        }
    }

    // ---------- tiny UI helpers ----------

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun titleText(text: String, size: Float, color: String): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.parseColor(color))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4f), 0, dp(8f))
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        setTextColor(Color.parseColor("#CE93D8"))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(18f), 0, dp(6f))
    }

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.parseColor("#EDE7F6"))
        setLineSpacing(dp(2f).toFloat(), 1.05f)
        setPadding(0, dp(2f), 0, dp(6f))
    }

    private fun bigButton(text: String, color: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12f).toFloat()
            setColor(Color.parseColor(color))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(6f), 0, dp(6f)) }
        setOnClickListener { onClick() }
    }

    private fun calibrationRow(label: String, initial: Float, onChanged: (Float) -> Unit): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f), 0, dp(4f))
        }
        val labelView = TextView(this).apply {
            text = "$label: ${(initial * 1000).toInt()}‰"
            textSize = 13f
            setTextColor(Color.parseColor("#D1C4E9"))
        }
        val seek = SeekBar(this).apply {
            min = -150
            max = 150
            progress = (initial * 1000).toInt() + 150
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val perMille = progress - 150
                    labelView.text = "$label: ${perMille}‰"
                    if (fromUser) onChanged(perMille / 1000f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(labelView)
        container.addView(seek)
        return container
    }
}
