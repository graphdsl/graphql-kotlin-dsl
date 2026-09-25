/**
 * GraphDsl Wire Support Generator.
 *
 * Generates GraphDslWire.kt — the client-side wire format support for a package:
 *  - the schema ordinal tables and fingerprint, baked in at codegen time from the
 *    exact same [SchemaTables] derivation the server-side decoder uses
 *  - a dependency-free encoder that turns [GraphDslNode] trees into compact
 *    wire payloads (format v1, see WIRE_FORMAT.md)
 *  - the [CompiledOperation] type returned by `compiledQuery { }` / `compiledMutation { }`
 *
 * The generated code has zero external dependencies so consumer projects
 * (JVM, Android) need nothing beyond the generated sources.
 */
package io.github.graphdsl.codegen

import io.github.graphdsl.codegen.st.STContents
import io.github.graphdsl.codegen.st.stTemplate
import io.github.graphdsl.wire.SchemaTables

// =============================================================================
// Public API
// =============================================================================

/**
 * Generates the GraphDslWire.kt client-side wire support file.
 *
 * @param pkg The target package name for the generated DSL classes
 * @param tables The canonical schema tables (shared derivation with the decoder)
 * @return STContents ready to be written to a file
 */
fun graphDslWireGen(pkg: String, tables: SchemaTables): STContents = STContents(
    GRAPHDSL_WIRE_TEMPLATE,
    GraphDslWireModel(pkg, tables)
)

// =============================================================================
// Template Model
// =============================================================================

@Suppress("UNUSED")
private class WireArgModel(val name: String, val typeName: String)

@Suppress("UNUSED")
private class WireFieldModel(val name: String, val typeName: String, val args: List<WireArgModel>)

@Suppress("UNUSED")
private class WireTypeModel(val name: String, val fields: List<WireFieldModel>)

@Suppress("UNUSED")
private class WireInputModel(val name: String, val args: List<WireArgModel>)

@Suppress("UNUSED")
private class WireEnumModel(val name: String, val valuesQuoted: String)

@Suppress("UNUSED")
private class GraphDslWireModel(val pkg: String, tables: SchemaTables) {
    val fingerprintHex: String = tables.fingerprintHex

    val fingerprintBytes: String = tables.fingerprint.joinToString(", ") { it.toString() }

    val typeNamesQuoted: String = tables.typeNames.joinToString(", ") { "\"$it\"" }

    val selectionTypes: List<WireTypeModel> = tables.selectionTypes.map { (name, fields) ->
        WireTypeModel(
            name,
            fields.map { f -> WireFieldModel(f.name, f.typeName, f.args.map { WireArgModel(it.name, it.typeName) }) },
        )
    }

    val inputTypes: List<WireInputModel> = tables.inputTypes.map { (name, fields) ->
        WireInputModel(name, fields.map { WireArgModel(it.name, it.typeName) })
    }

    val enumTypes: List<WireEnumModel> = tables.enumTypes.map { (name, values) ->
        WireEnumModel(name, values.joinToString(", ") { "\"$it\"" })
    }
}

// =============================================================================
// StringTemplate Definition
// =============================================================================

