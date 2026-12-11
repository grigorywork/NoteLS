package com.notessync.appearance

/** These keys travel in the existing noteColor field between Android and desktop. */
enum class NoteBackgroundPreset(val key: String, val labelRu: String, val labelEn: String, val light: Long, val dark: Long) {
    MINT("note_mint", "Мята", "Mint", 0xFFD3E9E0, 0xFF253F39),
    LINEN("note_linen", "Лён", "Linen", 0xFFE9DCC2, 0xFF3B3329),
    PEONY("note_peony", "Пион", "Peony", 0xFFE9C8D5, 0xFF47303A),
    SKY("note_sky", "Небо", "Sky", 0xFFC6DDEF, 0xFF263B50),
    OLIVE("note_olive", "Олива", "Olive", 0xFFD2D6AD, 0xFF383C27),
    LAVENDER("note_lavender", "Лаванда", "Lavender", 0xFFD9CCEE, 0xFF42364F),
    APRICOT("note_apricot", "Абрикос", "Apricot", 0xFFF0CBB4, 0xFF4A3229),
    OCEAN("note_ocean", "Океан", "Ocean", 0xFFB9D8EE, 0xFF233C55),
    COCOA("note_cocoa", "Какао", "Cocoa", 0xFFE1CCBE, 0xFF46342E),
    ONYX("note_onyx", "Оникс", "Onyx", 0xFFD6D6E0, 0xFF35353E);

    companion object {
        private val byKey = entries.associateBy { it.key }

        fun forKey(key: String?): NoteBackgroundPreset? = byKey[key]
    }
}

enum class AppColorPreset(
    val labelRu: String, val labelEn: String, val dark: Boolean?,
    val background: Long, val surface: Long, val surfaceVariant: Long,
    val primary: Long, val onPrimary: Long, val foreground: Long,
) {
    DEFAULT("По теме", "Default", null, 0, 0, 0, 0, 0, 0),
    WARM_LINEN("Тёплый лён", "Warm Linen", false,
        0xFFF1E9DC, 0xFFE2D6C6, 0xFFFFF8EE, 0xFFAF623C, 0xFFFFF7EE, 0xFF392F2A),
    MINT_MIST("Мятный туман", "Mint Mist", true,
        0xFF122522, 0xFF203C35, 0xFF294B42, 0xFF8FDBC1, 0xFF14362C, 0xFFE1F4E9),
    PLUM_EVENING("Сливовый вечер", "Plum Evening", true,
        0xFF251E2E, 0xFF392C46, 0xFF443551, 0xFFD6AFEA, 0xFF35203E, 0xFFF2E8FA);

    // The warmer preview hue needs a deeper tone for small action labels on linen panels.
    val actionPrimary: Long get() = if (this == WARM_LINEN) 0xFF904925 else primary
}
