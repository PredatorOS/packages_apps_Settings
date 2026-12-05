/*
 * Copyright (C) 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.predator

import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.format.Formatter
import android.util.AttributeSet
import android.widget.ProgressBar
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.android.settings.R
import com.android.settings.activityembedding.ActivityEmbeddingUtils
import com.android.settingslib.deviceinfo.PrivateStorageInfo
import com.android.settingslib.deviceinfo.StorageManagerVolumeProvider
import com.android.settingslib.utils.ThreadUtils
import kotlin.math.roundToInt

/**
 * PredatorOS 3x2 live Bento dashboard on the Settings homepage:
 *  - Row 1: Network & internet | Connected devices (live Wi-Fi/5G & Bluetooth pills)
 *  - Row 2: Battery | Storage (live percentage, status/free space, and progress bars)
 *  - Row 3: Wallpaper & style | Display (live dark/light + brightness)
 */
class PredatorBentoDashboardPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : Preference(context, attrs, defStyleAttr) {

    private var boundHolder: PreferenceViewHolder? = null

    init {
        layoutResource = R.layout.predator_bento_dashboard
        isSelectable = false
    }

    fun refresh() {
        boundHolder?.let { bindLiveData(it) }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        boundHolder = holder
        holder.isDividerAllowedAbove = false
        holder.isDividerAllowedBelow = false
        holder.itemView.isClickable = false
        holder.itemView.isFocusable = false

        bindClickListeners(holder)
        bindLiveData(holder)
    }

    private fun bindClickListeners(holder: PreferenceViewHolder) {
        holder.findViewById(R.id.predator_bento_network_card)?.setOnClickListener {
            launchSettingsActivity("com.android.settings.Settings\$NetworkDashboardActivity")
        }
        holder.findViewById(R.id.predator_bento_devices_card)?.setOnClickListener {
            launchSettingsActivity("com.android.settings.Settings\$ConnectedDeviceDashboardActivity")
        }
        holder.findViewById(R.id.predator_bento_battery_card)?.setOnClickListener {
            launchSettingsActivity("com.android.settings.Settings\$PowerUsageSummaryActivity")
        }
        holder.findViewById(R.id.predator_bento_storage_card)?.setOnClickListener {
            launchSettingsActivity("com.android.settings.Settings\$StorageDashboardActivity")
        }
        holder.findViewById(R.id.predator_bento_wallpaper_card)?.setOnClickListener {
            launchWallpaperPicker()
        }
        holder.findViewById(R.id.predator_bento_display_card)?.setOnClickListener {
            launchSettingsActivity("com.android.settings.Settings\$DisplaySettingsActivity")
        }
    }

    private fun bindLiveData(holder: PreferenceViewHolder) {
        bindNetwork(holder)
        bindBluetooth(holder)
        bindBattery(holder)
        bindStorage(holder)
        bindDisplay(holder)
    }

    private fun bindNetwork(holder: PreferenceViewHolder) {
        val pill = holder.findViewById(R.id.predator_bento_network_pill) as? TextView ?: return
        val summary = holder.findViewById(R.id.predator_bento_network_summary) as? TextView ?: return

        val airplane =
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        if (airplane) {
            setPillState(pill, context.getString(R.string.predator_bento_airplane), active = false)
            summary.text = context.getString(R.string.predator_bento_airplane)
            return
        }

        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()

        when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> {
                setPillState(pill, context.getString(R.string.predator_bento_wifi), active = true)
                val ssid = resolveWifiSsid()
                summary.text =
                    ssid ?: context.getString(R.string.network_dashboard_summary_no_mobile)
            }
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> {
                setPillState(pill, context.getString(R.string.predator_bento_mobile), active = true)
                val carrier = runCatching {
                    context.getSystemService(TelephonyManager::class.java)?.networkOperatorName
                }.getOrNull()
                summary.text =
                    if (!carrier.isNullOrBlank()) carrier
                    else context.getString(R.string.network_dashboard_summary_mobile)
            }
            else -> {
                setPillState(pill, context.getString(R.string.predator_bento_off), active = false)
                summary.text = context.getString(R.string.network_dashboard_summary_mobile)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveWifiSsid(): String? {
        return runCatching {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            val raw = wm?.connectionInfo?.ssid ?: return null
            val cleaned = raw.removeSurrounding("\"")
            if (cleaned.isBlank() ||
                cleaned.equals("<unknown ssid>", ignoreCase = true) ||
                cleaned == "0x"
            ) {
                null
            } else {
                cleaned
            }
        }.getOrNull()
    }

    private fun bindBluetooth(holder: PreferenceViewHolder) {
        val pill = holder.findViewById(R.id.predator_bento_devices_pill) as? TextView ?: return
        val summary = holder.findViewById(R.id.predator_bento_devices_summary) as? TextView ?: return

        val btEnabled = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        }.getOrDefault(false)

        if (btEnabled) {
            setPillState(pill, context.getString(R.string.predator_bento_on), active = true)
            summary.text = context.getString(R.string.predator_bento_bt_on)
        } else {
            setPillState(pill, context.getString(R.string.predator_bento_off), active = false)
            summary.text = context.getString(R.string.predator_bento_bt_off)
        }
    }

    private fun bindBattery(holder: PreferenceViewHolder) {
        val pctView = holder.findViewById(R.id.predator_bento_battery_percent) as? TextView ?: return
        val summary = holder.findViewById(R.id.predator_bento_battery_summary) as? TextView ?: return
        val progress =
            holder.findViewById(R.id.predator_bento_battery_progress) as? ProgressBar ?: return

        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

        pctView.text = "$pct%"
        progress.progress = pct
        summary.text =
            when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING ->
                    context.getString(R.string.predator_bento_charging)
                BatteryManager.BATTERY_STATUS_FULL ->
                    context.getString(R.string.predator_bento_full)
                else -> context.getString(R.string.predator_bento_battery_ok)
            }
    }

