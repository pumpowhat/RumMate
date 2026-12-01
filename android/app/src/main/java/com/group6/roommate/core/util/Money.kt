package com.group6.roommate.core.util

import java.text.NumberFormat
import java.util.Locale

private val VietnameseLocale = Locale.forLanguageTag("vi-VN")

/** Formats whole VND. With [showPositiveSign], positive amounts get "+"; zero never has a sign. */
fun formatVnd(amount: Long, showPositiveSign: Boolean = false): String {
    val formatted = NumberFormat.getIntegerInstance(VietnameseLocale).format(amount).replace('-', '−')
    val positiveSign = if (amount > 0 && showPositiveSign) "+" else ""
    return "$positiveSign$formatted ₫"
}
