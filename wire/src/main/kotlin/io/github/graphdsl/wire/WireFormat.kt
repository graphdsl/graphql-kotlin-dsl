/**
 * GraphDSL wire format v1 — constants and low-level binary I/O.
 *
 * The wire format is a compact, language-neutral, reversible encoding of GraphQL
 * operations. Both sides derive identical ordinal tables from the shared schema
 * ([SchemaTables]), so queries travel as small integers plus argument literals.
 * See WIRE_FORMAT.md at the repository root for the byte-level specification.
 */
package io.github.graphdsl.wire

import java.io.ByteArrayOutputStream

object WireFormat {
    /** Format version byte — first byte of every payload. */
    const val VERSION: Int = 1

    /** Number of leading bytes of the SHA-256 canonical schema hash embedded in payloads. */
    const val FINGERPRINT_SIZE: Int = 4

    // Operation kinds
    const val OP_QUERY: Int = 0
    const val OP_MUTATION: Int = 1

    // Selection flags
    const val FLAG_ARGS: Int = 1
    const val FLAG_CHILDREN: Int = 2
    const val FLAG_ALIAS: Int = 4
    const val FLAG_FRAGMENT: Int = 8

    // Value tags
    const val VAL_NULL: Int = 0
    const val VAL_STRING: Int = 1
    const val VAL_INT: Int = 2
    const val VAL_FLOAT: Int = 3
    const val VAL_TRUE: Int = 4
    const val VAL_FALSE: Int = 5
    const val VAL_ENUM: Int = 6
    const val VAL_LIST: Int = 7
    const val VAL_INPUT: Int = 8
}

/** Thrown when a payload cannot be decoded. */
sealed class GraphDslWireException(message: String) : RuntimeException(message) {
    /** The payload's format version byte is not supported by this decoder. */
    class UnsupportedVersion(val version: Int) :
        GraphDslWireException("Unsupported wire format version $version (decoder supports ${WireFormat.VERSION})")

    /** The payload was encoded against a different schema than the decoder's. */
    class FingerprintMismatch(val expected: String, val actual: String) :
        GraphDslWireException("Schema fingerprint mismatch: payload=$actual decoder=$expected — client and server schemas differ")

    /** The payload is structurally invalid (truncated, unknown tag, ordinal out of range...). */
    class MalformedPayload(message: String) : GraphDslWireException("Malformed wire payload: $message")
}

/** Append-only binary writer: unsigned LEB128 varints + length-prefixed UTF-8 strings. */
internal class WireWriter {
    private val buf = ByteArrayOutputStream()

    fun byte(b: Int) {
        buf.write(b and 0xff)
    }

    fun bytes(b: ByteArray) {
        buf.write(b)
    }

    fun varint(v: Int) {
        require(v >= 0) { "varint must be non-negative, got $v" }
        var x = v
        while (true) {
            val b = x and 0x7f
            x = x ushr 7
            if (x == 0) {
                buf.write(b)
                break
            }
            buf.write(b or 0x80)
        }
    }

    fun string(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        varint(bytes.size)
        buf.write(bytes)
    }

    fun toByteArray(): ByteArray = buf.toByteArray()
}

/** Sequential binary reader mirroring [WireWriter]. */
internal class WireReader(private val data: ByteArray) {
    private var pos = 0

    fun byte(): Int {
        if (pos >= data.size) throw GraphDslWireException.MalformedPayload("unexpected end of payload at byte $pos")
        return data[pos++].toInt() and 0xff
    }

    fun bytes(n: Int): ByteArray {
        if (pos + n > data.size) throw GraphDslWireException.MalformedPayload("unexpected end of payload at byte $pos")
        val b = data.copyOfRange(pos, pos + n)
        pos += n
        return b
    }

    fun varint(): Int {
        var shift = 0
        var result = 0
        while (true) {
            val b = byte()
            result = result or ((b and 0x7f) shl shift)
            if (b < 0x80) return result
            shift += 7
            if (shift > 28) throw GraphDslWireException.MalformedPayload("varint too long at byte $pos")
        }
    }

    fun string(): String {
        val len = varint()
        return String(bytes(len), Charsets.UTF_8)
    }
}
