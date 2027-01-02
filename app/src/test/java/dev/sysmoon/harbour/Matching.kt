package dev.sysmoon.harbour

import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDisplayManager

/** A TV from Android 12 on, which says for itself what its settings say about matching the screen to what's on. Robolectric's always says never. */
@Implements(DisplayManager::class)
class ShadowMatching : ShadowDisplayManager() {
    @Implementation(minSdk = 31) fun getMatchContentFrameRateUserPreference(): Int =
        if (Settings.Secure.getInt((RuntimeEnvironment.getApplication() as Context).contentResolver, "match_content_frame_rate", 1) == 0) DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER else DisplayManager.MATCH_CONTENT_FRAMERATE_SEAMLESSS_ONLY
}
