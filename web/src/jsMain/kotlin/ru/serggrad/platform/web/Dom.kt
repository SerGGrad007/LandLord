package ru.serggrad.platform.web

import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.Node
import kotlin.js.Date
import kotlin.js.json

fun element(id: String): HTMLElement = document.getElementById(id) as HTMLElement
fun input(id: String): HTMLInputElement = element(id) as HTMLInputElement
fun button(id: String): HTMLButtonElement = element(id) as HTMLButtonElement
fun visible(id: String, show: Boolean) {
    element(id).hidden = !show
}
fun text(id: String, value: String) {
    element(id).textContent = value
}

fun node(tag: String, className: String = "", value: String? = null): HTMLElement = (document.createElement(tag) as HTMLElement).apply {
    this.className = className
    if (value != null) textContent = value
}

fun Node.clear() {
    while (firstChild != null) removeChild(firstChild!!)
}

fun formatDate(value: String): String {
    val date = Date(value)
    if (date.getTime().isNaN()) return value
    return date.asDynamic().toLocaleString(
        "ru-RU",
        json(
            "day" to "2-digit",
            "month" to "short",
            "year" to "numeric",
            "hour" to "2-digit",
            "minute" to "2-digit",
        ),
    ) as String
}

fun formatBytes(value: Double): String = when {
    value >= 1_048_576 -> "${(value / 1_048_576).asDynamic().toFixed(1)} МиБ"
    value >= 1024 -> "${(value / 1024).asDynamic().toFixed(1)} КиБ"
    else -> "${value.toInt()} Б"
}
