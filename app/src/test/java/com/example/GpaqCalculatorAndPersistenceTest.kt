package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.GpaqAssessment
import com.example.data.model.GpaqCalculator
import com.example.data.model.GpaqRawInput
import com.example.data.model.User
import com.example.ui.components.GpaqDashboardAndAssessmentCard
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.AppViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GpaqCalculatorAndPersistenceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun gpaqCalculator_computesOfficialWhoMetsAndThresholds() {
        val input = GpaqRawInput(
            p1VigorousWork = true,
            p2VigorousWorkDays = 2,
            p3aVigorousWorkHours = 1,
            p3bVigorousWorkMinutes = 0, // 2 * 60 * 8 = 960 MET-mins
            p7TravelActive = true,
            p8TravelDays = 3,
            p9aTravelHours = 0,
            p9bTravelMinutes = 20, // 3 * 20 * 4 = 240 MET-mins
            p16aSittingHours = 4,
            p16bSittingMinutes = 30
        )

        val eval = GpaqCalculator.evaluate(input)
        assertTrue(eval.isCleanValid)
        assertEquals(1200.0, eval.totalWeeklyMetMinutes, 0.01)
        assertTrue(eval.meetsWhoRecommendations)
        assertEquals("Meets WHO recommendations", eval.whoClassification)
        assertEquals(270, eval.sittingMinutesPerDay)
        assertEquals(180, eval.totalWeeklyActiveMinutes)

        val lowInput = GpaqRawInput(
            p13ModerateRecreation = true,
            p14ModerateRecreationDays = 2,
            p15aModerateRecreationHours = 0,
            p15bModerateRecreationMinutes = 30 // 2 * 30 * 4 = 240 MET-mins
        )
        val lowEval = GpaqCalculator.evaluate(lowInput)
        assertTrue(lowEval.isCleanValid)
        assertEquals(240.0, lowEval.totalWeeklyMetMinutes, 0.01)
        assertFalse(lowEval.meetsWhoRecommendations)
        assertEquals("Does not meet WHO recommendations", lowEval.whoClassification)
    }

    @Test
    fun roomDatabase_persistsGpaqAssessmentAndPatientMetValue() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val patientEmail = "patient.gpaq@test.com"
            db.userDao().insertUser(
                User(
                    email = patientEmail,
                    name = "Test Patient",
                    role = "PATIENT",
                    passwordHash = "pass",
                    approved = true
                )
            )

            val eval = GpaqCalculator.evaluate(
                GpaqRawInput(
                    p7TravelActive = true,
                    p8TravelDays = 5,
                    p9aTravelHours = 0,
                    p9bTravelMinutes = 30, // 5 * 30 * 4 = 600 MET-mins
                    p16aSittingHours = 3,
                    p16bSittingMinutes = 0
                )
            )
            assertTrue(eval.isCleanValid)

            val now = System.currentTimeMillis()
            db.gpaqAssessmentDao().insertAssessment(
                GpaqAssessment(
                    patientEmail = patientEmail,
                    p7TravelActive = true,
                    p8TravelDays = 5,
                    p9aTravelHours = 0,
                    p9bTravelMinutes = 30,
                    p16aSittingHours = 3,
                    p16bSittingMinutes = 0,
                    totalWeeklyMetMinutes = eval.totalWeeklyMetMinutes,
                    meetsWhoRecommendations = eval.meetsWhoRecommendations,
                    whoClassification = eval.whoClassification,
                    totalWeeklyActiveMinutes = eval.totalWeeklyActiveMinutes,
                    avgDailyActiveMinutes = eval.avgDailyActiveMinutes,
                    travelAvgDailyMinutes = eval.travelAvgDailyMinutes,
                    percentTravel = eval.percentTravel,
                    didTravelActivity = true,
                    sittingMinutesPerDay = eval.sittingMinutesPerDay,
                    timestamp = now
                )
            )

            val patient = db.userDao().getUserDirect(patientEmail)!!
            db.userDao().updateUser(
                patient.copy(
                    gpaqMetMinutesPerWeek = eval.totalWeeklyMetMinutes,
                    gpaqMeetsWho = eval.meetsWhoRecommendations,
                    gpaqCategory = eval.whoClassification,
                    lastGpaqTimestamp = now
                )
            )

            val latest = db.gpaqAssessmentDao().getLatestAssessmentForPatientDirect(patientEmail)
            assertNotNull(latest)
            assertEquals(600.0, latest!!.totalWeeklyMetMinutes, 0.01)

            val updatedUser = db.userDao().getUserDirect(patientEmail)!!
            assertEquals(600.0, updatedUser.gpaqMetMinutesPerWeek, 0.01)
            assertTrue(updatedUser.gpaqMeetsWho)
        } finally {
            db.close()
        }
    }

    @Test
    fun patientGpaqCard_displaysComputedMetValueAfterCompletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val locManager = LocalizationManager(context)
        val viewModel = AppViewModel()
        val now = System.currentTimeMillis()
        val patient = User(
            email = "patient@test.com",
            name = "Patient One",
            role = "PATIENT",
            passwordHash = "pass",
            approved = true,
            gpaqMetMinutesPerWeek = 1200.0,
            gpaqMeetsWho = true,
            gpaqCategory = "Meets WHO recommendations",
            gpaqAvgDailyActiveMins = 26.0,
            gpaqSittingMinutesPerDay = 240,
            lastGpaqTimestamp = now
        )
        val assessment = GpaqAssessment(
            id = 1L,
            patientEmail = patient.email,
            totalWeeklyMetMinutes = 1200.0,
            meetsWhoRecommendations = true,
            whoClassification = "Meets WHO recommendations",
            totalWeeklyActiveMinutes = 180,
            avgDailyActiveMinutes = 25.7,
            percentWork = 80.0,
            percentTravel = 20.0,
            percentRecreation = 0.0,
            didVigorousActivity = true,
            sittingMinutesPerDay = 240,
            timestamp = now
        )

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLocalizationManager provides locManager) {
                MyApplicationTheme {
                    GpaqDashboardAndAssessmentCard(
                        user = patient,
                        assessments = listOf(assessment),
                        viewModel = viewModel
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("1200").assertIsDisplayed()
        composeTestRule.onNodeWithText("MET-mins/week").assertIsDisplayed()
        composeTestRule.onNodeWithText("Meets WHO (≥600)").assertIsDisplayed()
    }
}
