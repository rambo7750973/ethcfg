package com.ethcfg.app.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ethcfg.app.domain.ConfigProfile
import com.ethcfg.app.domain.ProfileRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.ethCfgStore by preferencesDataStore(name = "ethcfg")

/** 档案的序列化格式。测试用同一份编解码器做往返验证。 */
object ProfileCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(profiles: List<ConfigProfile>): String = json.encodeToString(profiles)

    fun decode(text: String?): List<ConfigProfile> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString<List<ConfigProfile>>(text)
        } catch (t: Throwable) {
            emptyList()
        }
    }
}

class ProfileStore(private val context: Context) {

    val profiles: Flow<List<ConfigProfile>> = context.ethCfgStore.data.map { preferences ->
        ProfileCodec.decode(preferences[PROFILES_KEY])
    }

    suspend fun currentProfiles(): List<ConfigProfile> =
        ProfileCodec.decode(context.ethCfgStore.data.first()[PROFILES_KEY])

    suspend fun save(profile: ConfigProfile) {
        context.ethCfgStore.edit { preferences ->
            val current = ProfileCodec.decode(preferences[PROFILES_KEY])
            val named = profile.copy(
                name = ProfileRules.uniqueName(profile.name, current, profile.id),
            )
            val updated = current.filterNot { it.id == profile.id } + named
            preferences[PROFILES_KEY] = ProfileCodec.encode(updated)
        }
    }

    suspend fun delete(id: String) {
        context.ethCfgStore.edit { preferences ->
            val current = ProfileCodec.decode(preferences[PROFILES_KEY])
            preferences[PROFILES_KEY] = ProfileCodec.encode(current.filterNot { it.id == id })
        }
    }

    private companion object {
        val PROFILES_KEY: Preferences.Key<String> = stringPreferencesKey("profiles_json")
        val PREFERRED_CHANNEL_KEY: Preferences.Key<String> =
            stringPreferencesKey("preferred_channel_id")
    }
}

class SettingsStore(private val context: Context) {

    val preferredChannelId: Flow<String?> = context.ethCfgStore.data.map { preferences ->
        preferences[PREFERRED_CHANNEL]
    }

    suspend fun setPreferredChannel(channelId: String?) {
        context.ethCfgStore.edit { preferences: MutablePreferences ->
            if (channelId == null) {
                preferences.remove(PREFERRED_CHANNEL)
            } else {
                preferences[PREFERRED_CHANNEL] = channelId
            }
        }
    }

    private companion object {
        val PREFERRED_CHANNEL: Preferences.Key<String> =
            stringPreferencesKey("preferred_channel_id")
    }
}
