package com.example.wristnote

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val MONTHS = arrayOf("一月","二月","三月","四月","五月","六月","七月","八月","九月","十月","十一月","十二月")

fun groupHeaderFor(timestamp: Long): String {
    val n = Calendar.getInstance().apply { timeInMillis = timestamp }
    val today = Calendar.getInstance()
    if (sameDay(n, today)) return "今天"
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (sameDay(n, yesterday)) return "昨天"
    val noteYear = n.get(Calendar.YEAR)
    val curYear = Calendar.getInstance().get(Calendar.YEAR)
    return if (noteYear == curYear) MONTHS[n.get(Calendar.MONTH)] else "${noteYear}年"
}

fun smartDate(timestamp: Long, header: String): String {
    val d = Date(timestamp)
    return when {
        header == "今天" -> SimpleDateFormat("HH:mm", Locale.CHINA).format(d)
        header == "昨天" -> "昨天"
        header.endsWith("月") -> SimpleDateFormat("M/d", Locale.CHINA).format(d)
        else -> SimpleDateFormat("yyyy/M/d", Locale.CHINA).format(d)
    }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
    a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
