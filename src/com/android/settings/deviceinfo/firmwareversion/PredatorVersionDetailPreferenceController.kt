/*
 * Copyright (C) 2026 NuswantaraOS
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.deviceinfo.firmwareversion

import android.content.Context
import android.content.Intent
import android.os.SystemProperties
import androidx.preference.Preference
import com.android.settings.R
import com.android.settings.core.BasePreferenceController
import com.android.settings.predator.TopLevelPredatorWingsPreferenceController

/** Preference controller displaying the installed PredatorOS version in About phone. */
class PredatorVersionDetailPreferenceController(
    context: Context,
    preferenceKey: String,
) : BasePreferenceController(context, preferenceKey) {

    override fun getAvailabilityStatus(): Int = AVAILABLE

    override fun getSummary(): CharSequence {
        val displayVersion = SystemProperties.get(PROP_DISPLAY_VERSION, "")
        if (displayVersion.isNotBlank()) {
            return displayVersion.replace('_', ' ')
        }
        val fallback = SystemProperties.get("ro.aospa.version", "")
        return if (fallback.isNotBlank()) fallback else mContext.getString(R.string.unknown)
    }

    override fun handlePreferenceTreeClick(preference: Preference): Boolean {
        if (preferenceKey == preference.key &&
            TopLevelPredatorWingsPreferenceController.isWingsInstalled(mContext)
        ) {
            val intent =
                Intent(TopLevelPredatorWingsPreferenceController.ACTION_WINGS_MAIN)
                    .setComponent(TopLevelPredatorWingsPreferenceController.WINGS_COMPONENT)
                    .putExtra(
                        TopLevelPredatorWingsPreferenceController.EXTRA_TAB,
                        TopLevelPredatorWingsPreferenceController.TAB_ABOUT,
                    )
            preference.context.startActivity(intent)
            return true
        }
        return super.handlePreferenceTreeClick(preference)
    }

    companion object {
        const val PROP_DISPLAY_VERSION = "ro.predator.display.version"
    }
}
