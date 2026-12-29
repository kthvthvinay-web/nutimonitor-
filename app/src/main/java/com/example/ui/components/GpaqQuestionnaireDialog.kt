package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.LocalLocalizationManager
import com.example.data.model.GpaqCalculator
import com.example.data.model.GpaqEvaluationResult
import com.example.data.model.GpaqRawInput
import com.example.ui.theme.*

@Composable
fun GpaqQuestionnaireDialog(
    initialInput: GpaqRawInput = GpaqRawInput(),
    onDismiss: () -> Unit,
    onSubmit: (GpaqRawInput) -> Unit
) {
    val locManager = LocalLocalizationManager.current
    fun t(key: String): String = locManager.translate(key)

    var step by remember { mutableIntStateOf(0) } // 0: Work (P1-P6), 1: Travel (P7-P9), 2: Recreation (P10-P15), 3: Sitting (P16)

    // P1-P6 Work
    var p1Yes by remember { mutableStateOf(initialInput.p1VigorousWork) }
    var p2Days by remember { mutableIntStateOf(initialInput.p2VigorousWorkDays) }
    var p3HrsText by remember { mutableStateOf(if (initialInput.p3aVigorousWorkHours > 0) initialInput.p3aVigorousWorkHours.toString() else "") }
    var p3MinsText by remember { mutableStateOf(if (initialInput.p3bVigorousWorkMinutes > 0) initialInput.p3bVigorousWorkMinutes.toString() else "") }

    var p4Yes by remember { mutableStateOf(initialInput.p4ModerateWork) }
    var p5Days by remember { mutableIntStateOf(initialInput.p5ModerateWorkDays) }
    var p6HrsText by remember { mutableStateOf(if (initialInput.p6aModerateWorkHours > 0) initialInput.p6aModerateWorkHours.toString() else "") }
    var p6MinsText by remember { mutableStateOf(if (initialInput.p6bModerateWorkMinutes > 0) initialInput.p6bModerateWorkMinutes.toString() else "") }

    // P7-P9 Travel
    var p7Yes by remember { mutableStateOf(initialInput.p7TravelActive) }
    var p8Days by remember { mutableIntStateOf(initialInput.p8TravelDays) }
    var p9HrsText by remember { mutableStateOf(if (initialInput.p9aTravelHours > 0) initialInput.p9aTravelHours.toString() else "") }
    var p9MinsText by remember { mutableStateOf(if (initialInput.p9bTravelMinutes > 0) initialInput.p9bTravelMinutes.toString() else "") }

    // P10-P15 Recreation
    var p10Yes by remember { mutableStateOf(initialInput.p10VigorousRecreation) }
    var p11Days by remember { mutableIntStateOf(initialInput.p11VigorousRecreationDays) }
    var p12HrsText by remember { mutableStateOf(if (initialInput.p12aVigorousRecreationHours > 0) initialInput.p12aVigorousRecreationHours.toString() else "") }
    var p12MinsText by remember { mutableStateOf(if (initialInput.p12bVigorousRecreationMinutes > 0) initialInput.p12bVigorousRecreationMinutes.toString() else "") }

    var p13Yes by remember { mutableStateOf(initialInput.p13ModerateRecreation) }
    var p14Days by remember { mutableIntStateOf(initialInput.p14ModerateRecreationDays) }
    var p15HrsText by remember { mutableStateOf(if (initialInput.p15aModerateRecreationHours > 0) initialInput.p15aModerateRecreationHours.toString() else "") }
    var p15MinsText by remember { mutableStateOf(if (initialInput.p15bModerateRecreationMinutes > 0) initialInput.p15bModerateRecreationMinutes.toString() else "") }

    // P16 Sitting
    var p16HrsText by remember { mutableStateOf(if (initialInput.p16aSittingHours > 0) initialInput.p16aSittingHours.toString() else "") }
    var p16MinsText by remember { mutableStateOf(if (initialInput.p16bSittingMinutes > 0) initialInput.p16bSittingMinutes.toString() else "") }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingHighDurationEval by remember { mutableStateOf<Pair<GpaqRawInput, GpaqEvaluationResult>?>(null) }

    fun parseIntSafe(text: String): Int = text.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0

    fun buildCurrentInput(): GpaqRawInput = GpaqRawInput(
        p1VigorousWork = p1Yes,
        p2VigorousWorkDays = if (p1Yes) p2Days else 0,
        p3aVigorousWorkHours = if (p1Yes) parseIntSafe(p3HrsText) else 0,
        p3bVigorousWorkMinutes = if (p1Yes) parseIntSafe(p3MinsText) else 0,
        p4ModerateWork = p4Yes,
        p5ModerateWorkDays = if (p4Yes) p5Days else 0,
        p6aModerateWorkHours = if (p4Yes) parseIntSafe(p6HrsText) else 0,
        p6bModerateWorkMinutes = if (p4Yes) parseIntSafe(p6MinsText) else 0,
        p7TravelActive = p7Yes,
        p8TravelDays = if (p7Yes) p8Days else 0,
        p9aTravelHours = if (p7Yes) parseIntSafe(p9HrsText) else 0,
        p9bTravelMinutes = if (p7Yes) parseIntSafe(p9MinsText) else 0,
        p10VigorousRecreation = p10Yes,
        p11VigorousRecreationDays = if (p10Yes) p11Days else 0,
        p12aVigorousRecreationHours = if (p10Yes) parseIntSafe(p12HrsText) else 0,
        p12bVigorousRecreationMinutes = if (p10Yes) parseIntSafe(p12MinsText) else 0,
        p13ModerateRecreation = p13Yes,
        p14ModerateRecreationDays = if (p13Yes) p14Days else 0,
        p15aModerateRecreationHours = if (p13Yes) parseIntSafe(p15HrsText) else 0,
        p15bModerateRecreationMinutes = if (p13Yes) parseIntSafe(p15MinsText) else 0,
        p16aSittingHours = parseIntSafe(p16HrsText),
        p16bSittingMinutes = parseIntSafe(p16MinsText)
    )

    fun validateCurrentStep(): Boolean {
        val current = buildCurrentInput()
        val eval = GpaqCalculator.evaluate(current)
        errorMessage = when (step) {
            0 -> listOfNotNull(eval.workVigorous.errorKey, eval.workModerate.errorKey).firstOrNull()
            1 -> eval.travel.errorKey
            2 -> listOfNotNull(eval.recVigorous.errorKey, eval.recModerate.errorKey).firstOrNull()
            3 -> if (!eval.sittingValid) eval.validationErrors.lastOrNull() else null
            else -> null
        }
        return errorMessage == null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f),
            shape = RoundedCornerShape(24.dp),
            color = AppWhite
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(color = Blue50, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = t("WHO GPAQ Assessment"),
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = Slate900
                            )
                            Text(
                                text = "${t("Step")} ${step + 1} / 4",
                                fontSize = 12.sp,
                                color = Blue600,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("gpaq_close_button")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = t("Close"), tint = Slate700)
                        }
                    }
                }

                LinearProgressIndicator(
                    progress = { (step + 1) / 4f },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = Blue600,
                    trackColor = Slate200
                )

                // Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (step) {
                        0 -> {
                            // Step 1: Work (P1-P6)
                            GpaqIntroBanner(
                                icon = Icons.Default.Work,
                                title = t("Domain 1: Activity at Work (P1–P6)"),
                                body = t("GPAQ_OPENING_STATEMENT")
                            )

                            GpaqYesNoDomainBlock(
                                codeLabel = "P1–P3",
                                question = t("GPAQ_P1_QUESTION"),
                                showCardTitle = t("Show Card Examples"),
                                showCardExamples = t("GPAQ_P1_SHOWCARD"),
                                isYes = p1Yes,
                                onYesChange = {
                                    p1Yes = it
                                    if (!it) { p2Days = 0; p3HrsText = ""; p3MinsText = "" }
                                    errorMessage = null
                                },
                                skipNote = t("If No, skips directly to P4"),
                                daysLabel = t("GPAQ_P2_DAYS"),
                                selectedDays = p2Days,
                                onDaysSelect = { p2Days = it; errorMessage = null },
                                timeLabel = t("GPAQ_P3_TIME"),
                                hoursText = p3HrsText,
                                minutesText = p3MinsText,
                                onHoursChange = { p3HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                onMinutesChange = { p3MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                yesTag = "gpaq_p1_yes",
                                noTag = "gpaq_p1_no"
                            )

                            GpaqYesNoDomainBlock(
                                codeLabel = "P4–P6",
                                question = t("GPAQ_P4_QUESTION"),
                                showCardTitle = t("Show Card Examples"),
                                showCardExamples = t("GPAQ_P4_SHOWCARD"),
                                isYes = p4Yes,
                                onYesChange = {
                                    p4Yes = it
                                    if (!it) { p5Days = 0; p6HrsText = ""; p6MinsText = "" }
                                    errorMessage = null
                                },
                                skipNote = t("If No, skips directly to P7 (Travel)"),
                                daysLabel = t("GPAQ_P5_DAYS"),
                                selectedDays = p5Days,
                                onDaysSelect = { p5Days = it; errorMessage = null },
                                timeLabel = t("GPAQ_P6_TIME"),
                                hoursText = p6HrsText,
                                minutesText = p6MinsText,
                                onHoursChange = { p6HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                onMinutesChange = { p6MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                yesTag = "gpaq_p4_yes",
                                noTag = "gpaq_p4_no"
                            )
                        }
                        1 -> {
                            // Step 2: Travel (P7-P9)
                            GpaqIntroBanner(
                                icon = Icons.Default.DirectionsBike,
                                title = t("Domain 2: Travel to and from places (P7–P9)"),
                                body = t("GPAQ_TRAVEL_INTRO")
                            )

                            GpaqYesNoDomainBlock(
                                codeLabel = "P7–P9",
                                question = t("GPAQ_P7_QUESTION"),
                                showCardTitle = t("Show Card Examples"),
                                showCardExamples = t("GPAQ_P7_SHOWCARD"),
                                isYes = p7Yes,
                                onYesChange = {
                                    p7Yes = it
                                    if (!it) { p8Days = 0; p9HrsText = ""; p9MinsText = "" }
                                    errorMessage = null
                                },
                                skipNote = t("If No, skips directly to P10 (Recreation)"),
                                daysLabel = t("GPAQ_P8_DAYS"),
                                selectedDays = p8Days,
                                onDaysSelect = { p8Days = it; errorMessage = null },
                                timeLabel = t("GPAQ_P9_TIME"),
                                hoursText = p9HrsText,
                                minutesText = p9MinsText,
                                onHoursChange = { p9HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                onMinutesChange = { p9MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                yesTag = "gpaq_p7_yes",
                                noTag = "gpaq_p7_no"
                            )
                        }
                        2 -> {
                            // Step 3: Recreation (P10-P15)
                            GpaqIntroBanner(
                                icon = Icons.Default.FitnessCenter,
                                title = t("Domain 3: Recreational Activities (P10–P15)"),
                                body = t("GPAQ_RECREATION_INTRO")
                            )

                            GpaqYesNoDomainBlock(
                                codeLabel = "P10–P12",
                                question = t("GPAQ_P10_QUESTION"),
                                showCardTitle = t("Show Card Examples"),
                                showCardExamples = t("GPAQ_P10_SHOWCARD"),
                                isYes = p10Yes,
                                onYesChange = {
                                    p10Yes = it
                                    if (!it) { p11Days = 0; p12HrsText = ""; p12MinsText = "" }
                                    errorMessage = null
                                },
                                skipNote = t("If No, skips directly to P13"),
                                daysLabel = t("GPAQ_P11_DAYS"),
                                selectedDays = p11Days,
                                onDaysSelect = { p11Days = it; errorMessage = null },
                                timeLabel = t("GPAQ_P12_TIME"),
                                hoursText = p12HrsText,
                                minutesText = p12MinsText,
                                onHoursChange = { p12HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                onMinutesChange = { p12MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                yesTag = "gpaq_p10_yes",
                                noTag = "gpaq_p10_no"
                            )

                            GpaqYesNoDomainBlock(
                                codeLabel = "P13–P15",
                                question = t("GPAQ_P13_QUESTION"),
                                showCardTitle = t("Show Card Examples"),
                                showCardExamples = t("GPAQ_P13_SHOWCARD"),
                                isYes = p13Yes,
                                onYesChange = {
                                    p13Yes = it
                                    if (!it) { p14Days = 0; p15HrsText = ""; p15MinsText = "" }
                                    errorMessage = null
                                },
                                skipNote = t("If No, skips directly to P16 (Sitting Time)"),
                                daysLabel = t("GPAQ_P14_DAYS"),
                                selectedDays = p14Days,
                                onDaysSelect = { p14Days = it; errorMessage = null },
                                timeLabel = t("GPAQ_P15_TIME"),
                                hoursText = p15HrsText,
                                minutesText = p15MinsText,
                                onHoursChange = { p15HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                onMinutesChange = { p15MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                yesTag = "gpaq_p13_yes",
                                noTag = "gpaq_p13_no"
                            )
                        }
                        3 -> {
                            // Step 4: Sedentary Behaviour (P16)
                            GpaqIntroBanner(
                                icon = Icons.Default.Weekend,
                                title = t("Domain 4: Sedentary Behaviour (P16)"),
                                body = t("GPAQ_SEDENTARY_INTRO")
                            )

                            Card(
                                colors = CardDefaults.cardColors(containerColor = Slate50),
                                border = BorderStroke(1.dp, Slate200),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = t("GPAQ_P16_QUESTION"),
                                        fontWeight = FontWeight.Bold,
                                        color = Slate900,
                                        fontSize = 14.sp
                                    )
                                    Surface(
                                        color = Blue50,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, Blue100)
                                    ) {
                                        Text(
                                            text = "${t("Show Card Examples")}: ${t("GPAQ_P16_SHOWCARD")}",
                                            fontSize = 12.sp,
                                            color = Blue800,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                    GpaqHoursMinutesRow(
                                        hoursText = p16HrsText,
                                        minutesText = p16MinsText,
                                        onHoursChange = { p16HrsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                        onMinutesChange = { p16MinsText = it.filter(Char::isDigit).take(2); errorMessage = null },
                                        hrsLabel = t("Hours (0-24)"),
                                        minsLabel = t("Minutes (0-59)")
                                    )
                                }
                            }

                            // Live Preview of Computed WHO Score before final submit
                            val previewEval = GpaqCalculator.evaluate(buildCurrentInput())
                            if (previewEval.isCleanValid) {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (previewEval.meetsWhoRecommendations) GreenBg else YellowBg
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        if (previewEval.meetsWhoRecommendations) GreenBorder else YellowBorder
                                    ),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = t("Computed WHO GPAQ Preview"),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Slate900
                                        )
                                        Text(
                                            text = "${String.format(java.util.Locale.US, "%.0f", previewEval.totalWeeklyMetMinutes)} ${t("MET-mins/week")}",
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (previewEval.meetsWhoRecommendations) GreenText else YellowText
                                        )
                                        Text(
                                            text = t(previewEval.whoClassification),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Slate800
                                        )
                                        Text(
                                            text = "${t("Avg Daily Activity")}: ${String.format(java.util.Locale.US, "%.0f", previewEval.avgDailyActiveMinutes)} ${t("mins/day")} • ${t("Sitting")}: ${GpaqCalculator.formatMinutesCompact(previewEval.sittingMinutesPerDay)}/${t("day")}",
                                            fontSize = 12.sp,
                                            color = Slate700
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (errorMessage != null) {
                        Surface(
                            color = RedBg,
                            border = BorderStroke(1.dp, RedBorder),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = RedText, modifier = Modifier.size(18.dp))
                                Text(text = t(errorMessage!!), color = RedText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Footer Buttons
                HorizontalDivider(color = Slate200)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (step > 0) {
                        OutlinedButton(
                            onClick = { errorMessage = null; step-- },
                            modifier = Modifier.weight(1f).height(48.dp).testTag("gpaq_back_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(t("Back"))
                        }
                    }
                    Button(
                        onClick = {
                            if (!validateCurrentStep()) return@Button
                            if (step < 3) {
                                step++
                            } else {
                                val finalInput = buildCurrentInput()
                                val eval = GpaqCalculator.evaluate(finalInput)
                                if (!eval.isCleanValid) {
                                    errorMessage = eval.validationErrors.firstOrNull()
                                } else if (eval.highDurationWarnings.isNotEmpty()) {
                                    // PDF pp. 7-9: Probe very high responses (>4 hrs/day) to verify
                                    pendingHighDurationEval = finalInput to eval
                                } else {
                                    onSubmit(finalInput)
                                }
                            }
                        },
                        modifier = Modifier.weight(1.4f).height(48.dp).testTag("gpaq_next_submit_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (step == 3) GreenText else Blue600)
                    ) {
                        Text(
                            text = if (step < 3) t("Continue") else t("Submit GPAQ Assessment"),
                            color = AppWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    // Over 4 Hours Verification Probe Dialog (WHO PDF pp. 7-9)
    pendingHighDurationEval?.let { (inputToConfirm, evalToConfirm) ->
        AlertDialog(
            onDismissRequest = { pendingHighDurationEval = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = YellowText) },
            title = { Text(t("Verify High Daily Duration (> 4 hrs)"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t("GPAQ_PROBE_OVER_4_HRS_MSG"), fontSize = 13.sp, color = Slate700)
                    evalToConfirm.highDurationWarnings.forEach { warn ->
                        Text("• ${t(warn)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Slate900)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingHighDurationEval = null
                        onSubmit(inputToConfirm)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenText)
                ) {
                    Text(t("Yes, Confirm & Save"), color = AppWhite)
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { pendingHighDurationEval = null }) {
                    Text(t("Edit Time"))
                }
            }
        )
    }
}

@Composable
private fun GpaqIntroBanner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String
) {
    Surface(
        color = Blue50,
        border = BorderStroke(1.dp, Blue100),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = Blue600, modifier = Modifier.size(20.dp))
                Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Blue800)
            }
            Text(text = body, fontSize = 12.sp, color = Slate700, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun GpaqYesNoDomainBlock(
    codeLabel: String,
    question: String,
    showCardTitle: String,
    showCardExamples: String,
    isYes: Boolean,
    onYesChange: (Boolean) -> Unit,
    skipNote: String,
    daysLabel: String,
    selectedDays: Int,
    onDaysSelect: (Int) -> Unit,
    timeLabel: String,
    hoursText: String,
    minutesText: String,
    onHoursChange: (String) -> Unit,
    onMinutesChange: (String) -> Unit,
    yesTag: String,
    noTag: String
) {
    val locManager = LocalLocalizationManager.current
    Card(
        colors = CardDefaults.cardColors(containerColor = Slate50),
        border = BorderStroke(1.dp, Slate200),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(color = Blue100, shape = RoundedCornerShape(6.dp)) {
                Text(
                    text = codeLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Blue800,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Text(text = question, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Slate900)

            Surface(
                color = AppWhite,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Slate200)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = AccentTeal, modifier = Modifier.size(16.dp))
                    Text(
                        text = "$showCardTitle: $showCardExamples",
                        fontSize = 12.sp,
                        color = Slate600,
                        lineHeight = 16.sp
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = isYes,
                    onClick = { onYesChange(true) },
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isYes) Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(locManager.translate("Yes"), fontWeight = FontWeight.Bold)
                        }
                    },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag(yesTag),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Blue600,
                        selectedLabelColor = AppWhite,
                        selectedLeadingIconColor = AppWhite
                    )
                )
                FilterChip(
                    selected = !isYes,
                    onClick = { onYesChange(false) },
                    label = { Text(locManager.translate("No"), fontWeight = FontWeight.Bold) },
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag(noTag),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Slate700,
                        selectedLabelColor = AppWhite
                    )
                )
            }

            if (!isYes) {
                Text(text = skipNote, fontSize = 11.sp, color = Slate500)
            } else {
                Text(text = daysLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Slate800)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    (1..7).forEach { day ->
                        val selected = selectedDays == day
                        FilledTonalButton(
                            onClick = { onDaysSelect(day) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (selected) Blue600 else AppWhite,
                                contentColor = if (selected) AppWhite else Slate800
                            ),
                            border = BorderStroke(1.dp, if (selected) Blue600 else Slate300)
                        ) {
                            Text("$day", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }

                Text(text = timeLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Slate800)
                GpaqHoursMinutesRow(
                    hoursText = hoursText,
                    minutesText = minutesText,
                    onHoursChange = onHoursChange,
                    onMinutesChange = onMinutesChange,
                    hrsLabel = locManager.translate("Hours (0-16)"),
                    minsLabel = locManager.translate("Minutes (0-59)")
                )
            }
        }
    }
}

@Composable
private fun GpaqHoursMinutesRow(
    hoursText: String,
    minutesText: String,
    onHoursChange: (String) -> Unit,
    onMinutesChange: (String) -> Unit,
    hrsLabel: String,
    minsLabel: String
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = hoursText,
            onValueChange = onHoursChange,
            label = { Text(hrsLabel, fontSize = 12.sp) },
            placeholder = { Text("0") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = minutesText,
            onValueChange = onMinutesChange,
            label = { Text(minsLabel, fontSize = 12.sp) },
            placeholder = { Text("30") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
    }
}
