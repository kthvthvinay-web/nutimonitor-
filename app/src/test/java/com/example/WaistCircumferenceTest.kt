package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.User
import com.example.data.model.WaistCircumferenceHelper
import com.example.data.model.WaistCircumferenceLog
import com.example.ui.components.DoctorWaistCircumferenceCard
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WaistCircumferenceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun helper_validatesRangeAndFormatsWeekKeyAndDate() {
        assertEquals(88.5, WaistCircumferenceHelper.parseAndValidateCm("88.5"))
        assertEquals(90.3, WaistCircumferenceHelper.parseAndValidateCm("90,26"))
        assertNull(WaistCircumferenceHelper.parseAndValidateCm(""))
        assertNull(WaistCircumferenceHelper.parseAndValidateCm("abc"))
        assertNull(WaistCircumferenceHelper.parseAndValidateCm("10"))
        assertNull(WaistCircumferenceHelper.parseAndValidateCm("300"))

        val ts = 1766016000000L // 2025-12-18 UTC-ish
        val dateStr = WaistCircumferenceHelper.formatDateIso(ts)
        val weekKey = WaistCircumferenceHelper.getWeekKey(ts)
        assertTrue(dateStr.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
        assertTrue(weekKey.matches(Regex("\\d{4}-W\\d{2}")))
    }

    @Test
    fun roomDatabase_persistsAndUpdatesWeeklyWaistLogPerWeek() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val email = "patient.waist@test.com"
            val dao = db.waistCircumferenceDao()

            // Week 1
            val week1 = WaistCircumferenceLog(
                patientEmail = email,
                doctorEmail = "doc@test.com",
                waistCm = 92.0,
                date = "2026-12-11",
                weekKey = "2026-W50",
                notes = "Baseline",
                timestamp = 1000L
            )
            dao.insertOrUpdateLog(week1)

            // Week 2 initial
            val week2 = WaistCircumferenceLog(
                patientEmail = email,
                doctorEmail = "doc@test.com",
                waistCm = 90.5,
                date = "2026-12-18",
                weekKey = "2026-W51",
                notes = "Checkup",
                timestamp = 2000L
            )
            val id2 = dao.insertOrUpdateLog(week2)

            // Updating same week should keep 1 entry per weekKey
            dao.insertOrUpdateLog(week2.copy(id = id2, waistCm = 89.5, notes = "Rechecked"))

            val logs = dao.getLogsForPatientDirect(email)
            assertEquals(2, logs.size)
            assertEquals(89.5, logs.first().waistCm, 0.01)
            assertEquals("2026-12-18", logs.first().date)
            assertEquals("Rechecked", logs.first().notes)

            val byWeek = dao.getLogForWeek(email, "2026-W50")
            assertNotNull(byWeek)
            assertEquals(92.0, byWeek!!.waistCm, 0.01)
        } finally {
            db.close()
        }
    }

    @Test
    fun doctorWaistCard_allowsSavingValidMeasurementAndShowsLatestValue() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val locManager = LocalizationManager(context)
        val patient = User(
            email = "patient@test.com",
            name = "Asha",
            role = "PATIENT",
            passwordHash = "pass",
            approved = true
        )
        var savedCm: Double? = null
        var savedNotes: String? = null
        var savedTimestamp: Long? = null

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLocalizationManager provides locManager) {
                MyApplicationTheme {
                    DoctorWaistCircumferenceCard(
                        patient = patient,
                        logs = emptyList(),
                        onSaveWaist = { cm, notes, ts ->
                            savedCm = cm
                            savedNotes = notes
                            savedTimestamp = ts
                        }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("waist_status_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Due this week").assertIsDisplayed()
        composeTestRule.onNodeWithTag("waist_log_open_btn").performClick()

        composeTestRule.onNodeWithTag("waist_cm_input").performTextInput("87.5")
        composeTestRule.onNodeWithTag("waist_notes_input").performTextInput("Follow-up")
        composeTestRule.onNodeWithTag("waist_save_btn").performClick()

        assertEquals(87.5, savedCm ?: 0.0, 0.01)
        assertEquals("Follow-up", savedNotes)
        assertNotNull(savedTimestamp)
    }
}
