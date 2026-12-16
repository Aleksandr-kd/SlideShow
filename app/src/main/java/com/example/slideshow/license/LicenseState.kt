package com.example.slideshow.license

/**
 * Состояние лицензии — единственный ответ на вопрос «что доступно пользователю».
 *
 * - [Grandfathered] — устанавливал приложение до введения платного Pro
 *   (окно релизов + наличие старых данных), Pro-функции доступны как раньше;
 * - [Trial] — идёт 14-дневный триал, старт и окончание хранятся на сервере;
 * - [Demo] — базовые функции: до 10 фото, без музыки;
 * - [Pro] — оплаченная лицензия на срок `untilEpochMs` (0 — бессрочная,
 *   старые выдачи до годовой модели). Подпись проверена.
 */
sealed interface LicenseState {
    data object Grandfathered : LicenseState
    data class Trial(val untilEpochMs: Long) : LicenseState
    data object Demo : LicenseState
    data class Pro(val untilEpochMs: Long) : LicenseState
}
