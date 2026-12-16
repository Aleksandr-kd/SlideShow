package com.example.slideshow.license

/**
 * Сетевой гейт первого запуска (блок 56.3).
 *
 * Не-grandfathered пользователь должен хотя бы раз реально достучаться до
 * `/ping`: подтверждение получаем только по HTTPS-ответу сервера, а не по
 * флагу «есть сеть» (captive portal его тоже выставляет). После успешной
 * проверки флаг сохраняется в DataStore — дальше приложение стартует без сети.
 */
object NetworkGate {
    fun isReachable(api: LicenseApi): Boolean = api.ping()
}
