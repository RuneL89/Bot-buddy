package com.botbuddy.mobile

import com.botbuddy.mobile.data.ApprovalRuleUi
import com.botbuddy.mobile.data.RULE_MATCH_TYPES
import com.botbuddy.mobile.data.buildMatchSummary
import com.botbuddy.mobile.data.buildRuleBody
import com.botbuddy.mobile.data.filterRulesByBot
import com.botbuddy.mobile.data.parseRules
import com.botbuddy.mobile.data.ruleCreatedLabel
import com.botbuddy.mobile.data.ruleEffectLabel
import com.botbuddy.mobile.data.ruleExpiryLabel
import com.botbuddy.mobile.data.ruleScopeLabel
import com.botbuddy.mobile.data.validateNewRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/**
 * Hub ▸ Approval rules pure logic (docs/APPROVAL_POLICY_PLAN.md §2 D-AP-11, §4, §6, AP-4):
 * parseRules, match summaries, validateNewRule, buildRuleBody, the bot filter and the
 * card labels — all pinned on the JVM.
 */
class ApprovalRulesDataTest {

    private val sample = """
        [
          {
            "id": "rule_1",
            "scope": "global",
            "effect": "allow",
            "match": { "tool": "gmail_send", "recipient": "bob@example.com" },
            "label": "Always allow Gmail send to bob@example.com",
            "source": "user",
            "createdAt": "2026-12-14T10:15:00.000Z"
          },
          {
            "id": "rule_2",
            "scope": "bot",
            "botId": "bot_muse",
            "botName": "Muse",
            "effect": "ask",
            "match": { "tool": "bash", "commandPattern": "rm temp\\.txt" },
            "label": "Ask before rm temp.txt",
            "source": "user",
            "createdAt": "2026-12-13T09:00:00.000Z"
          },
          {
            "id": "rule_3",
            "scope": "global",
            "effect": "allow",
            "match": { "pathPrefix": "C:\\Temp\\" },
            "label": "Allow temp",
            "source": "auto",
            "created_at": "2026-12-12T08:00:00.000Z"
          }
        ]
    """.trimIndent()

    @Test
    fun `parseRules reads mixed global and bot-scoped rules with match summaries`() {
        val rules = parseRules(sample)
        assertEquals(3, rules.size)

        val first = rules[0]
        assertEquals("rule_1", first.id)
        assertEquals("global", first.scope)
        assertEquals("", first.botId)
        assertEquals("", first.botName)
        assertEquals("allow", first.effect)
        assertEquals("Tool: gmail_send · Recipient: bob@example.com", first.matchSummary)
        assertEquals("recipient", first.matchField)
        assertEquals("bob@example.com", first.matchValue)
        assertEquals("Always allow Gmail send to bob@example.com", first.label)
        assertEquals("user", first.source)
        assertEquals("2026-12-14T10:15:00.000Z", first.createdAt)

        val second = rules[1]
        assertEquals("bot", second.scope)
        assertEquals("bot_muse", second.botId)
        assertEquals("Muse", second.botName)
        assertEquals("ask", second.effect)
        assertEquals("Tool: bash · Command: rm temp\\.txt", second.matchSummary)
        assertEquals("commandPattern", second.matchField)
        assertEquals("rm temp\\.txt", second.matchValue)

        val third = rules[2]
        assertEquals("Path prefix: C:\\Temp\\", third.matchSummary)
        assertEquals("pathPrefix", third.matchField)
        assertEquals("C:\\Temp\\", third.matchValue)
        // createdAt falls back to the snake_case column when the camelCase one is absent.
        assertEquals("2026-12-12T08:00:00.000Z", third.createdAt)
    }

    @Test
    fun `parseRules tolerates malformed bodies, missing ids and a rules wrapper`() {
        assertTrue(parseRules("").isEmpty())
        assertTrue(parseRules("not json").isEmpty())
        assertTrue(parseRules("{}").isEmpty())
        val rows = """
            [
              { "scope": "global", "effect": "allow", "match": { "tool": "x" } },
              { "id": "rule_9", "scope": "bot", "botId": "b1", "bot_id": "b1",
                "bot_name": "Fallback Name", "effect": "ask",
                "match": { "domain": "example.com" }, "label": "L" }
            ]
        """.trimIndent()
        val parsed = parseRules(rows)
        assertEquals(1, parsed.size)
        assertEquals("rule_9", parsed[0].id)
        assertEquals("b1", parsed[0].botId)
        assertEquals("Fallback Name", parsed[0].botName)
        assertEquals("Domain: example.com", parsed[0].matchSummary)

        val wrapped = parseRules("""{ "rules": ${JSONArray(sample).toString()} }""")
        assertEquals(3, wrapped.size)
    }

