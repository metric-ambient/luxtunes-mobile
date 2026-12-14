package io.github.metricambient.luxtunes.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/*
 * Wi-Fi sync, the phone's side (LuxTunes' docs/wifi-sync-protocol.md, version 2).
 * The phone and the computer are paired over the USB cable: each puts the public half of
 * its certificate in the phone's LuxTunes folder during a USB sync. Over Wi-Fi, LuxTunes
 * then does the sync exactly as over USB, asking the phone for each step (list a folder,
 * read or write a file, …), and the phone answers, only about its LuxTunes folders. A sync
 * started on the phone also asks the phone what to sync and its questions (WifiPhone.Host).
 *
 * This file is plain Kotlin (no Android), so the tests can run it: what the computer left
 * on the phone, the opening message, the messages, and answering the computer's requests.
 * WifiSync (Android) keeps the phone's key, makes the encrypted connection, and runs a
 * WifiPhone on it.
 */

/** A computer this phone is paired with, as a USB sync left it (.luxtunes-wifi-computer.json). */
class WifiComputer(
    val name: String,
    val fingerprint: String,   // SHA-256 of the computer's certificate (DER), lowercase hex
    val address: String?,      // its IPv4 address on the local network at that sync; null: it wasn't on one
    val port: Int,
    val network: String,       // the local network it was on then, "192.0.2.0/24"; empty with no address
    val secret: ByteArray,     // 32 bytes, for the opening message only
) {
    override fun equals(other: Any?): Boolean = other is WifiComputer && name == other.name &&
        fingerprint == other.fingerprint && address == other.address && port == other.port &&
        network == other.network && secret.contentEquals(other.secret)

    override fun hashCode(): Int = fingerprint.hashCode()

    /** How it is kept in the app's own storage. */
    fun toJson(): JSONObject = JSONObject().put("name", name).put("fingerprint", fingerprint)
        .put("address", address ?: JSONObject.NULL).put("port", port).put("network", network)
        .put("secret", java.util.Base64.getEncoder().encodeToString(secret))

    companion object {
        const val FILE = ".luxtunes-wifi-computer.json"
        const val PHONE_FILE = ".luxtunes-wifi-phone.json"
        const val PROTOCOL = 2
        const val OPENING_SIZE = 56
        private val HEX64 = Regex("^[0-9a-f]{64}$")

        /**
         * The file's contents, checked: null if it can't be used (`why` is told the reason).
         * Version 2; the fingerprint must be the certificate's own; the port a real one; the
         * secret 32 bytes. The address and network are used only when the network is a private
         * or link-local range that holds the address: otherwise the computer is paired with no
         * address (it was not on a home or office network at that sync), and is not connected to
         * until a cable sync brings one.
         */
        fun parse(text: String, why: (String) -> Unit = {}): WifiComputer? {
            fun no(reason: String): WifiComputer? { why(reason); return null }
            val o = try { JSONObject(text) } catch (e: Exception) { return no("not JSON") }
            if (o.optInt("version", -1) != 2) return no("version ${o.opt("version")}, not 2")
            val fp = o.optString("fingerprint")
            if (!HEX64.matches(fp)) return no("no fingerprint")
            val der = pemToDer(o.optString("certificate")) ?: return no("no certificate")
            if (sha256Hex(der) != fp) return no("the fingerprint is not the certificate's")
            val port = o.optInt("port", -1).takeIf { it in 1..65535 } ?: return no("no port")
            val secret = try { java.util.Base64.getDecoder().decode(o.optString("secret")) } catch (e: IllegalArgumentException) { null }
            if (secret == null || secret.size != 32) return no("the secret is not 32 bytes")
            val name = o.optString("computer").trim().take(100).ifEmpty { "Your computer" }
            val givenNetwork = if (o.isNull("network")) "" else o.optString("network")
            val givenAddress = if (o.isNull("address")) null else o.optString("address")
            val usable = isLocalRange(givenNetwork) && givenAddress != null && isLocal(givenAddress) && inRange(givenAddress, givenNetwork)
            if (!usable && (givenAddress != null || givenNetwork.isNotEmpty())) {
                why("not on a home or office network at that sync (address ${givenAddress ?: "none"}, network ${givenNetwork.ifEmpty { "none" }}): paired with no address")
            }
            return WifiComputer(name, fp, if (usable) givenAddress else null, port, if (usable) givenNetwork else "", secret)
        }

        /** What [toJson] kept, read back (null if it doesn't make sense any more). */
        fun fromJson(o: JSONObject): WifiComputer? = try {
            val secret = java.util.Base64.getDecoder().decode(o.getString("secret"))
            val c = WifiComputer(o.getString("name"), o.getString("fingerprint"),
                if (o.isNull("address")) null else o.getString("address"), o.getInt("port"),
                o.getString("network"), secret)
            c.takeIf { HEX64.matches(it.fingerprint) && secret.size == 32 && (it.network.isEmpty() || isLocalRange(it.network)) }
        } catch (e: Exception) {
            null
        }

        /**
         * The 56 bytes the phone sends before TLS: 16 random bytes, the clock (Unix seconds,
         * 8 bytes big-endian), and HMAC-SHA256 (key: the secret) of "luxtunes-wifi-2" and those
         * 24 bytes. The computer says nothing to a connection whose opening doesn't check out.
         */
        fun opening(secret: ByteArray, random: ByteArray, unixSeconds: Long): ByteArray {
            require(random.size == 16)
            val head = java.nio.ByteBuffer.allocate(24).put(random).putLong(unixSeconds).array()
            val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            mac.init(javax.crypto.spec.SecretKeySpec(secret, "HmacSHA256"))
            mac.update("luxtunes-wifi-2".toByteArray(Charsets.US_ASCII))
            mac.update(head)
            return head + mac.doFinal()
        }

        /** "-----BEGIN CERTIFICATE-----…" -> its DER bytes (the first certificate), or null. */
        fun pemToDer(pem: String): ByteArray? {
            val begin = pem.indexOf("-----BEGIN CERTIFICATE-----")
            val end = pem.indexOf("-----END CERTIFICATE-----")
            if (begin < 0 || end < begin) return null
            val body = pem.substring(begin + 27, end).filter { !it.isWhitespace() }
            return try { java.util.Base64.getDecoder().decode(body) } catch (e: IllegalArgumentException) { null }
        }

        /** DER bytes -> PEM text, as LuxTunes reads it. */
        fun derToPem(der: ByteArray): String =
            "-----BEGIN CERTIFICATE-----\n" +
                java.util.Base64.getEncoder().encodeToString(der).chunked(64).joinToString("\n") +
                "\n-----END CERTIFICATE-----\n"

        fun sha256Hex(bytes: ByteArray): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** "192.168.1.20" -> its four bytes; null if it isn't exactly an IPv4 address. */
        fun ipv4(text: String): ByteArray? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for ((i, p) in parts.withIndex()) {
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
                val n = p.toInt()
                if (n > 255) return null
                bytes[i] = n.toByte()
            }
            return bytes
        }

        /** A private (home or office) network address, or a link-local one. */
        fun isLocal(text: String): Boolean {
            val b = ipv4(text)?.map { it.toInt() and 0xFF } ?: return false
            return b[0] == 10 ||
                (b[0] == 172 && b[1] in 16..31) ||
                (b[0] == 192 && b[1] == 168) ||
                (b[0] == 169 && b[1] == 254)
        }

        /** "192.0.2.0/24" -> (its address as a number, the prefix length); null if it isn't one. */
        private fun range(cidr: String): Pair<Long, Int>? {
            val slash = cidr.indexOf('/')
            if (slash < 0) return null
            val base = ipv4(cidr.substring(0, slash)) ?: return null
            val bits = cidr.substring(slash + 1).takeIf { it.isNotEmpty() && it.length <= 2 && it.all { c -> c in '0'..'9' } }?.toInt() ?: return null
            if (bits !in 0..32) return null
            return number(base) to bits
        }

        private fun number(b: ByteArray): Long = b.fold(0L) { n, x -> (n shl 8) or (x.toLong() and 0xFF) }

        private fun mask(bits: Int): Long = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL

        /** The address is inside the range ("192.0.2.10" in "192.0.2.0/24"). */
        fun inRange(address: String, cidr: String): Boolean {
            val bytes = ipv4(address) ?: return false
            return inRange(bytes, cidr)
        }

        fun inRange(address: ByteArray, cidr: String): Boolean {
            val (base, bits) = range(cidr) ?: return false
            return (number(address) and mask(bits)) == (base and mask(bits))
        }

        /** A range wholly on a private or link-local network (at least a /8 inside one). */
        fun isLocalRange(cidr: String): Boolean {
            val (base, bits) = range(cidr) ?: return false
            val first = base and mask(bits)
            val text = listOf(24, 16, 8, 0).joinToString(".") { ((first shr it) and 0xFF).toString() }
            val needs = when {
                text.startsWith("10.") -> 8
                text.startsWith("192.168.") -> 16
                text.startsWith("169.254.") -> 16
                else -> 12                                      // 172.16.0.0/12
            }
            return isLocal(text) && bits >= needs
        }
    }
}

