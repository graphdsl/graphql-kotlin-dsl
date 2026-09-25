/**
 * Wire format encoder: selection tree → compact payload.
 *
 * This is the reference JVM encoder. Generated client DSLs embed their own
 * dependency-free copy of this logic (kept byte-compatible via the shared spec
 * and the format version byte).
 */
package io.github.graphdsl.wire

import java.util.Base64

/** Kind of GraphQL operation. */
enum class WireOperationKind { QUERY, MUTATION }

/**
 * A node in a selection tree to encode.
 *
 * @property name Field name (ignored for inline fragments)
 * @property alias Optional field alias
 * @property args Ordered argument name/value pairs; values are raw Kotlin values
 * @property children Nested selections
 * @property fragmentOn Target type name for inline fragments, null for regular fields
 */
class WireNode(
    val name: String,
    val alias: String? = null,
    val args: List<Pair<String, Any?>> = emptyList(),
    val children: List<WireNode> = emptyList(),
    val fragmentOn: String? = null,
)

/** A complete operation to encode. */
class WireOperation(
    val kind: WireOperationKind,
    val name: String? = null,
    val selections: List<WireNode>,
)

class WireEncoder(private val tables: SchemaTables) {
    fun encode(operation: WireOperation): ByteArray {
        val w = WireWriter()
        w.byte(WireFormat.VERSION)
        w.bytes(tables.fingerprint)
        w.byte(if (operation.kind == WireOperationKind.MUTATION) WireFormat.OP_MUTATION else WireFormat.OP_QUERY)
        w.string(operation.name ?: "")
        val rootType = if (operation.kind == WireOperationKind.MUTATION) "Mutation" else "Query"
        encodeSelections(operation.selections, rootType, w)
        return w.toByteArray()
    }

    fun encodeToBase64(operation: WireOperation): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(encode(operation))

    private fun encodeSelections(nodes: List<WireNode>, typeName: String, w: WireWriter) {
        val fields = tables.fieldsOf(typeName)
        w.varint(nodes.size)
        for (node in nodes) {
            if (node.fragmentOn != null) {
                w.varint(tables.typeOrdinal(node.fragmentOn))
                w.byte(WireFormat.FLAG_FRAGMENT)
                encodeSelections(node.children, node.fragmentOn, w)
                continue
            }
            val ordinal = fields.indexOfFirst { it.name == node.name }
            if (ordinal < 0) {
                throw GraphDslWireException.MalformedPayload("field '${node.name}' not found on type '$typeName'")
            }
            val field = fields[ordinal]
            w.varint(ordinal)
            var flags = 0
            if (node.args.isNotEmpty()) flags = flags or WireFormat.FLAG_ARGS
            if (node.children.isNotEmpty()) flags = flags or WireFormat.FLAG_CHILDREN
            if (node.alias != null) flags = flags or WireFormat.FLAG_ALIAS
            w.byte(flags)
            if (node.alias != null) w.string(node.alias)
            if (node.args.isNotEmpty()) {
                w.varint(node.args.size)
                for ((argName, argValue) in node.args) {
                    val argOrdinal = field.args.indexOfFirst { it.name == argName }
                    if (argOrdinal < 0) {
                        throw GraphDslWireException.MalformedPayload(
                            "argument '$argName' not found on '$typeName.${node.name}'",
                        )
                    }
                    w.varint(argOrdinal)
                    encodeValue(argValue, field.args[argOrdinal].typeName, w)
                }
            }
            if (node.children.isNotEmpty()) {
                encodeSelections(node.children, field.typeName, w)
            }
        }
    }

    private fun encodeValue(value: Any?, typeName: String, w: WireWriter) {
        val enumValues = tables.enumTypes[typeName]
        when {
            value == null -> w.byte(WireFormat.VAL_NULL)
            enumValues != null -> {
                val name = if (value is Enum<*>) value.name else value.toString()
                val ordinal = enumValues.indexOf(name)
                if (ordinal < 0) {
                    throw GraphDslWireException.MalformedPayload("'$name' is not a value of enum '$typeName'")
                }
                w.byte(WireFormat.VAL_ENUM)
                w.varint(ordinal)
            }
            value is String -> {
                w.byte(WireFormat.VAL_STRING)
                w.string(value)
            }
            value is Boolean -> w.byte(if (value) WireFormat.VAL_TRUE else WireFormat.VAL_FALSE)
            value is Int || value is Long || value is java.math.BigInteger -> {
                w.byte(WireFormat.VAL_INT)
                w.string(value.toString())
            }
            value is Number -> {
                w.byte(WireFormat.VAL_FLOAT)
                w.string(value.toString())
            }
            value is List<*> -> {
                w.byte(WireFormat.VAL_LIST)
                w.varint(value.size)
                value.forEach { encodeValue(it, typeName, w) }
            }
            value is Map<*, *> -> {
                val inputFields = tables.inputTypes[typeName]
                    ?: throw GraphDslWireException.MalformedPayload("unknown input type '$typeName'")
                w.byte(WireFormat.VAL_INPUT)
                w.varint(value.size)
                for ((k, v) in value) {
                    val fieldOrdinal = inputFields.indexOfFirst { it.name == k.toString() }
                    if (fieldOrdinal < 0) {
                        throw GraphDslWireException.MalformedPayload("input field '$k' not found on '$typeName'")
                    }
                    w.varint(fieldOrdinal)
                    encodeValue(v, inputFields[fieldOrdinal].typeName, w)
                }
            }
            else -> throw GraphDslWireException.MalformedPayload(
                "unsupported argument value of type ${value::class.simpleName}",
            )
        }
    }
}
