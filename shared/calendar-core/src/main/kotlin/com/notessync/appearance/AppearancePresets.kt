package com.notessync.appearance

/** These keys travel in the existing noteColor field between Android and desktop. */
enum class NoteBackgroundPreset(val key: String, val labelRu: String, val labelEn: String, val light: Long, val dark: Long) {
    MINT("note_mint", "Мята", "Mint", 0xFFDCE6DE, 0xFF323F3A),
    LINEN("note_linen", "Лён", "Linen", 0xFFE9E2D6, 0xFF3C3730),
    PEONY("note_peony", "Пион", "Peony", 0xFFE6D6DC, 0xFF44353D),
    SKY("note_sky", "Небо", "Sky", 0xFFD8E1EB, 0xFF333D4A),
    OLIVE("note_olive", "Олива", "Olive", 0xFFDFE2CF, 0xFF3A3F33),
    LAVENDER("note_lavender", "Лаванда", "Lavender", 0xFFE1DAE9, 0xFF3E3646),
    APRICOT("note_apricot", "Абрикос", "Apricot", 0xFFEDDCD0, 0xFF483831),
    OCEAN("note_ocean", "Океан", "Ocean", 0xFFCFDFE4, 0xFF2E3F47),
    COCOA("note_cocoa", "Какао", "Cocoa", 0xFFDED4CE, 0xFF3F3431),
    ONYX("note_onyx", "Оникс", "Onyx", 0xFFDADAE0, 0xFF36363C);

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
    DEFAULT("По умолчанию", "Default", null, 0, 0, 0, 0, 0, 0),
    WARM_LINEN("Тёплый лён", "Warm Linen", false,
        0xFFEDE9E3, 0xFFE3DDD5, 0xFFF5F1EB, 0xFF9D7766, 0xFFF8F5F0, 0xFF382F2B),
    MINT_MIST("Мятный туман", "Mint Mist", true,
        0xFF122522, 0xFF203C35, 0xFF294B42, 0xFF8FDBC1, 0xFF14362C, 0xFFE1F4E9),
    PLUM_EVENING("Сливовый вечер", "Plum Evening", true,
        0xFF242028, 0xFF352E3B, 0xFF443B4D, 0xFFC4B2D0, 0xFF292330, 0xFFEEEAF0);

    // The warmer preview hue needs a deeper tone for small action labels on linen panels.
    val actionPrimary: Long get() = if (this == WARM_LINEN) 0xFF795346 else primary
}
