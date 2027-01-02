/*
 * Copyright (C) 2027
 *
 * This file is part of QUIK.
 *
 * QUIK is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package dev.octoshrimpy.quik.adb

/**
 * The raw columns of one chat (RCS) message row in Samsung One UI's `content://im/chat` that an RCS delete
 * fingerprint covers. A missing string column is an empty string; a missing number is null.
 */
internal data class RcsFingerprintRecord(
    val id: Long?,
    val address: String,
    val body: String,
    val contentType: String,
    val date: Long?,
    val dateSent: Long?,
    val read: Long?,
    val status: Long?,
    val threadId: Long?,
    val type: Long?
)

/**
 * The chat-message counterpart of [SmsDeleteGuard]: a SHA-256 over one `content://im/chat` row as Binder lists
 * it with `rcs_list`, so a delete goes through only when the message is still exactly the one the caller read.
 * Binder's RcsFingerprint computes the same canonical JSON, with the columns below in this order.
 */
internal object RcsDeleteGuard {
    fun fingerprint(record: RcsFingerprintRecord): String {
        val canonical = buildString {
            append("{\"_id\":").appendJsonNumber(record.id)
            append(",\"address\":").appendJsonString(record.address)
            append(",\"body\":").appendJsonString(record.body)
            append(",\"content_type\":").appendJsonString(record.contentType)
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
