package com.example.data.model

/**
 * Official WHO Global Physical Activity Questionnaire (GPAQ v2) Analysis & CleanRecode Engine.
 * Implements every rule, equation, CleanRecode check, and indicator from the WHO GPAQ Analysis Guide:
 * - P1-P6: Activity at Work (Vigorous = 8 METs, Moderate = 4 METs)
 * - P7-P9: Travel to and from places (Walking/Cycling = 4 METs)
 * - P10-P15: Recreational activities (Vigorous = 8 METs, Moderate = 4 METs)
 * - P16: Sedentary behaviour (Sitting/reclining minutes on a typical day, excluding sleep)
 */
data class GpaqRawInput(
    // Work: Vigorous (P1-P3)
    val p1VigorousWork: Boolean = false,
    val p2VigorousWorkDays: Int = 0,
    val p3aVigorousWorkHours: Int = 0,
    val p3bVigorousWorkMinutes: Int = 0,
    // Work: Moderate (P4-P6)
    val p4ModerateWork: Boolean = false,
    val p5ModerateWorkDays: Int = 0,
    val p6aModerateWorkHours: Int = 0,
    val p6bModerateWorkMinutes: Int = 0,
    // Travel (P7-P9)
    val p7TravelActive: Boolean = false,
    val p8TravelDays: Int = 0,
    val p9aTravelHours: Int = 0,
    val p9bTravelMinutes: Int = 0,
    // Recreation: Vigorous (P10-P12)
    val p10VigorousRecreation: Boolean = false,
    val p11VigorousRecreationDays: Int = 0,
    val p12aVigorousRecreationHours: Int = 0,
    val p12bVigorousRecreationMinutes: Int = 0,
    // Recreation: Moderate (P13-P15)
    val p13ModerateRecreation: Boolean = false,
    val p14ModerateRecreationDays: Int = 0,
    val p15aModerateRecreationHours: Int = 0,
    val p15bModerateRecreationMinutes: Int = 0,
    // Sedentary (P16)
    val p16aSittingHours: Int = 0,
    val p16bSittingMinutes: Int = 0
)

data class GpaqCleanDomainResult(
    val isYes: Boolean,
    val days: Int,
    val cleanedHours: Int,
    val cleanedMinutes: Int,
    val dailyTotalMinutes: Int,
    val weeklyMinutes: Int,
    val weeklyMetMinutes: Double,
    val isValid: Boolean,
    val errorKey: String? = null,
    val needsOver4HoursVerification: Boolean = false
)

data class GpaqEvaluationResult(
    val isCleanValid: Boolean, // CLN = 1
    val validationErrors: List<String>,
    val highDurationWarnings: List<String>, // Probe responses > 4 hrs/day (240 mins)
    // Cleaned subdomain totals
    val workVigorous: GpaqCleanDomainResult,
    val workModerate: GpaqCleanDomainResult,
    val travel: GpaqCleanDomainResult,
    val recVigorous: GpaqCleanDomainResult,
    val recModerate: GpaqCleanDomainResult,
    val sittingCleanedHours: Int,
    val sittingCleanedMinutes: Int,
    val sittingMinutesPerDay: Int, // P16
    val sittingValid: Boolean, // P16CLN = 1
    // Official WHO Indicators (Pages 15-23)
    val totalWeeklyMetMinutes: Double, // Ptotal = P1t3 + P4t6 + P7t9 + P10t12 + P13t15
    val meetsWhoRecommendations: Boolean, // C: Ptotal >= 600
    val whoClassification: String, // "Meets WHO recommendations" or "Does not meet WHO recommendations"
    val totalWeeklyActiveMinutes: Int,
    val avgDailyActiveMinutes: Double, // Ptotalday = totalWeeklyActiveMinutes / 7.0
    val workAvgDailyMinutes: Double, // Pworkday = (P1t3_mins + P4t6_mins) / 7.0
    val travelAvgDailyMinutes: Double, // Ptravelday = P7t9_mins / 7.0
    val recreationAvgDailyMinutes: Double, // Precday = (P10t12_mins + P13t15_mins) / 7.0
    val percentWork: Double, // (P1t3_mins + P4t6_mins) / total_mins * 100
    val percentTravel: Double, // P7t9_mins / total_mins * 100
    val percentRecreation: Double, // (P10t12_mins + P13t15_mins) / total_mins * 100
    val didWorkActivity: Boolean, // P1=1 OR P4=1
    val didTravelActivity: Boolean, // P7=1
    val didRecreationActivity: Boolean, // P10=1 OR P13=1
    val didVigorousActivity: Boolean // P1=1 OR P10=1
)

