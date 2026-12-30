package com.quillwise.app.ui.editor

import com.quillwise.app.data.ai.AiError
import com.quillwise.app.data.ai.MAX_INPUT_CHARS
import com.quillwise.app.data.ai.TransformEvent
import com.quillwise.app.data.ai.WritingTool
import com.quillwise.app.data.local.AppSettings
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `blank and oversized inputs block aiProvider and surface validation message`() = runTest {
        val provider = FakeAiProvider { _, _ -> flow { emit(TransformEvent.Completed(1)) } }
        val vm = EditorViewModel(
            aiProvider = provider,
            apiKeyStore = FakeApiKeyStore("key"),
            settingsRepository = FakeSettingsRepository(),
            historyDao = FakeHistoryDao(),
        )
        runCurrent()

        vm.setInput("   ")
        vm.runTransform()
        assertEquals(0, provider.calls.size)
        assertNotNull(vm.uiState.value.validationMessage)

        vm.setInput("x".repeat(MAX_INPUT_CHARS + 1))
        vm.runTransform()
        assertEquals(0, provider.calls.size)
        assertTrue(vm.uiState.value.validationMessage?.contains("24000") == true)
    }

    @Test
    fun `missing api key emits MissingApiKey without calling provider`() = runTest {
        val provider = FakeAiProvider { _, _ -> flow { emit(TransformEvent.Completed(1)) } }
        val vm = EditorViewModel(
            aiProvider = provider,
            apiKeyStore = FakeApiKeyStore(null),
            settingsRepository = FakeSettingsRepository(),
            historyDao = FakeHistoryDao(),
        )
        runCurrent()

        vm.setInput("Hello world")
        vm.runTransform()
        assertEquals(0, provider.calls.size)
        assertTrue(vm.uiState.value.error is AiError.MissingApiKey)
    }

    @Test
    fun `streaming deltas accumulate, parse jsonl, and save history only when enabled`() = runTest {
        val provider = FakeAiProvider { _, _ ->
            flow {
                emit(TransformEvent.Delta("{\"t\":\"First\"}\n"))
                emit(TransformEvent.Delta("{\"t\":\"Second\"}\n"))
                emit(TransformEvent.Completed(25))
            }
        }
        val historyDao = FakeHistoryDao()
        val settings = FakeSettingsRepository(AppSettings(saveHistory = true))
        val vm = EditorViewModel(provider, FakeApiKeyStore("key"), settings, historyDao, clock = { 123L })

        vm.setInput("Original sentence.")
        vm.selectTool(WritingTool.REPHRASE)
        vm.runTransform()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isStreaming)
        assertEquals(listOf("First", "Second"), vm.uiState.value.listItems)
        assertEquals(1, historyDao.currentRows.size)
        assertEquals(123L, historyDao.currentRows.first().createdAt)

        settings.updateSaveHistory(false)
        vm.runTransform()
        advanceUntilIdle()
        assertEquals(1, historyDao.currentRows.size)
    }

    @Test
    fun `applyResult updates input and undo restores previous text`() = runTest {
        val vm = EditorViewModel(
            FakeAiProvider { _, _ -> flow {} },
            FakeApiKeyStore("key"),
            FakeSettingsRepository(),
            FakeHistoryDao(),
        )
        vm.setInput("Before text")
        vm.applyResult("After text")
        assertEquals("After text", vm.uiState.value.inputText)

        vm.undo()
        assertEquals("Before text", vm.uiState.value.inputText)
    }

    @Test
    fun `starting new transform cancels previous in-flight request`() = runTest {
        val provider = FakeAiProvider { req, _ ->
            flow {
                if (req.tool == WritingTool.HUMANIZE) {
                    delay(5_000)
                    emit(TransformEvent.Delta("STALE_HUMANIZE"))
                } else {
                    emit(TransformEvent.Delta("FRESH_FIX"))
                }
                emit(TransformEvent.Completed(5))
            }
        }
        val vm = EditorViewModel(provider, FakeApiKeyStore("key"), FakeSettingsRepository(), FakeHistoryDao())
        vm.setInput("Sample text")
        vm.selectTool(WritingTool.HUMANIZE)
        vm.runTransform()
        runCurrent()

        vm.selectTool(WritingTool.FIX)
        vm.runTransform()
        advanceUntilIdle()

        assertEquals("FRESH_FIX", vm.uiState.value.rawOutput)
    }
}
