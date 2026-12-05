package io.github.metricambient.luxtunes

import android.app.Activity
import io.github.metricambient.luxtunes.tv.TvActivity

/** Which app this is: the TV app. (The phone app has its own copy of this, in src/phone.) */
object Device {
    const val IS_TV = true

    /** Check for Updates takes only this file from a release. */
    const val APK_NAME = "LuxTunes-TV.apk"

    /** The screen the playback notification opens. */
    val screen: Class<out Activity> = TvActivity::class.java
}
