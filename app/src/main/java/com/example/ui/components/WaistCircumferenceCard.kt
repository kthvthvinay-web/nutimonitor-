package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.LocalLocalizationManager
import com.example.data.model.User
import com.example.data.model.WaistCircumferenceHelper
import com.example.data.model.WaistCircumferenceLog
import com.example.ui.theme.*
import java.util.Locale

@Composable
fun DoctorWaistCircumferenceCard(
    patient: User,
    logs: List<WaistCircumferenceLog>,
    onSaveWaist: (waistCm: Double, notes: String, timestamp: Long) -> Unit
) {
    val locManager = LocalLocalizationManager.current
    val context = LocalContext.current
    fun t(key: String): String = locManager.translate(key)

    val sortedLogs = remember(logs) { logs.sortedByDescending { it.timestamp } }
    val currentWeekKey = remember { WaistCircumferenceHelper.getWeekKey() }
    val currentWeekLog = remember(sortedLogs, currentWeekKey) {
        sortedLogs.firstOrNull { it.weekKey == currentWeekKey }
    }
    val loggedThisWeek = currentWeekLog != null
    val latestLog = sortedLogs.firstOrNull()
    val previousLog = sortedLogs.getOrNull(1)
    val latestCm = latestLog?.waistCm ?: patient.latestWaistCm.takeIf { it > 0.0 }
    val weeklyDelta = if (latestLog != null && previousLog != null) {
        Math.round((latestLog.waistCm - previousLog.waistCm) * 10.0) / 10.0
    } else null

    var showEntryDialog by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = AppWhite),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Slate100),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("doctor_waist_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = Blue50,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Straighten,
                                contentDescription = t("Weekly Waist Circumference"),
                                tint = Blue600,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = t("Weekly Waist Circumference"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Slate900
                        )
                        Text(
                            text = "${patient.name} • cm",
                            fontSize = 11.sp,
                            color = Slate500
                        )
                    }
                }

                // Weekly Status Pill
                Surface(
                    color = if (loggedThisWeek) GreenBg else YellowBg,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.testTag("waist_status_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (loggedThisWeek) Icons.Default.CheckCircle else Icons.Default.Schedule,
                            contentDescription = if (loggedThisWeek) t("Logged this week") else t("Due this week"),
                            tint = if (loggedThisWeek) GreenText else YellowText,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (loggedThisWeek) t("Logged this week") else t("Due this week"),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (loggedThisWeek) GreenText else YellowText
                        )
                    }
                }
            }

            // Latest Measurement Summary Box
            Surface(
                color = Slate50,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Slate100),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = t("Latest Measurement"),
                            fontSize = 11.sp,
                            color = Slate500,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (latestCm != null) "${WaistCircumferenceHelper.formatCm(latestCm)} cm" else t("Not recorded yet"),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (latestCm != null) Slate900 else Slate400,
                            modifier = Modifier.testTag("waist_latest_value")
                        )
                        if (latestLog != null) {
                            Text(
                                text = "${latestLog.date} • ${latestLog.weekKey}",
                                fontSize = 11.sp,
                                color = Slate500
                            )
                        }
                    }

                    if (weeklyDelta != null) {
                        val deltaColor: Color = when {
                            weeklyDelta < 0.0 -> GreenText
                            weeklyDelta > 0.0 -> RedText
                            else -> Slate600
                        }
                        val deltaBg: Color = when {
                            weeklyDelta < 0.0 -> GreenBg
                            weeklyDelta > 0.0 -> RedBg
                            else -> Slate100
                        }
                        val deltaPrefix = if (weeklyDelta > 0.0) "+" else ""
                        Surface(
                            color = deltaBg,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "$deltaPrefix${WaistCircumferenceHelper.formatCm(weeklyDelta)} cm",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = deltaColor
                                )
                                Text(
                                    text = t("vs last week"),
                                    fontSize = 9.sp,
                                    color = deltaColor
                                )
                            }
                        }
                    }
                }
            }

            // Primary Action Button
            Button(
                onClick = { showEntryDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = Blue600),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("waist_log_open_btn")
            ) {
                Icon(
                    imageVector = if (loggedThisWeek) Icons.Default.Edit else Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (loggedThisWeek) t("Update This Week") else t("Log Waist (cm)"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Weekly History List
            if (sortedLogs.isNotEmpty()) {
                HorizontalDivider(color = Slate100)
                Text(
                    text = t("Weekly History"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Slate800
                )

                val visibleLogs = sortedLogs.take(8)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleLogs.forEachIndexed { idx, entry ->
                        val prev = sortedLogs.getOrNull(idx + 1)
                        val diff = if (prev != null) {
                            Math.round((entry.waistCm - prev.waistCm) * 10.0) / 10.0
                        } else null

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${entry.date}  •  ${entry.weekKey}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Slate800
                                )
                                if (entry.notes.isNotBlank()) {
                                    Text(
                                        text = entry.notes,
                                        fontSize = 11.sp,
                                        color = Slate500
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (diff != null) {
                                    val prefix = if (diff > 0.0) "+" else ""
                                    val color = when {
                                        diff < 0.0 -> GreenText
                                        diff > 0.0 -> RedText
                                        else -> Slate500
                                    }
                                    Text(
                                        text = "$prefix${WaistCircumferenceHelper.formatCm(diff)} cm",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = color
                                    )
                                }
                                Text(
                                    text = "${WaistCircumferenceHelper.formatCm(entry.waistCm)} cm",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Slate900
                                )
                            }
                        }
                        if (idx < visibleLogs.lastIndex) {
                            HorizontalDivider(color = Slate100)
                        }
                    }
                }
            }
        }
    }

    if (showEntryDialog) {
        WaistCircumferenceEntryDialog(
            patient = patient,
            currentWeekLog = currentWeekLog,
            onDismiss = { showEntryDialog = false },
            onSaveWaist = { waistCm, notes, timestamp ->
                onSaveWaist(waistCm, notes, timestamp)
                showEntryDialog = false
            }
        )
    }
}