    @Test
    fun `match summary handles unknown keys, arrays and an empty match`() {
        val match = JSONObject()
            .put("tool", "mcp__x__y")
            .put("amountMax", 50)
            .put("customKey", "v")
        assertEquals("Tool: mcp__x__y · Max amount: 50 · customKey: v", buildMatchSummary(match))

        val arrayMatch = JSONObject().put(
            "recipient",
            JSONArray().put("a@example.com").put("b@example.com"),
        )
        assertEquals("Recipient: a@example.com, b@example.com", buildMatchSummary(arrayMatch))
        assertEquals("Any match", buildMatchSummary(JSONObject()))

        // Rule with an empty match still parses cleanly with no primary field.
        val rules = parseRules("""[{ "id": "r", "scope": "global", "effect": "ask", "match": {} }]""")
        assertEquals(1, rules.size)
        assertEquals("Any match", rules[0].matchSummary)
        assertNull(rules[0].matchField)
        assertNull(rules[0].matchValue)
    }

    @Test
    fun `validateNewRule rejects empty values and bad effects or match types`() {
        assertNotNull(validateNewRule("allow", "tool", ""))
        assertNotNull(validateNewRule("allow", "tool", "   "))
        assertNotNull(validateNewRule("maybe", "tool", "gmail_send"))
        assertNotNull(validateNewRule("allow", "server", "srv"))
        assertNull(validateNewRule("allow", "tool", " gmail_send "))
        assertNull(validateNewRule("ask", "tool", "mcp__botbuddy-browser__navigate"))
    }

    @Test
    fun `validateNewRule sanity-checks domains`() {
        assertNull(validateNewRule("allow", "domain", "example.com"))
        assertNull(validateNewRule("allow", "domain", "sub.example.co.uk"))
        assertNotNull(validateNewRule("allow", "domain", "https://example.com"))
        assertNotNull(validateNewRule("allow", "domain", "example.com/path"))
        assertNotNull(validateNewRule("allow", "domain", "bob@example.com"))
        assertNotNull(validateNewRule("allow", "domain", "localhost"))
        assertNotNull(validateNewRule("allow", "domain", "not a domain"))
    }

    @Test
    fun `validateNewRule sanity-checks path prefixes`() {
        assertNull(validateNewRule("allow", "pathPrefix", "C:\\Temp\\"))
        assertNull(validateNewRule("allow", "pathPrefix", "/home/me/Documents"))
        assertNotNull(validateNewRule("allow", "pathPrefix", "just-a-name"))
        assertNotNull(validateNewRule("allow", "pathPrefix", "C:temp"))
    }

    @Test
    fun `validateNewRule sanity-checks command patterns as regexes`() {
        assertNull(validateNewRule("allow", "commandPattern", "rm temp\\.txt"))
        assertNull(validateNewRule("allow", "commandPattern", "^gmail_send$"))
        assertNotNull(validateNewRule("allow", "commandPattern", "("))
        assertNotNull(validateNewRule("allow", "commandPattern", "[abc"))
    }

    @Test
    fun `validateNewRule sanity-checks recipients`() {
        assertNull(validateNewRule("allow", "recipient", "bob@example.com"))
        assertNotNull(validateNewRule("allow", "recipient", "bob"))
        assertNotNull(validateNewRule("allow", "recipient", "bob@"))
        assertNotNull(validateNewRule("allow", "recipient", "@example.com"))
        assertNotNull(validateNewRule("allow", "recipient", "bob example.com"))
    }

    @Test
    fun `buildRuleBody maps every match type onto its match key`() {
        for (type in RULE_MATCH_TYPES) {
            val body = buildRuleBody("global", null, "allow", type.key, "  value-${type.key}  ")
            assertEquals("global", body.getString("scope"))
            assertEquals("allow", body.getString("effect"))
            assertFalse("$type has no botId", body.has("botId"))
            val match = body.getJSONObject("match")
            assertEquals(1, match.length())
            assertEquals("value-${type.key}", match.getString(type.key))
        }
    }

