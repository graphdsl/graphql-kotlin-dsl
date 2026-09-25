/**
 * Wire format decoder: compact payload → GraphQL operation string.
 *
 * The rendered output is byte-identical to what the generated Kotlin DSL renders
 * directly, so `decode(encode(dslTree))` equals the DSL's own string output.
 */
package io.github.graphdsl.wire

import java.util.Base64

class WireDecoder(private val tables: SchemaTables) {
    fun decode(payload: ByteArray): String {
        val r = WireReader(payload)
        val version = r.byte()
        if (version != WireFormat.VERSION) throw GraphDslWireException.UnsupportedVersion(version)
        val fp = r.bytes(WireFormat.FINGERPRINT_SIZE)
        if (!fp.contentEquals(tables.fingerprint)) {
            throw GraphDslWireException.FingerprintMismatch(
                expected = tables.fingerprintHex,
                actual = fp.joinToString("") { "%02x".format(it) },
            )
        }
        val isMutation = when (val kind = r.byte()) {
            WireFormat.OP_QUERY -> false
            WireFormat.OP_MUTATION -> true
            else -> throw GraphDslWireException.MalformedPayload("unknown operation kind $kind")
        }
        val opName = r.string()
        val rootType = if (isMutation) "Mutation" else "Query"
        val body = decodeSelections(r, rootType)
        val keyword = if (isMutation) "mutation" else "query"
        val nameSection = if (opName.isEmpty()) "" else " $opName"
        return "$keyword$nameSection { $body }"
    }

    fun decodeBase64(payload: String): String =
        decode(
            try {
                Base64.getUrlDecoder().decode(payload)
            } catch (e: IllegalArgumentException) {
                throw GraphDslWireException.MalformedPayload("invalid base64url payload: ${e.message}")
            },
        )

    private fun decodeSelections(r: WireReader, typeName: String): String {
        val fields = tables.fieldsOf(typeName)
        val count = r.varint()
        val parts = ArrayList<String>(count)
        repeat(count) {
            val ordinal = r.varint()
            val flags = r.byte()

            if (flags and WireFormat.FLAG_FRAGMENT != 0) {
                val targetType = tables.typeNames.getOrNull(ordinal)
                    ?: throw GraphDslWireException.MalformedPayload("fragment type ordinal $ordinal out of range")
                parts += "... on $targetType { ${decodeSelections(r, targetType)} }"
                return@repeat
            }

            val field = fields.getOrNull(ordinal)
                ?: throw GraphDslWireException.MalformedPayload("field ordinal $ordinal out of range for type '$typeName'")
            val aliasPrefix = if (flags and WireFormat.FLAG_ALIAS != 0) r.string() + ": " else ""
            var argsSection = ""
            if (flags and WireFormat.FLAG_ARGS != 0) {
                val argCount = r.varint()
                argsSection = "(" + (0 until argCount).joinToString(", ") {
                    val arg = field.args.getOrNull(r.varint())
                        ?: throw GraphDslWireException.MalformedPayload("argument ordinal out of range on '$typeName.${field.name}'")
                    "${arg.name}: ${decodeValue(r, arg.typeName)}"
                } + ")"
            }
            var childrenSection = ""
            if (flags and WireFormat.FLAG_CHILDREN != 0) {
                childrenSection = " { " + decodeSelections(r, field.typeName) + " }"
            }
            parts += aliasPrefix + field.name + argsSection + childrenSection
        }
        return parts.joinToString(" ")
    }

    private fun decodeValue(r: WireReader, typeName: String): String =
        when (val tag = r.byte()) {
            WireFormat.VAL_NULL -> "null"
            WireFormat.VAL_STRING ->
                "\"" + r.string().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            WireFormat.VAL_INT -> r.string()
            WireFormat.VAL_FLOAT -> r.string()
            WireFormat.VAL_TRUE -> "true"
            WireFormat.VAL_FALSE -> "false"
            WireFormat.VAL_ENUM -> {
                val values = tables.enumTypes[typeName]
                    ?: throw GraphDslWireException.MalformedPayload("'$typeName' is not an enum type")
                values.getOrNull(r.varint())
                    ?: throw GraphDslWireException.MalformedPayload("enum ordinal out of range for '$typeName'")
            }
            WireFormat.VAL_LIST ->
                "[" + (0 until r.varint()).joinToString(", ") { decodeValue(r, typeName) } + "]"
            WireFormat.VAL_INPUT -> {
                val inputFields = tables.inputTypes[typeName]
                    ?: throw GraphDslWireException.MalformedPayload("'$typeName' is not an input type")
                "{" + (0 until r.varint()).joinToString(", ") {
                    val field = inputFields.getOrNull(r.varint())
                        ?: throw GraphDslWireException.MalformedPayload("input field ordinal out of range for '$typeName'")
                    "${field.name}: ${decodeValue(r, field.typeName)}"
                } + "}"
            }
            else -> throw GraphDslWireException.MalformedPayload("unknown value tag $tag")
        }
}