@Composable
fun WaistCircumferenceEntryDialog(
    patient: User,
    currentWeekLog: WaistCircumferenceLog?,
    onDismiss: () -> Unit,
    onSaveWaist: (waistCm: Double, notes: String, timestamp: Long) -> Unit
) {
    val locManager = LocalLocalizationManager.current
    val context = LocalContext.current
    fun t(key: String): String = locManager.translate(key)

    val loggedThisWeek = currentWeekLog != null
    val nowMillis = remember { System.currentTimeMillis() }
    val todayIso = remember(nowMillis) { WaistCircumferenceHelper.formatDateIso(nowMillis) }
    val weekKey = remember(nowMillis) { WaistCircumferenceHelper.getWeekKey(nowMillis) }
    var waistText by remember(currentWeekLog) {
        mutableStateOf(
            if (currentWeekLog != null) {
                WaistCircumferenceHelper.formatCm(currentWeekLog.waistCm)
            } else {
                ""
            }
        )
    }
    var notesText by remember(currentWeekLog) {
        mutableStateOf(currentWeekLog?.notes ?: "")
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppWhite,
        title = {
            Text(
                text = if (loggedThisWeek) t("Update This Week") else t("Log Waist (cm)"),
                fontWeight = FontWeight.Bold,
                color = Slate900
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    color = Blue50,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = patient.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Slate900
                        )
                        Text(
                            text = "${t("Date")}: $todayIso  •  ${t("Week")}: $weekKey",
                            fontSize = 11.sp,
                            color = Blue700
                        )
                    }
                }

                OutlinedTextField(
                    value = waistText,
                    onValueChange = {
                        waistText = it
                        errorMessage = null
                    },
                    label = { Text(t("Waist Circumference (cm)")) },
                    placeholder = { Text("e.g. 88.5") },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = if (errorMessage != null) {
                        { Text(errorMessage!!, color = RedText) }
                    } else {
                        { Text("30.0 – 250.0 cm") }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("waist_cm_input")
                )

                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text(t("Clinical Notes (optional)")) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("waist_notes_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = WaistCircumferenceHelper.parseAndValidateCm(waistText)
                    if (parsed == null) {
                        errorMessage = t("Please enter a valid waist circumference between 30 and 250 cm.")
                        return@Button
                    }
                    onSaveWaist(parsed, notesText.trim(), nowMillis)
                    Toast.makeText(
                        context,
                        "${t("Waist circumference saved.")} (${String.format(Locale.US, "%.1f", parsed)} cm)",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                colors = ButtonDefaults.buttonColors(containerColor = Blue600),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("waist_save_btn")
            ) {
                Text(t("Save"), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(t("Cancel"))
            }
        }
    )
}
