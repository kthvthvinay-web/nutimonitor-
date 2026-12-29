package com.example.data.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Helper for ISO week calculation, date formatting, and clinical validation
 * for weekly doctor-recorded waist circumference measurements (in centimeters).
 */
object WaistCircumferenceHelper {
    const val MIN_WAIST_CM = 30.0
    const val MAX_WAIST_CM = 250.0

    fun formatDateIso(timestamp: Long = System.currentTimeMillis()): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))
    }

    /**
     * Returns an ISO-style week key such as "2026-W51" (Monday as first day of week).
     */
    fun getWeekKey(timestamp: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance(Locale.US).apply {
            firstDayOfWeek = Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            timeInMillis = timestamp
        }
        val week = cal.get(Calendar.WEEK_OF_YEAR)
        val weekYear = cal.weekYear
        return String.format(Locale.US, "%04d-W%02d", weekYear, week)
    }

    /**
     * Parses and validates a waist circumference input in centimeters.
     * Returns null if blank, non-numeric, or outside [MIN_WAIST_CM, MAX_WAIST_CM].
     */
    fun parseAndValidateCm(rawInput: String): Double? {
        val cleaned = rawInput.trim().replace(",", ".")
        val value = cleaned.toDoubleOrNull() ?: return null
        if (value.isNaN() || value.isInfinite()) return null
        if (value < MIN_WAIST_CM || value > MAX_WAIST_CM) return null
        // Round cleanly to 1 decimal place
        return Math.round(value * 10.0) / 10.0
    }

    fun isLoggedThisWeek(
        logs: List<WaistCircumferenceLog>,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val currentWeek = getWeekKey(nowMillis)
        return logs.any { it.weekKey == currentWeek }
    }

    fun formatCm(value: Double): String {
        return String.format(Locale.US, "%.1f", value)
    }
}
