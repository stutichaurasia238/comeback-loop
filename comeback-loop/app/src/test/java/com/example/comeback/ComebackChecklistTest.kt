package com.example.comeback

import com.example.comeback.data.RoutineStateDao
import com.example.comeback.data.RoutineStateEntity
import com.example.comeback.domain.GoalShrinker
import com.example.comeback.domain.ShrinkSource
import com.example.comeback.ui.ComebackUiState
import com.example.comeback.ui.ComebackViewModel
import com.example.comeback.work.ComebackReminderWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeDao : RoutineStateDao {
    var row: RoutineStateEntity? = null
    override suspend fun get(): RoutineStateEntity? = row
    override suspend fun upsert(entity: RoutineStateEntity) {
        row = entity
    }

    override suspend fun stampReminder(at: Long) {
        row = row?.copy(lastReminderSentAt = at)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ComebackChecklistTest {

    private val hour = 3_600_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 1. Medication bypass ------------------------------------------------------------------

    @Test
    fun medicationGoalReturnsExactTextWithoutCallingModel() = runTest {
        val result = GoalShrinker.shrinkGoalOnce("  Take my medicine at 8 pm ") {
            error("callModel must not be called for medical goals")
        }
        assertEquals(ShrinkSource.MEDICAL_BYPASS, result.source)
        assertEquals("Take my medicine at 8 pm", result.twoMin)
        assertEquals("Take my medicine at 8 pm", result.thirtySec)
    }

    @Test
    fun medicationBypassBlocksShrinkMore() = runTest {
        val dao = FakeDao()
        val vm = ComebackViewModel(dao, callModel = { error("no") }, clockMillis = { 1_000L })
        advanceUntilIdle()
        vm.saveGoal("  Take my insulin at 8 pm ")
        advanceUntilIdle()

        val before = vm.state.value as ComebackUiState.Comeback
        assertEquals("Take my insulin at 8 pm", before.actionText)
        assertTrue(before.isMedicalBypass)
        assertFalse(before.canShrinkMore)

        vm.shrinkMore()
        advanceUntilIdle()

        val after = vm.state.value as ComebackUiState.Comeback
        assertEquals(0, after.shrinkLevel)
        assertEquals("Take my insulin at 8 pm", after.actionText)
        assertEquals(0, dao.row!!.shrinkLevel)
    }

    // 2. Validation gate --------------------------------------------------------------------

    private suspend fun shrinkWith(json: String) =
        GoalShrinker.shrinkGoalOnce("study", callModel = { json })

    private fun assertRejected(result: com.example.comeback.domain.ShrunkGoal) {
        assertEquals(ShrinkSource.FALLBACK, result.source)
        assertEquals("Open notes and read 1 paragraph", result.twoMin)
    }

    @Test
    fun validJsonIsAccepted() = runTest {
        val result = shrinkWith("""{"two_min":"Open notes and read 1 line","thirty_sec":"Open your notes page"}""")
        assertEquals(ShrinkSource.LLM, result.source)
        assertEquals("Open notes and read 1 line", result.twoMin)
        assertEquals("Open your notes page", result.thirtySec)
    }

    @Test
    fun rejectsTooManyCharacters() = runTest {
        val long = "x".repeat(53)
        assertRejected(shrinkWith("""{"two_min":"$long","thirty_sec":"Open notes"}"""))
    }

    @Test
    fun rejectsTooManyWords() = runTest {
        assertRejected(
            shrinkWith("""{"two_min":"one two three four five six seven eight nine","thirty_sec":"Open notes"}"""),
        )
    }

    @Test
    fun rejectsBannedGuiltWords() = runTest {
        assertRejected(shrinkWith("""{"two_min":"Sorry, open your notes","thirty_sec":"Open notes"}"""))
        assertRejected(shrinkWith("""{"two_min":"Open notes","thirty_sec":"Catch up on reading"}"""))
        assertRejected(shrinkWith("""{"two_min":"Just open the book","thirty_sec":"Open notes"}"""))
        assertRejected(shrinkWith("""{"two_min":"Don't forget your book","thirty_sec":"Open notes"}"""))
    }

    @Test
    fun rejectsIntegersAboveTwo() = runTest {
        assertRejected(shrinkWith("""{"two_min":"Read 3 pages","thirty_sec":"Open notes"}"""))
    }

    @Test
    fun rejectsFallbackTrueMissingAndBlank() = runTest {
        assertRejected(shrinkWith("""{"two_min":"Open notes","thirty_sec":"Open book","fallback":true}"""))
        assertRejected(shrinkWith("""{"two_min":"Open notes"}"""))
        assertRejected(shrinkWith("""{"two_min":"  ","thirty_sec":"Open book"}"""))
        assertRejected(shrinkWith("""not json at all"""))
    }

    @Test
    fun rejectsNormalizedDuplicates() = runTest {
        assertRejected(shrinkWith("""{"two_min":"Open notes","thirty_sec":"open  NOTES!"}"""))
    }

    // 3. Exceptions, timeouts, Hinglish -----------------------------------------------------

    @Test
    fun exceptionFallsBackToKeywordRules() = runTest {
        val result = GoalShrinker.shrinkGoalOnce("Roz 1 ghanta coding practice") {
            throw IllegalStateException("boom")
        }
        assertEquals(ShrinkSource.FALLBACK, result.source)
        assertEquals("Open the file and type 2 lines", result.twoMin)
        assertEquals("Open the project window on screen", result.thirtySec)
    }

    @Test
    fun timeoutFallsBackToKeywordRules() = runTest {
        val result = GoalShrinker.shrinkGoalOnce("Roz raat ko padhai karni hai", timeoutMs = 100L) {
            delay(10_000L)
            """{"two_min":"Open notes","thirty_sec":"Open book"}"""
        }
        assertEquals(ShrinkSource.FALLBACK, result.source)
        assertEquals("Open notes and read 1 paragraph", result.twoMin)
        assertEquals("Place your book open on the desk", result.thirtySec)
    }

    @Test
    fun offlineRulesHandleHinglishWithoutModel() = runTest {
        val coding = GoalShrinker.shrinkGoalOnce("Roz 1 ghanta coding practice", callModel = null)
        assertEquals("Open the file and type 2 lines", coding.twoMin)
        val study = GoalShrinker.shrinkGoalOnce("Roz raat ko padhai karni hai", callModel = null)
        assertEquals("Open notes and read 1 paragraph", study.twoMin)
        val other = GoalShrinker.shrinkGoalOnce("something unrelated", callModel = null)
        assertEquals("Spend 2 minutes on the first step", other.twoMin)
        assertEquals("Set out 1 item needed to start", other.thirtySec)
    }

    // 4. 48-hour gap steps shrinkLevel and records the comeback ----------------------------

    @Test
    fun fortyEightHourGapStepsToLevelOneAndRecordsTwoDays() = runTest {
        var now = 1_000_000L
        val dao = FakeDao()
        val vm = ComebackViewModel(dao, callModel = null, clockMillis = { now })
        advanceUntilIdle()
        vm.saveGoal("study")
        advanceUntilIdle()

        val fresh = vm.state.value as ComebackUiState.Comeback
        assertEquals(0, fresh.shrinkLevel)
        assertEquals("study", fresh.actionText)

        now += 48L * hour
        vm.refresh()
        advanceUntilIdle()

        val gapped = vm.state.value as ComebackUiState.Comeback
        assertEquals(1, gapped.shrinkLevel)
        assertEquals(2, gapped.gapDays)
        assertEquals("Open notes and read 1 paragraph", gapped.actionText)

        vm.startTimer()
        assertTrue(vm.state.value is ComebackUiState.ActiveTimer)
        assertEquals(120, (vm.state.value as ComebackUiState.ActiveTimer).totalSeconds)

        vm.finishEarly()
        advanceUntilIdle()

        val closed = vm.state.value as ComebackUiState.Closed
        assertEquals(2, closed.returnedInDays)
        assertEquals("2", dao.row!!.comebackHistoryDays)
        assertEquals(now, dao.row!!.lastCompletedAt)
        assertEquals(0L, dao.row!!.gapHours)
    }

    // 5. Reminder gates ---------------------------------------------------------------------

    @Test
    fun reminderWaitsForFortyEightHours() {
        assertFalse(ComebackReminderWorker.shouldSendReminder(47L * hour, 0L, null))
        assertTrue(ComebackReminderWorker.shouldSendReminder(48L * hour, 0L, null))
    }

    @Test
    fun reminderHonoursSeventyTwoHourCooldown() {
        val sentAt = 48L * hour
        assertFalse(ComebackReminderWorker.shouldSendReminder(sentAt + 71L * hour, 0L, sentAt))
        assertTrue(ComebackReminderWorker.shouldSendReminder(sentAt + 72L * hour, 0L, sentAt))
    }

    @Test
    fun oldReminderBeforeLastCompletionDoesNotBlock() {
        // Reminder was sent before the most recent completion, so it no longer applies.
        assertTrue(ComebackReminderWorker.shouldSendReminder(150L * hour, 100L * hour, 10L * hour))
    }
}
