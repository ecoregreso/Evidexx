package com.example.emergency

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.example.EviddexApplication
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

internal enum class LocationIssue(val message: String, val settingsLabel: String) {
    DEVICE_OFF("Turn on Location Services to include your location in an emergency message.", "Location settings"),
    ACCESS_MISSING("Allow location access for Eviddex to include your location in an emergency message.", "App permissions");

    fun settingsIntent(context: Context) = when (this) {
        DEVICE_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        ACCESS_MISSING -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }
}

/** Checks device settings and runtime grants for signed-in users without requesting a position. */
internal class LocationReminders(private val context: Context) {
    private val accountState = MutableStateFlow<String?>(null)
    val account = accountState.asStateFlow()
    private val issueState = MutableStateFlow<LocationIssue?>(null)
    val issue = issueState.asStateFlow()
    private val preferences = context.getSharedPreferences("eviddex_location_reminders", Context.MODE_PRIVATE)
    private val notifications = NotificationManagerCompat.from(context)

    init {
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { refresh() }
        }, IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun missingPermissions(): Array<String> = buildList {
        if (!hasLocationPermission()) {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    @Synchronized
    fun onAccountChanged(uid: String?) {
        val previous = accountState.value
        if (uid != previous) {
            if (previous != null) clearReminder()
            accountState.value = uid
            val work = WorkManager.getInstance(context)
            if (uid == null) work.cancelUniqueWork(WORK_NAME)
            else work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<LocationReminderWorker>(15, TimeUnit.MINUTES).build())
        }
        refresh()
    }

    @Synchronized
    fun refresh() {
        val locationManager = context.getSystemService(LocationManager::class.java)
        val currentIssue = when {
            accountState.value == null -> null
            locationManager == null || !LocationManagerCompat.isLocationEnabled(locationManager) -> LocationIssue.DEVICE_OFF
            !hasLocationPermission() -> LocationIssue.ACCESS_MISSING
            else -> null
        }
        issueState.value = currentIssue
        if (currentIssue == null) {
            clearReminder()
            return
        }
        if (preferences.getString("notifiedIssue", null) == currentIssue.name || !notifications.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Location reminders", NotificationManager.IMPORTANCE_LOW))
            if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        }
        val destination = PendingIntent.getActivity(context, ID, currentIssue.settingsIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_emergency)
            .setContentTitle("Eviddex location reminder")
            .setContentText(currentIssue.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(currentIssue.message))
            .setContentIntent(destination)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        notifications.notify(ID, notification)
        preferences.edit().putString("notifiedIssue", currentIssue.name).apply()
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun clearReminder() {
        if (!preferences.contains("notifiedIssue")) return
        notifications.cancel(ID)
        preferences.edit().remove("notifiedIssue").apply()
    }

    private companion object {
        const val WORK_NAME = "eviddex-location-reminder"
        const val CHANNEL = "location-reminders"
        const val ID = 1002
    }
}

class LocationReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        (applicationContext as EviddexApplication).locationReminders.refresh()
        return Result.success()
    }
}
