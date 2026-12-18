/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-FileCopyrightText: 2026 The PredatorOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.settings.custom.spoofing

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import java.net.URL
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class PlayIntegrityFix : SettingsPreferenceFragment() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var activeConfigData: Map<String, String> = emptyMap()

    private enum class PifChannel { LATEST_RELEASE, CANARY }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                try {
                    val content = requireContext().contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(StandardCharsets.UTF_8)
                    } ?: ""
                    val normalized = normalizePifPayload(content)
                    Settings.Secure.putString(
                        requireContext().contentResolver,
                        PIF_CONFIG_KEY,
                        normalized
                    )
                    killPackage(requireContext(), VENDING_PACKAGE)
                    toast(getString(R.string.pif_imported_as, PIF_CONFIG_NAME))
                    refreshStatus()
                } catch (e: Exception) {
                    toast(getString(R.string.pif_failed, e.message ?: ""))
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.play_integrity_fix)

        findPreference<Preference>("pif_fetch_auto")?.setOnPreferenceClickListener {
            fetchAutomaticProfile()
            true
        }

        findPreference<SwitchPreferenceCompat>("pif_auto_update_schedule")?.apply {
            val enabled = Settings.Secure.getIntForUser(
                requireContext().contentResolver,
                PIF_AUTO_UPDATE_KEY,
                0,
                UserHandle.USER_CURRENT
            ) == 1
            isChecked = enabled
            setOnPreferenceChangeListener { _, newValue ->
                val enable = newValue as Boolean
                Settings.Secure.putInt(
                    requireContext().contentResolver,
                    PIF_AUTO_UPDATE_KEY,
                    if (enable) 1 else 0
                )
                if (enable) {
                    PifAutoUpdateJobService.schedule(requireContext())
                } else {
                    PifAutoUpdateJobService.cancel(requireContext())
                }
                true
            }
        }

        findPreference<Preference>("pif_fetch_beta")?.setOnPreferenceClickListener {
            showChannelSelectionDialog()
            true
        }

        findPreference<Preference>("pif_import_config")?.setOnPreferenceClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            importLauncher.launch(intent)
            true
        }

        findPreference<Preference>("pif_delete_config")?.setOnPreferenceClickListener {
            showDeleteDialog()
            true
        }

        findPreference<SwitchPreferenceCompat>("spoof_pif_photos")?.setOnPreferenceChangeListener { _, _ ->
            killPackage(requireContext(), PHOTOS_PACKAGE)
            killPackage(requireContext(), VENDING_PACKAGE)
            true
        }

        refreshStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun refreshStatus() {
        val content = Settings.Secure.getStringForUser(
            requireContext().contentResolver,
            PIF_CONFIG_KEY,
            UserHandle.USER_CURRENT
        )
        activeConfigData = if (!content.isNullOrEmpty()) readConfigData(content) else emptyMap()
        val exists = activeConfigData.isNotEmpty()

        val activePref = findPreference<Preference>("pif_active_config")
        if (exists) {
            val model = activeConfigData["MODEL"] ?: ""
            val fingerprint = activeConfigData["FINGERPRINT"] ?: ""
            activePref?.title = PIF_CONFIG_NAME
            activePref?.summary = if (model.isNotEmpty()) {
                "MODEL: $model" + if (fingerprint.isNotEmpty()) "\nFINGERPRINT: $fingerprint" else ""
            } else {
                getString(R.string.pif_config_loaded)
            }
        } else {
            activePref?.title = getString(R.string.pif_active_config)
            activePref?.summary = getString(R.string.pif_no_config)
        }

        findPreference<Preference>("pif_delete_config")?.isEnabled = exists

        populateConfigDetails(activeConfigData)
    }

    private fun populateConfigDetails(data: Map<String, String>) {
        val category = findPreference<PreferenceCategory>("pif_config_details_category") ?: return
        category.removeAll()

        if (data.isEmpty()) return

        val displayOrder = listOf(
            "MODEL", "MANUFACTURER", "BRAND", "PRODUCT", "DEVICE",
            "FINGERPRINT", "SECURITY_PATCH", "ID", "RELEASE", "DEVICE_INITIAL_SDK_INT"
        )

        for (key in displayOrder) {
            val value = data[key] ?: continue
            category.addPreference(Preference(requireContext()).apply {
                this.title = key
                this.summary = value
                isSelectable = false
            })
        }

        data.keys.filter { it !in displayOrder && !it.startsWith("spoof") && it != "DEBUG" && it != "verboseLogs" }
            .forEach { key ->
                category.addPreference(Preference(requireContext()).apply {
                    this.title = key
                    this.summary = data[key]
                    isSelectable = false
                })
            }
    }

    private fun showDeleteDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.pif_delete_title, PIF_CONFIG_NAME))
            .setMessage(R.string.pif_delete_message)
            .setPositiveButton(R.string.pif_delete) { _, _ ->
                try {
                    Settings.Secure.putString(
                        requireContext().contentResolver,
                        PIF_CONFIG_KEY,
                        null
                    )
                    toast(getString(R.string.pif_deleted, PIF_CONFIG_NAME))
                    refreshStatus()
                } catch (e: Exception) {
                    toast(getString(R.string.pif_failed, e.message ?: ""))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun fetchAutomaticProfile() {
        val fetchPref = findPreference<Preference>("pif_fetch_auto") ?: return
        val actions = listOf("pif_fetch_auto", "pif_fetch_beta", "pif_import_config", "pif_delete_config")
        actions.forEach { findPreference<Preference>(it)?.isEnabled = false }
        fetchPref.summary = getString(R.string.pif_fetching)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { fetchAutomaticPif() }
                when (result) {
                    is PifFetchResult.Success -> {
                        check(
                            Settings.Secure.putString(
                                requireContext().contentResolver,
                                PIF_CONFIG_KEY,
                                result.pifData.toString(2)
                            )
                        ) {
                            "Could not save profile"
                        }
                        killPackage(requireContext(), VENDING_PACKAGE)
                        toast(getString(R.string.pif_auto_applied, result.model))
                        refreshStatus()
                    }
                    is PifFetchResult.Error -> toast(getString(R.string.pif_failed, result.message))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(getString(R.string.pif_failed, e.message ?: ""))
            } finally {
                if (isAdded) {
                    actions.forEach { findPreference<Preference>(it)?.isEnabled = true }
                    fetchPref.summary = getString(R.string.pif_fetch_auto_summary)
                    refreshStatus()
                }
            }
        }
    }

    private fun showChannelSelectionDialog() {
        val channels = arrayOf(
            getString(R.string.pif_channel_latest_release),
            getString(R.string.pif_channel_canary_release)
        )
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.pif_select_channel)
            .setItems(channels) { _, which ->
                val channel = if (which == 0) PifChannel.LATEST_RELEASE else PifChannel.CANARY
                fetchDevicesForChannel(channel)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun fetchDevicesForChannel(channel: PifChannel) {
        val fetchPref = findPreference<Preference>("pif_fetch_beta") ?: return
        fetchPref.summary = getString(R.string.pif_fetching)
        fetchPref.isEnabled = false
        findPreference<Preference>("pif_fetch_auto")?.isEnabled = false

        scope.launch {
            try {
                val (devices, apiKey) = withContext(Dispatchers.IO) {
                    when (channel) {
                        PifChannel.LATEST_RELEASE -> fetchAvailableDevices() to null
                        PifChannel.CANARY -> fetchAvailableCanaryDevices()
                    }
                }

                if (devices.isEmpty()) {
                    toast(getString(R.string.pif_failed, "No devices found"))
                    return@launch
                }

                if (channel == PifChannel.CANARY && apiKey.isNullOrEmpty()) {
                    toast(getString(R.string.pif_failed, "Failed to extract Flash Tool API key"))
                    return@launch
                }

                // Display newest Pixel generations first for manual selection
                val sortedDevices = devices.sortedWith(
                    compareByDescending<PifDevice> { pixelGeneration(it.model) }
                        .thenBy { it.model }
                )
                val modelNames = sortedDevices.map { it.model }.toTypedArray()

                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.pif_select_device)
                    .setItems(modelNames) { _, which ->
                        generateAndSavePif(sortedDevices[which], channel, apiKey)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } catch (e: Exception) {
                toast(getString(R.string.pif_failed, e.message ?: ""))
            } finally {
                if (isAdded) {
                    fetchPref.summary = getString(R.string.pif_fetch_pixel_beta_summary)
                    fetchPref.isEnabled = true
                    findPreference<Preference>("pif_fetch_auto")?.isEnabled = true
                }
            }
        }
    }

    private fun generateAndSavePif(device: PifDevice, channel: PifChannel, apiKey: String?) {
        val fetchPref = findPreference<Preference>("pif_fetch_beta")
        fetchPref?.summary = getString(R.string.pif_generating)
        fetchPref?.isEnabled = false
        findPreference<Preference>("pif_fetch_auto")?.isEnabled = false

        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    when (channel) {
                        PifChannel.LATEST_RELEASE -> buildPifFromDevice(device)
                        PifChannel.CANARY -> buildCanaryPifFromDevice(device, apiKey ?: "")
                    }
                }
                when (result) {
                    is PifFetchResult.Success -> {
                        Settings.Secure.putString(
                            requireContext().contentResolver,
                            PIF_CONFIG_KEY,
                            result.pifData.toString(2)
                        )
                        killPackage(requireContext(), VENDING_PACKAGE)
                        toast(getString(R.string.pif_fetched_model, result.model))
                        refreshStatus()
                    }
                    is PifFetchResult.Error -> {
                        toast(getString(R.string.pif_failed, result.message))
                    }
                }
            } catch (e: Exception) {
                toast(getString(R.string.pif_failed, e.message ?: ""))
            } finally {
                if (isAdded) {
                    fetchPref?.summary = getString(R.string.pif_fetch_pixel_beta_summary)
                    fetchPref?.isEnabled = true
                    findPreference<Preference>("pif_fetch_auto")?.isEnabled = true
                }
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.VIEW_UNKNOWN

    companion object {
        private const val TAG = "PlayIntegrityFix"
        internal const val PIF_CONFIG_KEY = "spoof_pif_config"
        internal const val PIF_AUTO_UPDATE_KEY = "spoof_pif_auto_update"
        private const val PIF_CONFIG_NAME = "pif.json"
        private const val GOOGLE_URL = "https://developer.android.com"
        private const val FLASH_URL = "https://flash.android.com"
        private const val FLASH_API = "https://content-flashstation-pa.googleapis.com/v1/builds"
        private const val PIXEL_BULLETIN_URL = "https://source.android.com/docs/security/bulletin/pixel"
        private const val BOT_CONTENTS_API =
            "https://api.github.com/repos/KOWX712/PlayIntegrityFix/contents/device_prop?ref=bot"
        internal const val VENDING_PACKAGE = "com.android.vending"
        private const val PHOTOS_PACKAGE = "com.google.android.apps.photos"

        // Fallback model names for older devices; new Pixels (11, 12, ...) are scraped dynamically
        // directly from developer.android.com HTML tables and remote prop files.
        private val DEVICE_MODEL_MAP = mapOf(
            "oriole" to "Pixel 6",
            "raven" to "Pixel 6 Pro",
            "bluejay" to "Pixel 6a",
            "panther" to "Pixel 7",
            "cheetah" to "Pixel 7 Pro",
            "lynx" to "Pixel 7a",
            "shiba" to "Pixel 8",
            "tangorpro" to "Pixel Tablet",
            "felix" to "Pixel Fold",
            "husky" to "Pixel 8 Pro",
            "akita" to "Pixel 8a",
            "tokay" to "Pixel 9",
            "caiman" to "Pixel 9 Pro",
            "komodo" to "Pixel 9 Pro XL",
            "comet" to "Pixel 9 Pro Fold",
            "tegu" to "Pixel 9a",
            "frankel" to "Pixel 10",
            "blazer" to "Pixel 10 Pro",
            "mustang" to "Pixel 10 Pro XL",
            "rango" to "Pixel 10 Pro Fold",
            "stallion" to "Pixel 10a",
        )

        private val KNOWN_INITIAL_SDK = mapOf(
            "oriole" to 31, "raven" to 31,
            "bluejay" to 32,
            "panther" to 33, "cheetah" to 33, "lynx" to 33, "felix" to 33, "tangorpro" to 33,
            "shiba" to 34, "husky" to 34, "akita" to 34,
            "tokay" to 34, "caiman" to 34, "komodo" to 34, "comet" to 34,
            "tegu" to 35, "stallion" to 35,
            "frankel" to 36, "blazer" to 36, "mustang" to 36, "rango" to 36,
        )

        internal fun killPackage(context: Context, pkg: String) {
            try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                am.forceStopPackage(pkg)
            } catch (_: Exception) {}
        }

        /**
         * Reads the config from a JSON string (stored in Settings.Secure).
         * Also handles legacy prop-format strings in case an old value is present.
         */
        internal fun readConfigData(content: String): Map<String, String> {
            return try {
                val result = mutableMapOf<String, String>()
                val trimmed = content.trim()
                if (trimmed.startsWith("{")) {
                    val json = JSONObject(trimmed)
                    json.keys().forEach { key -> result[key] = json.optString(key, "") }
                } else {
                    trimmed.lines().forEach { line ->
                        val l = line.trim()
                        if (l.isNotEmpty() && !l.startsWith("#") && !l.startsWith("//")) {
                            val eq = l.indexOf('=')
                            if (eq > 0) result[l.substring(0, eq).trim()] = l.substring(eq + 1).trim()
                        }
                    }
                }
                result
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read config", e)
                emptyMap()
            }
        }

        /**
         * Normalises an imported PIF payload (JSON or prop-format) to a JSON string
         * suitable for storage in Settings.Secure.
         */
        private fun normalizePifPayload(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "{}"
            if (trimmed.startsWith("{")) return trimmed
            val json = JSONObject()
            trimmed.lines().forEach { line ->
                val stripped = line.trim()
                if (stripped.isEmpty() || stripped.startsWith("#") || stripped.startsWith("//")) return@forEach
                val eq = stripped.indexOf('=')
                if (eq > 0) {
                    val key = stripped.substring(0, eq).trim()
                    val value = stripped.substring(eq + 1).trim().substringBefore('#').trim()
                    if (key.isNotEmpty()) json.put(key, value)
                }
            }
            return json.toString(2)
        }

        /**
         * Extracts the numeric Pixel generation from a marketing model name (e.g. "Pixel 12 Pro" -> 12).
         * Future Pixels (11, 12, 13, ...) are ranked automatically without hardcoding codenames.
         */
        private fun pixelGeneration(model: String): Int {
            val match = Regex("""\bPixel\s+(\d+)""", RegexOption.IGNORE_CASE).find(model)
            if (match != null) {
                return match.groupValues[1].toIntOrNull() ?: 0
            }
            return when {
                model.contains("Tablet", ignoreCase = true) -> 8
                model.contains("Fold", ignoreCase = true) -> 8
                else -> 0
            }
        }

        /**
         * Orders candidate devices by newest Pixel generation first, shuffling variants within each
         * generation so devices spread across the latest lineup instead of hammering one fingerprint.
         */
        private fun prioritizeLatestGeneration(devices: List<PifDevice>): List<PifDevice> {
            return devices
                .groupBy { pixelGeneration(it.model) }
                .entries
                .sortedByDescending { it.key }
                .flatMap { it.value.shuffled() }
        }

        private fun initialSdkForDevice(device: String, model: String): Int {
            KNOWN_INITIAL_SDK[device]?.let { return it }
            val gen = pixelGeneration(model)
            return if (gen >= 10) {
                // Pixel 10 -> 36, Pixel 11 -> 37, Pixel 12 -> 38, ...
                (gen + 26).coerceIn(31, 99)
            } else {
                32
            }
        }

        private fun parsePixelTableModels(html: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            val rowPattern = Regex(
                """<tr\s+[^>]*id="([^"]+)"[^>]*>\s*<td[^>]*>(.*?)</td>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            )
            val htmlTagPattern = Regex("""<[^>]+>""")
            rowPattern.findAll(html).forEach { match ->
                val codename = match.groupValues[1].trim().lowercase()
                val rawModel = htmlTagPattern.replace(match.groupValues[2], "")
                    .replace("&nbsp;", " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (codename.isNotEmpty() && rawModel.isNotEmpty()) {
                    map[codename] = rawModel
                }
            }
            return map
        }

        private fun parseAutomaticProfile(raw: String, device: String): PifFetchResult.Success {
            val fields = readConfigData(raw)
            val fingerprint = fields["FINGERPRINT"].orEmpty()
            val parts = Regex(
                """google/(${Regex.escape(device)}_beta)/(${Regex.escape(device)}):(CANARY|[0-9]+)/([A-Za-z0-9._-]+)/([A-Za-z0-9._-]+):user/release-keys"""
            ).matchEntire(fingerprint) ?: error("Invalid Pixel fingerprint")
            val model = fields["MODEL"].orEmpty().trim()
            require(model.startsWith("Pixel", ignoreCase = true)) { "Unexpected Pixel model: $model" }
            require(fields["MANUFACTURER"] == "Google") { "Invalid manufacturer" }
            val patch = fields["SECURITY_PATCH"].orEmpty()
            LocalDate.parse(patch)
            val initialSdk = fields["DEVICE_INITIAL_SDK_INT"]?.toIntOrNull()
                ?: initialSdkForDevice(device, model)
            require(initialSdk in 21..100) { "Invalid initial SDK" }
            val id = parts.groupValues[4]
            val release = parts.groupValues[3]
            val json = JSONObject().apply {
                put("TYPE", "user")
                put("TAGS", "release-keys")
                put("ID", id)
                put("BRAND", "google")
                put("DEVICE", device)
                put("FINGERPRINT", fingerprint)
                put("MANUFACTURER", "Google")
                put("MODEL", model)
                put("PRODUCT", parts.groupValues[1])
                put("RELEASE", if (release == "CANARY") releaseForBuildId(id) else release)
                put("SECURITY_PATCH", patch)
                put("DEVICE_INITIAL_SDK_INT", initialSdk.toString())
                put("SDK_INT", "32")
                put("DEBUG", false)
            }
            return PifFetchResult.Success(model, json)
        }

        private fun fetchDynamicBotDeviceOrder(): List<String> {
            val discovered = try {
                val conn = URL(BOT_CONTENTS_API).openConnection().apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "PredatorOS-PIF/1.0")
                }
                val body = conn.getInputStream().use {
                    it.readBytes().toString(StandardCharsets.UTF_8)
                }
                val arr = JSONArray(body)
                val found = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name", "").orEmpty()
                    if (name.endsWith("_beta.prop")) {
                        val codename = name.removeSuffix("_beta.prop")
                        if (codename.isNotBlank()) found.add(codename)
                    }
                }
                found
            } catch (_: Exception) {
                emptyList()
            }

            if (discovered.isEmpty()) {
                return DEVICE_MODEL_MAP.entries
                    .groupBy { pixelGeneration(it.value) }
                    .entries
                    .sortedByDescending { it.key }
                    .flatMap { it.value.map { e -> e.key }.shuffled() }
            }

            // Unknown codenames in the feed are usually brand-new Pixel releases (e.g. Pixel 11/12).
            val unknownNew = discovered.filter { it !in DEVICE_MODEL_MAP }.shuffled()
            val knownSorted = discovered
                .filter { it in DEVICE_MODEL_MAP }
                .groupBy { pixelGeneration(DEVICE_MODEL_MAP[it].orEmpty()) }
                .entries
                .sortedByDescending { it.key }
                .flatMap { it.value.shuffled() }
            return unknownNew + knownSorted
        }

        /**
         * Auto-detects and fetches a fingerprint from the newest available Pixel generation
         * (e.g. Pixel 12 once Google publishes its Beta/Canary, falling back cleanly to the
         * newest available Pixel lineup):
         *   1. Official Google Beta / QPR OTA (scraped directly from developer.android.com)
         *   2. Official Google Canary via Flash Tool API (auto-discovers new codenames & models)
         *   3. Dynamic KOWX712 community bot feed (discovers new *_beta.prop files automatically)
         */
        internal fun fetchAutomaticPif(): PifFetchResult {
            // 1. Official Google Beta / QPR OTA — directly picks up new Pixels as soon as Google posts them
            try {
                val betaDevices = prioritizeLatestGeneration(fetchAvailableDevices())
                for (device in betaDevices.take(4)) {
                    val result = buildPifFromDevice(device)
                    if (result is PifFetchResult.Success) {
                        val initialSdk = initialSdkForDevice(device.device, device.model)
                        result.pifData.put("DEVICE_INITIAL_SDK_INT", initialSdk.toString())
                        return result
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Auto Beta fetch failed, trying Canary: ${e.message}")
            }

            // 2. Official Google Canary — dynamic table scrape + Flash Tool API
            try {
                val (canaryDevices, apiKey) = fetchAvailableCanaryDevices()
                if (!apiKey.isNullOrEmpty()) {
                    for (device in prioritizeLatestGeneration(canaryDevices).take(4)) {
                        val result = buildCanaryPifFromDevice(device, apiKey)
                        if (result is PifFetchResult.Success) {
                            val initialSdk = initialSdkForDevice(device.device, device.model)
                            result.pifData.put("DEVICE_INITIAL_SDK_INT", initialSdk.toString())
                            return result
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Auto Canary fetch failed, trying bot feed: ${e.message}")
            }

            // 3. Fallback: KOWX712 community feed (dynamically discovers newest codenames)
            val sources = listOf(
                "https://raw.githubusercontent.com/KOWX712/PlayIntegrityFix/bot/device_prop",
                "https://fastly.jsdelivr.net/gh/KOWX712/PlayIntegrityFix@bot/device_prop"
            )
            for (device in fetchDynamicBotDeviceOrder().take(6)) {
                for (source in sources) {
                    try {
                        val connection = URL("$source/${device}_beta.prop").openConnection().apply {
                            connectTimeout = 10000
                            readTimeout = 10000
                        }
                        val raw = connection.getInputStream().use { input ->
                            val bytes = input.readNBytes(16385)
                            require(bytes.size <= 16384) { "Profile too large" }
                            String(bytes, StandardCharsets.UTF_8)
                        }
                        return parseAutomaticProfile(raw, device)
                    } catch (_: Exception) {
                        continue
                    }
                }
            }

            return PifFetchResult.Error("Could not fetch a profile. Current configuration kept.")
        }

        private fun fetchPartialUrl(url: String, maxBytes: Int): String {
            val conn = URL(url).openConnection()
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.getInputStream().use { input ->
                val buf = ByteArray(512)
                val sb = StringBuilder()
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buf)
                    if (read == -1) break
                    sb.append(String(buf, 0, read, StandardCharsets.ISO_8859_1))
                    total += read
                }
                return sb.toString()
            }
        }

        data class PifDevice(
            val product: String,
            val device: String,
            val model: String,
            val otaUrl: String,
        )

        internal sealed class PifFetchResult {
            data class Success(val model: String, val pifData: JSONObject) : PifFetchResult()
            data class Error(val message: String) : PifFetchResult()
        }

        /**
         * Scrapes Google's developer site (both main beta and newest QPR download-ota pages) to
         * discover all available beta Pixel devices and their official marketing model names.
         */
        private fun fetchAvailableDevices(): List<PifDevice> {
            val versionsHtml = URL("$GOOGLE_URL/about/versions").readText(StandardCharsets.UTF_8)
            val knownVersions = Regex("""https://developer\.android\.com/about/versions/(\d+)""")
                .findAll(versionsHtml).map { it.groupValues[1].toInt() }.toSet().sortedDescending()

            val maxVersion = knownVersions.firstOrNull() ?: return emptyList()
            val versions = listOf(maxVersion + 1) + knownVersions

            for (version in versions) {
                val candidateUrls = mutableListOf<String>()
                try {
                    val versionHtml = URL("$GOOGLE_URL/about/versions/$version")
                        .readText(StandardCharsets.UTF_8)
                    val qprPaths = Regex("""href="(/about/versions/$version/qpr(\d+)/download-ota)"""")
                        .findAll(versionHtml)
                        .map { it.groupValues[2].toInt() to it.groupValues[1] }
                        .sortedByDescending { it.first }
                        .map { "$GOOGLE_URL${it.second}" }
                        .distinct()
                        .toList()
                    candidateUrls.addAll(qprPaths)
                } catch (_: Exception) {
                }
                candidateUrls.add("$GOOGLE_URL/about/versions/$version/download-ota")

                for (downloadUrl in candidateUrls) {
                    try {
                        val otaHtml = URL(downloadUrl).readText(StandardCharsets.UTF_8)
                        val otaList = Regex("""href="(https://dl\.google\.com/[^"]*ota/([^/"]+_beta)[^"]*?)"""")
                            .findAll(otaHtml).map { it.groupValues[1] to it.groupValues[2] }.toList()
                        if (otaList.isEmpty()) continue

                        val tableModels = parsePixelTableModels(otaHtml)
                        val devices = mutableListOf<PifDevice>()
                        val seen = mutableSetOf<String>()
                        for ((otaUrl, product) in otaList) {
                            val device = product.replace("_beta", "")
                            if (device in seen) continue
                            seen.add(device)
                            val model = tableModels[device.lowercase()]
                                ?: DEVICE_MODEL_MAP[device]
                                ?: device
                            devices.add(PifDevice(product, device, model, otaUrl))
                        }
                        if (devices.isNotEmpty()) return devices
                    } catch (_: Exception) {
                        continue
                    }
                }
            }
            return emptyList()
        }

        private fun releaseForBuildId(buildId: String?): String {
            val id = buildId.orEmpty().uppercase()
            if (id.isEmpty()) return "17"
            return when {
                listOf("AP2", "AP1", "UP1", "UD1", "UQ1").any { id.startsWith(it) } -> "14"
                listOf("AP3", "AP4", "BP1", "BP2", "VP1").any { id.startsWith(it) } -> "15"
                listOf("CP1", "CP2", "CP3", "WP1", "WP2", "BP3", "BP4").any { id.startsWith(it) } -> "16"
                else -> {
                    // Android 17+ canary/trunk IDs advance alphabetically (CP/ZP/DP/EP/...)
                    val first = id[0]
                    if (first in 'D'..'K' && id.length >= 2 && id[1] in listOf('P', 'Q', 'R', 'S', 'D', 'A')) {
                        (18 + (first - 'D')).toString()
                    } else {
                        "17"
                    }
                }
            }
        }

        /**
         * Fetches OTA metadata header for a specific device and builds pif JSON.
         */
        private fun buildPifFromDevice(pifDevice: PifDevice): PifFetchResult {
            try {
                val partial = fetchPartialUrl(pifDevice.otaUrl, 4096)

                val fingerprint = Regex("""post-build=(.*)""").find(partial)?.groupValues?.get(1)?.trim()
                    ?: return PifFetchResult.Error("Could not extract fingerprint")
                val securityPatch = Regex("""security-patch-level=(.*)""").find(partial)?.groupValues?.get(1)?.trim()
                    ?: return PifFetchResult.Error("Could not extract security patch")

                val fpParts = fingerprint.split("/")
                val buildId = fpParts.getOrNull(3) ?: ""
                val release = fpParts.getOrNull(2)?.substringAfter(":", "")
                    .orEmpty().ifEmpty { releaseForBuildId(buildId) }

                val pifJson = JSONObject().apply {
                    put("TYPE", "user")
                    put("TAGS", "release-keys")
                    put("ID", buildId)
                    put("BRAND", "google")
                    put("DEVICE", pifDevice.device)
                    put("FINGERPRINT", fingerprint)
                    put("MANUFACTURER", "Google")
                    put("MODEL", pifDevice.model)
                    put("PRODUCT", pifDevice.product)
                    put("RELEASE", release)
                    put("SECURITY_PATCH", securityPatch)
                    put("DEVICE_INITIAL_SDK_INT", "21")
                    put("DEBUG", false)
                    put("SDK_INT", "32")
                }
                return PifFetchResult.Success(pifDevice.model, pifJson)
            } catch (e: Exception) {
                return PifFetchResult.Error("Failed: ${e.message}")
            }
        }

        private fun fetchAvailableCanaryDevices(): Pair<List<PifDevice>, String?> {
            try {
                val versionsHtml = URL("$GOOGLE_URL/about/versions").readText(StandardCharsets.UTF_8)
                val knownVersions = Regex("""https://developer\.android\.com/about/versions/(\d+)""")
                    .findAll(versionsHtml).map { it.groupValues[1].toInt() }.toSet().sortedDescending()

                val maxVersion = knownVersions.firstOrNull() ?: return emptyList<PifDevice>() to null
                val versions = listOf(maxVersion + 1) + knownVersions

                for (version in versions) {
                    try {
                        val latestHtml = URL("$GOOGLE_URL/about/versions/$version")
                            .readText(StandardCharsets.UTF_8)
                        val qprPath = Regex("""href="(/about/versions/$version/qpr(\d+)/download-ota)"""")
                            .findAll(latestHtml)
                            .map { it.groupValues[2].toInt() to it.groupValues[1] }
                            .maxByOrNull { it.first }
                            ?.second ?: "/about/versions/$version/download-ota"

                        val fiHtml = URL("$GOOGLE_URL$qprPath").readText(StandardCharsets.UTF_8)
                        val tableModels = parsePixelTableModels(fiHtml)

                        val devices = mutableListOf<PifDevice>()
                        for ((device, rawModel) in tableModels) {
                            val model = rawModel.ifEmpty { DEVICE_MODEL_MAP[device] ?: device }
                            devices.add(
                                PifDevice(
                                    product = "${device}_beta",
                                    device = device,
                                    model = model,
                                    otaUrl = "",
                                )
                            )
                        }

                        if (devices.isEmpty()) continue

                        val flashHtml = URL(FLASH_URL).readText(StandardCharsets.UTF_8)
                        val apiKey = Regex("""AIza[0-9A-Za-z_-]{35}""").find(flashHtml)?.value

                        return devices to apiKey
                    } catch (_: Exception) {
                        continue
                    }
                }

                return emptyList<PifDevice>() to null
            } catch (e: Exception) {
                Log.e(TAG, "Canary device fetch failed", e)
                return emptyList<PifDevice>() to null
            }
        }

        private fun buildCanaryPifFromDevice(pifDevice: PifDevice, apiKey: String): PifFetchResult {
            try {
                if (apiKey.isEmpty()) return PifFetchResult.Error("Flash Tool API key unavailable")

                val buildsUrl = "$FLASH_API?product=${pifDevice.product}&key=$apiKey"
                val buildsConn = URL(buildsUrl).openConnection().apply {
                    setRequestProperty("Referer", FLASH_URL)
                    setRequestProperty("X-Goog-Api-Key", apiKey)
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val buildsJson = buildsConn.getInputStream().use {
                    it.readBytes().toString(StandardCharsets.UTF_8)
                }

                val root = JSONObject(buildsJson)
                val buildsArray = root.optJSONArray("flashstationBuild")
                    ?: return PifFetchResult.Error("No flashstationBuild array in Flash Tool response")

                var id: String? = null
                var incremental: String? = null
                var canaryId: String? = null

                for (i in buildsArray.length() - 1 downTo 0) {
                    val b = buildsArray.optJSONObject(i) ?: continue
                    val meta = b.optJSONObject("previewMetadata") ?: continue
                    if (!meta.optBoolean("canary")) continue

                    val rc = b.optString("releaseCandidateName")
                    val bid = b.optString("buildId")
                    if (rc.isEmpty() || bid.isEmpty()) continue

                    id = rc
                    incremental = bid
                    canaryId = meta.optString("id").takeIf { it.contains("canary-") }
                    break
                }

                if (id == null || incremental == null) {
                    return PifFetchResult.Error("No canary build found for ${pifDevice.product}")
                }

                val fingerprint =
                    "google/${pifDevice.product}/${pifDevice.device}:CANARY/$id/$incremental:user/release-keys"

                val canaryMonth = canaryId?.let {
                    Regex("""canary-(\d{4})(\d{2})""").find(it)?.let { m ->
                        "${m.groupValues[1]}-${m.groupValues[2]}"
                    }
                } ?: return PifFetchResult.Error("Failed to derive canary month id")

                val securityPatch = try {
                    val bulletinHtml = URL(PIXEL_BULLETIN_URL).readText(StandardCharsets.UTF_8)
                    Regex("""<td>($canaryMonth-\d{2})</td>""").find(bulletinHtml)?.groupValues?.get(1)
                        ?: "$canaryMonth-05"
                } catch (e: Exception) {
                    Log.d(TAG, "Bulletin fetch failed, using estimated patch: ${e.message}")
                    "$canaryMonth-05"
                }

                val pifJson = JSONObject().apply {
                    put("TYPE", "user")
                    put("TAGS", "release-keys")
                    put("ID", id)
                    put("BRAND", "google")
                    put("DEVICE", pifDevice.device)
                    put("FINGERPRINT", fingerprint)
                    put("MANUFACTURER", "Google")
                    put("MODEL", pifDevice.model)
                    put("PRODUCT", pifDevice.product)
                    put("RELEASE", releaseForBuildId(id))
                    put("SECURITY_PATCH", securityPatch)
                    put("DEVICE_INITIAL_SDK_INT", "32")
                    put("DEBUG", false)
                    put("SDK_INT", "32")
                }

                return PifFetchResult.Success(pifDevice.model, pifJson)
            } catch (e: Exception) {
                return PifFetchResult.Error("Failed: ${e.message}")
            }
        }
    }
}
