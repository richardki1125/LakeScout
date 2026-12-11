package com.lakescout.app

import com.lakescout.app.data.model.Lake
import com.lakescout.app.data.model.UserSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LakeScoutModelTest {

    @Test
    fun lakeToStringReturnsNameForAutocompleteDropdown() {
        val lake = Lake(id = 42L, name = "Szent Anna-tó", lat = 46.126, lon = 25.888)
        assertEquals("Szent Anna-tó", lake.toString())
    }

    @Test
    fun guestSessionHasNoUserId() {
        val session = UserSession(
            userId = null,
            username = null,
            email = null,
            role = null,
            isGuest = true
        )
        assertTrue(session.isGuest)
        assertNull(session.userId)
    }

    @Test
    fun authenticatedSessionStoresUserDetails() {
        val session = UserSession(
            userId = 7L,
            username = "horgasz",
            email = "horgasz@example.com",
            role = "user",
            isGuest = false
        )
        assertFalse(session.isGuest)
        assertEquals(7L, session.userId)
        assertEquals("horgasz", session.username)
    }
}
