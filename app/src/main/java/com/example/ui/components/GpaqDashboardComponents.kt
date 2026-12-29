package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.LocalLocalizationManager
import com.example.data.model.GpaqAssessment
import com.example.data.model.GpaqCalculator
import com.example.data.model.GpaqRawInput
import com.example.data.model.User
import com.example.ui.theme.*
import com.example.ui.viewmodel.AppViewModel
import java.util.Locale

@Composable
fun GpaqDashboardAndAssessmentCard(
    user: User,
    assessments: List<GpaqAssessment>,
    viewModel: AppViewModel
) {
    val locManager = LocalLocalizationManager.current
    val context = LocalContext.current
    fun t(key: String): String = locManager.translate(key)

    var showQuestionnaire by remember { mutableStateOf(false) }
    var isUpdatingCurrentWeek by remember { mutableStateOf(false) }
    var completedResultSummary by remember { mutableStateOf<com.example.data.model.GpaqEvaluationResult?>(null) }

    val latestAssessment = assessments.firstOrNull()
    val effectiveLastTs = latestAssessment?.timestamp ?: user.lastGpaqTimestamp
    val hasAssessment = effectiveLastTs > 0L
    val isDue = GpaqCalculator.isWeeklyCheckInDue(effectiveLastTs)
    val daysRemaining = GpaqCalculator.daysUntilNextCheckIn(effectiveLastTs)

    val weeklyMetMins = latestAssessment?.totalWeeklyMetMinutes ?: user.gpaqMetMinutesPerWeek
    val meetsWho = latestAssessment?.meetsWhoRecommendations ?: user.gpaqMeetsWho
    val classification = latestAssessment?.whoClassification ?: user.gpaqCategory
    val avgDailyMins = latestAssessment?.avgDailyActiveMinutes ?: user.gpaqAvgDailyActiveMins
    val sittingMins = latestAssessment?.sittingMinutesPerDay ?: user.gpaqSittingMinutesPerDay
    val pctWork = latestAssessment?.percentWork ?: user.gpaqWorkPercent
    val pctTravel = latestAssessment?.percentTravel ?: user.gpaqTravelPercent
    val pctRec = latestAssessment?.percentRecreation ?: user.gpaqRecreationPercent
    val didVigorous = latestAssessment?.didVigorousActivity ?: user.gpaqDidVigorous

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = AppWhite),
        border = BorderStroke(1.dp, Slate100)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.FitnessCenter,
                        contentDescription = null,
                        tint = Blue600,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = t("WHO GPAQ Weekly METs"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Slate900
                        )
                        Text(
                            text = t("Calculated strictly from your weekly GPAQ questionnaire"),
                            style = MaterialTheme.typography.bodySmall,
                            color = Slate600
                        )
                    }
                }
            }

            // Weekly Cycle Status Banner
            if (!hasAssessment) {
                Surface(
                    color = Blue50,
                    border = BorderStroke(1.dp, Blue100),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Assignment, contentDescription = null, tint = Blue600, modifier = Modifier.size(20.dp))
                            Text(t("Weekly GPAQ Assessment Not Completed"), fontWeight = FontWeight.Bold, color = Blue800, fontSize = 14.sp)
                        }
                        Text(
                            text = t("GPAQ_FIRST_TIME_PROMPT"),
                            fontSize = 12.sp,
                            color = Slate700
                        )
                        Button(
                            onClick = {
                                isUpdatingCurrentWeek = false
                                showQuestionnaire = true
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("start_gpaq_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = Blue600),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(t("Start Weekly GPAQ Questionnaire"), color = AppWhite, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                if (isDue) {
                    Surface(
                        color = YellowBg,
                        border = BorderStroke(1.dp, YellowBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.EventRepeat, contentDescription = null, tint = YellowText, modifier = Modifier.size(18.dp))
                                Text(t("Weekly GPAQ Check-In Due"), fontWeight = FontWeight.Bold, color = YellowText, fontSize = 13.sp)
                            }
                            Text(
                                text = t("7 days have passed since your last GPAQ assessment. Please complete this week's check-in."),
                                fontSize = 12.sp,
                                color = Slate800
                            )
                        }
                    }
                } else {
                    Surface(
                        color = GreenBg,
                        border = BorderStroke(1.dp, GreenBorder.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, tint = GreenText, modifier = Modifier.size(16.dp))
                            Text(
                                text = "${t("Completed for this week")} • ${t("Next check-in in")} $daysRemaining ${t(if (daysRemaining == 1) "day" else "days")}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GreenText
                            )
                        }
                    }
                }

                // Main WHO GPAQ Score Card
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (meetsWho) GreenBg else YellowBg
                    ),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, if (meetsWho) GreenBorder else YellowBorder)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("Total Weekly Physical Activity"), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Slate600)
                                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = String.format(Locale.US, "%.0f", weeklyMetMins),
                                        fontSize = 30.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (meetsWho) GreenText else YellowText
                                    )
                                    Text(
                                        text = t("MET-mins/week"),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Slate700,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }
                            }
                            Surface(
                                color = if (meetsWho) GreenText else YellowText,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (meetsWho) Icons.Default.CheckCircle else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = AppWhite,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (meetsWho) t("Meets WHO (≥600)") else t("Below WHO (<600)"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppWhite
                                    )
                                }
                            }
                        }

                        Text(
                            text = t(classification),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Slate800
                        )

                        // Progress toward 600 MET-mins/week
                        val progress = (weeklyMetMins / GpaqCalculator.WHO_WEEKLY_MET_THRESHOLD).coerceIn(0.0, 1.0).toFloat()
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
                            color = if (meetsWho) GreenText else YellowText,
                            trackColor = AppWhite.copy(alpha = 0.7f)
                        )

                        HorizontalDivider(color = Slate200.copy(alpha = 0.6f))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(t("Avg Daily Activity"), fontSize = 11.sp, color = Slate600)
                                Text(
                                    text = "${String.format(Locale.US, "%.0f", avgDailyMins)} ${t("mins/day")}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Slate900
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(t("Vigorous Activity"), fontSize = 11.sp, color = Slate600)
                                Text(
                                    text = if (didVigorous) t("Yes") else t("No"),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (didVigorous) Blue600 else Slate700
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(t("Sitting / Day (P16)"), fontSize = 11.sp, color = Slate600)
                                Text(
                                    text = GpaqCalculator.formatMinutesCompact(sittingMins),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Slate900
                                )
                            }
                        }
                    }
                }

                // Domain Composition Split (PDF p. 21)
                Text(t("Domain Composition (% of Activity)"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Slate900)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GpaqDomainProgressRow(t("Work"), pctWork, latestAssessment?.workAvgDailyMinutes ?: 0.0, Blue600)
                    GpaqDomainProgressRow(t("Travel / Commute"), pctTravel, latestAssessment?.travelAvgDailyMinutes ?: 0.0, AccentTeal)
                    GpaqDomainProgressRow(t("Recreation / Sports"), pctRec, latestAssessment?.recreationAvgDailyMinutes ?: 0.0, Purple600)
                }

                Button(
                    onClick = {
                        isUpdatingCurrentWeek = !isDue
                        showQuestionnaire = true
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("retake_gpaq_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = if (isDue) Blue600 else Slate700),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = if (isDue) t("Complete This Week's GPAQ") else t("Update / Retake GPAQ Questionnaire"),
                        color = AppWhite,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (showQuestionnaire) {
        val seedInput = latestAssessment?.let { GpaqCalculator.toRawInput(it) } ?: GpaqRawInput()
        GpaqQuestionnaireDialog(
            initialInput = seedInput,
            onDismiss = { showQuestionnaire = false },
            onSubmit = { input ->
                viewModel.submitGpaqAssessment(
                    patientEmail = user.email,
                    input = input,
                    updateCurrentWeekIfWithinCycle = isUpdatingCurrentWeek
                ) { eval ->
                    if (eval.isCleanValid) {
                        showQuestionnaire = false
                        completedResultSummary = eval
                        Toast.makeText(
                            context,
                            "${t("Saved GPAQ")}: ${String.format(Locale.US, "%.0f", eval.totalWeeklyMetMinutes)} ${t("MET-mins/week")}",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            eval.validationErrors.firstOrNull()?.let { t(it) } ?: t("Please verify your answers"),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    completedResultSummary?.let { eval ->
        AlertDialog(
            onDismissRequest = { completedResultSummary = null },
            icon = {
                Icon(
                    imageVector = if (eval.meetsWhoRecommendations) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (eval.meetsWhoRecommendations) GreenText else YellowText,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = t("GPAQ Assessment Completed"),
                    fontWeight = FontWeight.Bold,
                    color = Slate900
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        color = if (eval.meetsWhoRecommendations) GreenBg else YellowBg,
                        border = BorderStroke(1.dp, if (eval.meetsWhoRecommendations) GreenBorder else YellowBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = t("Your Weekly MET Value"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Slate600
                            )
                            Text(
                                text = "${String.format(Locale.US, "%.0f", eval.totalWeeklyMetMinutes)} ${t("MET-mins/week")}",
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (eval.meetsWhoRecommendations) GreenText else YellowText,
                                modifier = Modifier.testTag("gpaq_result_met_value")
                            )
                            Text(
                                text = if (eval.meetsWhoRecommendations) t("Meets WHO (≥600)") else t("Below WHO (<600)"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (eval.meetsWhoRecommendations) GreenText else YellowText
                            )
                        }
                    }
                    Text(
                        text = t(eval.whoClassification),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Slate800
                    )
                    Text(
                        text = "${t("Avg Daily Activity")}: ${String.format(Locale.US, "%.0f", eval.avgDailyActiveMinutes)} ${t("mins/day")} • ${t("Sitting / Day (P16)")}: ${GpaqCalculator.formatMinutesCompact(eval.sittingMinutesPerDay)}",
                        fontSize = 12.sp,
                        color = Slate600
                    )
                    Text(
                        text = "${t("Work")}: ${String.format(Locale.US, "%.0f", eval.percentWork)}% | ${t("Travel")}: ${String.format(Locale.US, "%.0f", eval.percentTravel)}% | ${t("Recreation")}: ${String.format(Locale.US, "%.0f", eval.percentRecreation)}%",
                        fontSize = 12.sp,
                        color = Slate600
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { completedResultSummary = null },
                    colors = ButtonDefaults.buttonColors(containerColor = Blue600),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("gpaq_result_done_button")
                ) {
                    Text(t("Done"), color = AppWhite, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun GpaqDomainProgressRow(
    label: String,
    percent: Double,
    avgDailyMins: Double,
    barColor: Color
) {
    val locManager = LocalLocalizationManager.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Slate800)
            Text(
                text = "${String.format(Locale.US, "%.0f", percent)}% (${String.format(Locale.US, "%.0f", avgDailyMins)} ${locManager.translate("mins/day")})",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Slate700
            )
        }
        LinearProgressIndicator(
            progress = { (percent / 100.0).coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = barColor,
            trackColor = Slate100
        )
    }
}

@Composable
fun GpaqHistoryCard(assessments: List<GpaqAssessment>) {
    val locManager = LocalLocalizationManager.current
    fun t(key: String): String = locManager.translate(key)

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = AppWhite),
        border = BorderStroke(1.dp, Slate100)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Assignment, contentDescription = null, tint = Blue600, modifier = Modifier.size(20.dp))
                Text(
                    text = t("Weekly WHO GPAQ History"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Slate900
                )
            }
            if (assessments.isEmpty()) {
                Text(
                    text = t("No GPAQ assessments recorded yet."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Slate500
                )
            } else {
                assessments.forEach { item ->
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${item.formattedDate} • ${item.formattedTime}", fontSize = 12.sp, color = Slate600)
                            Surface(
                                color = if (item.meetsWhoRecommendations) GreenBg else YellowBg,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${String.format(Locale.US, "%.0f", item.totalWeeklyMetMinutes)} ${t("MET-mins/wk")}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.meetsWhoRecommendations) GreenText else YellowText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = "${t(item.whoClassification)} • ${t("Sitting")}: ${GpaqCalculator.formatMinutesCompact(item.sittingMinutesPerDay)}/${t("day")}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Slate900
                        )
                        Text(
                            text = "${t("Work")}: ${String.format(Locale.US, "%.0f", item.percentWork)}% | ${t("Travel")}: ${String.format(Locale.US, "%.0f", item.percentTravel)}% | ${t("Recreation")}: ${String.format(Locale.US, "%.0f", item.percentRecreation)}% • ${t("Avg")}: ${String.format(Locale.US, "%.0f", item.avgDailyActiveMinutes)} ${t("mins/day")}",
                            fontSize = 11.sp,
                            color = Slate500
                        )
                        HorizontalDivider(modifier = Modifier.padding(top = 6.dp), color = Slate100)
                    }
                }
            }
        }
    }
}

@Composable
fun DoctorGpaqTelemetryCard(
    patient: User,
    assessments: List<GpaqAssessment>
) {
    val locManager = LocalLocalizationManager.current
    fun t(key: String): String = locManager.translate(key)
    val latest = assessments.firstOrNull()
    val weeklyMetMins = latest?.totalWeeklyMetMinutes ?: patient.gpaqMetMinutesPerWeek
    val meetsWho = latest?.meetsWhoRecommendations ?: patient.gpaqMeetsWho
    val classification = latest?.whoClassification ?: patient.gpaqCategory
    val sittingMins = latest?.sittingMinutesPerDay ?: patient.gpaqSittingMinutesPerDay
    val avgDailyMins = latest?.avgDailyActiveMinutes ?: patient.gpaqAvgDailyActiveMins
    val hasGpaq = (latest != null || patient.lastGpaqTimestamp > 0L)

    Card(
        colors = CardDefaults.cardColors(containerColor = AppWhite),
        border = BorderStroke(1.dp, Slate100),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Default.DirectionsRun, contentDescription = null, tint = GreenBorder, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = t("Activity & WHO GPAQ MET Telemetry"),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    color = Slate900
                )
            }
            HorizontalDivider(color = Slate100)
            // Kept physical tracking metrics
            GpaqTelemetryRow(t("Daily Steps"), "${patient.dailySteps} ${t("steps")} (${String.format(Locale.US, "%.2f", patient.distanceKm)} ${t("km")})")
            GpaqTelemetryRow(t("Active Burn"), "${patient.activityCalories} ${t("kcal")}")
            HorizontalDivider(color = Slate100)
            // WHO GPAQ MET metrics
            if (!hasGpaq) {
                Text(t("Patient has not completed WHO GPAQ assessment yet."), fontSize = 12.sp, color = Slate500)
            } else {
                GpaqTelemetryRow(
                    t("Weekly GPAQ METs"),
                    "${String.format(Locale.US, "%.0f", weeklyMetMins)} ${t("MET-mins/week")}"
                )
                GpaqTelemetryRow(
                    t("WHO Recommendation"),
                    if (meetsWho) t("Meets WHO recommendations") else t("Does not meet WHO recommendations")
                )
                GpaqTelemetryRow(
                    t("Avg Daily Activity"),
                    "${String.format(Locale.US, "%.0f", avgDailyMins)} ${t("mins/day")}"
                )
                GpaqTelemetryRow(
                    t("Daily Sitting (P16)"),
                    GpaqCalculator.formatMinutesCompact(sittingMins)
                )
                GpaqTelemetryRow(
                    t("Domain Split"),
                    "${t("Work")} ${String.format(Locale.US, "%.0f", latest?.percentWork ?: patient.gpaqWorkPercent)}% • ${t("Travel")} ${String.format(Locale.US, "%.0f", latest?.percentTravel ?: patient.gpaqTravelPercent)}% • ${t("Recreation")} ${String.format(Locale.US, "%.0f", latest?.percentRecreation ?: patient.gpaqRecreationPercent)}%"
                )
            }
        }
    }
}

@Composable
private fun GpaqTelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, fontSize = 13.sp, color = Slate600, modifier = Modifier.weight(0.45f))
        Text(text = value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Slate900, modifier = Modifier.weight(0.55f))
    }
}
