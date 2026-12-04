package com.botbuddy.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * org.json's optString returns the literal text "null" for JSON null values (ENG-02): a
 * null session title reached the UI as the word "null". These helpers normalize missing
 * keys and JSON nulls to "" — the same fix ApprovalsStore applied inline.
 */
fun JSONObject.optText(key: String): String =
    if (isNull(key) || !has(key)) "" else optString(key)

/** Array-entry twin of [optText]: a null or absent element reads as "", never "null". */
fun JSONArray.textAt(index: Int): String {
    val value = opt(index) ?: return ""
    if (value === JSONObject.NULL) return ""
    return value.toString()
}
