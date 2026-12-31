package dev.sysmoon.harbour.link

import android.os.Build
import android.provider.Settings
import dev.sysmoon.harbour.Hub

object ThisTv {
    /** What this TV calls itself: the name in its own settings. */
    val name: String get() = runCatching { Settings.Global.getString(Hub.app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
}
