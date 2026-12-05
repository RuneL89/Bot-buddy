package com.botbuddy.mobile

import com.botbuddy.mobile.data.LaptopStatus
import com.botbuddy.mobile.data.approvalModeLabel
import com.botbuddy.mobile.data.defaultModelLabel
import com.botbuddy.mobile.data.formatUptime
import com.botbuddy.mobile.data.laptopStatusRows
import com.botbuddy.mobile.data.parseLaptopStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint 8 HW-1 phone side: `GET /system` parsing and the Hub ▸ Laptop row strings are
 * pure and pinned here — the screen only fetches and draws.
 */
class LaptopStatusTest {

    private fun payload(
        battery: Int? = 87,
        charging: Boolean? = false,
        locked: Boolean = false,
        remote: Boolean = true,
        autonomy: Boolean = false,
        running: Int = 2,
    ): String = JSONObject()
        .put("ok", true)
        .put("batteryPercent", battery ?: JSONObject.NULL)
        .put("charging", charging ?: JSONObject.NULL)
        .put("sessionLocked", locked)
        .put("remoteControlEnabled", remote)
        .put("autonomyPaused", autonomy)
        .put("runningRuns", running)
        .put("hostVersion", "0.1.0")
        .put("uptimeSeconds", 7830)
        .put("deviceName", "KOIVUVIITA-LAP")
        .toString()

    @Test
    fun `parses a full payload`() {
        val status = parseLaptopStatus(payload())!!
        assertEquals(87, status.batteryPercent)
        assertEquals(false, status.charging)
        assertEquals(false, status.sessionLocked)
        assertEquals(true, status.remoteControlEnabled)
        assertEquals(false, status.autonomyPaused)
        assertEquals(2, status.runningRuns)
        assertEquals("0.1.0", status.hostVersion)
        assertEquals(7830L, status.uptimeSeconds)
        assertEquals("KOIVUVIITA-LAP", status.deviceName)
    }

    @Test
    fun `a batteryless laptop parses to nulls, never a fake number`() {
        val status = parseLaptopStatus(payload(battery = null, charging = null))!!
        assertNull(status.batteryPercent)
        assertNull(status.charging)
    }

    @Test
    fun `a malformed body degrades to null instead of crashing the Hub`() {
        assertNull(parseLaptopStatus("not json at all"))
        assertNull(parseLaptopStatus(""))
    }

    @Test
    fun `status rows say charging and on battery in plain words`() {
        val charging = laptopStatusRows(parseLaptopStatus(payload(charging = true))!!).first()
        assertEquals("Power", charging.label)
        assertEquals("87% · charging", charging.value)

        val discharging = laptopStatusRows(parseLaptopStatus(payload(charging = false))!!).first()
        assertEquals("87% on battery", discharging.value)
    }

    @Test
    fun `unknown power states as unknown`() {
        val row = laptopStatusRows(parseLaptopStatus(payload(battery = null, charging = null))!!).first()
        assertEquals("Unknown (no battery reported)", row.value)
    }

    @Test
    fun `lock autonomy remote and runs render their state`() {
        val rows = laptopStatusRows(parseLaptopStatus(payload(locked = true, remote = false, autonomy = true, running = 0))!!)
            .associate { it.label to it.value }
        assertEquals("Locked", rows["Session lock"])
        assertEquals("Paused — Buddy asks before every step", rows["Autonomy"])
        assertEquals("Disabled", rows["Remote control"])
        assertEquals("None", rows["Runs now"])

        val live = laptopStatusRows(parseLaptopStatus(payload(running = 3))!!)
            .associate { it.label to it.value }
        assertEquals("3 running", live["Runs now"])
        assertEquals("Unlocked", live["Session lock"])
        assertTrue(live["Remote control"]!!.startsWith("Enabled"))
    }

    @Test
    fun `uptime formats humanly`() {
        assertEquals("<1 m", formatUptime(30))
        assertEquals("1 m", formatUptime(60))
        assertEquals("12 m", formatUptime(720))
        assertEquals("1 h", formatUptime(3600))
        assertEquals("2 h 10 m", formatUptime(7830))
    }

    @Test
    fun `approval mode labels cover the desktop's three modes`() {
        assertEquals("Auto Review (asks for anything risky)", approvalModeLabel("auto_review"))
        assertEquals("Read only", approvalModeLabel("read_only"))
        assertEquals("Run everything", approvalModeLabel("run_everything"))
        // The desktop's default (no saved setting) arrives as an empty value or null.
        assertEquals("Auto Review (asks for anything risky)", approvalModeLabel(null))
        assertEquals("Auto Review (asks for anything risky)", approvalModeLabel(""))
        // An unknown future value shows raw rather than lying.
        assertEquals("custom_mode", approvalModeLabel("custom_mode"))
    }

    @Test
    fun `default model falls back to Automatic`() {
        assertEquals("Automatic (ZCode's default)", defaultModelLabel(null))
        assertEquals("Automatic (ZCode's default)", defaultModelLabel(""))
        assertEquals("deepseek/deepseek-chat", defaultModelLabel("deepseek/deepseek-chat"))
    }

    @Test
    fun `laptop status value object keeps host version for About`() {
        val status: LaptopStatus = parseLaptopStatus(payload())!!
        assertTrue(status.hostVersion.isNotBlank())
    }
}
