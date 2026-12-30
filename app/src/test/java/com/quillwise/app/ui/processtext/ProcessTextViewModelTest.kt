package com.quillwise.app.ui.processtext

import com.quillwise.app.data.ai.MAX_PROCESS_TEXT_CHARS
import com.quillwise.app.data.ai.TransformEvent
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.testing.FakeAiProvider
import com.quillwise.app.testing.FakeApiKeyStore
import com.quillwise.app.testing.FakeHistoryDao
import com.quillwise.app.testing.FakeSettingsRepository
import com.quillwise.app.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProcessTextViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `initText starts idle and sends zero requests until user taps a tool`() = runTest {
        val provider = FakeAiProvider { _, _ -> flow { emit(TransformEvent.Completed(1)) } }
        val vm = ProcessTextViewModel(
            aiProvider = provider,
            apiKeyStore = FakeApiKeyStore("key"),
            settingsRepository = FakeSettingsRepository(),
            historyDao = FakeHistoryDao(),
        )

        vm.initText("Selected sentence", readOnly = false)
        advanceUntilIdle()

        assertNull(vm.uiState.value.selectedTool)
        assertEquals(0, provider.calls.size)
    }

    @Test
    fun `blank or oversized selection blocks aiProvider`() = runTest {
        val provider = FakeAiProvider { _, _ -> flow { emit(TransformEvent.Completed(1)) } }
        val vm = ProcessTextViewModel(provider, FakeApiKeyStore("key"), FakeSettingsRepository(), FakeHistoryDao())

        vm.initText("   ", readOnly = true)
        vm.selectToolAndRun(WritingTool.FIX)
        advanceUntilIdle()
        assertEquals(0, provider.calls.size)
        assertNotNull(vm.uiState.value.validationMessage)

        vm.initText("a".repeat(MAX_PROCESS_TEXT_CHARS + 5), readOnly = false)
        vm.selectToolAndRun(WritingTool.HUMANIZE)
        advanceUntilIdle()
        assertEquals(0, provider.calls.size)
        assertTrue(vm.uiState.value.validationMessage?.contains("8000") == true)
    }

    @Test
    fun `switching tool chips cancels prior stream so stale deltas never overwrite`() = runTest {
        val provider = FakeAiProvider { req, _ ->
            flow {
                if (req.tool == WritingTool.HUMANIZE) {
                    delay(5_000)
                    emit(TransformEvent.Delta("STALE"))
                } else {
                    emit(TransformEvent.Delta("CLEAN_FIX"))
                }
                emit(TransformEvent.Completed(5))
            }
        }
        val vm = ProcessTextViewModel(provider, FakeApiKeyStore("key"), FakeSettingsRepository(), FakeHistoryDao())
        vm.initText("Helo wrld", readOnly = false)

        vm.selectToolAndRun(WritingTool.HUMANIZE)
        runCurrent()
        vm.selectToolAndRun(WritingTool.FIX)
        advanceUntilIdle()

        assertEquals(WritingTool.FIX, vm.uiState.value.selectedTool)
        assertEquals("CLEAN_FIX", vm.uiState.value.rawOutput)
    }

    @Test
    fun `readOnly flag is preserved in ui state`() = runTest {
        val vm = ProcessTextViewModel(
            FakeAiProvider { _, _ -> flow {} },
            FakeApiKeyStore("key"),
            FakeSettingsRepository(),
            FakeHistoryDao(),
        )
        vm.initText("Read-only webpage text", readOnly = true)
        assertTrue(vm.uiState.value.isReadOnly)
    }
}
