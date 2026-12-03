/*
 * Copyright (C) 2026 NuswantaraOS
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.predator

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.android.settings.activityembedding.ActivityEmbeddingRulesController
import com.android.settings.core.BasePreferenceController

/** Top-level Settings entry and helper for the PredatorWings customization hub. */
class TopLevelPredatorWingsPreferenceController(
    context: Context,
    preferenceKey: String,
) : BasePreferenceController(context, preferenceKey) {

    override fun displayPreference(screen: PreferenceScreen) {
        super.displayPreference(screen)
        ActivityEmbeddingRulesController.registerTwoPanePairRuleForSettingsHome(
            mContext,
            WINGS_COMPONENT,
            null,
            true,
        )
    }

    override fun getAvailabilityStatus(): Int {
        return if (isWingsInstalled(mContext)) {
            AVAILABLE
        } else {
            UNSUPPORTED_ON_DEVICE
        }
    }

    override fun handlePreferenceTreeClick(preference: Preference): Boolean {
        if (preferenceKey == preference.key) {
            val intent = Intent(ACTION_WINGS_MAIN).setComponent(WINGS_COMPONENT)
            preference.context.startActivity(intent)
            return true
        }
        return super.handlePreferenceTreeClick(preference)
    }

    companion object {
        const val WINGS_PACKAGE = "com.predator.wings"
        const val WINGS_ACTIVITY = "com.predator.wings.WingsActivity"
        const val ACTION_WINGS_MAIN = "com.predator.wings.MAIN"
        const val EXTRA_TAB = "com.predator.wings.EXTRA_TAB"
        const val TAB_ABOUT = "about"

        val WINGS_COMPONENT = ComponentName(WINGS_PACKAGE, WINGS_ACTIVITY)

        @JvmStatic
        fun isWingsInstalled(context: Context): Boolean {
            val intent = Intent(ACTION_WINGS_MAIN).setComponent(WINGS_COMPONENT)
            val resolved =
                context.packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0),
                )
            return resolved.isNotEmpty()
        }
    }
}
