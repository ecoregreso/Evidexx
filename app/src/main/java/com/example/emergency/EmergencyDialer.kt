package com.example.emergency

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

internal fun emergencyDialIntent() = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "911", null))

internal fun openEmergencyDialer(context: Context) {
    try {
        context.startActivity(emergencyDialIntent())
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Use another phone to call 911. This device has no dialer.", Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "Open your phone’s Emergency SOS or dial 911 in Phone.", Toast.LENGTH_LONG).show()
    }
}
