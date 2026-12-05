package io.github.metricambient.luxtunes

import android.app.Activity
import io.github.metricambient.luxtunes.ui.MainActivity

/** Which app this is: the phone app. (The TV app has its own copy of this, in src/tv.) */
object Device {
    const val IS_TV = false

    /** Check for Updates takes only this file from a release. */
    const val APK_NAME = "LuxTunes-Mobile.apk"

    /** The screen the playback notification opens. */
    val screen: Class<out Activity> = MainActivity::class.java
}
