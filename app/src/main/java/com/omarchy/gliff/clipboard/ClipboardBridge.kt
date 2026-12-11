package com.omarchy.gliff.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.omarchy.gliff.protocol.ClientMsg
import com.omarchy.gliff.protocol.ClipboardItem
import com.omarchy.gliff.protocol.GliffProtocol
import com.omarchy.gliff.protocol.ServerMsg
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Bidirectional lazy, chunked clipboard bridge matching gliff's protocol rules:
 * - Client allocates odd transfer IDs (`1, 3, 5, ...`), server allocates even IDs.
 * - Chunk size <= 256 KiB, send window <= 4 chunks per Ack.
 * - Loop guard prevents a remote clipboard we just wrote to Android from echoing back.
 */
class ClipboardBridge(
    context: Context,
    private val sendMsg: (ClientMsg, ByteArray?) -> Unit,
    private val onStatusToast: (String) -> Unit = {},
) {
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    // Remote -> Android state
    private var remoteOfferSerial: Int = 0
    private var remoteOfferMimes: List<String> = emptyList()
    private var nextClientTransferId: Int = 1 // Odd IDs for client
    private val inbound = HashMap<Int, InboundTransfer>()

    // Android -> Remote state
    private var localOfferSerial: Int = 0
    private var localCachedText: ByteArray? = null
    private var lastAppliedFromRemote: String? = null
    private val outbound = HashMap<Int, OutboundTransfer>()

    private data class InboundTransfer(
        val id: Int,
        val mime: String,
        val buf: ByteArrayOutputStream = ByteArrayOutputStream(),
        var received: Long = 0L,
    )

    private data class OutboundTransfer(
        val id: Int,
        val data: ByteArray,
        var offset: Int = 0,
        val unackedEnds: ArrayDeque<Long> = ArrayDeque(),
    )

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        pushLocalClipboardIfChanged(silent = true)
    }

    fun start() {
        mainHandler.post {
            runCatching { clipboard.addPrimaryClipChangedListener(clipListener) }
        }
    }

    fun stop() {
        mainHandler.post {
            runCatching { clipboard.removePrimaryClipChangedListener(clipListener) }
        }
        synchronized(lock) {
            inbound.clear()
            outbound.clear()
        }
    }

    /** Push current Android clipboard text to the remote Hyprland session. */
    fun pushLocalClipboardIfChanged(silent: Boolean = false) {
        mainHandler.post {
            val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return@post
            if (clip.itemCount == 0) return@post
            val text = clip.getItemAt(0).coerceToText(null)?.toString() ?: return@post
            if (text.isEmpty()) return@post

            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            val serial: Int
            synchronized(lock) {
                if (silent && text == lastAppliedFromRemote) {
                    return@post
                }
                if (silent && localCachedText?.contentEquals(bytes) == true) {
                    return@post
                }
                lastAppliedFromRemote = null
                localCachedText = bytes
                localOfferSerial++
                serial = localOfferSerial
                outbound.clear()
            }
            sendMsg(
                ClientMsg.ClipboardOffer(
                    serial = serial,
                    mimeTypes = GliffProtocol.TEXT_MIMES,
                    files = emptyList(),
                ),
                null,
            )
            if (!silent) {
                onStatusToast("Sent clipboard to remote (${bytes.size} bytes)")
            }
        }
    }

    fun onServerOffer(msg: ServerMsg.ClipboardOffer) {
        val textMime = msg.mimeTypes.firstOrNull { it in GliffProtocol.TEXT_MIMES }
        val requestId: Int?
        synchronized(lock) {
            remoteOfferSerial = msg.serial
            remoteOfferMimes = msg.mimeTypes
            inbound.clear()
            if (textMime != null) {
                val id = nextClientTransferId
                nextClientTransferId += 2
                inbound[id] = InboundTransfer(id, textMime)
                requestId = id
            } else {
                requestId = null
            }
        }
        // Eagerly fetch remote text offers so Android apps can paste immediately.
        if (requestId != null && textMime != null) {
            sendMsg(
                ClientMsg.ClipboardRequest(
                    id = requestId,
                    serial = msg.serial,
                    item = ClipboardItem.Mime(textMime),
                ),
                null,
            )
        }
    }

    fun onServerData(msg: ServerMsg.ClipboardData, payload: ByteArray) {
        var finishedText: String? = null
        var abortId: Int? = null
        var ackReceived: Long? = null

        synchronized(lock) {
            val tx = inbound[msg.id] ?: return
            if (msg.offset != tx.received ||
                payload.size > GliffProtocol.CLIPBOARD_CHUNK ||
                tx.received + payload.size > AUTO_FETCH_TEXT_CAP
            ) {
                inbound.remove(msg.id)
                abortId = msg.id
            } else {
                tx.buf.write(payload)
                tx.received += payload.size
                if (msg.done) {
                    inbound.remove(msg.id)
                    finishedText = tx.buf.toString("UTF-8")
                } else {
                    ackReceived = tx.received
                }
            }
        }

        if (abortId != null) {
            sendMsg(ClientMsg.ClipboardAbort(abortId), null)
        } else if (ackReceived != null) {
            sendMsg(ClientMsg.ClipboardAck(msg.id, ackReceived), null)
        } else if (finishedText != null) {
            val text = finishedText
            synchronized(lock) { lastAppliedFromRemote = text }
            mainHandler.post {
                runCatching {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Remote Omarchy", text))
                }
            }
        }
    }

    fun onServerRequest(msg: ServerMsg.ClipboardRequest) {
        val item = msg.item
        val data: ByteArray? = synchronized(lock) {
            if (msg.serial != localOfferSerial) return@synchronized null
            if (item is ClipboardItem.Mime && item.mime in GliffProtocol.TEXT_MIMES) {
                localCachedText
            } else {
                null
            }
        }
        if (data == null) {
            sendMsg(ClientMsg.ClipboardAbort(msg.id), null)
            return
        }
        val tx = OutboundTransfer(msg.id, data)
        synchronized(lock) { outbound[msg.id] = tx }
        pumpOutbound(msg.id)
    }

    fun onServerAck(msg: ServerMsg.ClipboardAck) {
        var valid = true
        synchronized(lock) {
            val tx = outbound[msg.id] ?: return
            if (msg.received > tx.offset.toLong()) {
                outbound.remove(msg.id)
                valid = false
            } else {
                while (tx.unackedEnds.isNotEmpty() && tx.unackedEnds.first() <= msg.received) {
                    tx.unackedEnds.removeFirst()
                }
            }
        }
        if (!valid) {
            sendMsg(ClientMsg.ClipboardAbort(msg.id), null)
        } else {
            pumpOutbound(msg.id)
        }
    }

    fun onServerAbort(msg: ServerMsg.ClipboardAbort) {
        synchronized(lock) {
            inbound.remove(msg.id)
            outbound.remove(msg.id)
        }
    }

    private fun pumpOutbound(id: Int) {
        while (true) {
            var nextChunk: Pair<ClientMsg.ClipboardData, ByteArray>? = null
            synchronized(lock) {
                val tx = outbound[id] ?: return
                if (tx.unackedEnds.size >= GliffProtocol.CLIPBOARD_WINDOW) return
                val remaining = tx.data.size - tx.offset
                val len = minOf(remaining, GliffProtocol.CLIPBOARD_CHUNK)
                val slice = tx.data.copyOfRange(tx.offset, tx.offset + len)
                val off = tx.offset.toLong()
                tx.offset += len
                val done = tx.offset >= tx.data.size
                tx.unackedEnds.addLast(tx.offset.toLong())
                if (done) {
                    outbound.remove(id)
                }
                nextChunk = ClientMsg.ClipboardData(id, off, len, done) to slice
            }
            val (hdr, bytes) = nextChunk ?: return
            sendMsg(hdr, bytes)
            if (hdr.done) return
        }
    }

    companion object {
        private const val AUTO_FETCH_TEXT_CAP: Long = 2L * 1024L * 1024L
    }
}
