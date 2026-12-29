package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CallSession
import com.example.ui.components.VIDEO_CALL_PERMISSIONS
import com.example.ui.components.hasVideoCallPermissions
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.AppViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoCallPermissionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun hasVideoCallPermissions_checksBothCameraAndMicrophone() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)

        shadowApp.denyPermissions(*VIDEO_CALL_PERMISSIONS)
        assertFalse(hasVideoCallPermissions(app))

        shadowApp.grantPermissions(Manifest.permission.CAMERA)
        assertFalse(hasVideoCallPermissions(app))

        shadowApp.grantPermissions(Manifest.permission.RECORD_AUDIO)
        assertTrue(hasVideoCallPermissions(app))
    }

    @Test
    fun videoCallScreen_showsPermissionPromptWhenActiveWithoutPermissions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(*VIDEO_CALL_PERMISSIONS)

        val locManager = LocalizationManager(app as Context)
        val viewModel = AppViewModel()
        val session = CallSession(
            id = 42L,
            doctorEmail = "doc@test.com",
            patientEmail = "pat@test.com",
            status = "ACTIVE",
            requestedBy = "PATIENT",
            roomName = "room-42"
        )

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLocalizationManager provides locManager) {
                MyApplicationTheme {
                    VideoCallScreen(
                        session = session,
                        role = "PATIENT",
                        viewModel = viewModel,
                        onDecline = {},
                        onAccept = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("video_allow_permissions_btn").assertIsDisplayed()
    }
}
