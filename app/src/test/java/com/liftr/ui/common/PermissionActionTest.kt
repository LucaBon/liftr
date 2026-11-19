package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionActionTest {

    @Test
    fun `permission state maps to request, rationale or open-settings`() {
        // granted wins over everything
        for (rationale in listOf(false, true)) for (asked in listOf(false, true)) {
            assertEquals(PermissionAction.NONE, permissionAction(true, rationale, asked))
        }
        // never asked: the system prompt (shouldShowRationale is false before the first request)
        assertEquals(PermissionAction.REQUEST, permissionAction(false, false, false))
        // denied once: explain, then request
        assertEquals(PermissionAction.RATIONALE, permissionAction(false, true, true))
        assertEquals(PermissionAction.RATIONALE, permissionAction(false, true, false))
        // asked before and no rationale possible: denied for good, only Settings can grant it
        assertEquals(PermissionAction.OPEN_SETTINGS, permissionAction(false, false, true))
    }

    @Test
    fun `the notification prompt is for API 33 and later, when not granted and never asked on this device`() {
        assertEquals(false, shouldRequestNotificationPermission(sdkInt = 32, granted = false, askedBefore = false))
        assertEquals(true, shouldRequestNotificationPermission(sdkInt = 33, granted = false, askedBefore = false))
        assertEquals(true, shouldRequestNotificationPermission(sdkInt = 35, granted = false, askedBefore = false))
        assertEquals(false, shouldRequestNotificationPermission(sdkInt = 34, granted = true, askedBefore = false))
        assertEquals("asked on this device already", false,
            shouldRequestNotificationPermission(sdkInt = 34, granted = false, askedBefore = true))
    }

    @Test
    fun `a tap on Open settings asks the system first and opens settings only when still not granted`() {
        assertEquals(true, shouldOpenSettingsAfterRequest(PermissionAction.OPEN_SETTINGS, granted = false))
        assertEquals(false, shouldOpenSettingsAfterRequest(PermissionAction.OPEN_SETTINGS, granted = true))
        assertEquals(false, shouldOpenSettingsAfterRequest(PermissionAction.REQUEST, granted = false))
        assertEquals(false, shouldOpenSettingsAfterRequest(PermissionAction.RATIONALE, granted = false))
    }
}