object GpaqCalculator {
    const val MET_MODERATE = 4.0
    const val MET_VIGOROUS = 8.0
    const val WHO_WEEKLY_MET_THRESHOLD = 600.0
    const val MIN_BOUT_MINUTES = 10
    const val MAX_ACTIVITY_MINUTES_PER_DAY = 960 // 16 hours
    const val PROBE_VERIFY_MINUTES_THRESHOLD = 240 // 4 hours (PDF pp. 7-9)
    const val MAX_SITTING_MINUTES_PER_DAY = 1440 // 24 hours (PDF p. 14)
    const val WEEKLY_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L

    /**
     * Implements WHO GPAQ CleanRecode hour/minute error correction (PDF pages 13-14):
     * Fixes obvious entry mistakes where minute values 15, 30, 45, or 60 were entered in Hours.
     */
    fun cleanHoursAndMinutes(rawHours: Int, rawMinutes: Int): Pair<Int, Int> {
        var h = rawHours.coerceAtLeast(0)
        var m = rawMinutes.coerceAtLeast(0)

        val mEmptyOrSpecial = (m == 0 || m == 77 || m == 88 || m == 99)
        when {
            h == 15 && (mEmptyOrSpecial || m == 15) -> { h = 0; m = 15 }
            h == 30 && (mEmptyOrSpecial || m == 30) -> { h = 0; m = 30 }
            h == 45 && (mEmptyOrSpecial || m == 45) -> { h = 0; m = 45 }
            h == 60 && (mEmptyOrSpecial || m == 60) -> { h = 1; m = 0 }
            (h == 7 && m == 77) || (h == 8 && m == 88) || (h == 9 && m == 99) -> { h = 0; m = 0 }
            h == 77 || h == 88 || h == 99 -> { h = 0 }
            m == 77 || m == 88 || m == 99 -> { m = 0 }
        }
        return h to m
    }

    /**
     * Implements CleanRecode P1-P3, P4-P6, P7-P9, P10-P12, P13-P15 (PDF page 13).
     */
    fun cleanActivitySubDomain(
        isYes: Boolean,
        rawDays: Int,
        rawHours: Int,
        rawMinutes: Int,
        metMultiplier: Double,
        domainLabel: String
    ): GpaqCleanDomainResult {
        if (!isYes) {
            return GpaqCleanDomainResult(
                isYes = false,
                days = 0,
                cleanedHours = 0,
                cleanedMinutes = 0,
                dailyTotalMinutes = 0,
                weeklyMinutes = 0,
                weeklyMetMinutes = 0.0,
                isValid = true
            )
        }

        val (cleanH, cleanM) = cleanHoursAndMinutes(rawHours, rawMinutes)
        val totalDailyMins = (cleanH * 60) + cleanM

        if (rawDays !in 1..7) {
            return GpaqCleanDomainResult(
                isYes = true,
                days = rawDays,
                cleanedHours = cleanH,
                cleanedMinutes = cleanM,
                dailyTotalMinutes = totalDailyMins,
                weeklyMinutes = 0,
                weeklyMetMinutes = 0.0,
                isValid = false,
                errorKey = "$domainLabel: Please select between 1 and 7 days."
            )
        }

        if (totalDailyMins < MIN_BOUT_MINUTES) {
            return GpaqCleanDomainResult(
                isYes = true,
                days = rawDays,
                cleanedHours = cleanH,
                cleanedMinutes = cleanM,
                dailyTotalMinutes = totalDailyMins,
                weeklyMinutes = 0,
                weeklyMetMinutes = 0.0,
                isValid = false,
                errorKey = "$domainLabel: Duration must be at least 10 minutes continuously on a typical day."
            )
        }

        if (totalDailyMins > MAX_ACTIVITY_MINUTES_PER_DAY) {
            return GpaqCleanDomainResult(
                isYes = true,
                days = rawDays,
                cleanedHours = cleanH,
                cleanedMinutes = cleanM,
                dailyTotalMinutes = totalDailyMins,
                weeklyMinutes = 0,
                weeklyMetMinutes = 0.0,
                isValid = false,
                errorKey = "$domainLabel: Duration cannot exceed 16 hours (960 mins) per day."
            )
        }

        val weeklyMins = rawDays * totalDailyMins
        val weeklyMet = weeklyMins * metMultiplier
        return GpaqCleanDomainResult(
            isYes = true,
            days = rawDays,
            cleanedHours = cleanH,
            cleanedMinutes = cleanM,
            dailyTotalMinutes = totalDailyMins,
            weeklyMinutes = weeklyMins,
            weeklyMetMinutes = weeklyMet,
            isValid = true,
            needsOver4HoursVerification = totalDailyMins > PROBE_VERIFY_MINUTES_THRESHOLD
        )
    }

