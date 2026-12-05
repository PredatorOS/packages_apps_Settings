/*
 * Copyright (C) 2021 Nusantara Android Development
 * Copyright (C) 2026 NuswantaraOS
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.predator

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemProperties
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.android.settings.R
import com.android.settings.activityembedding.ActivityEmbeddingRulesController

/**
 * PredatorOS 3-tile hero bento header displayed at the top of the Settings homepage:
 * Monet-tinted PredatorWings hero banner on top, split About phone + System cards underneath.
 */
class PredatorTopMenuPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : Preference(context, attrs, defStyleAttr) {

    private var boundHolder: PreferenceViewHolder? = null

    init {
        layoutResource = R.layout.predator_top_menu
        isSelectable = false
    }

    fun refresh() {
        boundHolder?.let { bindValues(it) }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        boundHolder = holder
        holder.isDividerAllowedAbove = false
        holder.isDividerAllowedBelow = false
        holder.itemView.isClickable = false
        holder.itemView.isFocusable = false

        val wingsInstalled = TopLevelPredatorWingsPreferenceController.isWingsInstalled(context)
        if (wingsInstalled) {
            ActivityEmbeddingRulesController.registerTwoPanePairRuleForSettingsHome(
                context,
                TopLevelPredatorWingsPreferenceController.WINGS_COMPONENT,
                null,
                true,
            )
        }

        val wingsCard = holder.findViewById(R.id.predator_top_wings_card)
        wingsCard?.visibility = if (wingsInstalled) View.VISIBLE else View.GONE
        wingsCard?.setOnClickListener {
            val intent =
                Intent(TopLevelPredatorWingsPreferenceController.ACTION_WINGS_MAIN)
                    .setComponent(TopLevelPredatorWingsPreferenceController.WINGS_COMPONENT)
            context.startActivity(intent)
        }

        holder.findViewById(R.id.predator_top_about_card)?.setOnClickListener {
            val intent = Intent().setComponent(
                ComponentName(
                    context.packageName,
                    "com.android.settings.Settings\$MyDeviceInfoActivity",
                )
            )
            context.startActivity(intent)
        }

        holder.findViewById(R.id.predator_top_system_card)?.setOnClickListener {
            val intent = Intent().setComponent(
                ComponentName(
                    context.packageName,
                    "com.android.settings.Settings\$SystemDashboardActivity",
                )
            )
            context.startActivity(intent)
        }

        bindValues(holder)
    }

    private fun bindValues(holder: PreferenceViewHolder) {
        val versionPill = holder.findViewById(R.id.predator_wings_version_pill) as? TextView
        val version = SystemProperties.get("ro.predator.build.version", "1.0")
        val codename = SystemProperties.get("ro.predator.codename", "Apex").replace('_', ' ')
        if (version.isNotBlank() && codename.isNotBlank()) {
            versionPill?.text = "v$version · $codename"
            versionPill?.visibility = View.VISIBLE
        } else {
            versionPill?.visibility = View.GONE
        }

        val aboutSummary = holder.findViewById(R.id.predator_top_about_summary) as? TextView
        val deviceName =
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        aboutSummary?.text = if (!deviceName.isNullOrBlank()) deviceName else Build.MODEL

        val systemSummary = holder.findViewById(R.id.predator_top_system_summary) as? TextView
        systemSummary?.text =
            context.getString(R.string.predator_android_tag_format, Build.VERSION.RELEASE)
    }
}
