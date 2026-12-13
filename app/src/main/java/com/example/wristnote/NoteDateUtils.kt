package com.example.wristnote

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val MONTHS = arrayOf("一月","二月","三月","四月","五月","六月","七月","八月","九月","十月","十一月","十二月")

fun groupHeaderFor(timestamp: Long): String {
    val noteCal = Calendar.getInstance().apply { timeInMillis = timestamp }
    val todayCal = Calendar.getInstance()
    if (sameDay(noteCal, todayCal)) return "今天"
    val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (sameDay(noteCal, yesterdayCal)) return "昨天"
    val diffDays = daysBetween(noteCal, todayCal)
    if (diffDays in 2..30) return "过去 30 天"
    val noteYear = noteCal.get(Calendar.YEAR)
    val curYear = todayCal.get(Calendar.YEAR)
    val monthName = MONTHS[noteCal.get(Calendar.MONTH)]
    return if (noteYear == curYear) monthName else "${noteYear}年$monthName"
}

fun smartDate(timestamp: Long, header: String): String {
    val d = Date(timestamp)
    return when {
        header == "今天" -> SimpleDateFormat("HH:mm", Locale.CHINA).format(d)
        header == "昨天" -> "昨天"
        else -> SimpleDateFormat("yyyy/M/d", Locale.CHINA).format(d)
    }
}

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

private fun daysBetween(start: Calendar, end: Calendar): Long {
    val startZero = Calendar.getInstance().apply { timeInMillis = start.timeInMillis; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val endZero = Calendar.getInstance().apply { timeInMillis = end.timeInMillis; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    return (endZero.timeInMillis - startZero.timeInMillis) / (1000 * 60 * 60 * 24)
}
