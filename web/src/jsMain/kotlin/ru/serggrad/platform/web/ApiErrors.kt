package ru.serggrad.platform.web

class ApiException(val status: Int, val code: String) : RuntimeException(code)

fun errorMessage(error: Throwable): String = when ((error as? ApiException)?.code) {
    "INVALID_NAME" -> "Введите название от 1 до 80 символов."
    "INVALID_ZIP" -> "Не удалось прочитать сайт. Проверьте ZIP: index.html должен быть в корне, пути файлов — относительными."
    "UPLOAD_LIMIT_EXCEEDED" -> "Архив слишком большой: до 10 МиБ в ZIP, до 50 МиБ после распаковки и не более 1000 записей."
    "UPLOAD_BUSY" -> "Сервер уже обрабатывает загрузки. Подождите немного и повторите."
    "PROJECT_NOT_FOUND" -> "Проект не найден. Обновите список проектов."
    "DEPLOYMENT_NOT_FOUND" -> "Версия не найдена. Обновите историю."
    "DEPLOYMENT_FILES_UNAVAILABLE" -> "Файлы этой версии недоступны. Загрузите сайт заново или выберите другую версию."
    "NETWORK_ERROR", "TIMEOUT" -> "Нет ответа от сервера. Проверьте подключение и обновите данные: операция могла завершиться на сервере."
    "INVALID_RESPONSE" -> "Сервер вернул неожиданные данные. Обновите страницу."
    else -> "Не удалось выполнить запрос. Обновите данные и попробуйте ещё раз."
}
