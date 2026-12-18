/*
 * SPDX-FileCopyrightText: 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.custom.spoofing

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional periodic JobService that keeps the Play Integrity Pixel fingerprint fresh by
 * auto-detecting the newest available Pixel Beta/Canary profile (e.g. Pixel 11 / 12) when enabled.
 */
class PifAutoUpdateJobService : JobService() {

    private val cancelled = AtomicBoolean(false)
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val enabled = Settings.Secure.getIntForUser(
            contentResolver,
            PlayIntegrityFix.PIF_AUTO_UPDATE_KEY,
            0,
            UserHandle.USER_CURRENT
        ) == 1
        if (!enabled) {
            cancel(this)
            return false
        }

        cancelled.set(false)
        worker = Thread(
            {
                var needsReschedule = false
                try {
                    val result = PlayIntegrityFix.fetchAutomaticPif()
                    if (cancelled.get()) return@Thread
                    when (result) {
                        is PlayIntegrityFix.PifFetchResult.Success -> {
                            val currentRaw = Settings.Secure.getStringForUser(
                                contentResolver,
                                PlayIntegrityFix.PIF_CONFIG_KEY,
                                UserHandle.USER_CURRENT
                            )
                            val currentFp = if (!currentRaw.isNullOrEmpty()) {
                                PlayIntegrityFix.readConfigData(currentRaw)["FINGERPRINT"].orEmpty()
                            } else {
                                ""
                            }
                            val newFp = result.pifData.optString("FINGERPRINT", "")
                            if (newFp.isNotBlank() && newFp != currentFp) {
                                Settings.Secure.putString(
                                    contentResolver,
                                    PlayIntegrityFix.PIF_CONFIG_KEY,
                                    result.pifData.toString(2)
                                )
                                PlayIntegrityFix.killPackage(
                                    applicationContext,
                                    PlayIntegrityFix.VENDING_PACKAGE
                                )
                                Log.i(TAG, "Auto-updated PIF profile to ${result.model}")
                            }
                        }
                        is PlayIntegrityFix.PifFetchResult.Error -> {
                            Log.w(TAG, "Auto-update PIF skipped: ${result.message}")
                            needsReschedule = true
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Auto-update PIF failed", t)
                    needsReschedule = true
                } finally {
                    jobFinished(params, needsReschedule)
                }
            },
            "predator-pif-auto-update"
        ).also { it.start() }

        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cancelled.set(true)
        worker?.interrupt()
        return true
    }

    companion object {
        private const val TAG = "PifAutoUpdateJob"
        private const val JOB_ID = 7102401
        private val INTERVAL_MS = TimeUnit.DAYS.toMillis(3)

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(
                JOB_ID,
                ComponentName(context, PifAutoUpdateJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(INTERVAL_MS)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }

        fun cancel(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            scheduler.cancel(JOB_ID)
        }
    }
}
