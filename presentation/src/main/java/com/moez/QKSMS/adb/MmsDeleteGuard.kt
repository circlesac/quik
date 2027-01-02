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

/** One `text/plain` part of a system MMS: its `content://mms/part` `_id` and raw `text`. */
internal data class MmsTextPart(val id: Long?, val text: String)

/**
 * The raw `content://mms` row columns and the text parts that an MMS delete fingerprint covers. A missing
 * string column is an empty string; a missing number is null. [textParts] are in ascending part `_id`.
 */
internal data class MmsFingerprintRecord(
    val id: Long?,
    val date: Long?,
    val dateSent: Long?,
    val messageId: String,
    val messageType: Long?,
    val messageBox: Long?,
    val read: Long?,
    val subject: String,
    val threadId: Long?,
    val textParts: List<MmsTextPart>
)

/**
 * The MMS counterpart of [SmsDeleteGuard]: a SHA-256 over one system MMS as Binder lists it, so a delete
 * goes through only when the message is still exactly the one the caller read. Binder's MmsFingerprint
 * computes the same canonical JSON: the columns below in this order, then `text_parts` as
 * `[{"_id":…,"text":…}]` in ascending part id, then `thread_id`.
 */
internal object MmsDeleteGuard {
    fun fingerprint(record: MmsFingerprintRecord): String {
        val canonical = buildString {
            append("{\"_id\":").appendJsonNumber(record.id)
            append(",\"date\":").appendJsonNumber(record.date)
            append(",\"date_sent\":").appendJsonNumber(record.dateSent)
            append(",\"m_id\":").appendJsonString(record.messageId)
            append(",\"m_type\":").appendJsonNumber(record.messageType)
            append(",\"msg_box\":").appendJsonNumber(record.messageBox)
            append(",\"read\":").appendJsonNumber(record.read)
            append(",\"sub\":").appendJsonString(record.subject)
            append(",\"text_parts\":[")
            record.textParts.forEachIndexed { index, part ->
                if (index > 0) append(',')
                append("{\"_id\":").appendJsonNumber(part.id)
                append(",\"text\":").appendJsonString(part.text)
                append('}')
            }
            append("],\"thread_id\":").appendJsonNumber(record.threadId)
            append('}')
        }
        return sha256Hex(canonical)
    }
}