private val GRAPHDSL_WIRE_TEMPLATE = stTemplate(
    """
@file:Suppress("warnings")

package <mdl.pkg>

import java.io.ByteArrayOutputStream

/**
 * Client-side wire format support (format v1) generated from the GraphQL schema.
 *
 * Schema fingerprint: <mdl.fingerprintHex>
 */

/**
 * A compiled GraphQL operation in the compact GraphDSL wire format.
 *
 * Send [asBytes] (binary body) or [asBase64] (string, JSON-safe) to a backend
 * running `io.github.graphdsl:wire`'s `GraphDslTranslator`, which turns it back
 * into the exact GraphQL string [toGraphQL] would produce locally.
 */
class CompiledOperation internal constructor(
    private val isMutation: Boolean,
    private val operationName: String?,
    private val nodes: List\<GraphDslNode>,
) {
    /** Compact binary wire payload. */
    fun asBytes(): ByteArray = encodeGraphDslOperation(isMutation, operationName, nodes)

    /** Base64url (no padding) form of [asBytes]. */
    fun asBase64(): String = graphDslBase64Url(asBytes())

    /** The equivalent plain GraphQL operation string (debugging / fallback). */
    fun toGraphQL(): String {
        val keyword = if (isMutation) "mutation" else "query"
        val nameSection = operationName?.let { " ${'$'}it" } ?: ""
        return "${'$'}keyword${'$'}nameSection { ${'$'}{renderGraphDslNodes(nodes)} }"
    }
}

// ---------------------------------------------------------------------------
// Schema ordinal tables (derivation rules: WIRE_FORMAT.md §2)
// ---------------------------------------------------------------------------

private class WField(val name: String, val args: List\<WArg>, val type: String)
private class WArg(val name: String, val type: String)

private val wireFingerprint: ByteArray = byteArrayOf(<mdl.fingerprintBytes>)

private val wireTypeNames: List\<String> = listOf(<mdl.typeNamesQuoted>)

private val wireTypes: Map\<String, List\<WField\>> = mapOf(
<mdl.selectionTypes: { t |    "<t.name>" to listOf(<t.fields: { f |WField("<f.name>", listOf(<f.args: { a |WArg("<a.name>", "<a.typeName>")}; separator=", ">), "<f.typeName>")}; separator=", ">)}; separator=",\n">,
)

private val wireInputs: Map\<String, List\<WArg\>> = mapOf(
<mdl.inputTypes: { t |    "<t.name>" to listOf(<t.args: { a |WArg("<a.name>", "<a.typeName>")}; separator=", ">)}; separator=",\n"><if(mdl.inputTypes)>,<endif>
)

private val wireEnums: Map\<String, List\<String\>> = mapOf(
<mdl.enumTypes: { t |    "<t.name>" to listOf(<t.valuesQuoted>)}; separator=",\n"><if(mdl.enumTypes)>,<endif>
)

// ---------------------------------------------------------------------------
// Encoder (wire format v1)
// ---------------------------------------------------------------------------

private fun encodeGraphDslOperation(
    isMutation: Boolean,
    operationName: String?,
    nodes: List\<GraphDslNode>,
): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(1) // format version
    out.write(wireFingerprint, 0, wireFingerprint.size)
    out.write(if (isMutation) 1 else 0)
    writeWireString(out, operationName ?: "")
    encodeWireSelections(out, nodes, if (isMutation) "Mutation" else "Query")
    return out.toByteArray()
}

private fun writeWireVarint(out: ByteArrayOutputStream, value: Int) {
    var x = value
    while (true) {
        val b = x and 0x7f
        x = x ushr 7
        if (x == 0) {
            out.write(b)
            return
        }
        out.write(b or 0x80)
    }
}

private fun writeWireString(out: ByteArrayOutputStream, s: String) {
    val bytes = s.toByteArray(Charsets.UTF_8)
    writeWireVarint(out, bytes.size)
    out.write(bytes, 0, bytes.size)
}

private fun encodeWireSelections(out: ByteArrayOutputStream, nodes: List\<GraphDslNode>, typeName: String) {
    val fields = wireTypes[typeName] ?: error("unknown type '${'$'}typeName' in wire tables")
    writeWireVarint(out, nodes.size)
    for (node in nodes) {
        if (node.fragmentOn != null) {
            val typeOrdinal = wireTypeNames.indexOf(node.fragmentOn)
            if (typeOrdinal \< 0) error("unknown fragment type '${'$'}{node.fragmentOn}'")
            writeWireVarint(out, typeOrdinal)
            out.write(8)
            encodeWireSelections(out, node.children, node.fragmentOn)
            continue
        }
        val ordinal = fields.indexOfFirst { it.name == node.name }
        if (ordinal \< 0) error("field '${'$'}{node.name}' not on type '${'$'}typeName'")
        val field = fields[ordinal]
        writeWireVarint(out, ordinal)
        var flags = 0
        if (node.args.isNotEmpty()) flags = flags or 1
        if (node.children.isNotEmpty()) flags = flags or 2
        if (node.alias != null) flags = flags or 4
        out.write(flags)
        if (node.alias != null) writeWireString(out, node.alias)
        if (node.args.isNotEmpty()) {
            writeWireVarint(out, node.args.size)
            for ((argName, argValue) in node.args) {
                val argOrdinal = field.args.indexOfFirst { it.name == argName }
                if (argOrdinal \< 0) error("argument '${'$'}argName' not on '${'$'}typeName.${'$'}{node.name}'")
                writeWireVarint(out, argOrdinal)
                encodeWireValue(out, argValue, field.args[argOrdinal].type)
            }
        }
        if (node.children.isNotEmpty()) {
            encodeWireSelections(out, node.children, field.type)
        }
    }
}

private fun encodeWireValue(out: ByteArrayOutputStream, value: Any?, typeName: String) {
    val enumValues = wireEnums[typeName]
    when {
        value == null -> out.write(0)
        enumValues != null -> {
            val name = if (value is Enum\<*>) value.name else value.toString()
            val ordinal = enumValues.indexOf(name)
            if (ordinal \< 0) error("'${'$'}name' is not a value of enum '${'$'}typeName'")
            out.write(6)
            writeWireVarint(out, ordinal)
        }
        value is String -> {
            out.write(1)
            writeWireString(out, value)
        }
        value is Boolean -> out.write(if (value) 4 else 5)
        value is Int || value is Long -> {
            out.write(2)
            writeWireString(out, value.toString())
        }
        value is Number -> {
            out.write(3)
            writeWireString(out, value.toString())
        }
        value is List\<*> -> {
            out.write(7)
            writeWireVarint(out, value.size)
            value.forEach { encodeWireValue(out, it, typeName) }
        }
        value is Map\<*, *> -> {
            val inputFields = wireInputs[typeName] ?: error("unknown input type '${'$'}typeName'")
            out.write(8)
            writeWireVarint(out, value.size)
            for ((k, v) in value) {
                val fieldOrdinal = inputFields.indexOfFirst { it.name == k.toString() }
                if (fieldOrdinal \< 0) error("input field '${'$'}k' not on '${'$'}typeName'")
                writeWireVarint(out, fieldOrdinal)
                encodeWireValue(out, v, inputFields[fieldOrdinal].type)
            }
        }
        else -> error("unsupported argument value type ${'$'}{value::class.simpleName}")
    }
}

private const val B64_URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/** Base64url without padding (RFC 4648 §5) — hand-rolled to stay dependency-free. */
internal fun graphDslBase64Url(bytes: ByteArray): String {
    val sb = StringBuilder((bytes.size + 2) / 3 * 4)
    var i = 0
    while (i \< bytes.size) {
        val b0 = bytes[i].toInt() and 0xff
        val b1 = if (i + 1 \< bytes.size) bytes[i + 1].toInt() and 0xff else -1
        val b2 = if (i + 2 \< bytes.size) bytes[i + 2].toInt() and 0xff else -1
        sb.append(B64_URL_ALPHABET[b0 shr 2])
        sb.append(B64_URL_ALPHABET[(b0 shl 4 and 0x3f) or (if (b1 >= 0) b1 shr 4 else 0)])
        if (b1 >= 0) sb.append(B64_URL_ALPHABET[(b1 shl 2 and 0x3f) or (if (b2 >= 0) b2 shr 6 else 0)])
        if (b2 >= 0) sb.append(B64_URL_ALPHABET[b2 and 0x3f])
        i += 3
    }
    return sb.toString()
}
"""
)
