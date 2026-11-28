/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.legacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyCircuitBreakerTest {

    @Test
    fun onePixelActivityOnlyEffectiveBelowApi29() {
        assertTrue(LegacyKeepAlive.isOnePixelEffective(enabledByHost = true, sdkInt = 21))
        assertTrue(LegacyKeepAlive.isOnePixelEffective(enabledByHost = true, sdkInt = 28))
        assertFalse(LegacyKeepAlive.isOnePixelEffective(enabledByHost = false, sdkInt = 28))
        assertFalse(LegacyKeepAlive.isOnePixelEffective(enabledByHost = true, sdkInt = 29))
        assertFalse(LegacyKeepAlive.isOnePixelEffective(enabledByHost = true, sdkInt = 36))
    }
}
