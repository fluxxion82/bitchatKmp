package com.bitchat.local.prefs

import com.bitchat.domain.app.model.ActiveState
import com.bitchat.domain.app.model.UserState
import com.bitchat.domain.location.model.Channel
import com.bitchat.domain.location.model.GeohashChannelLevel
import com.bitchat.local.prefs.impl.LocalUserPreferences
import com.russhwolf.settings.PropertiesSettings
import com.russhwolf.settings.Settings
import com.russhwolf.settings.set
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalUserPreferencesUserStateTest {
    private val settings: Settings = PropertiesSettings(Properties())
    private val preferences = LocalUserPreferences(object : EncryptionSettingsFactory {
        override fun createEncrypted(name: String): Settings = settings
    })

    @Test
    fun `nothing saved reads as no state`() {
        assertNull(preferences.getUserState())
    }

    @Test
    fun `a saved chat comes back with the chat before it`() {
        val state = UserState.Active(
            ActiveState.Chat(
                channel = Channel.Location(GeohashChannelLevel.CITY, "9q8yy"),
                previousChannel = Channel.NamedChannel("#before"),
            )
        )

        preferences.setUserState(state)

        assertEquals(state, preferences.getUserState())
    }

    @Test
    fun `a gate saved over a chat leaves no state`() {
        preferences.setUserState(UserState.Active(ActiveState.Chat(Channel.Mesh)))

        preferences.setUserState(UserState.LocationServicesDisabled)

        assertNull(preferences.getUserState())
    }

    // Still active, so the mesh and LoRa start; the sheet itself is not reopened.
    @Test
    fun `a sheet saved as the state by an older build reads as the mesh chat`() {
        listOf("locations", "settings").forEach { sheet ->
            settings["userState"] = "active"
            settings["activeState"] = sheet

            assertEquals(UserState.Active(ActiveState.Chat(Channel.Mesh)), preferences.getUserState(), sheet)
        }
    }
}
