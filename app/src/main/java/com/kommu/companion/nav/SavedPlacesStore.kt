package com.kommu.companion.nav

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedPlacesState(
    val home: PlaceResult? = null,
    val work: PlaceResult? = null,
    val favorites: List<PlaceResult> = emptyList(),
    val recents: List<PlaceResult> = emptyList(),
)

class SavedPlacesStore(context: Context) {
    private val prefs = context.getSharedPreferences("kommu_saved_places", Context.MODE_PRIVATE)

    fun load(): SavedPlacesState {
        return SavedPlacesState(
            home = decodePlace(prefs.getString("home", null)),
            work = decodePlace(prefs.getString("work", null)),
            favorites = decodeList(prefs.getString("favorites", null)),
            recents = decodeList(prefs.getString("recents", null)),
        )
    }

    fun addRecent(place: PlaceResult): SavedPlacesState {
        val current = load().recents.filterNot {
            it.name == place.name && kotlin.math.abs(it.latitude - place.latitude) < 1e-4
        }
        val updated = (listOf(place) + current).take(8)
        val arr = JSONArray().apply { updated.forEach { put(encodePlace(it)) } }
        prefs.edit().putString("recents", arr.toString()).apply()
        return load()
    }

    fun setHome(place: PlaceResult?): SavedPlacesState {
        prefs.edit().putString("home", place?.let(::encodePlace)?.toString()).apply()
        return load()
    }

    fun setWork(place: PlaceResult?): SavedPlacesState {
        prefs.edit().putString("work", place?.let(::encodePlace)?.toString()).apply()
        return load()
    }

    fun addFavorite(place: PlaceResult): SavedPlacesState {
        val current = load().favorites.filterNot {
            it.name == place.name && kotlin.math.abs(it.latitude - place.latitude) < 1e-4
        }
        val updated = (listOf(place) + current).take(15)
        val arr = JSONArray().apply { updated.forEach { put(encodePlace(it)) } }
        prefs.edit().putString("favorites", arr.toString()).apply()
        return load()
    }

    fun removeFavorite(place: PlaceResult): SavedPlacesState {
        val updated = load().favorites.filterNot {
            it.name == place.name && kotlin.math.abs(it.latitude - place.latitude) < 1e-4
        }
        val arr = JSONArray().apply { updated.forEach { put(encodePlace(it)) } }
        prefs.edit().putString("favorites", arr.toString()).apply()
        return load()
    }

    private fun encodePlace(p: PlaceResult) = JSONObject().apply {
        put("name", p.name)
        put("address", p.address)
        put("lat", p.latitude)
        put("lon", p.longitude)
    }

    private fun decodePlace(raw: String?): PlaceResult? {
        if (raw.isNullOrBlank()) return null
        return try {
            val o = JSONObject(raw)
            PlaceResult(
                name = o.getString("name"),
                address = o.optString("address", ""),
                latitude = o.getDouble("lat"),
                longitude = o.getDouble("lon"),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeList(raw: String?): List<PlaceResult> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                PlaceResult(
                    name = o.getString("name"),
                    address = o.optString("address", ""),
                    latitude = o.getDouble("lat"),
                    longitude = o.getDouble("lon"),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
