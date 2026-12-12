package com.notessync.app.settings

import com.notessync.app.i18n.uiText

enum class MonthCalendarStyle(private val labelRu: String, internal val palette: MonthCalendarPalette) {
    TEAL("Бирюза", MonthCalendarPalette(
        panel = 0x0C3036, ink = 0xEDF9F7, muted = 0x9EB9B8, outside = 0x829E9D,
        accent = 0x9DE6D7, onAccent = 0x143B39, divider = 0x285258, weekend = 0x163D42,
        event = 0x224E53, alternateEvent = 0x34545E, onEvent = 0xE4F6EF, completed = 0xBCE7C8,
        todayCell = 0x1D494B, week = 0x0C3036, currentWeek = 0x0C3036
    )),
    GLASS("Матовое стекло", MonthCalendarPalette(
        panel = 0x15243B, ink = 0xEDF9F7, muted = 0xBACADE, outside = 0xA4B4C8,
        accent = 0xC4DEFF, onAccent = 0x1C344F, divider = 0x394D66, weekend = 0x1B2B43,
        event = 0x314B66, alternateEvent = 0x56486A, onEvent = 0xF3F6FF, completed = 0xBCE7C8,
        todayCell = 0x2B3D55, week = 0x15243B, currentWeek = 0x15243B
    )),
    LINEN("Тёплый лён", MonthCalendarPalette(
        panel = 0xFFF9EF, ink = 0x483D35, muted = 0x7A6A60, outside = 0x84796E,
        accent = 0x885244, onAccent = 0xFFF9F3, divider = 0xE3D6C6, weekend = 0xF7EDE0,
        event = 0xE9EEE2, alternateEvent = 0xF4E0D5, onEvent = 0x394D3D, completed = 0x4A6650,
        todayCell = 0xF3DFD1, week = 0xFFF9EF, currentWeek = 0xFFF9EF
    )),
    WEEKS("По неделям", MonthCalendarPalette(
        panel = 0x202F32, ink = 0xEEF4ED, muted = 0xACBDB5, outside = 0xA3B5AC,
        accent = 0xC7DFB0, onAccent = 0x243F2E, divider = 0x658370, weekend = 0x2B3D3F,
        event = 0x425852, alternateEvent = 0x484F6B, onEvent = 0xF4F6ED, completed = 0xBCE7C8,
        todayCell = 0x354E47, week = 0x2B3D3F, currentWeek = 0x354E47
    )),
    AGENDA("Месяц с делами", MonthCalendarPalette(
        panel = 0x252A3B, ink = 0xF6F2FD, muted = 0xBEC0D1, outside = 0xA8ADBF,
        accent = 0xDAC9F3, onAccent = 0x352B4D, divider = 0x4A4B62, weekend = 0x252A3B,
        event = 0x38394F, alternateEvent = 0x494259, onEvent = 0xF6F0FF, completed = 0xBCE7C8,
        todayCell = 0x38394F, week = 0x252A3B, currentWeek = 0x252A3B
    ));

    val label: String get() = uiText(labelRu)
}

/** Opaque ARGB colors shared by Compose and RemoteViews. The widget applies its saved opacity separately. */
internal class MonthCalendarPalette(
    panel: Int, ink: Int, muted: Int, outside: Int, accent: Int, onAccent: Int,
    divider: Int, weekend: Int, event: Int, alternateEvent: Int, onEvent: Int,
    completed: Int, todayCell: Int, week: Int, currentWeek: Int
) {
    val panel = opaque(panel)
    val ink = opaque(ink)
    val muted = opaque(muted)
    val outside = opaque(outside)
    val accent = opaque(accent)
    val onAccent = opaque(onAccent)
    val divider = opaque(divider)
    val weekend = opaque(weekend)
    val event = opaque(event)
    val alternateEvent = opaque(alternateEvent)
    val onEvent = opaque(onEvent)
    val completed = opaque(completed)
    val todayCell = opaque(todayCell)
    val week = opaque(week)
    val currentWeek = opaque(currentWeek)

    private fun opaque(rgb: Int): Int = rgb or 0xFF000000.toInt()
}
