package com.geofencelab.experiment

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_FENCES = 100
private const val MAX_IMPORT_BYTES = 64 * 1024

@Entity
data class SavedFencePreset(
    @PrimaryKey val name: String,
    val json: String,
)

internal data class FenceDefinition(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int = 150,
    val transitions: Int = 7,
    val initialTriggers: Int = 0,
    val dwellSeconds: Int = 60,
    val expiryMinutes: Int = 30,
    val responsivenessSeconds: Int = 30,
) {
    fun validate() {
        require(label.isNotBlank() && label.length <= 60) { "Use a fence label of 1–60 characters." }
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Enter valid coordinates." }
        require(radiusMeters in 1..100_000) { "Radius must be 1–100,000 m." }
        require(transitions in 1..7 && initialTriggers and transitions == initialTriggers) {
            "Select at least one transition. Initial triggers must be enabled transitions."
        }
        require(dwellSeconds in 0..86_400 && expiryMinutes in 1..10_080 &&
            responsivenessSeconds in 0..86_400) { "Check dwell, expiry and responsiveness limits." }
    }
}

internal fun validateFences(fences: List<FenceDefinition>) {
    require(fences.size in 1..MAX_FENCES) { "Use 1–100 fences." }
    fences.forEach(FenceDefinition::validate)
    require(fences.map { it.label }.toSet().size == fences.size) { "Use a unique label for each fence." }
}

internal object FencePresetJson {
    fun read(input: InputStream): List<FenceDefinition> {
        val bytes = ByteArray(MAX_IMPORT_BYTES + 1)
        var length = 0
        while (length < bytes.size) {
            val count = input.read(bytes, length, bytes.size - length)
            if (count < 0) break
            length += count
        }
        require(length <= MAX_IMPORT_BYTES) { "Choose a JSON file under 64 KiB." }
        return decode(bytes.decodeToString(endIndex = length, throwOnInvalidSequence = true))
    }

    fun decode(json: String): List<FenceDefinition> {
        val root = JSONObject(json)
        require(root.strictInt("version", 0) == 1) { "Use fence preset JSON version 1." }
        val items = root.getJSONArray("fences")
        require(items.length() in 1..MAX_FENCES) { "Use 1–100 fences." }
        return List(items.length()) { index ->
            val item = items.getJSONObject(index)
            FenceDefinition(
                label = (item.get("label") as? String ?: error("Use a text label.")).trim(),
                latitude = (item.get("latitude") as? Number)?.toDouble() ?: error("Use a numeric latitude."),
                longitude = (item.get("longitude") as? Number)?.toDouble() ?: error("Use a numeric longitude."),
                radiusMeters = item.strictInt("radiusMeters", 150),
                transitions = item.strictInt("transitions", 7),
                initialTriggers = item.strictInt("initialTriggers", 0),
                dwellSeconds = item.strictInt("dwellSeconds", 60),
                expiryMinutes = item.strictInt("expiryMinutes", 30),
                responsivenessSeconds = item.strictInt("responsivenessSeconds", 30),
            )
        }.also(::validateFences)
    }

    fun encode(fences: List<FenceDefinition>): String {
        validateFences(fences)
        return JSONObject().put("version", 1).put("fences", JSONArray().apply {
            fences.forEach { fence ->
                put(JSONObject()
                    .put("label", fence.label).put("latitude", fence.latitude).put("longitude", fence.longitude)
                    .put("radiusMeters", fence.radiusMeters).put("transitions", fence.transitions)
                    .put("initialTriggers", fence.initialTriggers).put("dwellSeconds", fence.dwellSeconds)
                    .put("expiryMinutes", fence.expiryMinutes).put("responsivenessSeconds", fence.responsivenessSeconds))
            }
        }).toString()
    }

    private fun JSONObject.strictInt(key: String, fallback: Int): Int {
        if (!has(key)) return fallback
        val value = (get(key) as? Number)?.toDouble() ?: error("Use a whole number for $key.")
        require(value.isFinite() && value == value.toInt().toDouble()) { "Use a whole number for $key." }
        return value.toInt()
    }
}