/** The connection broke the protocol's rules, or ended: it is closed. */
class WifiProtocolError(message: String) : IOException(message)

/** The messages: a type byte ('J' JSON, 'D' a piece of a file), a 4-byte length, then the payload. */
object WifiFrames {
    const val JSON: Int = 0x4A
    const val DATA: Int = 0x44
    const val MAX_JSON = 8 * 1024 * 1024
    const val MAX_DATA = 1024 * 1024
    const val CHUNK = 256 * 1024             // the pieces a file is sent in

    class Frame(val kind: Int, val payload: ByteArray)

    fun read(input: DataInputStream): Frame {
        val kind = try { input.readUnsignedByte() } catch (e: EOFException) { throw WifiProtocolError("The computer closed the connection.") }
        val length = input.readInt().toLong() and 0xFFFFFFFFL
        val limit = when (kind) {
            JSON -> MAX_JSON
            DATA -> MAX_DATA
            else -> throw WifiProtocolError("The computer sent something the app does not understand.")
        }
        if (length > limit) throw WifiProtocolError("The computer sent a message larger than allowed.")
        val payload = ByteArray(length.toInt())
        input.readFully(payload)
        return Frame(kind, payload)
    }

    fun readJson(input: DataInputStream): JSONObject {
        val frame = read(input)
        if (frame.kind != JSON) throw WifiProtocolError("The computer sent file contents where a message belongs.")
        return try {
            JSONObject(String(frame.payload, Charsets.UTF_8))
        } catch (e: Exception) {
            throw WifiProtocolError("The computer sent a message the app could not read.")
        }
    }

