/*
 * Copyright (C) 2026
 *
 * This file is part of QUIK.
 *
 * QUIK is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QUIK is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QUIK.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.adb

import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Process
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import dev.octoshrimpy.quik.injection.AppComponentManager
import dev.octoshrimpy.quik.injection.appComponent
import dev.octoshrimpy.quik.model.Message
import dev.octoshrimpy.quik.repository.ConversationRepository
import dev.octoshrimpy.quik.repository.MessageRepository
import timber.log.Timber
import java.security.MessageDigest
import javax.inject.Inject

/**
 * ContentProvider that exposes read / send / delete / mark over the SMS store to `adb shell content`
 * (and to on-device automation), reusing QUIK's own repositories. Because QUIK is the permanent
 * default SMS app, it holds full read+write rights on the system SMS provider at all times, so this
 * bridge needs no default-role juggling — unlike a standalone helper such as adbsms.
 *
 * Authority is `<applicationId>.adb` (e.g. `dev.octoshrimpy.quik.adb`, or `...debug.adb` for debug
 * builds). Examples:
 *
 *   # read (newest first; optional ?threadId= and ?limit=)
 *   adb shell content query  --uri content://dev.octoshrimpy.quik.adb/messages
 *   adb shell content query  --uri content://dev.octoshrimpy.quik.adb/messages/137
 *   adb shell content query  --uri content://dev.octoshrimpy.quik.adb/conversations
 *
 *   # send
 *   adb shell content insert --uri content://dev.octoshrimpy.quik.adb/messages \
 *       --bind address:s:+821012345678 --bind body:s:"hello from adb"
 *
 *   # delete one unchanged system SMS by content id and Binder fingerprint
 *   adb shell content delete --uri content://dev.octoshrimpy.quik.adb/sms/137 \
 *       --where "fingerprint=<full SHA-256>"
 *
 *   # delete one unchanged system MMS by content id and Binder fingerprint
 *   adb shell content delete --uri content://dev.octoshrimpy.quik.adb/mms/2922 \
 *       --where "fingerprint=<full SHA-256>"
 *
 *   # delete one unchanged chat (RCS) message from Samsung's content://im/chat by id and Binder fingerprint
 *   adb shell content delete --uri content://dev.octoshrimpy.quik.adb/rcs/5120 \
 *       --where "fingerprint=<full SHA-256>"
 *
 *   # mark the conversation of one system SMS read or unread, by content id
 *   adb shell content update --uri content://dev.octoshrimpy.quik.adb/sms/137 --bind read:i:1
 *
 *   # mark read/unread, or archive/unarchive the message's thread (either or both binds)
 *   adb shell content update --uri content://dev.octoshrimpy.quik.adb/messages/137 --bind read:i:1
 *   adb shell content update --uri content://dev.octoshrimpy.quik.adb/messages/137 --bind archived:i:1
 *
 * The /messages query hides messages in archived conversations by default (an inbox/agenda view);
 * pass ?includeArchived=1 to see them all.
 *
 * Security: the provider is exported (the `shell` uid lives in a different process, so adb can only
 * reach it when exported), which means any installed app could otherwise call it with no SMS
 * permission of its own. To prevent that, every call is gated **fail-closed** by the caller's uid —
 * kernel-supplied via Binder, so it cannot be spoofed. Only these callers are allowed:
 *
 *   - QUIK itself (same uid).
 *   - The `shell` uid, so `adb` works (adb is already gated by USB debugging + an authorized host).
 *   - An app in [BridgeCallers.TRUSTED], checked by package name and signing certificate (Android
 *     9+). This is Binder Dev, which agents drive over its own paired, per-agent-consented WSS
 *     protocol on phones where USB debugging stays off.
 *
 * Every other caller is rejected with SecurityException. There is no URL token either — a
 * query-parameter token leaks into logcat/dumpsys, and the uid gate is stronger and uniform across
 * read/send/delete/mark.
 */
