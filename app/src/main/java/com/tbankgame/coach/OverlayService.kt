package com.tbankgame.coach

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Plain (non-foreground) service used for the manual/demo overlay:
 * it only shows the highlight + panel, without any screen capture.
 * The recommendation is recomputed from the manually entered position.
 */
class OverlayService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refreshFromManual(this)
        OverlayController.show(this)
        return START_STICKY
    }

    override fun onDestroy() {
        OverlayController.hide(this)
        super.onDestroy()
    }

    companion object {
        /** Recompute [CoachRuntime] from the persisted manual position. */
        fun refreshFromManual(context: Context) {
            CoachRuntime.manualMode = true
            CoachRuntime.lastLayout = LayoutConfig.load(context)
            CoachRuntime.ourTurn = true

            val board = ManualState.loadBoard(context)
            val rawHand = ManualState.loadHand(context)
            val compact = ManualState.compactHand(rawHand)
            CoachRuntime.handCount = compact.cards.size.coerceIn(1, 3)
            CoachRuntime.handSlotOfIndex = compact.slotOfIndex

            if (compact.cards.isEmpty()) {
                CoachRuntime.recommendation = null
                CoachRuntime.bodyText = "Ручной режим пуст. Нажмите ✎ и введите карты в руке и на поле."
                CoachRuntime.detailText = ""
                return
            }
            if (board.all { it != null }) {
                CoachRuntime.recommendation = null
                CoachRuntime.bodyText = "Поле заполнено — ходов нет."
                CoachRuntime.detailText = ""
                return
            }
            val seenEnemy = board.filter { it?.owner == Owner.ENEMY }.map { it!!.numbers }
            val rec = GameEngine.recommend(board, compact.cards, seenEnemy)
            CoachRuntime.recommendation = rec
            CoachRuntime.bodyText = if (rec == null) "Нет доступного хода." else CoachRuntime.bodyText
            CoachRuntime.detailText = "Ручной режим: позиция введена вручную, захват экрана выключен."
        }
    }
}
