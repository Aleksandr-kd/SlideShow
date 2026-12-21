package com.example.slideshow.license

/**
 * Состояние лицензии — единственный ответ на вопрос «что доступно пользователю».
 *
 * - [Trial] — идёт 14-дневный триал, старт и окончание хранятся на сервере;
 * - [Demo] — базовые функции: до 10 фото, без музыки;
 * - [Pro] — оплаченная лицензия на срок `untilEpochMs` (0 — бессрочная,
 *   старые выдачи до годовой модели). Подпись проверена.
 */
sealed interface LicenseState {
    data class Trial(val untilEpochMs: Long) : LicenseState
    data object Demo : LicenseState
    data class Pro(val untilEpochMs: Long) : LicenseState
}
