package com.tbankgame.coach

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Manual position entry: tap a cell to cycle empty -> ours -> enemy's,
 * long-press a cell (or tap a hand card) to edit its four edge numbers.
 * Then "Показать на экране игры" puts the highlight over the real game
 * without any screen capture.
 */
class ManualActivity : Activity() {

    private val board = MutableList<PlacedCell?>(9) { null }
    private val hand = MutableList<CardNumbers?>(3) { null }

    private val cellButtons = mutableListOf<Button>()
    private val handButtons = mutableListOf<Button>()
    private lateinit var resultView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Start from the screenshot demo position so the screen is not empty;
        // the user can reset it with one tap.
        if (ManualState.hasSavedState(this)) {
            val savedBoard = ManualState.loadBoard(this)
            val savedHand = ManualState.loadHand(this)
            for (i in 0..8) board[i] = savedBoard[i]
            for (i in 0..2) hand[i] = savedHand[i]
        } else {
            val demo = ManualState.demoBoard()
            for (i in 0..8) board[i] = demo[i]
            val demoHand = ManualState.demoHand()
            for (i in 0..2) hand[i] = demoHand[i]
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(20f))
            setBackgroundColor(Color.parseColor("#1D0733"))
        }

        root.addView(TextView(this).apply {
            text = "Ручной ввод позиции"
            textSize = 22f
            setTextColor(Color.parseColor("#FFEB3B"))
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Нажмите на клетку поля: пустая → ваша → соперника. " +
                "Удерживайте клетку, чтобы изменить числа на гранях. " +
                "Нажмите на карту руки, чтобы ввести её числа (порядок: верх / право / низ / лево). " +
                "Сейчас загружена демо-позиция 6:2 со скриншота."
            textSize = 13f
            setTextColor(Color.parseColor("#EDE7F6"))
            setPadding(0, dp(6f), 0, dp(6f))
        })

        root.addView(sectionTitle("Поле 3×3"))
        for (row in 0..2) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for (col in 0..2) {
                val index = row * 3 + col
                val btn = Button(this).apply {
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, dp(66f), 1f).apply {
                        setMargins(dp(3f), dp(3f), dp(3f), dp(3f))
                    }
                    setOnClickListener { cycleCell(index) }
                    setOnLongClickListener {
                        editCell(index)
                        true
                    }
                }
                cellButtons.add(btn)
                rowLayout.addView(btn)
            }
            root.addView(rowLayout)
        }

        root.addView(sectionTitle("Ваша рука"))
        for (slot in 0..2) {
            val btn = Button(this).apply {
                textSize = 14f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)
                ).apply { setMargins(0, dp(3f), 0, dp(3f)) }
                setOnClickListener { editHandCard(slot) }
            }
            handButtons.add(btn)
            root.addView(btn)
        }
        root.addView(TextView(this).apply {
            text = "Совет: в диалоге карты можно выбрать известную карту кнопкой с её названием — числа подставятся сами."
            textSize = 12f
            setTextColor(Color.parseColor("#B39DDB"))
        })

        root.addView(actionButton("Рассчитать лучший ход", "#2E7D32") { calculate() })
        root.addView(actionButton("Показать подсказку на экране игры", "#EF6C00") { showOnGame() })
        root.addView(actionButton("Загрузить демо-позицию (6:2)", "#1565C0") {
            val demo = ManualState.demoBoard()
            for (i in 0..8) board[i] = demo[i]
            val demoHand = ManualState.demoHand()
            for (i in 0..2) hand[i] = demoHand[i]
            refreshAll()
            toast("Загружена демо-позиция")
        })
        root.addView(actionButton("Сбросить поле и руку", "#37474F") {
            for (i in 0..8) board[i] = null
            for (i in 0..2) hand[i] = null
            refreshAll()
        })

        resultView = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#A5D6A7"))
            setPadding(0, dp(10f), 0, dp(4f))
            visibility = View.GONE
        }
        root.addView(resultView)

        val scroll = ScrollView(this).apply {
            addView(root)
            setBackgroundColor(Color.parseColor("#1D0733"))
        }
        setContentView(scroll)
        refreshAll()
    }

    private fun refreshAll() {
        for (i in 0..8) updateCellButton(i)
        for (slot in 0..2) updateHandButton(slot)
    }

    private fun updateCellButton(index: Int) {
        val btn = cellButtons[index]
        val cell = board[index]
        when (cell) {
            null -> {
                btn.text = "пусто"
                btn.background = rounded("#3A2A5A")
            }
            else -> {
                val ownerLabel = if (cell.owner == Owner.ME) "МОЯ" else "СОПЕРНИК"
                val n = cell.numbers
                btn.text = "$ownerLabel\n${n.top}·${n.right}·${n.bottom}·${n.left}"
                btn.background = rounded(if (cell.owner == Owner.ME) "#1565C0" else "#C62828")
            }
        }
    }

    private fun updateHandButton(slot: Int) {
        val btn = handButtons[slot]
        val card = hand[slot]
        if (card == null) {
            btn.text = "Карта ${slot + 1}: нет (нажмите, чтобы добавить)"
            btn.background = rounded("#3A2A5A")
        } else {
            val name = CardLibrary.nameFor(card)
            btn.text = "Карта ${slot + 1}: «$name»  ${card.signature()}  (нажмите, чтобы изменить)"
            btn.background = rounded("#2E7D32")
        }
    }

    private fun cycleCell(index: Int) {
        val cell = board[index]
        board[index] = when {
            cell == null -> PlacedCell(CardNumbers.of(2, 2, 2, 2), Owner.ME)
            cell.owner == Owner.ME -> cell.copy(owner = Owner.ENEMY)
            else -> null
        }
        updateCellButton(index)
    }

    private fun editCell(index: Int) {
        val cell = board[index]
        val initial = cell?.numbers ?: CardNumbers.of(2, 2, 2, 2)
        showCardEditor(
            title = "Клетка: ${Dir.cellNameRu(index / 3, index % 3)}",
            initial = initial,
            initialOwner = cell?.owner ?: Owner.ME,
            showOwnerToggle = true,
            onConfirm = { numbers, owner, removed ->
                board[index] = if (removed) null else PlacedCell(numbers, owner ?: Owner.ME)
                updateCellButton(index)
            }
        )
    }

    private fun editHandCard(slot: Int) {
        val initial = hand[slot] ?: CardNumbers.of(2, 2, 2, 2)
        showCardEditor(
            title = "Карта руки №${slot + 1}",
            initial = initial,
            initialOwner = Owner.ME,
            showOwnerToggle = false,
            onConfirm = { numbers, _, removed ->
                hand[slot] = if (removed) null else numbers
                updateHandButton(slot)
            }
        )
    }

    private fun showCardEditor(
        title: String,
        initial: CardNumbers,
        initialOwner: Owner,
        showOwnerToggle: Boolean,
        onConfirm: (CardNumbers, Owner?, Boolean) -> Unit
    ) {
        val numbers = intArrayOf(initial.top, initial.right, initial.bottom, initial.left)
        var owner = initialOwner
        var removed = false

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(4f))
        }

        val valueViews = mutableListOf<TextView>()
        val dirLabels = listOf("Верх", "Право", "Низ", "Лево")
        for (dir in 0..3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = TextView(this).apply {
                text = dirLabels[dir]
                textSize = 16f
                setTextColor(Color.parseColor("#212121"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val value = TextView(this).apply {
                text = numbers[dir].toString()
                textSize = 20f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(48f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            valueViews.add(value)
            val minus = Button(this).apply {
                text = "−"
                textSize = 18f
                layoutParams = LinearLayout.LayoutParams(dp(52f), dp(48f))
                setOnClickListener {
                    numbers[dir] = (numbers[dir] - 1).coerceAtLeast(1)
                    value.text = numbers[dir].toString()
                }
            }
            val plus = Button(this).apply {
                text = "+"
                textSize = 18f
                layoutParams = LinearLayout.LayoutParams(dp(52f), dp(48f))
                setOnClickListener {
                    numbers[dir] = (numbers[dir] + 1).coerceAtMost(9)
                    value.text = numbers[dir].toString()
                }
            }
            row.addView(label)
            row.addView(minus)
            row.addView(value)
            row.addView(plus)
            container.addView(row)
        }

        val ownerButton = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10f), 0, dp(2f)) }
            fun refreshOwnerText() {
                text = if (owner == Owner.ME) "Карта ваша (синяя рамка)" else "Карта соперника (красная рамка)"
            }
            refreshOwnerText()
            setOnClickListener {
                owner = if (owner == Owner.ME) Owner.ENEMY else Owner.ME
                refreshOwnerText()
            }
        }
        if (showOwnerToggle) container.addView(ownerButton)

        val knownTitle = TextView(this).apply {
            text = "Известные карты с ваших скриншотов:"
            textSize = 13f
            setTextColor(Color.parseColor("#4527A0"))
            setPadding(0, dp(12f), 0, dp(4f))
        }
        container.addView(knownTitle)
        for (known in CardLibrary.knownCards) {
            val chip = Button(this).apply {
                text = "${known.name}  ${known.numbers.signature()}"
                textSize = 13f
                setAllCaps(false)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2f), 0, dp(2f)) }
                setOnClickListener {
                    numbers[0] = known.numbers.top
                    numbers[1] = known.numbers.right
                    numbers[2] = known.numbers.bottom
                    numbers[3] = known.numbers.left
                    valueViews.forEachIndexed { vi, tv -> tv.text = numbers[vi].toString() }
                    removed = false
                }
            }
            container.addView(chip)
        }

        val removeButton = Button(this).apply {
            text = if (showOwnerToggle) "Убрать карту с клетки" else "Карты нет (пустой слот)"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10f), 0, dp(2f)) }
            setOnClickListener { removed = true }
        }
        container.addView(removeButton)

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Готово") { _, _ ->
                val result = CardNumbers.of(numbers[0], numbers[1], numbers[2], numbers[3])
                onConfirm(result, owner, removed)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun calculate(saveFirst: Boolean = true) {
        if (saveFirst) ManualState.save(this, board, hand)
        val compact = ManualState.compactHand(hand)
        if (compact.cards.isEmpty()) {
            resultView.text = "Сначала добавьте хотя бы одну карту в руку."
            resultView.visibility = View.VISIBLE
            return
        }
        if (board.all { it != null }) {
            resultView.text = "На поле нет пустых клеток."
            resultView.visibility = View.VISIBLE
            return
        }
        val seenEnemy = board.filter { it?.owner == Owner.ENEMY }.map { it!!.numbers }
        val rec = GameEngine.recommend(board, compact.cards, seenEnemy)
        resultView.text = rec?.explanation ?: "Не удалось найти ход."
        if (rec != null && rec.alternatives.isNotEmpty()) {
            val alt = rec.alternatives.joinToString("\n") {
                "• карта №${it.handIndex + 1} → ${Dir.cellNameRu(it.row, it.col)}" +
                    if (it.captures > 0) " (захватит: ${it.captures})" else ""
            }
            resultView.text = resultView.text.toString() + "\n\nЗапасные варианты:\n$alt"
        }
        resultView.visibility = View.VISIBLE
    }

    private fun showOnGame() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Сначала разрешите показ поверх других приложений на главном экране")
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        ManualState.save(this, board, hand)
        calculate(saveFirst = false)
        OverlayService.refreshFromManual(this)
        startService(Intent(this, OverlayService::class.java))
        toast("Подсказка наложена поверх игры. Возвращаюсь в матч!")
        moveTaskToBack(true)
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun rounded(color: String): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10f).toFloat()
        setColor(Color.parseColor(color))
        setStroke(dp(1f), Color.parseColor("#66FFFFFF"))
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        setTextColor(Color.parseColor("#CE93D8"))
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(14f), 0, dp(6f))
    }

    private fun actionButton(text: String, color: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(color)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(5f), 0, dp(5f)) }
        setOnClickListener { onClick() }
    }
}
