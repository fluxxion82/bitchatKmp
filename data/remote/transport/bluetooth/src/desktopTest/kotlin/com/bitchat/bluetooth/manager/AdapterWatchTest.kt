package com.bitchat.bluetooth.manager

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdapterWatchTest {

    private fun watch() = AdapterWatch(resumeAfterMs = 30_000L, resumeEveryMs = 30_000L)

    @Test
    fun nothingIsDueBeforeBlueZReportsAnything() {
        val watch = watch()

        assertFalse(watch.takePowerReturn())
        assertFalse(watch.discoveryDue(now = 1_000_000L))
        assertEquals(" adapter=? scan=?", watch.statusText())
    }

    @Test
    fun theAdapterComingBackAfterItWasOffIsOnePowerReturn() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = false, now = 0L)
        watch.onChanged(powered = true, discovering = null, now = 2_000L)

        assertTrue(watch.takePowerReturn())
        assertFalse(watch.takePowerReturn())
    }

    @Test
    fun poweredWithoutAnOffBeforeItIsNoPowerReturn() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = null, now = 0L)
        watch.onChanged(powered = true, discovering = true, now = 1_000L)

        assertFalse(watch.takePowerReturn())
    }

    @Test
    fun aPowerReturnIsNotTakenWhileTheAdapterIsOffAgain() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = null, now = 0L)
        watch.onChanged(powered = true, discovering = null, now = 1_000L)
        watch.onChanged(powered = false, discovering = null, now = 2_000L)

        assertFalse(watch.takePowerReturn())

        watch.onChanged(powered = true, discovering = null, now = 3_000L)

        assertTrue(watch.takePowerReturn())
        assertFalse(watch.takePowerReturn())
    }

    @Test
    fun discoveryThatStoppedIsDueAfterTheWait() {
        val watch = watch()

        watch.onChanged(powered = null, discovering = true, now = 0L)
        watch.onChanged(powered = null, discovering = false, now = 10_000L)

        assertFalse(watch.discoveryDue(now = 39_999L))
        assertTrue(watch.discoveryDue(now = 40_000L))
    }

    @Test
    fun discoveryIsNotAskedForAgainWithinTheInterval() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = false, now = 0L)

        assertTrue(watch.discoveryDue(now = 30_000L))
        assertFalse(watch.discoveryDue(now = 30_001L))
        assertFalse(watch.discoveryDue(now = 59_999L))
        assertTrue(watch.discoveryDue(now = 60_000L))
    }

    @Test
    fun discoveryReportedAgainIsNotDue() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = false, now = 0L)
        watch.onChanged(powered = null, discovering = true, now = 10_000L)

        assertFalse(watch.discoveryDue(now = 100_000L))
    }

    @Test
    fun theWaitStartsWhenDiscoveryStopsNotWhenItIsReportedStoppedAgain() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = false, now = 0L)
        watch.onChanged(powered = null, discovering = false, now = 20_000L)

        assertTrue(watch.discoveryDue(now = 30_000L))
    }

    @Test
    fun nothingIsDueWhileTheAdapterIsOff() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = false, now = 0L)

        assertFalse(watch.discoveryDue(now = 1_000_000L))
    }

    @Test
    fun discoveryIsDueAtOnceWhenTheAdapterComesBack() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = true, now = 0L)
        watch.onChanged(powered = false, discovering = false, now = 10_000L)
        watch.onChanged(powered = true, discovering = null, now = 12_000L)

        assertTrue(watch.discoveryDue(now = 12_000L))
        assertFalse(watch.discoveryDue(now = 41_999L))
        assertTrue(watch.discoveryDue(now = 42_000L))
    }

    @Test
    fun anAdapterThatGoesOffHasNoDiscoveryEvenWhenTheSignalDoesNotSaySo() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = true, now = 0L)
        watch.onChanged(powered = false, discovering = null, now = 10_000L)
        watch.onChanged(powered = true, discovering = null, now = 11_000L)

        assertTrue(watch.discoveryDue(now = 11_000L))
        assertEquals(" adapter=on scan=no", watch.statusText())
    }

    @Test
    fun discoveryNeverSeenIsNotDue() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = null, now = 0L)

        assertFalse(watch.discoveryDue(now = 1_000_000L))
    }

    @Test
    fun aFieldTheSignalLeavesOutKeepsItsValue() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = false, now = 0L)
        watch.onChanged(powered = null, discovering = null, now = 1_000L)

        assertEquals(" adapter=off scan=no", watch.statusText())
        assertFalse(watch.discoveryDue(now = 100_000L))
    }

    @Test
    fun theStatusSaysWhatBlueZReportedLast() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = true, now = 0L)

        assertEquals(" adapter=on scan=yes", watch.statusText())
    }

    @Test
    fun aSecondPowerReturnAsksForDiscoveryAtOnce() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = false, now = 0L)
        watch.onChanged(powered = true, discovering = null, now = 1_000L)
        assertTrue(watch.discoveryDue(now = 1_000L))
        watch.onChanged(powered = null, discovering = true, now = 2_000L)
        watch.onChanged(powered = false, discovering = false, now = 5_000L)
        watch.onChanged(powered = true, discovering = null, now = 6_000L)

        assertTrue(watch.discoveryDue(now = 6_000L))
    }

    @Test
    fun discoveryThatResumesAfterAPowerReturnAndStopsAgainWaitsAgain() {
        val watch = watch()

        watch.onChanged(powered = false, discovering = false, now = 0L)
        watch.onChanged(powered = true, discovering = null, now = 1_000L)
        watch.onChanged(powered = null, discovering = true, now = 2_000L)
        watch.onChanged(powered = null, discovering = false, now = 10_000L)

        assertFalse(watch.discoveryDue(now = 39_999L))
        assertTrue(watch.discoveryDue(now = 40_000L))
    }

    @Test
    fun anAdapterReportedOffHasNoDiscoveryWhateverTheSameSignalSays() {
        val watch = watch()

        watch.onChanged(powered = true, discovering = true, now = 0L)
        watch.onChanged(powered = false, discovering = true, now = 10_000L)

        assertEquals(" adapter=off scan=no", watch.statusText())

        watch.onChanged(powered = true, discovering = null, now = 11_000L)

        assertTrue(watch.discoveryDue(now = 11_000L))
    }

    @Test
    fun theDefaultWaitAndIntervalAreThirtySeconds() {
        val watch = AdapterWatch()

        watch.onChanged(powered = true, discovering = false, now = 0L)

        assertFalse(watch.discoveryDue(now = 29_999L))
        assertTrue(watch.discoveryDue(now = 30_000L))
        assertFalse(watch.discoveryDue(now = 59_999L))
        assertTrue(watch.discoveryDue(now = 60_000L))
    }
}
