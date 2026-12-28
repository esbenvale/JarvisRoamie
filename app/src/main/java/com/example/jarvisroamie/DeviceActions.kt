package com.example.jarvisroamie

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================================
// DEVICE ACTIONS
// ============================================================================

class DeviceActions(private val context: Context) {
    val fileFinder = FileFinder(context)

    fun openAppOrFile(targetName: String): String {
        val clean = targetName.lowercase(Locale.getDefault()).trim()

        if (
            Regex(
                ".*\\.(pdf|docx?|xlsx?|pptx?|txt|csv|jpg|jpeg|png|" +
                    "gif|mp4|mp3|wav|zip|apk)$"
            ).matches(clean)
        ) {
            return fileFinder.findAndOpenFile(clean)
        }

        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val match = apps.firstOrNull {
            it.loadLabel(packageManager).toString()
                .lowercase(Locale.getDefault()) == clean
        } ?: apps.firstOrNull {
            it.loadLabel(packageManager).toString()
                .lowercase(Locale.getDefault()).contains(clean)
        }

        return if (match != null) {
            val launchIntent =
                packageManager.getLaunchIntentForPackage(
                    match.activityInfo.packageName
                )?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            if (launchIntent != null) {
                context.startActivity(launchIntent)
                "Opening ${match.loadLabel(packageManager)}, sir."
            } else {
                "I found ${match.loadLabel(packageManager)}, but couldn't launch it."
            }
        } else {
            fileFinder.findAndOpenFile(clean)
        }
    }

    fun openDownloads(): String {
        return try {
            context.startActivity(
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening Downloads, sir."
        } catch (_: Exception) {
            "No Downloads application was found."
        }
    }

    fun openCamera(): String {
        return try {
            context.startActivity(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Camera engaged, sir."
        } catch (_: Exception) {
            openAppOrFile("camera")
        }
    }

    fun toggleFlashlight(on: Boolean): String {
        return try {
            val cameraManager = context.getSystemService(
                Context.CAMERA_SERVICE
            ) as CameraManager

            val cameraId = cameraManager.cameraIdList.firstOrNull {
                cameraManager.getCameraCharacteristics(it).get(
                    CameraCharacteristics.FLASH_INFO_AVAILABLE
                ) == true
            } ?: return "No flashlight hardware was detected."

            cameraManager.setTorchMode(cameraId, on)
            if (on) "Flashlight engaged, sir." else "Flashlight disengaged."
        } catch (_: Exception) {
            "The flashlight is unavailable right now."
        }
    }

    fun adjustVolume(action: String): String {
        val audioManager = context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

        return when (action) {
            "UP" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume raised, sir."
            }

            "DOWN" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume lowered, sir."
            }

            "MUTE" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_MUTE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Audio muted, sir."
            }

            "UNMUTE" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Audio restored, sir."
            }

            "MAX" -> {
                audioManager.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    audioManager.getStreamMaxVolume(
                        AudioManager.STREAM_MUSIC
                    ),
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume set to maximum, sir."
            }