class AdbMessagesProvider : ContentProvider() {

    @Inject lateinit var messageRepo: MessageRepository
    @Inject lateinit var conversationRepo: ConversationRepository

    private var injected = false
    private lateinit var authority: String
    private val matcher by lazy {
        UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(authority, "messages", MESSAGES)
            addURI(authority, "messages/#", MESSAGE_ID)
            addURI(authority, "sms/#", SMS_ID)
            addURI(authority, "mms/#", MMS_ID)
            addURI(authority, "rcs/#", RCS_ID)
            addURI(authority, "conversations", CONVERSATIONS)
        }
    }

    override fun onCreate(): Boolean {
        authority = "${context!!.packageName}.adb"
        return true
    }

    /**
     * The Dagger graph isn't ready at provider onCreate (before Application.onCreate), so inject lazily.
     * A call that cold-starts QUIK can arrive on a binder thread while Application.onCreate is still
     * running, so wait for the graph. Without the wait the call failed with an exception that cannot
     * cross processes, and the caller silently got 0 (a delete read as "already gone").
     */
    @Synchronized
    private fun ensureReady() {
        if (injected) return
        check(AppComponentManager.awaitInit(APP_INIT_TIMEOUT_MS)) { "QUIK is still starting" }
        appComponent.inject(this)
        injected = true
    }

    /**
     * Fail-closed caller gate: QUIK itself, the shell uid (for adb, itself gated by USB debugging)
     * and the signature-checked apps in [BridgeCallers] may call in. Uses Binder.getCallingUid(),
     * which the kernel supplies and a caller cannot forge.
     */
    private fun enforceCaller() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.SHELL_UID || isTrustedApp(uid)) return
        Timber.w("adb bridge: rejected caller uid=$uid")
        throw SecurityException("adb bridge: caller is not QUIK, adb or a trusted app; caller uid=$uid")
    }

    private fun isTrustedApp(uid: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val packages = requireNotNull(context).packageManager
        // The caller of this provider is visible to QUIK, so its packages can be read without <queries>.
        return BridgeCallers.isTrusted(packages.getPackagesForUid(uid)) { name, digest ->
            packages.hasSigningCertificate(name, digest, PackageManager.CERT_INPUT_SHA256)
        }
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        ensureReady()
        enforceCaller()

        return when (matcher.match(uri)) {
            MESSAGES, MESSAGE_ID -> {
                // Hide messages in archived conversations by default (an agenda/inbox view);
                // pass ?includeArchived=1 to see them all. Room repos expose per-thread reads,
                // so resolve the visible thread set from the conversation repo (non-archived,
                // plus archived when requested) and filter/collect messages against it.
                val includeArchived = uri.getQueryParameter("includeArchived") == "1"

                val visibleThreadIds = (conversationRepo.getConversationsSnapshot(false) +
                    if (includeArchived)
                        conversationRepo.getConversations(unreadAtTop = false, archived = true)
                            .blockingFirst()
                    else emptyList())
                    .map { it.id }
                    .toSet()

                val messages = when {
                    matcher.match(uri) == MESSAGE_ID ->
                        listOfNotNull(messageRepo.getMessage(ContentUris.parseId(uri)))

                    else -> {
                        val threadFilter = uri.getQueryParameter("threadId")?.toLongOrNull()
                        val threadIds =
                            if (threadFilter != null) listOf(threadFilter)
                            else visibleThreadIds.toList()
                        threadIds.flatMap { messageRepo.getMessagesSync(it) }
                    }
                }
                    .filter { includeArchived || it.threadId in visibleThreadIds }
                    .sortedByDescending { it.date }

                val limit = uri.getQueryParameter("limit")?.toIntOrNull() ?: messages.size

                MatrixCursor(MESSAGE_COLUMNS).apply {
                    messages.take(limit).forEach { m ->
                        // getSummary() returns the SMS body, or for MMS the subject + part
                        // summaries (incl. image labels) — so MMS text is exposed too, not just
                        // the empty `body` column.
                        addRow(arrayOf(
                            m.id, m.id, m.threadId, m.contentId, m.address, m.getSummary(),
                            m.date, m.dateSent, if (m.read) 1 else 0, if (m.seen) 1 else 0,
                            m.type, m.boxId, m.subId, if (m.locked) 1 else 0
                        ))
                    }
                }
            }

            CONVERSATIONS -> {
                val results = conversationRepo.getConversationsSnapshot(false)
                    .sortedByDescending { it.date }

                MatrixCursor(CONVERSATION_COLUMNS).apply {
                    results.forEach { c ->
                        addRow(arrayOf(
                            c.id, c.id, c.getTitle(),
                            c.recipients.joinToString(", ") { it.address },
                            c.snippet ?: "", c.date, if (c.unread) 1 else 0,
                            if (c.pinned) 1 else 0, if (c.blocked) 1 else 0
                        ))
                    }
                }
            }

            else -> throw IllegalArgumentException("Unsupported uri: $uri")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        ensureReady()
        enforceCaller()

        if (matcher.match(uri) != MESSAGES)
            throw IllegalArgumentException("insert (send) only supported on /messages: $uri")

        val address = values?.getAsString("address")
            ?: throw IllegalArgumentException("missing 'address'")
        val body = values.getAsString("body") ?: ""
        val subId = values.getAsInteger("subId") ?: -1

        val sent = messageRepo.sendNewMessages(subId, listOf(address), body, listOf(), false, 0)
        Timber.v("adb bridge: sent ${sent.size} message(s) to $address")

        return sent.firstOrNull()
            ?.let { ContentUris.withAppendedId(Uri.parse("content://$authority/messages"), it.id) }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        ensureReady()
        enforceCaller()

        val kind = matcher.match(uri)
        require(kind == SMS_ID || kind == MMS_ID || kind == RCS_ID) {
            "delete only supports one guarded system message at /sms/{contentId}, /mms/{contentId} or /rcs/{contentId}"
        }
        require(uri.query == null) { "delete query parameters are not supported" }
        val contentId = ContentUris.parseId(uri)
        require(contentId > 0) { "message content id must be positive" }
        val expectedFingerprint = SmsDeleteGuard.parseFingerprint(selection, selectionArgs)

        check(isDefaultSmsApp()) {
            "QUIK must be the default SMS app before deletion"
        }

        return when (kind) {
            SMS_ID -> deleteSms(contentId, expectedFingerprint)
            MMS_ID -> deleteMms(contentId, expectedFingerprint)
            else -> deleteRcs(contentId, expectedFingerprint)
        }
    }

    /**
     * Deletes one chat (RCS) message from Samsung One UI's telephony provider (`content://im/chat`). Only the
     * default SMS app may write it: the provider checks the WRITE_SMS app op, which Android grants to that role.
     * QUIK keeps no copy of chat messages, so only the system row is deleted and checked.
     */
    private fun deleteRcs(contentId: Long, expectedFingerprint: String): Int {
        val live = readSystemRcs(contentId) ?: return 0
        if (!sameFingerprint(RcsDeleteGuard.fingerprint(live), expectedFingerprint)) {
            throw SecurityException("chat message changed since it was read")
        }
        val resolver = requireNotNull(context).contentResolver
        if (resolver.delete(ContentUris.withAppendedId(RCS_CHAT, contentId), null, null) != 1) return 0
        check(readSystemRcs(contentId) == null) { "message deletion could not be verified" }
        Timber.v("adb bridge: deleted one guarded chat message")
        return 1
    }

    private fun deleteSms(contentId: Long, expectedFingerprint: String): Int {
        val live = readSystemSms(contentId) ?: return 0
        if (!sameFingerprint(SmsDeleteGuard.fingerprint(live), expectedFingerprint)) {
            throw SecurityException("SMS changed since it was read")
        }
        val deleted = deleteVerified(
            threadId = live.threadId ?: return 0,
            systemUri = ContentUris.withAppendedId(Sms.CONTENT_URI, contentId),
            isLocal = { message -> message.isSms() && message.contentId == contentId },
            systemGone = { readSystemSms(contentId) == null }
        )
        if (deleted == 1) Timber.v("adb bridge: deleted one guarded SMS")
        return deleted
    }

    private fun deleteMms(contentId: Long, expectedFingerprint: String): Int {
        val live = readSystemMms(contentId) ?: return 0
        if (!sameFingerprint(MmsDeleteGuard.fingerprint(live), expectedFingerprint)) {
            throw SecurityException("MMS changed since it was read")
        }
        val deleted = deleteVerified(
            threadId = live.threadId ?: return 0,
            systemUri = ContentUris.withAppendedId(Mms.CONTENT_URI, contentId),
            isLocal = { message -> message.isMms() && message.contentId == contentId },
            systemGone = { readSystemMms(contentId) == null }
        )
        if (deleted == 1) Timber.v("adb bridge: deleted one guarded MMS")
        return deleted
    }

    /**
     * Deletes one system message and QUIK's own copy of it, then checks that both are gone. Returns 0
     * without deleting when QUIK has no single local copy or the system provider deletes nothing.
     */
    private fun deleteVerified(
        threadId: Long,
        systemUri: Uri,
        isLocal: (Message) -> Boolean,
        systemGone: () -> Boolean
    ): Int {
        val local = messageRepo.getMessagesSync(threadId).singleOrNull(isLocal) ?: return 0
        if (requireNotNull(context).contentResolver.delete(systemUri, null, null) != 1) return 0

        messageRepo.deleteMessages(listOf(local.id))
        conversationRepo.updateConversations(listOf(threadId))

        check(systemGone() && messageRepo.getMessage(local.id) == null) {
            "message deletion could not be verified"
        }
        return 1
    }

    private fun sameFingerprint(live: String, expected: String): Boolean = MessageDigest.isEqual(
        live.toByteArray(Charsets.US_ASCII),
        expected.toByteArray(Charsets.US_ASCII)
    )

    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int {
        ensureReady()
        enforceCaller()

        val read = values?.getAsInteger("read")
        val archived = values?.getAsInteger("archived")
        if (matcher.match(uri) == SMS_ID) return markSystemSmsRead(uri, read, archived)
        if (read == null && archived == null)
            throw IllegalArgumentException("update supports the 'read' and/or 'archived' flag")

        val ids = when (matcher.match(uri)) {
            MESSAGE_ID -> listOf(ContentUris.parseId(uri))
            MESSAGES -> parseIdsFromSelection(selection)
            else -> throw IllegalArgumentException("Unsupported update uri: $uri")
        }
        if (ids.isEmpty()) return 0

        // read/unread and archive/unarchive both operate per-thread, so resolve threads from the ids.
        val threadIds = ids.mapNotNull { messageRepo.getUnmanagedMessage(it)?.threadId }.distinct()

        if (read != null) {
            if (read != 0) messageRepo.markRead(threadIds) else messageRepo.markUnread(threadIds)
        }
        if (archived != null) {
            if (archived != 0) conversationRepo.markArchived(*threadIds.toLongArray())
            else conversationRepo.markUnarchived(threadIds)
        }
        conversationRepo.updateConversations(threadIds)
        return ids.size
    }

    /** Marks the conversation of one system SMS, addressed by its content id, read or unread. */
    private fun markSystemSmsRead(uri: Uri, read: Int?, archived: Int?): Int {
        require(uri.query == null) { "update query parameters are not supported" }
        require(read != null && archived == null) { "/sms/{contentId} supports only the 'read' flag" }
        val contentId = ContentUris.parseId(uri)
        require(contentId > 0) { "SMS content id must be positive" }
        check(isDefaultSmsApp()) { "QUIK must be the default SMS app before marking messages" }

        val threadId = readSystemSms(contentId)?.threadId ?: return 0
        if (read != 0) messageRepo.markRead(listOf(threadId)) else messageRepo.markUnread(listOf(threadId))
        conversationRepo.updateConversations(listOf(threadId))
        return 1
    }

    override fun getType(uri: Uri): String? = when (matcher.match(uri)) {
        MESSAGES, CONVERSATIONS -> "vnd.android.cursor.dir/vnd.$authority.item"
        MESSAGE_ID, SMS_ID, MMS_ID, RCS_ID -> "vnd.android.cursor.item/vnd.$authority.item"
        else -> null
    }

    private fun readSystemSms(contentId: Long): SmsFingerprintRecord? {
        val cursor = requireNotNull(context).contentResolver.query(
            ContentUris.withAppendedId(Sms.CONTENT_URI, contentId),
            SMS_FINGERPRINT_COLUMNS,
            null,
            null,
            null
        ) ?: return null

        cursor.use {
            if (!it.moveToFirst()) return null
            val record = SmsFingerprintRecord(
                id = it.nullableLong(Sms._ID),
                address = it.getString(it.getColumnIndexOrThrow(Sms.ADDRESS)) ?: "",
                body = it.getString(it.getColumnIndexOrThrow(Sms.BODY)) ?: "",
                date = it.nullableLong(Sms.DATE),
                dateSent = it.nullableLong(Sms.DATE_SENT),
                read = it.nullableLong(Sms.READ),
                status = it.nullableLong(Sms.STATUS),
                threadId = it.nullableLong(Sms.THREAD_ID),
                type = it.nullableLong(Sms.TYPE)
            )
            check(!it.moveToNext()) { "system SMS id matched more than one row" }
            return record
        }
    }

    /** One `content://im/chat` row, or null when it is gone or the phone has no Samsung chat provider. */
    private fun readSystemRcs(contentId: Long): RcsFingerprintRecord? {
        val resolver = requireNotNull(context).contentResolver
        if (requireNotNull(context).packageManager.resolveContentProvider(RCS_CHAT.authority!!, 0) == null) return null
        val cursor = resolver.query(
            ContentUris.withAppendedId(RCS_CHAT, contentId),
            RCS_FINGERPRINT_COLUMNS,
            null,
            null,
            null
        ) ?: return null

        cursor.use {
            if (!it.moveToFirst()) return null
            val record = RcsFingerprintRecord(
                id = it.nullableLong("_id"),
                address = it.getString(it.getColumnIndexOrThrow("address")) ?: "",
                body = it.getString(it.getColumnIndexOrThrow("body")) ?: "",
                contentType = it.getString(it.getColumnIndexOrThrow("content_type")) ?: "",
                date = it.nullableLong("date"),
                dateSent = it.nullableLong("date_sent"),
                read = it.nullableLong("read"),
                status = it.nullableLong("status"),
                threadId = it.nullableLong("thread_id"),
                type = it.nullableLong("type")
            )
            check(!it.moveToNext()) { "chat message id matched more than one row" }
            return record
        }
    }

    private fun readSystemMms(contentId: Long): MmsFingerprintRecord? {
        val resolver = requireNotNull(context).contentResolver
        val row = resolver.query(
            ContentUris.withAppendedId(Mms.CONTENT_URI, contentId),
            MMS_FINGERPRINT_COLUMNS,
            null,
            null,
            null
        ) ?: return null

        val record = row.use {
            if (!it.moveToFirst()) return null
            val record = MmsFingerprintRecord(
                id = it.nullableLong(Mms._ID),
                date = it.nullableLong(Mms.DATE),
                dateSent = it.nullableLong(Mms.DATE_SENT),
                messageId = it.getString(it.getColumnIndexOrThrow(Mms.MESSAGE_ID)) ?: "",
                messageType = it.nullableLong(Mms.MESSAGE_TYPE),
                messageBox = it.nullableLong(Mms.MESSAGE_BOX),
                read = it.nullableLong(Mms.READ),
                subject = it.getString(it.getColumnIndexOrThrow(Mms.SUBJECT)) ?: "",
                threadId = it.nullableLong(Mms.THREAD_ID),
                textParts = emptyList()
            )
            check(!it.moveToNext()) { "system MMS id matched more than one row" }
            record
        }

        // Binder reads the parts the same way: content://mms/part by message id, in ascending part id.
        val parts = resolver.query(
            MMS_PARTS,
            MMS_PART_COLUMNS,
            "${Mms.Part.MSG_ID} = ?",
            arrayOf(contentId.toString()),
            "${Mms.Part._ID} ASC"
        ) ?: throw IllegalStateException("system MMS parts could not be read")

        val textParts = parts.use {
            buildList {
                while (it.moveToNext()) {
                    if (it.getString(it.getColumnIndexOrThrow(Mms.Part.CONTENT_TYPE)) != "text/plain") continue
                    add(MmsTextPart(
                        id = it.nullableLong(Mms.Part._ID),
                        text = it.getString(it.getColumnIndexOrThrow(Mms.Part.TEXT)) ?: ""
                    ))
                }
            }
        }
        return record.copy(textParts = textParts)
    }

    private fun isDefaultSmsApp(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val appContext = requireNotNull(context)
        appContext.getSystemService(RoleManager::class.java)
            ?.isRoleHeld(RoleManager.ROLE_SMS) == true
    } else {
        val appContext = requireNotNull(context)
        Sms.getDefaultSmsPackage(appContext) == appContext.packageName
    }

    private fun Cursor.nullableLong(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    /** Pull the numeric ids out of a `where` clause like `id IN (1, 2, 3)` or `id = 5`. */
    private fun parseIdsFromSelection(selection: String?): List<Long> =
        selection?.let { Regex("\\d+").findAll(it).map { m -> m.value.toLong() }.toList() } ?: emptyList()

    companion object {
        private const val MESSAGES = 1
        private const val MESSAGE_ID = 2
        private const val CONVERSATIONS = 3
        private const val SMS_ID = 4
        private const val MMS_ID = 5
        private const val RCS_ID = 6

        private const val APP_INIT_TIMEOUT_MS = 10_000L

        private val MMS_PARTS: Uri = Uri.parse("content://mms/part")

        /** Samsung One UI's chat (RCS) messages, in the telephony provider's `im` table. */
        private val RCS_CHAT: Uri = Uri.parse("content://im/chat")

        private val RCS_FINGERPRINT_COLUMNS = arrayOf(
            "_id", "thread_id", "address", "body", "content_type", "date", "date_sent", "read", "status", "type"
        )

        private val MESSAGE_COLUMNS = arrayOf(
            "_id", "id", "threadId", "contentId", "address", "body",
            "date", "dateSent", "read", "seen", "type", "boxId", "subId", "locked"
        )

        private val CONVERSATION_COLUMNS = arrayOf(
            "_id", "id", "title", "addresses", "snippet", "date", "unread", "pinned", "blocked"
        )

        private val SMS_FINGERPRINT_COLUMNS = arrayOf(
            Sms._ID, Sms.THREAD_ID, Sms.ADDRESS, Sms.DATE, Sms.DATE_SENT,
            Sms.TYPE, Sms.READ, Sms.STATUS, Sms.BODY
        )

        private val MMS_FINGERPRINT_COLUMNS = arrayOf(
            Mms._ID, Mms.THREAD_ID, Mms.DATE, Mms.DATE_SENT, Mms.MESSAGE_ID, Mms.MESSAGE_TYPE,
            Mms.MESSAGE_BOX, Mms.READ, Mms.SUBJECT
        )

        private val MMS_PART_COLUMNS = arrayOf(Mms.Part._ID, Mms.Part.CONTENT_TYPE, Mms.Part.TEXT)
    }

}
