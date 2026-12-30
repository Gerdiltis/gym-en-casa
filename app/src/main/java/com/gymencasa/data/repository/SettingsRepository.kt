package com.gymencasa.data.repository

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gymencasa.data.remote.ProfileDto
import com.gymencasa.data.remote.SupabaseProvider
import com.gymencasa.domain.ProfileOwner
import com.gymencasa.domain.model.Goal
import com.gymencasa.domain.model.Level
import com.gymencasa.domain.model.UserSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "settings")

/** User settings: cached locally in DataStore, mirrored to the Supabase `profiles` row. */
@Singleton
class SettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val supabase: SupabaseProvider,
    private val auth: AuthRepository,
) {
    private object Keys {
        val name = stringPreferencesKey("display_name")
        val level = stringPreferencesKey("level")
        val goal = stringPreferencesKey("goal")
        val equipment = stringSetPreferencesKey("equipment")
        val rest = intPreferencesKey("rest_between_sets_s")
        val sound = booleanPreferencesKey("sound")
        val vibration = booleanPreferencesKey("vibration")
        val voice = booleanPreferencesKey("voice")
        val onboarded = booleanPreferencesKey("onboarded")
        val darkTheme = booleanPreferencesKey("dark_theme")
        val pregnant = booleanPreferencesKey("pregnant")
        /** Account the cached profile belongs to (see [ProfileOwner]). */
        val owner = stringPreferencesKey("owner")
        /** Id of the last change not saved in the cloud yet (made offline); absent when everything is saved. */
        val pending = stringPreferencesKey("pending_push")
        /** Personal data; sound, voice and theme belong to the phone and are kept. */
        val profile = listOf(name, level, goal, equipment, rest, onboarded, pregnant, pending)
    }

    /** The signed-in account's settings: another account's cached profile is never exposed. */
    val settings: Flow<UserSettings> = combine(context.dataStore.data, auth.userIdFlow) { p, uid ->
        if (ProfileOwner.matches(p[Keys.owner], uid)) p.toSettings()
        else p.toMutablePreferences().apply { removeProfile() }.toSettings()
    }

    val darkTheme: Flow<Boolean> = context.dataStore.data.map { it[Keys.darkTheme] ?: false }

    suspend fun current(): UserSettings = settings.first()

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        val updated = transform(current())
        val uid = auth.userId
        val change = UUID.randomUUID().toString()
        context.dataStore.edit { p ->
            if (uid != null) {
                p[Keys.owner] = uid
                p[Keys.pending] = change
            }
            p[Keys.name] = updated.displayName
            p[Keys.level] = updated.level.slug
            p[Keys.goal] = updated.goal.slug
            p[Keys.equipment] = updated.equipment
            p[Keys.rest] = updated.restBetweenSetsSeconds.coerceIn(UserSettings.MIN_REST_SECONDS, UserSettings.MAX_REST_SECONDS)
            p[Keys.sound] = updated.soundEnabled
            p[Keys.vibration] = updated.vibrationEnabled
            p[Keys.voice] = updated.voiceEnabled
            p[Keys.onboarded] = updated.onboarded
            p[Keys.pregnant] = updated.pregnant
        }
        pushProfile(updated, change)
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.dataStore.edit { it[Keys.darkTheme] = dark }
    }

    private fun MutablePreferences.removeProfile() = Keys.profile.forEach { remove(it) }

    /** On sign-out: forget the personal data cached on this phone (the cloud copy stays). */
    suspend fun clearProfile() {
        context.dataStore.edit { it.removeProfile(); it[Keys.owner] = ProfileOwner.UNKNOWN }
    }

    /** Signed out with a profile of unrecorded owner: whoever signs in next must not inherit it. */
    suspend fun disownLegacyProfile() {
        context.dataStore.edit { if (it[Keys.owner] == null) it[Keys.owner] = ProfileOwner.UNKNOWN }
    }

    private suspend fun claimProfile(uid: String) {
        context.dataStore.edit {
            if (!ProfileOwner.matches(it[Keys.owner], uid)) it.removeProfile()
            it[Keys.owner] = uid
        }
    }

    /** After signing in on a new phone, restore the profile saved in the cloud. */
    suspend fun pullProfile() {
        val client = supabase.client ?: return
        val uid = auth.userId ?: return
        claimProfile(uid)
        // Changes made offline go up first: the older cloud copy must not overwrite them.
        context.dataStore.data.first()[Keys.pending]?.let { return pushProfile(current(), it) }
        runCatching {
            client.from("profiles").select { filter { eq("id", uid) } }.decodeSingleOrNull<ProfileDto>()
        }.onSuccess { remote ->
            if (remote != null && remote.equipment.isNotEmpty()) {
                context.dataStore.edit { p ->
                    // Signed out, switched account or changed something meanwhile.
                    if (p[Keys.owner] != uid || p[Keys.pending] != null) return@edit
                    remote.displayName?.let { p[Keys.name] = it }
                    p[Keys.level] = Level.fromSlug(remote.level).slug
                    p[Keys.goal] = Goal.fromSlug(remote.goal).slug
                    p[Keys.equipment] = remote.equipment.toSet()
                    p[Keys.rest] = remote.restBetweenSetsSeconds
                    p[Keys.pregnant] = remote.pregnant
                    p[Keys.onboarded] = true
                }
            }
        }.onFailure { Log.w(TAG, "pullProfile failed", it) }
    }

    private suspend fun pushProfile(s: UserSettings, change: String) {
        val client = supabase.client ?: return
        val uid = auth.userId ?: return
        runCatching {
            client.from("profiles").upsert(
                ProfileDto(uid, s.displayName, s.level.slug, s.goal.slug, s.equipment.toList(), s.restBetweenSetsSeconds, s.pregnant),
            )
        }.onSuccess {
            context.dataStore.edit { if (it[Keys.pending] == change) it.remove(Keys.pending) }
        }.onFailure { Log.w(TAG, "pushProfile failed", it) }
    }

    private fun Preferences.toSettings() = UserSettings(
        displayName = this[Keys.name] ?: "",
        level = Level.fromSlug(this[Keys.level]),
        goal = Goal.fromSlug(this[Keys.goal]),
        equipment = this[Keys.equipment] ?: emptySet(),
        restBetweenSetsSeconds = this[Keys.rest] ?: UserSettings.DEFAULT_REST_SECONDS,
        soundEnabled = this[Keys.sound] ?: true,
        vibrationEnabled = this[Keys.vibration] ?: true,
        voiceEnabled = this[Keys.voice] ?: true,
        onboarded = this[Keys.onboarded] ?: false,
        pregnant = this[Keys.pregnant] ?: false,
    )

    private companion object { const val TAG = "SettingsRepository" }
}
