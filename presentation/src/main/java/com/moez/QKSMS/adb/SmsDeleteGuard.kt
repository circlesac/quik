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

internal data class SmsFingerprintRecord(
    val id: Long?,
    val address: String,
    val body: String,
    val date: Long?,
    val dateSent: Long?,
    val read: Long?,
    val status: Long?,
    val threadId: Long?,
    val type: Long?
)

internal object SmsDeleteGuard {
    private val fingerprintSelection = Regex("^fingerprint=([0-9a-fA-F]{64})$")

    fun parseFingerprint(selection: String?, selectionArgs: Array<out String>?): String {
        require(selectionArgs.isNullOrEmpty()) { "selection arguments are not supported" }
        return fingerprintSelection.matchEntire(selection ?: "")
            ?.groupValues
            ?.get(1)
            ?.lowercase()
            ?: throw IllegalArgumentException("delete requires one full SHA-256 fingerprint")
    }

    fun fingerprint(record: SmsFingerprintRecord): String {
        val canonical = buildString {
            append("{\"_id\":").appendJsonNumber(record.id)
            append(",\"address\":").appendJsonString(record.address)
            append(",\"body\":").appendJsonString(record.body)
            append(",\"date\":").appendJsonNumber(record.date)
            append(",\"date_sent\":").appendJsonNumber(record.dateSent)
            append(",\"read\":").appendJsonNumber(record.read)
            append(",\"status\":").appendJsonNumber(record.status)
            append(",\"thread_id\":").appendJsonNumber(record.threadId)
            append(",\"type\":").appendJsonNumber(record.type)
            append('}')
        }
        return sha256Hex(canonical)
    }
}
