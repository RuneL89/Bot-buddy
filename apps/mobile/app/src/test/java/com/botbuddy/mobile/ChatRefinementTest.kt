package com.botbuddy.mobile

import com.botbuddy.mobile.data.ChatStore
import com.botbuddy.mobile.data.LINK_STATUS_TEXT
import com.botbuddy.mobile.data.ModelCatalog
import com.botbuddy.mobile.data.ModelOption
import com.botbuddy.mobile.data.shouldPostRoutineResult
import com.botbuddy.mobile.data.shouldPostRunResult
import com.botbuddy.mobile.data.vaultRequestNeedsOwner
import com.botbuddy.mobile.data.waitNeedsOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRefinementTest {

    @Test
    fun `permission defaults to Full Access and resets on a fresh chat`() {
        val chat = ChatStore()
        assertTrue(chat.elevated.value)
        chat.setElevated(false)
        assertFalse(chat.elevated.value)
        // A new/opened chat always starts Full Access; the choice is never persisted.
        chat.newChat()
        assertTrue(chat.elevated.value)
    }

    @Test
    fun `model catalog resolves a concrete pick and explicit picks win`() {
        val chat = ChatStore()
        val catalog = ModelCatalog(
            models = listOf(
                ModelOption("deepseek/deepseek-chat", "DeepSeek", "DeepSeek · DeepSeek Chat"),
                ModelOption(
                    "deepseek/deepseek-reasoner",
                    "DeepSeek",
                    "DeepSeek · DeepSeek Reasoner",
                    reasoningLevels = listOf("low", "high", "max"),
                ),
            ),
            globalDefault = "deepseek/deepseek-reasoner",
        )
        chat.applyModelCatalog(catalog)
        assertEquals("deepseek/deepseek-reasoner\$high", chat.modelRef.value)

        chat.selectModel("deepseek/deepseek-reasoner\$max")
        assertEquals("deepseek/deepseek-reasoner\$max", chat.modelRef.value)
        // A later refresh keeps the explicit ref, including its effort.
        chat.applyModelCatalog(catalog)
        assertEquals("deepseek/deepseek-reasoner\$max", chat.modelRef.value)
    }

    @Test
    fun `only finished results and owner actions notify`() {
        assertTrue(waitNeedsOwner("owner"))
        assertFalse(waitNeedsOwner("timer"))
        assertFalse(waitNeedsOwner("email_reply"))
        assertFalse(waitNeedsOwner("page"))
        assertFalse(waitNeedsOwner("file"))
        assertFalse(waitNeedsOwner("vault_request"))
        assertFalse(waitNeedsOwner(""))

        assertTrue(vaultRequestNeedsOwner("routine", ""))
        assertTrue(vaultRequestNeedsOwner("chat", "2026-12-16T10:00:00Z"))
        assertFalse(vaultRequestNeedsOwner("chat", ""))
        assertFalse(vaultRequestNeedsOwner("phone", ""))

        assertTrue(shouldPostRunResult("completed", appInForeground = false, routineRun = false))
        assertTrue(shouldPostRunResult("failed", appInForeground = false, routineRun = false))
        assertFalse(shouldPostRunResult("cancelled", appInForeground = false, routineRun = false))
        assertFalse(shouldPostRunResult("completed", appInForeground = true, routineRun = false))
        assertFalse(shouldPostRunResult("completed", appInForeground = false, routineRun = true))

        assertTrue(shouldPostRoutineResult("done", appInForeground = false))
        assertTrue(shouldPostRoutineResult("failed", appInForeground = false))
        assertFalse(shouldPostRoutineResult("done", appInForeground = true))
        assertFalse(shouldPostRoutineResult("cancelled", appInForeground = false))
    }

    @Test
    fun `connection notification text is static and never working progress`() {
        assertEquals("Connected to your laptop over Tailscale", LINK_STATUS_TEXT)
        assertFalse(LINK_STATUS_TEXT.contains("working", ignoreCase = true))
    }
}
