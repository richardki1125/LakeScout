package com.lakescout.app

import com.lakescout.app.network.models.Lake
import com.lakescout.app.network.models.MapItem
import com.lakescout.app.network.models.UserSession
import com.lakescout.app.ui.map.MapIconFactory
import com.lakescout.app.ui.map.MapViewModel
import com.lakescout.app.utils.RegistrationValidator
import com.lakescout.app.utils.UserRole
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
    fun guestSessionHasNoUserIdAndGuestRole() {
        val session = UserSession(
            userId = null,
            username = null,
            email = null,
            role = null,
            isGuest = true
        )
        assertTrue(session.isGuest)
        assertNull(session.userId)
        assertEquals(UserRole.GUEST, session.userRole)
    }

    @Test
    fun rolePermissionsMatchThreeTierRbacMatrix() {
        assertFalse(UserRole.GUEST.canCreateLake())
        assertFalse(UserRole.USER.canCreateLake())
        assertFalse(UserRole.USER.canEditLake(lakeOwnerId = 1L, currentUserId = 1L))
        assertFalse(UserRole.USER.canManageUsers())

        assertTrue(UserRole.OWNER.canCreateLake())
        assertTrue(UserRole.OWNER.canEditLake(lakeOwnerId = 5L, currentUserId = 5L))
        assertFalse(UserRole.OWNER.canEditLake(lakeOwnerId = 99L, currentUserId = 5L))
        assertFalse(UserRole.OWNER.canEditLake(lakeOwnerId = null, currentUserId = 5L))
        assertFalse(UserRole.OWNER.canManageUsers())

        assertTrue(UserRole.ADMIN.canCreateLake())
        assertTrue(UserRole.ADMIN.canEditLake(lakeOwnerId = null, currentUserId = 2L))
        assertTrue(UserRole.ADMIN.canDeleteLake(lakeOwnerId = 99L, currentUserId = 2L))
        assertTrue(UserRole.ADMIN.canManageUsers())
    }

    @Test
    fun registrationValidatorEnforcesEmailPasswordLengthAndMatch() {
        assertTrue(RegistrationValidator.isValidEmail("ricsi456@yahoo.com"))
        assertTrue(RegistrationValidator.isValidEmail("horgasz.nev+1@gmail.ro"))
        assertFalse(RegistrationValidator.isValidEmail("hibas-email"))
        assertFalse(RegistrationValidator.isValidEmail("a@b"))
        assertFalse(RegistrationValidator.isValidEmail("a b@c.com"))

        assertFalse(RegistrationValidator.isValidPasswordLength("1234567"))
        assertTrue(RegistrationValidator.isValidPasswordLength("12345678"))

        assertTrue(RegistrationValidator.doPasswordsMatch("Titkos123", "Titkos123"))
        assertFalse(RegistrationValidator.doPasswordsMatch("Titkos123", "Titkos124"))

        assertTrue(RegistrationValidator.isValidResetCode("482910"))
        assertFalse(RegistrationValidator.isValidResetCode("12345"))
        assertFalse(RegistrationValidator.isValidResetCode("12ab56"))
    }

    @Test
    fun clusterCountFormattingHandlesSmallAndLargeNumbers() {
        assertEquals("7", MapIconFactory.formatClusterCount(7))
        assertEquals("428", MapIconFactory.formatClusterCount(428))
        assertEquals("1.2k", MapIconFactory.formatClusterCount(1240))
        assertEquals("2k", MapIconFactory.formatClusterCount(2000))
        assertEquals("12k", MapIconFactory.formatClusterCount(12490))
    }

    @Test
    fun truncateLabelEllipsizesLongNames() {
        assertEquals("Szent Anna-tó", MapIconFactory.truncateLabel("Szent Anna-tó"))
        assertEquals(
            "Zeteváraljai vízt…",
            MapIconFactory.truncateLabel("Zeteváraljai víztározó")
        )
    }

    @Test
    fun expandBoundsAddsViewportPaddingAndClamps() {
        val padded = MapViewModel.expandBounds(
            minLat = 46.0,
            minLon = 25.0,
            maxLat = 47.0,
            maxLon = 26.0,
            paddingFraction = 0.20
        )
        assertEquals(45.8, padded.minLat, 0.0001)
        assertEquals(24.8, padded.minLon, 0.0001)
        assertEquals(47.2, padded.maxLat, 0.0001)
        assertEquals(26.2, padded.maxLon, 0.0001)
    }

    @Test
    fun mapItemFromLakeBuildsLakeTypeItem() {
        val lake = Lake(id = 15L, name = "Békás-tó", lat = 46.5, lon = 25.5)
        val item = MapItem.fromLake(lake)
        assertTrue(item.isLake)
        assertFalse(item.isCluster)
        assertEquals("lake:15", item.id)
        assertEquals(15L, item.lakeId)
    }
}
