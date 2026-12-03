/*
 * Copyright (C) 2026 NuswantaraOS
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.deviceinfo.firmwareversion

import android.content.Context
import com.android.settings.R
import com.android.settings.predator.PredatorAboutCardPreference
import com.android.settingslib.metadata.PreferenceMetadata
import com.android.settingslib.preference.PreferenceBinding

/** Catalyst wrapper embedding [PredatorAboutCardPreference] inside [FirmwareVersionScreen]. */
class PredatorFirmwareCardPreference : PreferenceMetadata, PreferenceBinding {

    override val key: String
        get() = "predator_firmware_card"

    override val purpose: Int
        get() = R.string.os_firmware_version_purpose

    override val indexable: Boolean
        get() = false

    override fun createWidget(context: Context) = PredatorAboutCardPreference(context)
}