    /**
     * Full WHO GPAQ CleanRecode + Analysis Guidelines computation (PDF pages 13-23).
     */
    fun evaluate(input: GpaqRawInput): GpaqEvaluationResult {
        val workVig = cleanActivitySubDomain(
            isYes = input.p1VigorousWork,
            rawDays = input.p2VigorousWorkDays,
            rawHours = input.p3aVigorousWorkHours,
            rawMinutes = input.p3bVigorousWorkMinutes,
            metMultiplier = MET_VIGOROUS,
            domainLabel = "Vigorous Work"
        )
        val workMod = cleanActivitySubDomain(
            isYes = input.p4ModerateWork,
            rawDays = input.p5ModerateWorkDays,
            rawHours = input.p6aModerateWorkHours,
            rawMinutes = input.p6bModerateWorkMinutes,
            metMultiplier = MET_MODERATE,
            domainLabel = "Moderate Work"
        )
        val travel = cleanActivitySubDomain(
            isYes = input.p7TravelActive,
            rawDays = input.p8TravelDays,
            rawHours = input.p9aTravelHours,
            rawMinutes = input.p9bTravelMinutes,
            metMultiplier = MET_MODERATE,
            domainLabel = "Travel"
        )
        val recVig = cleanActivitySubDomain(
            isYes = input.p10VigorousRecreation,
            rawDays = input.p11VigorousRecreationDays,
            rawHours = input.p12aVigorousRecreationHours,
            rawMinutes = input.p12bVigorousRecreationMinutes,
            metMultiplier = MET_VIGOROUS,
            domainLabel = "Vigorous Recreation"
        )
        val recMod = cleanActivitySubDomain(
            isYes = input.p13ModerateRecreation,
            rawDays = input.p14ModerateRecreationDays,
            rawHours = input.p15aModerateRecreationHours,
            rawMinutes = input.p15bModerateRecreationMinutes,
            metMultiplier = MET_MODERATE,
            domainLabel = "Moderate Recreation"
        )

        val (sitH, sitM) = cleanHoursAndMinutes(input.p16aSittingHours, input.p16bSittingMinutes)
        val sitTotalMins = (sitH * 60) + sitM
        val sitValid = sitTotalMins in 0..MAX_SITTING_MINUTES_PER_DAY

        val errors = mutableListOf<String>()
        listOf(workVig, workMod, travel, recVig, recMod).forEach { res ->
            if (!res.isValid && res.errorKey != null) errors.add(res.errorKey)
        }
        if (!sitValid) {
            errors.add("Sitting Time: Cannot exceed 24 hours (1440 mins) per day.")
        }

        val warnings = mutableListOf<String>()
        if (workVig.needsOver4HoursVerification) warnings.add("Vigorous Work (> 4 hrs/day)")
        if (workMod.needsOver4HoursVerification) warnings.add("Moderate Work (> 4 hrs/day)")
        if (travel.needsOver4HoursVerification) warnings.add("Travel Walking/Cycling (> 4 hrs/day)")
        if (recVig.needsOver4HoursVerification) warnings.add("Vigorous Recreation (> 4 hrs/day)")
        if (recMod.needsOver4HoursVerification) warnings.add("Moderate Recreation (> 4 hrs/day)")

        val allClean = errors.isEmpty()
        val totalMetMins = workVig.weeklyMetMinutes +
            workMod.weeklyMetMinutes +
            travel.weeklyMetMinutes +
            recVig.weeklyMetMinutes +
            recMod.weeklyMetMinutes

        val meetsWho = totalMetMins >= WHO_WEEKLY_MET_THRESHOLD
        val classification = if (meetsWho) {
            "Meets WHO recommendations"
        } else {
            "Does not meet WHO recommendations"
        }

        val workWeeklyMins = workVig.weeklyMinutes + workMod.weeklyMinutes
        val travelWeeklyMins = travel.weeklyMinutes
        val recWeeklyMins = recVig.weeklyMinutes + recMod.weeklyMinutes
        val totalWeeklyMins = workWeeklyMins + travelWeeklyMins + recWeeklyMins

        val pctWork = if (totalWeeklyMins > 0) (workWeeklyMins * 100.0) / totalWeeklyMins else 0.0
        val pctTravel = if (totalWeeklyMins > 0) (travelWeeklyMins * 100.0) / totalWeeklyMins else 0.0
        val pctRec = if (totalWeeklyMins > 0) (recWeeklyMins * 100.0) / totalWeeklyMins else 0.0

        return GpaqEvaluationResult(
            isCleanValid = allClean,
            validationErrors = errors,
            highDurationWarnings = warnings,
            workVigorous = workVig,
            workModerate = workMod,
            travel = travel,
            recVigorous = recVig,
            recModerate = recMod,
            sittingCleanedHours = sitH,
            sittingCleanedMinutes = sitM,
            sittingMinutesPerDay = sitTotalMins,
            sittingValid = sitValid,
            totalWeeklyMetMinutes = totalMetMins,
            meetsWhoRecommendations = meetsWho,
            whoClassification = classification,
            totalWeeklyActiveMinutes = totalWeeklyMins,
            avgDailyActiveMinutes = totalWeeklyMins / 7.0,
            workAvgDailyMinutes = workWeeklyMins / 7.0,
            travelAvgDailyMinutes = travelWeeklyMins / 7.0,
            recreationAvgDailyMinutes = recWeeklyMins / 7.0,
            percentWork = pctWork,
            percentTravel = pctTravel,
            percentRecreation = pctRec,
            didWorkActivity = workVig.isYes || workMod.isYes,
            didTravelActivity = travel.isYes,
            didRecreationActivity = recVig.isYes || recMod.isYes,
            didVigorousActivity = workVig.isYes || recVig.isYes
        )
    }