            else -> "Audio unchanged."
        }
    }

    fun mediaControl(command: String): String {
        val audioManager = context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

        val keyCode = when (command) {
            "PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "PREV" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return "Unknown media command."
        }

        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        )
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_UP, keyCode)
        )

        return when (command) {
            "NEXT" -> "Skipping to the next track, sir."
            "PREV" -> "Returning to the previous track."
            else -> "Playback toggled, sir."
        }
    }

    fun setTimer(command: String): String {
        val number = Regex("\\d+").find(command)?.value?.toIntOrNull()
            ?: return "Please specify the timer duration, sir."

        val seconds = when {
            command.contains("hour") -> number * 3600
            command.contains("minute") -> number * 60
            else -> number
        }

        return try {
            context.startActivity(
                Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(
                        AlarmClock.EXTRA_MESSAGE,
                        "J.A.R.V.I.S. Timer"
                    )
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Timer set for $seconds seconds."
        } catch (_: Exception) {
            "No compatible clock application was found."
        }
    }

    fun setAlarm(command: String): String {
        val numbers = Regex("\\d+")
            .findAll(command)
            .map { it.value.toInt() }
            .toList()

        if (numbers.isEmpty()) {
            return "What time should I set the alarm for, sir?"
        }

        var hour = numbers[0]
        val minute = if (numbers.size > 1) numbers[1] else 0

        if (
            (command.contains("pm") || command.contains("p.m.")) &&
            hour < 12
        ) {
            hour += 12
        }

        if (
            (command.contains("am") || command.contains("a.m.")) &&
            hour == 12
        ) {
            hour = 0
        }

        return try {
            context.startActivity(
                Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(
                        AlarmClock.EXTRA_HOUR,
                        hour.coerceIn(0, 23)
                    )
                    putExtra(
                        AlarmClock.EXTRA_MINUTES,
                        minute.coerceIn(0, 59)
                    )
                    putExtra(
                        AlarmClock.EXTRA_MESSAGE,
                        "J.A.R.V.I.S. Alarm"
                    )
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Alarm set for %02d:%02d, sir.".format(
                hour.coerceIn(0, 23),
                minute.coerceIn(0, 59)
            )
        } catch (_: Exception) {
            "Unable to set the alarm."
        }
    }

    fun addCalendarEvent(title: String): String {
        return try {
            context.startActivity(
                Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(
                        CalendarContract.Events.TITLE,
                        title.ifBlank { "New Event" }
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening the calendar for '$title', sir."
        } catch (_: Exception) {
            "No calendar application was found."
        }
    }

    fun copyToClipboard(text: String): String {
        val clipboard = context.getSystemService(
            Context.CLIPBOARD_SERVICE
        ) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText("J.A.R.V.I.S.", text)
        )

        return "Copied, sir."
    }

    fun openSettingsPanel(type: String): String {
        val action = when (type) {
            "WIFI" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                } else {
                    Settings.ACTION_WIFI_SETTINGS
                }

            "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
            "SOUND" -> Settings.ACTION_SOUND_SETTINGS
            "LOCATION" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "BATTERY" -> Intent.ACTION_POWER_USAGE_SUMMARY
            else -> Settings.ACTION_SETTINGS
        }

        context.startActivity(
            Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Opening $type settings, sir."
    }

    fun openUrl(url: String) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun navigateTo(place: String): String {
        return try {
            val uri = Uri.parse(
                "google.navigation:q=" +
                    URLEncoder.encode(place, "UTF-8")
            )

            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Plotting navigation to $place, sir."
        } catch (_: Exception) {
            openUrl(
                "https://www.google.com/maps/search/?api=1&query=" +
                    URLEncoder.encode(place, "UTF-8")
            )
            "Opening maps for $place, sir."
        }
    }

    fun dialNumber(rawNumber: String): String {
        val number = rawNumber.replace(Regex("[^0-9+*#]"), "")
        if (number.isEmpty()) return "I didn't catch a valid number."

        context.startActivity(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Opening the dialer for $number, sir."
    }

    fun composeSms(target: String, message: String): String {
        context.startActivity(
            Intent(
                Intent.ACTION_SENDTO,
                Uri.parse("smsto:$target")
            ).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Drafting your message, sir."
    }

    fun composeEmail(subject: String): String {
        return try {
            context.startActivity(
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("mailto:")
                ).apply {
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening your email client, sir."
        } catch (_: Exception) {
            "No email application is configured."
        }
    }

    fun getFullSystemDiagnostics(): String {
        val batteryManager = context.getSystemService(
            Context.BATTERY_SERVICE
        ) as BatteryManager

        val batteryPercent = batteryManager.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CAPACITY
        )
        val chargingStatus = if (batteryManager.isCharging) {
            "charging"
        } else {
            "on battery"
        }

        val storageStats = StatFs(
            Environment.getDataDirectory().path
        )
        val freeStorageGb = (
            storageStats.availableBlocksLong *
                storageStats.blockSizeLong
            ) / (1024L * 1024L * 1024L)

        val activityManager = context.getSystemService(
            Context.ACTIVITY_SERVICE
        ) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)

        val networkStatus = try {
            val connectivityManager = context.getSystemService(
                Context.CONNECTIVITY_SERVICE
            ) as ConnectivityManager
            val capabilities = connectivityManager.getNetworkCapabilities(
                connectivityManager.activeNetwork
            )

            when {
                capabilities == null -> "offline"
                capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_WIFI
                ) -> "connected to Wi-Fi"
                capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_CELLULAR
                ) -> "using mobile data"
                else -> "online"
            }
        } catch (_: Exception) {
            "network active"
        }

        val time = SimpleDateFormat(
            "h:mm a",
            Locale.getDefault()
        ).format(Date())

        return "Systems nominal, sir. It is $time, power is at " +
            "$batteryPercent percent ($chargingStatus), $networkStatus, " +
            "with $freeStorageGb gigabytes free storage and " +
            "$availableRamMb megabytes free RAM."
    }
}

