package com.photobackup.app

import com.photobackup.app.backup.BackupPlanner
import com.photobackup.app.backup.BackupPlanner.Plan
import com.photobackup.app.backup.BackupPlanner.State
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupPlannerTest {

    private val mb = 1024L * 1024
    private val day = 86_400L
    private val now = 1_000 * day
    private val threshold = 100 * mb
    private val maxAge = 30 * day

    private fun decide(state: State) = BackupPlanner.decide(state, now, threshold, maxAge)

    @Test
    fun nothingNewNothingPending() {
        assertEquals(Plan.NOTHING, decide(State(0, 0, null, 0, 0)))
    }

    @Test
    fun smallNewDayGoesToDaily() {
        assertEquals(Plan.DAILY, decide(State(0, 0, null, 5 * mb, 3)))
        assertEquals(Plan.DAILY, decide(State(40 * mb, 4, now - 5 * day, 10 * mb, 2)))
    }

    @Test
    fun reachingThresholdConsolidates() {
        assertEquals(Plan.CONSOLIDATE, decide(State(95 * mb, 8, now - 9 * day, 5 * mb, 2)))
        assertEquals(Plan.CONSOLIDATE, decide(State(120 * mb, 3, now - day, 0, 0)))
    }

    @Test
    fun bigDayAloneConsolidatesImmediately() {
        assertEquals(Plan.CONSOLIDATE, decide(State(0, 0, null, 200 * mb, 80)))
        assertEquals(Plan.CONSOLIDATE, decide(State(10 * mb, 2, now - day, 200 * mb, 80)))
    }

    @Test
    fun oldPendingConsolidatesEvenBelowThreshold() {
        assertEquals(Plan.CONSOLIDATE, decide(State(10 * mb, 3, now - 30 * day, 0, 0)))
        assertEquals(Plan.CONSOLIDATE, decide(State(10 * mb, 3, now - 31 * day, 1 * mb, 1)))
        assertEquals(Plan.NOTHING, decide(State(10 * mb, 3, now - 29 * day, 0, 0)))
    }

    @Test
    fun singleOldDailyIsOnlyRelabeled() {
        assertEquals(Plan.RELABEL_SINGLE_DAILY, decide(State(10 * mb, 1, now - 30 * day, 0, 0)))
        // יש גם חדשים – צריך איחוד אמיתי
        assertEquals(Plan.CONSOLIDATE, decide(State(10 * mb, 1, now - 30 * day, 1 * mb, 1)))
    }
}
