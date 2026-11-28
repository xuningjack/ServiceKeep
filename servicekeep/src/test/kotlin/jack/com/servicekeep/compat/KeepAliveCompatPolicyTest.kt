package jack.com.servicekeep.compat

import jack.com.servicekeep.Constant
import jack.com.servicekeep.KeepAliveConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveCompatPolicyTest {

    @Test
    fun legacyNativeForkOnlyBelowApi21() {
        assertTrue(KeepAliveCompatPolicy.isLegacyNativeForkSupported(19))
        assertFalse(KeepAliveCompatPolicy.isLegacyNativeForkSupported(21))
        assertFalse(KeepAliveCompatPolicy.isLegacyNativeForkSupported(36))
    }

    @Test
    fun foregroundServiceAndChannelFromApi26() {
        assertFalse(KeepAliveCompatPolicy.requiresStartForegroundService(25))
        assertTrue(KeepAliveCompatPolicy.requiresStartForegroundService(26))
        assertFalse(KeepAliveCompatPolicy.requiresNotificationChannel(25))
        assertTrue(KeepAliveCompatPolicy.requiresNotificationChannel(26))
    }

    @Test
    fun foregroundServicePermissionFromApi28() {
        assertFalse(KeepAliveCompatPolicy.requiresForegroundServicePermission(26))
        assertTrue(KeepAliveCompatPolicy.requiresForegroundServicePermission(28))
    }

    @Test
    fun backgroundFgsRestrictionAndExpeditedFromApi31() {
        assertFalse(KeepAliveCompatPolicy.hasBackgroundFgsStartRestriction(30))
        assertTrue(KeepAliveCompatPolicy.hasBackgroundFgsStartRestriction(31))
        assertFalse(KeepAliveCompatPolicy.supportsExpeditedJob(30))
        assertTrue(KeepAliveCompatPolicy.supportsExpeditedJob(31))
    }

    @Test
    fun immutablePendingIntentFromApi23() {
        assertFalse(KeepAliveCompatPolicy.requiresImmutablePendingIntentFlag(21))
        assertTrue(KeepAliveCompatPolicy.requiresImmutablePendingIntentFlag(23))
        assertTrue(KeepAliveCompatPolicy.requiresImmutablePendingIntentFlag(36))
    }

    @Test
    fun notificationPermissionAndReceiverFlagsFromApi33() {
        assertFalse(KeepAliveCompatPolicy.requiresPostNotificationsRuntimePermission(32))
        assertTrue(KeepAliveCompatPolicy.requiresPostNotificationsRuntimePermission(33))
        assertFalse(KeepAliveCompatPolicy.requiresReceiverExportFlags(32))
        assertTrue(KeepAliveCompatPolicy.requiresReceiverExportFlags(33))
    }

    @Test
    fun explicitFgsTypeFromApi34() {
        assertFalse(KeepAliveCompatPolicy.requiresExplicitForegroundServiceType(33))
        assertTrue(KeepAliveCompatPolicy.requiresExplicitForegroundServiceType(34))
    }

    @Test
    fun bootRestrictionsFromApi35() {
        assertFalse(KeepAliveCompatPolicy.hasBootCompletedFgsTypeRestrictions(34))
        assertTrue(KeepAliveCompatPolicy.hasBootCompletedFgsTypeRestrictions(35))
    }

    @Test
    fun strictJobQuotasFromApi36() {
        assertFalse(KeepAliveCompatPolicy.enforcesStrictBackgroundJobQuotasFromFgs(35))
        assertTrue(KeepAliveCompatPolicy.enforcesStrictBackgroundJobQuotasFromFgs(36))
    }

    @Test
    fun periodicIntervalRespectsApi24Floor() {
        assertEquals(5 * 60 * 1000L, KeepAliveCompatPolicy.resolvePeriodicJobIntervalMillis(21))
        assertEquals(5 * 60 * 1000L, KeepAliveCompatPolicy.resolvePeriodicJobIntervalMillis(23))
        assertEquals(15 * 60 * 1000L, KeepAliveCompatPolicy.resolvePeriodicJobIntervalMillis(24))
        assertEquals(15 * 60 * 1000L, KeepAliveCompatPolicy.resolvePeriodicJobIntervalMillis(36))
    }

    @Test
    fun strategyDescriptionIsVersionSpecific() {
        val apis = intArrayOf(19, 21, 23, 24, 26, 28, 31, 33, 34, 35, 36)
        for (api in apis) {
            assertFalse(
                "empty at API $api",
                KeepAliveCompatPolicy.describeActiveStrategy(api).isEmpty()
            )
        }
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(19).contains("fork"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(25).contains("startService"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(28).contains("startForegroundService"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(31).contains("bindService"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(34).contains("specialUse"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(35).contains("onTimeout"))
        assertTrue(KeepAliveCompatPolicy.describeActiveStrategy(36).contains("配额"))
    }

    @Test
    fun defaultConfigHasSafeHeartbeatInterval() {
        val cfg = KeepAliveConfig()
        assertEquals(Constant.DEFAULT_HEARTBEAT_INTERVAL_MS, cfg.heartbeatIntervalMs)
        assertTrue(cfg.enableDebugLogging)
    }

    @Test(expected = IllegalArgumentException::class)
    fun configRejectsSubSecondHeartbeatInterval() {
        KeepAliveConfig(heartbeatIntervalMs = 500L)
    }
}
