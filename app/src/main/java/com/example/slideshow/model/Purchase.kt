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