    private fun bindStorage(holder: PreferenceViewHolder) {
        val pctView = holder.findViewById(R.id.predator_bento_storage_percent) as? TextView ?: return
        val summary = holder.findViewById(R.id.predator_bento_storage_summary) as? TextView ?: return
        val progress =
            holder.findViewById(R.id.predator_bento_storage_progress) as? ProgressBar ?: return

        // Fast synchronous initial estimate via StatFs so there is zero placeholder flicker
        runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes
            val free = stat.availableBytes
            if (total > 0L) {
                val usedPct = (((total - free).toDouble() / total.toDouble()) * 100.0)
                    .roundToInt()
                    .coerceIn(0, 100)
                pctView.text = "$usedPct%"
                progress.progress = usedPct
                summary.text = context.getString(
                    R.string.predator_bento_storage_free,
                    Formatter.formatShortFileSize(context, free),
                )
            }
        }

        // Accurate system storage volume readout in background matching StorageSettings
        val appContext = context.applicationContext
        ThreadUtils.postOnBackgroundThread {
            val sm = appContext.getSystemService(StorageManager::class.java)
                ?: return@postOnBackgroundThread
            val info = runCatching {
                PrivateStorageInfo.getPrivateStorageInfo(StorageManagerVolumeProvider(sm))
            }.getOrNull() ?: return@postOnBackgroundThread

            if (info.totalBytes <= 0L) return@postOnBackgroundThread
            val usedBytes = (info.totalBytes - info.freeBytes).coerceAtLeast(0L)
            val usedPct = ((usedBytes.toDouble() / info.totalBytes.toDouble()) * 100.0)
                .roundToInt()
                .coerceIn(0, 100)
            val freeFormatted = Formatter.formatShortFileSize(appContext, info.freeBytes)

            ThreadUtils.postOnMainThread {
                val current = boundHolder ?: return@postOnMainThread
                (current.findViewById(R.id.predator_bento_storage_percent) as? TextView)?.text =
                    "$usedPct%"
                (current.findViewById(R.id.predator_bento_storage_progress) as? ProgressBar)
                    ?.progress = usedPct
                (current.findViewById(R.id.predator_bento_storage_summary) as? TextView)?.text =
                    appContext.getString(R.string.predator_bento_storage_free, freeFormatted)
            }
        }
    }

    private fun bindDisplay(holder: PreferenceViewHolder) {
        val summary = holder.findViewById(R.id.predator_bento_display_summary) as? TextView ?: return
        val isDark =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val modeLabel =
            context.getString(if (isDark) R.string.predator_bento_dark else R.string.predator_bento_light)
        val rawBrightness =
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        summary.text =
            if (rawBrightness in 0..255) {
                val pct = ((rawBrightness * 100f) / 255f).roundToInt().coerceIn(1, 100)
                "$modeLabel · $pct%"
            } else {
                modeLabel
            }
    }

    private fun setPillState(pill: TextView, label: String, active: Boolean) {
        pill.text = label
        pill.setBackgroundResource(
            if (active) R.drawable.predator_status_pill_active_bg
            else R.drawable.predator_status_pill_bg,
        )
        pill.setTextColor(
            context.getColor(
                if (active) com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnPrimaryContainer
                else com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnSurfaceVariant,
            ),
        )
    }

    private fun launchSettingsActivity(className: String) {
        runCatching {
            val intent = Intent().setComponent(ComponentName(context.packageName, className))
            context.startActivity(intent)
        }
    }

    private fun launchWallpaperPicker() {
        runCatching {
            val pkg = context.getString(R.string.config_wallpaper_picker_package)
            val stylesCls = context.getString(R.string.config_styles_and_wallpaper_picker_class)
            val wallCls = context.getString(R.string.config_wallpaper_picker_class)
            val launchExtra = context.getString(R.string.config_wallpaper_picker_launch_extra)
            val pm = context.packageManager

            val useStyles =
                stylesCls.isNotBlank() &&
                    pm.queryIntentActivities(Intent().setComponent(ComponentName(pkg, stylesCls)), 0)
                        .isNotEmpty()
            val targetCls = if (useStyles) stylesCls else wallCls
            val intent =
                Intent()
                    .setComponent(ComponentName(pkg, targetCls))
                    .putExtra(launchExtra, "app_launched_settings")
            if (useStyles && !ActivityEmbeddingUtils.isEmbeddingActivityEnabled(context)) {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            context.startActivity(intent)
        }
    }
}