    fun write(output: DataOutputStream, kind: Int, payload: ByteArray, length: Int = payload.size) {
        output.writeByte(kind)
        output.writeInt(length)
        output.write(payload, 0, length)
    }

    fun writeJson(output: DataOutputStream, message: JSONObject) {
        write(output, JSON, message.toString().toByteArray(Charsets.UTF_8))
        output.flush()
    }
}

/**
 * Answers the computer's requests about the LuxTunes folders, until it says goodbye or
 * the connection ends. `storages`: each storage's name (as the computer was told in
 * hello) and its top folder. One request at a time, in the order they come.
 */
class WifiPhone(
    private val storages: Map<String, File>,
    input: InputStream,
    output: OutputStream,
    private val host: Host = object : Host {},
) {
    /** What the computer just did, for the screen. */
    data class Activity(val received: Int, val receivedBytes: Long, val sent: Int, val removed: Int, val now: String)

    /**
     * The person's side of a sync started on the phone. The answers may take as long as the
     * person likes (the calls block this connection's thread). An answer of null means the
     * person closed the question without choosing: its default is answered.
     */
    interface Host {
        fun activity(a: Activity) {}
        /** A "progress" request from the computer (answered right after; with Cancel Sync tapped, with "cancel"). */
        fun progress(request: JSONObject) {}
        /** What to sync ("choices"): the answer's fields ("action", "settings"), or null to close. */
        fun choices(request: JSONObject): JSONObject? = JSONObject().put("action", "close")
        /** A question ("ask"): the chosen key, or null for its default. */
        fun ask(request: JSONObject): String? = request.optString("default")
        /** The sync ended ("done"). True: the phone then closes the connection (it is answered first). */
        fun done(request: JSONObject): Boolean = false
    }

    /**
     * Cancel Sync: every "progress" is answered with "cancel" from now on. LuxTunes then
     * finishes the step it is in and sends done.
     */
    @Volatile var cancelling = false

    private val input = DataInputStream(input)
    private val output = DataOutputStream(output)
    private var received = 0
    private var receivedBytes = 0L
    private var sent = 0
    private var removed = 0

    /** A request can't be done: answered with this error ("missing", "exists", …). */
    private class Refusal(val error: String, message: String) : Exception(message)

    /** Answers requests until the computer says goodbye (returns) or the connection breaks (throws). */
    fun serve() {
        while (true) {
            val request = WifiFrames.readJson(input)
            val op = request.optString("op")
            if (op == "bye") return
            val id = request.opt("id")
            try {
                when (op) {
                    "list" -> list(request, id)
                    "info" -> info(request, id)
                    "read" -> read(request, id)
                    "write" -> write(request, id)
                    "mkdir" -> mkdir(request, id)
                    "remove" -> remove(request, id)
                    "usage" -> usage(request, id)
                    "choices" -> {
                        val reply = host.choices(request) ?: JSONObject().put("action", "close")
                        answer(id, reply.put("ok", true))
                    }
                    "progress" -> {
                        host.progress(request)
                        val reply = JSONObject().put("ok", true)
                        if (cancelling) reply.put("cancel", true)
                        answer(id, reply)
                    }
                    "ask" -> {
                        val choice = host.ask(request) ?: request.optString("default")
                        answer(id, JSONObject().put("ok", true).put("choice", choice))
                    }
                    "done" -> {
                        cancelling = false                  // the sync is over: nothing left to cancel
                        val close = host.done(request)
                        answer(id, JSONObject().put("ok", true))
                        if (close) return
                    }
                    else -> throw Refusal("unknown", "The app does not know the request \"$op\".")
                }
            } catch (r: Refusal) {
                answer(id, JSONObject().put("ok", false).put("error", r.error).put("message", r.message))
            }
        }
    }

    private fun answer(id: Any?, fields: JSONObject) {
        fields.put("id", id ?: JSONObject.NULL)
        WifiFrames.writeJson(output, fields)
    }

    private fun report(now: String) = host.activity(Activity(received, receivedBytes, sent, removed, now))



    // ---- Paths: only inside a storage's LuxTunes folder ------------------------------------

    /**
     * The file a path names. Refused ("outside") unless it is in a storage's LuxTunes
     * folder; `storageOk`: the storage's top itself is allowed too (listing it).
     */
    private fun resolve(path: Any?, storageOk: Boolean = false): File {
        val parts = names(path) ?: throw Refusal("outside", "Not a usable path.")
        val root = storages[parts[0]] ?: throw Refusal("missing", "There is no storage named ${parts[0]}.")
        if (parts.size == 1 && storageOk) return root
        if (parts.size < 2 || parts[1] != LuxFolder.FOLDER) throw Refusal("outside", "Only the LuxTunes folder can be used.")
        val base = File(root, LuxFolder.FOLDER)
        val file = parts.drop(2).fold(base) { f, name -> File(f, name) }
        // Links are followed: whatever a name leads to must still be in the LuxTunes folder.
        try {
            val realBase = base.canonicalFile.path
            val real = file.canonicalFile.path
            if (real != realBase && !real.startsWith(realBase + File.separator)) throw Refusal("outside", "Only the LuxTunes folder can be used.")
        } catch (e: IOException) {
            throw Refusal("io", e.message ?: "The path could not be checked.")
        }
        return file
    }

    private fun names(path: Any?): List<String>? {
        if (path !is JSONArray || path.length() == 0) return null
        val out = ArrayList<String>()
        for (i in 0 until path.length()) {
            val name = path.opt(i) as? String ?: return null
            if (!goodName(name)) return null
            out += name
        }
        return out
    }

    // ---- The requests -------------------------------------------------------------------------

    private fun list(request: JSONObject, id: Any?) {
        val path = request.opt("path")
        val folder = resolve(path, storageOk = true)
        if (!folder.isDirectory) throw Refusal("missing", "There is no such folder.")
        val storageTop = (path as JSONArray).length() == 1
        val children = (folder.listFiles() ?: throw Refusal("io", "The folder could not be read."))
            .filter { !storageTop || it.name == LuxFolder.FOLDER }
            .sortedBy { it.name }
        val entries = JSONArray()
        for (c in children) {
            val isFolder = c.isDirectory
            entries.put(JSONArray().put(c.name).put(isFolder).put(if (isFolder) 0L else c.length()).put(c.lastModified() / 1000))
        }
        answer(id, JSONObject().put("ok", true).put("entries", entries))
    }

    private fun info(request: JSONObject, id: Any?) {
        val file = resolve(request.opt("path"))
        if (!file.exists()) throw Refusal("missing", "It is not there.")
        val isFolder = file.isDirectory
        answer(id, JSONObject().put("ok", true).put("folder", isFolder)
            .put("size", if (isFolder) 0L else file.length()).put("modified", file.lastModified() / 1000))
    }

    private fun read(request: JSONObject, id: Any?) {
        val file = resolve(request.opt("path"))
        if (!file.isFile) throw Refusal("missing", "There is no such file.")
        val stream = try { FileInputStream(file) } catch (e: IOException) { throw Refusal("io", e.message ?: "The file could not be opened.") }
        stream.use { s ->
            val size = file.length()
            report("Sending ${file.name}")
            answer(id, JSONObject().put("ok", true).put("size", size))
            // From here the computer expects exactly `size` bytes: a file that can't give
            // them ends the connection (there is no way to say so halfway).
            val buffer = ByteArray(WifiFrames.CHUNK)
            var left = size
            while (left > 0) {
                val n = s.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (n < 0) throw WifiProtocolError("${file.name} got shorter while it was being sent.")
                WifiFrames.write(output, WifiFrames.DATA, buffer, n)
                left -= n
            }
            output.flush()
        }
        sent++
        report("Sent ${file.name}")
    }

    /**
     * A new file: its contents follow the request at once. Every piece is read, even when
     * the file is refused, and the answer comes after the last one. The contents go to a
     * hidden file beside it, named only when all of it has arrived.
     */
    private fun write(request: JSONObject, id: Any?) {
        val size = request.optLong("size", -1L)
        if (size < 0) throw WifiProtocolError("The computer sent a file without a size.")
        var problem: Refusal? = null
        var target: File? = null
        try {
            val file = resolve(request.opt("path"))
            if (!(file.parentFile?.isDirectory ?: false)) throw Refusal("missing", "The folder for it is not there.")
            if (file.exists()) throw Refusal("exists", "${file.name} is already there.")
            if (file.parentFile!!.usableSpace < size) throw Refusal("full", "There is no room left for ${file.name}.")
            target = file
        } catch (r: Refusal) {
            problem = r
        }
        val part = target?.let { File(it.parentFile, ".${it.name}.luxtunes-part") }
        var out: FileOutputStream? = null
        if (part != null) {
            try {
                out = FileOutputStream(part)
                report("Receiving ${target!!.name}")
            } catch (e: IOException) {
                problem = Refusal("io", e.message ?: "The file could not be made.")
            }
        }
        var got = 0L
        try {
            while (got < size) {
                val frame = WifiFrames.read(input)
                if (frame.kind != WifiFrames.DATA || got + frame.payload.size > size)
                    throw WifiProtocolError("The computer sent a file that does not match its size.")
                got += frame.payload.size
                if (out != null && problem == null) {
                    try {
                        out.write(frame.payload)
                    } catch (e: IOException) {
                        problem = full(e) ?: Refusal("io", e.message ?: "The file could not be written.")
                    }
                }
            }
            out?.let {
                try { it.fd.sync() } catch (e: IOException) { if (problem == null) problem = full(e) ?: Refusal("io", e.message ?: "The file could not be saved.") }
            }
        } finally {
            try { out?.close() } catch (e: IOException) { if (problem == null) problem = Refusal("io", e.message ?: "The file could not be saved.") }
            // A connection that broke halfway leaves nothing behind.
            if (got < size || problem != null) part?.delete()
        }
        problem?.let { throw it }
        if (!part!!.renameTo(target!!)) {
            part.delete()
            throw Refusal("io", "${target.name} could not be saved.")
        }
        received++
        receivedBytes += size
        report("Received ${target.name}")
        answer(id, JSONObject().put("ok", true))
    }

    private fun full(e: IOException): Refusal? =
        if (e.message.orEmpty().contains("ENOSPC") || e.message.orEmpty().contains("No space", ignoreCase = true))
            Refusal("full", "There is no room left on the phone.") else null

    private fun mkdir(request: JSONObject, id: Any?) {
        val folder = resolve(request.opt("path"))
        if (folder.exists()) throw Refusal("exists", "${folder.name} is already there.")
        if (!(folder.parentFile?.isDirectory ?: false)) throw Refusal("missing", "The folder for it is not there.")
        if (!folder.mkdir()) throw Refusal("io", "${folder.name} could not be made.")
        answer(id, JSONObject().put("ok", true))
    }

    /** Files, and folders when empty. A path that isn't there counts as removed. */
    private fun remove(request: JSONObject, id: Any?) {
        val paths = request.optJSONArray("paths") ?: JSONArray()
        val failed = JSONObject()
        for (i in 0 until paths.length()) {
            try {
                val file = resolve(paths.opt(i))
                if (!file.exists()) continue
                if (file.isDirectory && !file.list().isNullOrEmpty()) throw Refusal("notempty", "${file.name} is not empty.")
                if (!file.delete()) throw Refusal("io", "${file.name} could not be removed.")
                removed++
            } catch (r: Refusal) {
                failed.put(i.toString(), JSONObject().put("error", r.error).put("message", r.message))
            }
        }
        if (paths.length() > 0) report("Removed ${paths.length() - failed.length()} files")
        answer(id, JSONObject().put("ok", true).put("failed", failed))
    }

    private fun usage(request: JSONObject, id: Any?) {
        val name = request.optString("storage")
        val root = storages[name] ?: throw Refusal("missing", "There is no storage named $name.")
        answer(id, JSONObject().put("ok", true).put("capacity", root.totalSpace).put("free", root.usableSpace))
    }

    companion object {
        /** A file or folder name that can only mean itself (no path in it). */
        fun goodName(name: String): Boolean =
            name.isNotEmpty() && name.length <= 255 && name != "." && name != ".." &&
                name.none { it == '/' || it == '\\' || it == '\u0000' }
    }
}
