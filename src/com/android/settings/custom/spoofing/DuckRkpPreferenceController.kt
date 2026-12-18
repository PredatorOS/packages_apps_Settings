/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.custom.spoofing

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.os.UserHandle
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DuckRkpPreferenceController(
    private val fragment: SettingsPreferenceFragment,
    private val onKeyboxChanged: () -> Unit,
) {
    private var state: Bundle? = null
    private var changing = false
    private val owner = UserHandle.myUserId() == UserHandle.USER_SYSTEM
    private val category = fragment.findPreference<PreferenceCategory>("ts_rkp_category")
    private val toggle = fragment.findPreference<SwitchPreferenceCompat>("ts_rkp_enabled")
    private val provision = fragment.findPreference<Preference>("ts_rkp_provision")
    private val status = fragment.findPreference<Preference>("ts_rkp_status")
    private val certificates = fragment.findPreference<Preference>("ts_rkp_certificates")
    private val conflicts = fragment.findPreference<Preference>("ts_rkp_conflicts")
    private val diagnostics = fragment.findPreference<Preference>("ts_rkp_diagnostics")

    val isSupported: Boolean
        get() = state?.getBoolean("available") == true

    val isEnabled: Boolean
        get() = isSupported && state?.getBoolean("enabled") == true

    val isActive: Boolean
        get() = isSupported && state?.getBoolean("active") == true

    val hasKeybox: Boolean
        get() = state?.getBoolean("has_keybox") == true

    val hasGeneratedKeybox: Boolean
        get() = isSupported && hasKeybox && state?.getBoolean("imported") == false

    fun start() {
        category?.isVisible = false
        toggle?.isEnabled = false
        provision?.isEnabled = false
        diagnostics?.setOnPreferenceClickListener {
            state?.getString("diagnostics")?.let { report ->
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                runCatching {
                    fragment.startActivity(Intent.createChooser(intent,
                        fragment.getString(R.string.ts_rkp_diagnostics)))
                }.onFailure {
                    Toast.makeText(fragment.requireContext(), R.string.ts_rkp_action_failed,
                        Toast.LENGTH_LONG).show()
                }
            }
            true
        }
        toggle?.setOnPreferenceChangeListener { _, value ->
            change { ActivityManager.getService().setDuckRkpEnabled(value as Boolean) }
            false
        }
        provision?.setOnPreferenceClickListener {
            change { ActivityManager.getService().provisionDuckRkp() }
            true
        }
        fragment.lifecycleScope.launch {
            fragment.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    refresh()
                    delay(1500)
                }
            }
        }
    }

    private fun change(action: () -> Unit) {
        if (changing) return
        changing = true
        render()
        fragment.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(action) }
            changing = false
            if (!fragment.isAdded) return@launch
            if (result.isFailure) {
                Toast.makeText(fragment.requireContext(), R.string.ts_rkp_action_failed,
                    Toast.LENGTH_LONG).show()
            }
            refresh()
        }
    }

    private suspend fun refresh() {
        if (!owner) {
            render()
            return
        }
        val next = withContext(Dispatchers.IO) {
            runCatching { ActivityManager.getService().duckRkpState }.getOrNull()
        }
        if (!fragment.isAdded) return
        val previous = state
        state = next
        render()
        if (next != null && previous != null && next.getBoolean("active")
                && !next.getBoolean("imported")
                && (next.getLong("revision") != previous.getLong("revision")
                    || !previous.getBoolean("active"))) {
            // The new keybox is saved before its revision changes. Stop cached attestation users.
            stopPlayPackages()
            if (!fragment.isAdded) return
        }
        if (next != null && (previous == null
                    || next.getLong("revision") != previous.getLong("revision")
                    || next.getBoolean("active") != previous.getBoolean("active")
                    || next.getBoolean("imported") != previous.getBoolean("imported")
                    || next.getBoolean("available") != previous.getBoolean("available")
                    || next.getBoolean("enabled") != previous.getBoolean("enabled"))) {
            onKeyboxChanged()
        }
    }

    private suspend fun stopPlayPackages() = withContext(Dispatchers.IO) {
        val activityManager = ActivityManager.getService()
        for (packageName in listOf("com.android.vending", "com.google.android.gms")) {
            runCatching {
                activityManager.forceStopPackage(packageName, UserHandle.USER_SYSTEM)
            }.onFailure {
                Log.w("DuckRkp", "Could not force-stop $packageName after keybox change", it)
            }
        }
    }

    private fun render() {
        val current = state
        val available = current?.getBoolean("available") == true
        val imported = current?.getBoolean("imported") == true
        val enabled = available && current?.getBoolean("enabled") == true
        val busy = current?.getBoolean("busy") == true
        category?.isVisible = owner && available
        toggle?.isChecked = enabled
        toggle?.isEnabled = owner && (available || enabled) && !imported && !changing
        provision?.isEnabled = owner && available && enabled && !imported && !busy && !changing
                && current?.getBoolean("provisioning_blocked") != true
                && (current?.getLong("retry_after_ms") ?: 0L) == 0L
        diagnostics?.isEnabled = owner && current?.getString("diagnostics") != null
        certificates?.summary = certificateSummary(current)
        conflicts?.summary = when {
            !owner -> fragment.getString(R.string.ts_rkp_owner_only)
            current == null -> fragment.getString(R.string.ts_rkp_conflict_unavailable)
            else -> when (current.getString("conflict_scan")) {
                "detected" -> fragment.getString(R.string.ts_rkp_conflict_detected,
                    current.getStringArray("conflicting_modules")?.joinToString(", ") ?: "")
                "none_detected" -> fragment.getString(R.string.ts_rkp_conflict_none)
                else -> fragment.getString(R.string.ts_rkp_conflict_unavailable)
            }
        }
        status?.summary = when {
            !owner -> fragment.getString(R.string.ts_rkp_owner_only)
            current == null -> fragment.getString(R.string.ts_rkp_unavailable)
            imported -> fragment.getString(R.string.ts_rkp_imported)
            !available -> fragment.getString(R.string.ts_rkp_unavailable)
            !enabled -> fragment.getString(R.string.ts_rkp_disabled)
            current.getString("request_state") == "timed_out_worker_running" ->
                fragment.getString(R.string.ts_rkp_worker_timed_out)
            current.getString("request_state") == "canceling_worker_running" ->
                fragment.getString(R.string.ts_rkp_worker_canceling)
            current.getBoolean("provisioning_blocked") -> fragment.getString(
                if (current.getInt("rejection_status") == 444) R.string.ts_rkp_not_registered
                else R.string.ts_rkp_request_refused, current.getInt("rejection_status"))
            !current.getString("error").isNullOrEmpty() -> when {
                current.getBoolean("automatic_paused") -> fragment.getString(
                    R.string.ts_rkp_auto_paused, error(current))
                current.getLong("next_automatic_at") > 0 -> fragment.getString(
                    R.string.ts_rkp_auto_retry, error(current),
                    DateFormat.getDateTimeInstance().format(
                        Date(current.getLong("next_automatic_at"))))
                else -> error(current)
            }
            busy -> fragment.getString(when (current.getString("stage")) {
                "fetching" -> R.string.ts_rkp_fetching
                "signing" -> R.string.ts_rkp_signing
                "validating", "saving" -> R.string.ts_rkp_validating
                else -> R.string.ts_rkp_hardware
            })
            current.getString("request_state") == "complete" ->
                fragment.getString(R.string.ts_rkp_provision_complete)
            current.getBoolean("active") -> fragment.getString(R.string.ts_rkp_stored)
            current.getBoolean("waiting_for_network") ->
                fragment.getString(R.string.ts_rkp_waiting_network)
            current.getLong("expires_at") in 1..System.currentTimeMillis() ->
                fragment.getString(R.string.ts_rkp_expired)
            else -> fragment.getString(R.string.ts_rkp_idle)
        }
    }

    private fun certificateSummary(current: Bundle?): String {
        if (!owner) return fragment.getString(R.string.ts_rkp_owner_only)
        if (current == null) return fragment.getString(R.string.ts_rkp_unavailable)
        val source = fragment.getString(when (current.getString("key_source")) {
            "generated" -> R.string.ts_rkp_source_generated
            "imported" -> R.string.ts_rkp_source_imported
            else -> R.string.ts_rkp_source_none
        })
        val validation = fragment.getString(when (current.getString("certificate_state")) {
            "valid" -> R.string.ts_rkp_chain_valid
            "expired" -> R.string.ts_rkp_chain_expired
            "not_yet_valid" -> R.string.ts_rkp_chain_not_yet_valid
            "invalid" -> R.string.ts_rkp_chain_invalid
            "checking" -> R.string.ts_rkp_chain_checking
            "imported_unverified" -> R.string.ts_rkp_chain_imported
            else -> R.string.ts_rkp_source_none
        })
        val revocation = fragment.getString(when (current.getString("revocation_status")) {
            "good" -> R.string.ts_rkp_revocation_good
            "revoked" -> R.string.ts_rkp_revocation_revoked
            "suspended" -> R.string.ts_rkp_revocation_suspended
            "stale" -> R.string.ts_rkp_revocation_stale
            else -> R.string.ts_rkp_revocation_unknown
        })
        return buildList {
            add(source)
            if (current.getBoolean("has_keybox")) {
                add(validation)
                add(revocation)
                val checkedAt = current.getLong("revocation_checked_at")
                if (checkedAt > 0) add(fragment.getString(
                    if (current.getBoolean("revocation_stale")) R.string.ts_rkp_revocation_old
                    else R.string.ts_rkp_revocation_checked,
                    DateFormat.getDateTimeInstance().format(Date(checkedAt))))
                val expiresAt = current.getLong("expires_at")
                if (current.getString("key_source") == "generated" && expiresAt > 0) {
                    add(fragment.getString(R.string.ts_rkp_chain_expiry,
                        DateFormat.getDateTimeInstance().format(Date(expiresAt))))
                }
            }
        }.joinToString("\n")
    }

    private fun error(current: Bundle): String = when (current.getString("error")) {
        "hal_rejected", "native_rejected" -> fragment.getString(R.string.ts_rkp_hal_rejected, current.getInt("detail"))
        "native_unavailable" -> fragment.getString(R.string.ts_rkp_native_unavailable)
        "native_transport" -> fragment.getString(R.string.ts_rkp_native_transport)
        "invalid_hal_response" -> fragment.getString(R.string.ts_rkp_invalid_response)
        "http_error" -> fragment.getString(R.string.ts_rkp_http_error, current.getInt("detail"))
        "hal_unsupported", "hal_unavailable", "missing_eek" ->
            fragment.getString(R.string.ts_rkp_unsupported)
        "network_error" -> fragment.getString(R.string.ts_rkp_network_error)
        "submission_unknown" -> fragment.getString(R.string.ts_rkp_submission_unknown)
        "certificate_invalid", "stored_key_invalid" -> fragment.getString(R.string.ts_rkp_invalid_chain)
        "certificate_expired" -> fragment.getString(R.string.ts_rkp_certificate_expired)
        "certificate_not_yet_valid" -> fragment.getString(R.string.ts_rkp_certificate_not_yet_valid)
        "timeout", "native_timeout" -> fragment.getString(R.string.ts_rkp_timeout_finished)
        "canceled" -> fragment.getString(R.string.ts_rkp_canceled)
        "save_failed" -> fragment.getString(R.string.ts_rkp_save_failed)
        else -> fragment.getString(R.string.ts_rkp_action_failed)
    }
}