    @Test
    fun `buildRuleBody includes botId only for a bot-scoped rule`() {
        val botBody = buildRuleBody("bot", "bot_muse", "ask", "recipient", " bob@example.com ")
        assertEquals("bot", botBody.getString("scope"))
        assertEquals("bot_muse", botBody.getString("botId"))
        assertEquals("ask", botBody.getString("effect"))
        assertEquals("bob@example.com", botBody.getJSONObject("match").getString("recipient"))

        val globalBody = buildRuleBody("global", "bot_muse", "allow", "tool", "gmail_send")
        assertEquals("global", globalBody.getString("scope"))
        assertFalse(globalBody.has("botId"))
    }

    @Test
    fun `filterRulesByBot keeps global rules plus the selected bot's own rules`() {
        val rules = parseRules(sample)
        assertEquals(3, filterRulesByBot(rules, "").size)
        // Muse: the two global rules + its bot-scoped rule.
        val muse = filterRulesByBot(rules, "bot_muse").map { it.id }
        assertEquals(listOf("rule_1", "rule_2", "rule_3"), muse)
        // Another bot still sees the global rules, never Muse's bot-scoped rule.
        val other = filterRulesByBot(rules, "bot_other").map { it.id }
        assertEquals(listOf("rule_1", "rule_3"), other)
    }

    @Test
    fun `parseRules carries expiresAt and ruleExpiryLabel flags temporary rules`() {
        val rows = """
            [
              { "id": "temp_1", "scope": "global", "effect": "allow",
                "match": { "tool": "x" }, "label": "Temp",
                "createdAt": "2026-12-14T10:00:00.000Z",
                "expiresAt": "2026-12-31T23:59:59.000Z" },
              { "id": "temp_2", "scope": "global", "effect": "allow",
                "match": { "tool": "y" }, "label": "Snake",
                "expires_at": "2027-01-02T00:00:00.000Z" },
              { "id": "forever", "scope": "global", "effect": "allow",
                "match": { "tool": "z" }, "label": "Standing", "expiresAt": null },
              { "id": "blank", "scope": "global", "effect": "allow",
                "match": { "tool": "w" }, "label": "Blank", "expiresAt": "" }
            ]
        """.trimIndent()
        val rules = parseRules(rows)
        assertEquals(4, rules.size)
        assertEquals("2026-12-31T23:59:59.000Z", rules[0].expiresAt)
        assertEquals("2027-01-02T00:00:00.000Z", rules[1].expiresAt)
        assertNull(rules[2].expiresAt)
        assertNull(rules[3].expiresAt)
        assertEquals("until 31 Dec 2026", ruleExpiryLabel(rules[0].expiresAt, ZoneId.of("UTC"), Locale.US))
        assertEquals("until 2 Jan 2027", ruleExpiryLabel(rules[1].expiresAt, ZoneId.of("UTC"), Locale.US))
        assertEquals("", ruleExpiryLabel(null, ZoneId.of("UTC"), Locale.US))
        assertEquals("", ruleExpiryLabel("", ZoneId.of("UTC"), Locale.US))
        assertEquals("", ruleExpiryLabel("not-a-date", ZoneId.of("UTC"), Locale.US))
    }

    @Test
    fun `labels cover scope, effect and created date`() {
        val global = ApprovalRuleUi("r1", "global", "", "", "allow", "Tool: x", "tool", "x", "L", "user", "2026-12-14T10:15:00.000Z")
        val bot = global.copy(scope = "bot", botId = "bot_muse", botName = "Muse", effect = "ask")
        val unnamed = bot.copy(botName = "")
        assertEquals("All bots", ruleScopeLabel(global))
        assertEquals("Muse", ruleScopeLabel(bot))
        assertEquals("bot_muse", ruleScopeLabel(unnamed))
        assertEquals("Allow", ruleEffectLabel("allow"))
        assertEquals("Ask first", ruleEffectLabel("ask"))
        assertEquals("14 Dec 2026", ruleCreatedLabel("2026-12-14T10:15:00.000Z", ZoneId.of("UTC"), Locale.US))
        assertEquals("", ruleCreatedLabel("", ZoneId.of("UTC"), Locale.US))
        assertEquals("", ruleCreatedLabel("not-a-date", ZoneId.of("UTC"), Locale.US))
    }
}
