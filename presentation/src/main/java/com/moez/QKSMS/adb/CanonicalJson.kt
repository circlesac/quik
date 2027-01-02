/*
 * Copyright (C) 2026
 *
 * This file is part of QUIK.
 *
 * QUIK is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.octoshrimpy.quik.adb

import java.security.MessageDigest

/**
 * The canonical JSON shared with Binder (circlesac/binder) for delete fingerprints. Binder computes the
 * same bytes from the rows it lists, so these rules must stay byte-for-byte in step with its
 * SmsFingerprint and MmsFingerprint: no whitespace, a missing number as `null`, and strings escaped as
 * below.
 */
internal fun StringBuilder.appendJsonNumber(value: Long?): StringBuilder = append(value ?: "null")

internal fun StringBuilder.appendJsonString(value: String): StringBuilder {
    append('"')
    value.forEach { character ->
        when (character) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000c' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (character.code < 0x20) {
                append("\\u")
                append(character.code.toString(16).padStart(4, '0'))
            } else {
                append(character)
            }
        }
    }
    return append('"')
}

/** Lowercase hex SHA-256 of the UTF-8 bytes of [canonical]. */
internal fun sha256Hex(canonical: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
