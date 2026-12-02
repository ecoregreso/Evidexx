package com.example

import android.Manifest
import android.app.NotificationManager
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.example.emergency.LocationIssue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class LocationReminderTest {
    @Test fun deviceLocationChangesNotifyAndRecoverWithNoActivityOpen() = runBlocking {
        assumeTrue("Dedicated disposable emulator only", InstrumentationRegistry.getArguments().getString("productionVerification") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as EviddexApplication
        val notifications = app.getSystemService(NotificationManager::class.java)
        val location = app.getSystemService(LocationManager::class.java)
        val wasEnabled = location.isLocationEnabled
        val reminders = app.locationReminders
        val previousAccount = reminders.account.value
        fun setLocation(enabled: Boolean) {
            val command = "cmd location set-location-enabled $enabled"
            val result = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
            assertEquals(result, enabled, location.isLocationEnabled)
        }
        suspend fun awaitReminder(present: Boolean) = withTimeout(15_000) {
            while (notifications.activeNotifications.any { it.notification.channelId == "location-reminders" } != present) delay(100)
        }

        listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, it)
        }
        try {
            setLocation(true)
            instrumentation.runOnMainSync { reminders.onAccountChanged("location-reminder-fixture") }
            setLocation(false)
            awaitReminder(true)
            assertEquals(LocationIssue.DEVICE_OFF, reminders.issue.value)

            setLocation(true)
            awaitReminder(false)
            assertEquals(null, reminders.issue.value)

            setLocation(false)
            awaitReminder(true)
            instrumentation.runOnMainSync { reminders.onAccountChanged(null) }
            awaitReminder(false)
        } finally {
            instrumentation.runOnMainSync { reminders.onAccountChanged(previousAccount) }
            setLocation(wasEnabled)
        }
    }
}
