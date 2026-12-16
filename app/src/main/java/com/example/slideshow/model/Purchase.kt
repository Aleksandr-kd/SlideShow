package com.example.slideshow.model

/**
 * Созданный, но ещё не подтверждённый заказ (блоки 59.2, 59.3).
 * Хранится на устройстве до подтверждения оплаты, чтобы после перезапуска
 * можно было проверить статус по номеру заказа.
 */
data class PendingOrder(
    val oid: String,
    val payUrl: String,
    val amountRub: String,
    val createdAt: Long
)

/**
 * Запись в «Моих покупках» (блок 59.4): номер заказа, даты и статус.
 * Ведётся локально на устройстве — серверного списка заказов по `dev` нет.
 */
data class PurchaseRecord(
    val oid: String,
    val createdAt: Long,
    val paidAt: Long,
    // pending / succeeded / canceled / restored / promo
    val status: String,
    val amountRub: String
)
