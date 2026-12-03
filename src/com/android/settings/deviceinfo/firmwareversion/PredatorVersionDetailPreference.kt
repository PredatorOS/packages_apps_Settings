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
import com.android.settings.contract.TAG_DEVICE_STATE_PREFERENCE
import com.android.settings.predator.TopLevelPredatorWingsPreferenceController
import com.android.settingslib.metadata.PreferenceMetadata
import com.android.settingslib.metadata.PreferenceSummaryProvider
import com.android.settingslib.preference.PreferenceBinding

/** Catalyst preference metadata for the PredatorOS version row in FirmwareVersionScreen. */
class PredatorVersionDetailPreference :
    PreferenceMetadata, PreferenceSummaryProvider, PreferenceBinding {

    override val key: String
        get() = "predator_version"

    override val purpose: Int
        get() = R.string.os_firmware_version_purpose

    override val title: Int
        get() = R.string.predator_version_title

    override val indexable: Boolean
        get() = false

    override fun tags(context: Context) = arrayOf(TAG_DEVICE_STATE_PREFERENCE)

    override fun intent(context: Context): Intent? {
        if (!TopLevelPredatorWingsPreferenceController.isWingsInstalled(context)) {
            return null
        }
        return Intent(TopLevelPredatorWingsPreferenceController.ACTION_WINGS_MAIN)
            .setComponent(TopLevelPredatorWingsPreferenceController.WINGS_COMPONENT)
            .putExtra(
                TopLevelPredatorWingsPreferenceController.EXTRA_TAB,
                TopLevelPredatorWingsPreferenceController.TAB_ABOUT,
            )
    }

    override fun bind(preference: Preference, metadata: PreferenceMetadata) {
        super.bind(preference, metadata)
        preference.isCopyingEnabled = true
    }

    override fun getSummary(context: Context): CharSequence {
        val displayVersion =
            SystemProperties.get(
                PredatorVersionDetailPreferenceController.PROP_DISPLAY_VERSION,
                "",
            )
        if (displayVersion.isNotBlank()) {
            return displayVersion.replace('_', ' ')
        }
        val fallback = SystemProperties.get("ro.aospa.version", "")
        return if (fallback.isNotBlank()) fallback else context.getString(R.string.unknown)
    }
}
