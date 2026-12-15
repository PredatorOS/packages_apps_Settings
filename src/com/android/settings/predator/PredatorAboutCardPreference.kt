/*
 * Copyright (C) 2021 Nusantara Android Development
 * Copyright (C) 2026 NuswantaraOS
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.predator

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemProperties
import android.util.AttributeSet
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.android.settings.R
import kotlin.math.ceil

/**
 * Nusantara-signature About Phone & Firmware header combining the PredatorOS Apex emblem hero card
 * with a 2x2 bento grid (Version, Maintainer, Chipset, RAM & Storage).
 */
class PredatorAboutCardPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : Preference(context, attrs, defStyleAttr) {

    init {
        layoutResource = R.layout.predator_about_card
        isSelectable = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.isDividerAllowedAbove = false
        holder.isDividerAllowedBelow = false
        holder.itemView.isClickable = false
        holder.itemView.isFocusable = false

        val unknown = context.getString(R.string.unknown)
        val version = prop("ro.predator.build.version", "1.0")
        val codename = prop("ro.predator.codename", "Apex").replace('_', ' ')
        val buildType = prop(
            "ro.predator.build.type",
            prop("ro.aospa.build.variant", "UNOFFICIAL"),
        ).uppercase()
        val overlayMaintainer = context.getString(R.string.penguin_maintainer)
        val maintainer = prop(
            "ro.predator.maintainer",
            prop(
                "ro.aospa.maintainer",
                overlayMaintainer.takeIf { it.isNotBlank() } ?: unknown,
            ),
        ).replace('_', ' ')

        val versionPill = holder.findViewById(R.id.predator_about_version_pill) as? TextView
        versionPill?.text = "v$version · $codename"

        val androidTag = holder.findViewById(R.id.predator_about_android_tag) as? TextView
        androidTag?.text =
            "${context.getString(R.string.predator_android_tag_format, Build.VERSION.RELEASE)} · $buildType"

        val versionValue = holder.findViewById(R.id.predator_spec_version_value) as? TextView
        versionValue?.text = "v$version $codename"

        val maintainerValue = holder.findViewById(R.id.predator_spec_maintainer_value) as? TextView
        maintainerValue?.text = maintainer

        val chipsetValue = holder.findViewById(R.id.predator_spec_chipset_value) as? TextView
        chipsetValue?.text = resolveChipset(unknown)

        val memoryValue = holder.findViewById(R.id.predator_spec_memory_value) as? TextView
        memoryValue?.text = "${resolveTotalRamGb(context)} · ${resolveTotalStorageGb()}"

        val openAbout: () -> Unit = {
            if (TopLevelPredatorWingsPreferenceController.isWingsInstalled(context)) {
                val intent =
                    Intent(TopLevelPredatorWingsPreferenceController.ACTION_WINGS_MAIN)
                        .setComponent(TopLevelPredatorWingsPreferenceController.WINGS_COMPONENT)
                        .putExtra(
                            TopLevelPredatorWingsPreferenceController.EXTRA_TAB,
                            TopLevelPredatorWingsPreferenceController.TAB_ABOUT,
                        )
                context.startActivity(intent)
            }
        }

        holder.findViewById(R.id.predator_about_hero_card)?.setOnClickListener { openAbout() }
        holder.findViewById(R.id.predator_spec_version_card)?.setOnClickListener { openAbout() }
    }

    private fun prop(key: String, fallback: String): String {
        val value = SystemProperties.get(key, "")
        return if (value.isNotBlank()) value else fallback
    }

    private fun resolveChipset(fallback: String): String {
        val soc = Build.SOC_MODEL
        if (!soc.isNullOrBlank() && !soc.equals("unknown", ignoreCase = true)) {
            return soc
        }
        val platform = SystemProperties.get("ro.board.platform", "")
        if (platform.isNotBlank()) {
            return platform.uppercase()
        }
        return Build.HARDWARE.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun resolveTotalRamGb(context: Context): String {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalBytes = memInfo.totalMem
            if (totalBytes <= 0L) {
                return context.getString(R.string.unknown)
            }
            val gib = totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val gb = RAM_SIZES_GB.firstOrNull { it >= gib } ?: ceil(gib).toInt()
            "$gb GB"
        } catch (e: Exception) {
            context.getString(R.string.unknown)
        }
    }

    private fun resolveTotalStorageGb(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val totalBytes = stat.totalBytes.toDouble()
            val gb = totalBytes / (1000.0 * 1000.0 * 1000.0)
            val rounded =
                when {
                    gb <= 36 -> 32
                    gb <= 72 -> 64
                    gb <= 140 -> 128
                    gb <= 280 -> 256
                    gb <= 560 -> 512
                    gb <= 1120 -> 1024
                    else -> gb.toInt()
                }
            if (rounded >= 1024) "${rounded / 1024} TB" else "$rounded GB"
        } catch (e: Exception) {
            "-"
        }
    }

    companion object {
        private val RAM_SIZES_GB =
            intArrayOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32, 48, 64)
    }
}
