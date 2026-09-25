/**
 * Canonical ordinal tables deterministically derived from a GraphQL schema.
 *
 * Both encoder (client) and decoder (server) derive the exact same tables from the
 * same schema, so selections and arguments can travel as small ordinals instead of
 * names. The canonical serialization of the tables is hashed into a fingerprint that
 * is embedded in every payload, guaranteeing both sides agree on the numbering.
 *
 * Ordering rules (normative, see WIRE_FORMAT.md):
 *  - selection types = object + interface + union types, sorted by name
 *  - fields within a type sorted by name; union types have zero fields
 *  - arguments within a field sorted by name
 *  - input types sorted by name; fields within sorted by name
 *  - enum types sorted by name; values within sorted by name
 */
package io.github.graphdsl.wire

import graphql.language.EnumTypeDefinition
import graphql.language.InputObjectTypeDefinition
import graphql.language.InterfaceTypeDefinition
import graphql.language.ListType
import graphql.language.NonNullType
import graphql.language.ObjectTypeDefinition
import graphql.language.Type
import graphql.language.TypeName
import graphql.language.UnionTypeDefinition
import graphql.parser.MultiSourceReader
import graphql.schema.idl.SchemaParser
import graphql.schema.idl.TypeDefinitionRegistry
import java.io.File
import java.io.InputStreamReader
import java.security.MessageDigest

class SchemaTables private constructor(
    /** Selectable types (objects, interfaces, unions) → fields sorted by name. */
    val selectionTypes: Map<String, List<FieldEntry>>,
    /** Input object types → fields sorted by name. */
    val inputTypes: Map<String, List<ArgEntry>>,
    /** Enum types → values sorted by name. */
    val enumTypes: Map<String, List<String>>,
) {
    /** An argument or input-object field: name plus the unwrapped base type name. */
    data class ArgEntry(val name: String, val typeName: String)

    /** A selectable field: name, sorted arguments, and the unwrapped result type name. */
    data class FieldEntry(val name: String, val args: List<ArgEntry>, val typeName: String)

    /** Sorted selectable type names — the ordinal space for inline fragment targets. */
    val typeNames: List<String> = selectionTypes.keys.toList()

    /** Leading [WireFormat.FINGERPRINT_SIZE] bytes of the SHA-256 of the canonical serialization. */
    val fingerprint: ByteArray = MessageDigest.getInstance("SHA-256")
        .digest(canonicalSerialization().toByteArray(Charsets.UTF_8))
        .copyOf(WireFormat.FINGERPRINT_SIZE)

    /** Hex form of [fingerprint], e.g. "d4fba7a4". */
    val fingerprintHex: String = fingerprint.joinToString("") { "%02x".format(it) }

    fun fieldsOf(typeName: String): List<FieldEntry> =
        selectionTypes[typeName]
            ?: throw GraphDslWireException.MalformedPayload("unknown selection type '$typeName'")

    fun typeOrdinal(typeName: String): Int =
        typeNames.indexOf(typeName).also {
            if (it < 0) throw GraphDslWireException.MalformedPayload("unknown fragment target type '$typeName'")
        }

    private fun canonicalSerialization(): String = buildString {
        selectionTypes.forEach { (type, fields) ->
            append("O:").append(type)
            fields.forEach { f ->
                append("|").append(f.name).append(":").append(f.typeName)
                f.args.forEach { a -> append(",").append(a.name).append(":").append(a.typeName) }
            }
            append(";")
        }
        inputTypes.forEach { (type, fields) ->
            append("I:").append(type)
            fields.forEach { f -> append("|").append(f.name).append(":").append(f.typeName) }
            append(";")
        }
        enumTypes.forEach { (type, values) ->
            append("E:").append(type).append("|").append(values.joinToString(",")).append(";")
        }
    }

    companion object {
        fun fromRegistry(registry: TypeDefinitionRegistry): SchemaTables {
            val selection = sortedMapOf<String, List<FieldEntry>>()
            val inputs = sortedMapOf<String, List<ArgEntry>>()
            val enums = sortedMapOf<String, List<String>>()

            registry.types().values.forEach { typeDef ->
                when (typeDef) {
                    is ObjectTypeDefinition ->
                        selection[typeDef.name] = typeDef.fieldDefinitions
                            .sortedBy { it.name }
                            .map { f ->
                                FieldEntry(
                                    f.name,
                                    f.inputValueDefinitions.sortedBy { it.name }
                                        .map { ArgEntry(it.name, unwrapTypeName(it.type)) },
                                    unwrapTypeName(f.type),
                                )
                            }
                    is InterfaceTypeDefinition ->
                        selection[typeDef.name] = typeDef.fieldDefinitions
                            .sortedBy { it.name }
                            .map { f ->
                                FieldEntry(
                                    f.name,
                                    f.inputValueDefinitions.sortedBy { it.name }
                                        .map { ArgEntry(it.name, unwrapTypeName(it.type)) },
                                    unwrapTypeName(f.type),
                                )
                            }
                    is UnionTypeDefinition ->
                        // Unions are selectable only through inline fragments — zero direct fields.
                        selection[typeDef.name] = emptyList()
                    is InputObjectTypeDefinition ->
                        inputs[typeDef.name] = typeDef.inputValueDefinitions
                            .sortedBy { it.name }
                            .map { ArgEntry(it.name, unwrapTypeName(it.type)) }
                    is EnumTypeDefinition ->
                        enums[typeDef.name] = typeDef.enumValueDefinitions.map { it.name }.sorted()
                    else -> {}
                }
            }
            return SchemaTables(selection, inputs, enums)
        }

        fun fromFiles(schemaFiles: List<File>): SchemaTables {
            val reader = MultiSourceReader.newMultiSourceReader()
                .apply { schemaFiles.forEach { reader(InputStreamReader(it.inputStream()), it.path) } }
                .trackData(true)
                .build()
            return fromRegistry(SchemaParser().parse(reader))
        }

        fun fromSdl(sdl: String): SchemaTables =
            fromRegistry(SchemaParser().parse(sdl))

        private fun unwrapTypeName(type: Type<*>): String = when (type) {
            is NonNullType -> unwrapTypeName(type.type)
            is ListType -> unwrapTypeName(type.type)
            is TypeName -> type.name
            else -> error("unexpected type node ${type::class.simpleName}")
        }
    }
}
