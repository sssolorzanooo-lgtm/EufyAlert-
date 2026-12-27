package com.example.data

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

/**
 * Selectable gold doorbell/ringing icons displayed next to ringing alerts
 * in the Bundles tab and system notification headers.
 */
enum class RingerIconOption(
    val key: String,
    @StringRes val labelRes: Int,
    @DrawableRes val drawableRes: Int
) {
    FINGER(
        key = "FINGER",
        labelRes = R.string.ringer_icon_finger,
        drawableRes = R.drawable.ic_ringing_finger
    ),
    BELL(
        key = "BELL",
        labelRes = R.string.ringer_icon_bell,
        drawableRes = R.drawable.ic_ringing_bell
    ),
    DOORBELL(
        key = "DOORBELL",
        labelRes = R.string.ringer_icon_doorbell,
        drawableRes = R.drawable.ic_ringing_doorbell
    ),
    CHIME(
        key = "CHIME",
        labelRes = R.string.ringer_icon_chime,
        drawableRes = R.drawable.ic_ringing_chime
    ),
    BUTTON(
        key = "BUTTON",
        labelRes = R.string.ringer_icon_button,
        drawableRes = R.drawable.ic_ringing_button
    ),
    ALERT(
        key = "ALERT",
        labelRes = R.string.ringer_icon_alert,
        drawableRes = R.drawable.ic_ringing_alert
    );

    companion object {
        val DEFAULT: RingerIconOption = FINGER

        fun fromKey(key: String?): RingerIconOption =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}