    /**
     * Converts a stored GpaqAssessment back into a GpaqRawInput for editing/updating.
     */
    fun toRawInput(assessment: GpaqAssessment): GpaqRawInput {
        return GpaqRawInput(
            p1VigorousWork = assessment.p1VigorousWork,
            p2VigorousWorkDays = assessment.p2VigorousWorkDays,
            p3aVigorousWorkHours = assessment.p3aVigorousWorkHours,
            p3bVigorousWorkMinutes = assessment.p3bVigorousWorkMinutes,
            p4ModerateWork = assessment.p4ModerateWork,
            p5ModerateWorkDays = assessment.p5ModerateWorkDays,
            p6aModerateWorkHours = assessment.p6aModerateWorkHours,
            p6bModerateWorkMinutes = assessment.p6bModerateWorkMinutes,
            p7TravelActive = assessment.p7TravelActive,
            p8TravelDays = assessment.p8TravelDays,
            p9aTravelHours = assessment.p9aTravelHours,
            p9bTravelMinutes = assessment.p9bTravelMinutes,
            p10VigorousRecreation = assessment.p10VigorousRecreation,
            p11VigorousRecreationDays = assessment.p11VigorousRecreationDays,
            p12aVigorousRecreationHours = assessment.p12aVigorousRecreationHours,
            p12bVigorousRecreationMinutes = assessment.p12bVigorousRecreationMinutes,
            p13ModerateRecreation = assessment.p13ModerateRecreation,
            p14ModerateRecreationDays = assessment.p14ModerateRecreationDays,
            p15aModerateRecreationHours = assessment.p15aModerateRecreationHours,
            p15bModerateRecreationMinutes = assessment.p15bModerateRecreationMinutes,
            p16aSittingHours = assessment.p16aSittingHours,
            p16bSittingMinutes = assessment.p16bSittingMinutes
        )
    }

    /**
     * Formats minutes (e.g. 95) into "1h 35m" or "45m".
     */
    fun formatMinutesCompact(totalMinutes: Int): String {
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h 0m"
            else -> "${m}m"
        }
    }

    /**
     * Returns days remaining until the next 7-day weekly GPAQ check-in (0 if due now).
     */
    fun daysUntilNextCheckIn(lastTimestamp: Long, nowMs: Long = System.currentTimeMillis()): Int {
        if (lastTimestamp <= 0L) return 0
        val elapsed = nowMs - lastTimestamp
        if (elapsed >= WEEKLY_INTERVAL_MS) return 0
        val remainingMs = WEEKLY_INTERVAL_MS - elapsed
        return kotlin.math.ceil(remainingMs / (24.0 * 60.0 * 60.0 * 1000.0)).toInt().coerceIn(1, 7)
    }

    fun isWeeklyCheckInDue(lastTimestamp: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return lastTimestamp <= 0L || (nowMs - lastTimestamp) >= WEEKLY_INTERVAL_MS
    }
}
