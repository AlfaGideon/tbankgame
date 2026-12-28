package com.tbankgame.coach

/**
 * Cards identified from the user's screenshots.
 * Numbers are ordered top/right/bottom/left and were read from the
 * edge badges in the "Колода и коллекция" screen and match frames.
 *
 * The first 8 cards are the player's starting deck. The next 4 are cards
 * played by the bot in the recorded match (useful to recognise on the board).
 */
data class KnownCard(val name: String, val numbers: CardNumbers, val note: String = "")

object CardLibrary {

    val knownCards: List<KnownCard> = listOf(
        KnownCard("Магический шар", CardNumbers.of(5, 5, 5, 5), "эпическая, все грани по 5"),
        KnownCard("Тигр", CardNumbers.of(3, 2, 2, 1)),
        KnownCard("Клевер", CardNumbers.of(1, 1, 3, 3)),
        KnownCard("Гусеница", CardNumbers.of(3, 3, 1, 1)),
        KnownCard("Единорог", CardNumbers.of(1, 2, 3, 2)),
        KnownCard("Слизни", CardNumbers.of(5, 2, 1, 3)),
        KnownCard("Брокколи", CardNumbers.of(2, 2, 4, 2)),
        KnownCard("Лук", CardNumbers.of(2, 2, 2, 4)),
        KnownCard("Лягушка", CardNumbers.of(1, 4, 1, 4), "карта соперника со скриншотов"),
        KnownCard("Птица", CardNumbers.of(3, 1, 2, 4), "карта соперника со скриншотов"),
        KnownCard("Огурец", CardNumbers.of(2, 3, 3, 2), "карта соперника со скриншотов"),
        KnownCard("Заяц с кубиком", CardNumbers.of(3, 2, 4, 1), "карта соперника со скриншотов")
    )

    /** Exact-signature lookup; falls back to a plain "карта 3/2/2/1" label. */
    fun nameFor(numbers: CardNumbers): String =
        knownCards.firstOrNull { it.numbers == numbers }?.name ?: "карта ${numbers.signature()}"

    fun byNumbers(numbers: CardNumbers): KnownCard? =
        knownCards.firstOrNull { it.numbers == numbers }
}
