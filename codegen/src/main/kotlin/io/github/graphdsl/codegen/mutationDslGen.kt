/**
 * Mutation DSL Generator.
 *
 * Generates type-safe Kotlin DSL code for building GraphQL mutations.
 *
 * ## Key Difference from Query DSL
 *
 * Unlike queries where scalar fields without arguments are properties,
 * **all mutation fields are generated as functions**. This design choice
 * reflects that mutations are operations with side effects.
 *
 * Input types are passed as `Map<String, Any?>` for idiomatic Kotlin DSL usage.
 *
 */
package io.github.graphdsl.codegen

import io.github.graphdsl.codegen.st.STContents
import io.github.graphdsl.codegen.st.stTemplate
import io.github.graphdsl.schema.GraphDslSchema

// =============================================================================
// Public API
// =============================================================================

/**
 * Generates the Mutation DSL code for a GraphQL Mutation type.
 *
 * @param pkg The target package name for the generated DSL classes
 * @param mutationDef The GraphQL Mutation object type definition
 * @param baseTypeMapper The type mapper for GraphQL to Kotlin type conversion
 * @return STContents ready to be written to a file
 */
fun mutationDslGen(
    pkg: String,
    mutationDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper,
    withCompiled: Boolean = false
): STContents = STContents(
    MUTATION_DSL_TEMPLATE,
    MutationDslModelImpl(pkg, mutationDef, baseTypeMapper, withCompiled)
)

// =============================================================================
// Template Model Interface
// =============================================================================

private interface MutationDslModel {
    val pkg: String
    val scalarFields: List<ScalarMutationFieldModel>
    val complexFields: List<ComplexMutationFieldModel>

    /** Whether to emit the `compiledMutation { }` wire-format entry point. */
    val withCompiled: Boolean
}

// =============================================================================
// Field Model Classes
// =============================================================================

/**
 * Model for scalar mutation fields. All are generated as functions.
 */
@Suppress("UNUSED")
private class ScalarMutationFieldModel(
    fieldDef: GraphDslSchema.Field,
    pkg: String,
    baseTypeMapper: BaseTypeMapper
) {
    val escapedName: String = getEscapedFieldName(fieldDef.name)
    val fieldName: String = fieldDef.name
    val graphqlType: String = fieldDef.type.toString()

    val parameters: List<FieldParameterModel> = fieldDef.args.map {
        FieldParameterModel(it, pkg, baseTypeMapper)
    }

    val hasArgs: Boolean = fieldDef.args.isNotEmpty()
    val parameterSignature: String = buildParameterSignature(parameters, includeAlias = true)
    val parameterPairs: String = buildParameterPairs(parameters)
}

/**
 * Model for complex mutation fields that return objects/interfaces/unions.
 */
@Suppress("UNUSED")
private class ComplexMutationFieldModel(
    fieldDef: GraphDslSchema.Field,
    pkg: String,
    baseTypeMapper: BaseTypeMapper
) {
    val escapedName: String = getEscapedFieldName(fieldDef.name)
    val fieldName: String = fieldDef.name
    val graphqlType: String = fieldDef.type.toString()

    val parameters: List<FieldParameterModel> = fieldDef.args.map {
        FieldParameterModel(it, pkg, baseTypeMapper)
    }

    private val returnTypeDef: GraphDslSchema.TypeDef = fieldDef.type.baseTypeDef

    // Check if this field has input type arguments - if so, use specialized builder
    val hasInputArgs: Boolean = fieldDef.args.any { it.type.baseTypeDef is GraphDslSchema.Input }

    // Use specialized mutation builder if has input args, otherwise use standard selection builder
    val selectionBuilderType: String = if (hasInputArgs) {
        "${fieldDef.name.replaceFirstChar { it.uppercase() }}MutationBuilder"
    } else {
        "${returnTypeDef.name}DslBuilder"
    }

    val hasArgs: Boolean = fieldDef.args.isNotEmpty()

    // For fields with input args, we don't pass args as function parameters anymore
    val parameterSignature: String = if (hasInputArgs) {
        "alias: String? = null"
    } else {
        buildParameterSignature(parameters, includeAlias = true)
    }

    val parameterPairs: String = buildParameterPairs(parameters)
}

// =============================================================================
// Template Model Implementation
// =============================================================================

private class MutationDslModelImpl(
    override val pkg: String,
    mutationDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper,
    override val withCompiled: Boolean
) : MutationDslModel {

    override val scalarFields: List<ScalarMutationFieldModel>
    override val complexFields: List<ComplexMutationFieldModel>

    init {
        val scalars = mutableListOf<ScalarMutationFieldModel>()
        val complex = mutableListOf<ComplexMutationFieldModel>()

        for (field in mutationDef.fields) {
            val returnType = field.type.baseTypeDef

            if (returnType.isScalarOrEnum()) {
                scalars.add(ScalarMutationFieldModel(field, pkg, baseTypeMapper))
            } else {
                complex.add(ComplexMutationFieldModel(field, pkg, baseTypeMapper))
            }
        }

        scalarFields = scalars
        complexFields = complex
    }
}

// =============================================================================
// StringTemplate Definition
// =============================================================================

private val MUTATION_DSL_TEMPLATE = stTemplate(
    """
@file:Suppress("warnings")

package <mdl.pkg>

/**
 * Creates a GraphQL mutation string using a type-safe DSL.
 *
 * @param name Optional operation name for the mutation
 * @param block DSL block to define mutation fields
 * @return The GraphQL mutation string
 */
fun mutation(name: String? = null, block: MutationDslBuilder.() -> Unit): String {
    val builder = MutationDslBuilder()
    builder.block()
    val operationName = name?.let { " ${'$'}it" } ?: ""
    return "mutation${'$'}operationName { ${'$'}{builder.build()} }"
}
<if(mdl.withCompiled)>
/**
 * Creates a GraphQL mutation in the compact GraphDSL wire format.
 *
 * Same DSL as [mutation], but returns a [CompiledOperation] whose payload
 * ([CompiledOperation.asBytes] / [CompiledOperation.asBase64]) a backend
 * `GraphDslTranslator` can translate back into the full mutation string.
 *
 * @param name Optional operation name for the mutation
 * @param block DSL block to define mutation fields
 * @return The compiled operation
 */
fun compiledMutation(name: String? = null, block: MutationDslBuilder.() -> Unit): CompiledOperation {
    val builder = MutationDslBuilder()
    builder.block()
    return CompiledOperation(true, name, builder.buildNodes())
}
<endif>

/**
 * DSL builder for constructing GraphQL mutations.
 */
class MutationDslBuilder internal constructor() {
    private val fields = mutableListOf\<GraphDslNode>()

    private fun addField(node: GraphDslNode) {
        fields.add(node)
    }

<mdl.scalarFields: { f |
    fun <f.escapedName>(<f.parameterSignature>) {
        addField(GraphDslNode("<f.fieldName>", alias, listOf(<f.parameterPairs>)))
    \}
}; separator="\n">

<mdl.complexFields: { f |
    fun <f.escapedName>(<f.parameterSignature>, block: <f.selectionBuilderType>.() -> Unit) {
        val nestedBuilder = <f.selectionBuilderType>()
        nestedBuilder.block()
<if(f.hasInputArgs)>
        addField(GraphDslNode("<f.fieldName>", alias, nestedBuilder.buildArgs().toList(), nestedBuilder.buildNodes()))
<else>
        addField(GraphDslNode("<f.fieldName>", alias, listOf(<f.parameterPairs>), nestedBuilder.buildNodes()))
<endif>
    \}
}; separator="\n">

    internal fun build(): String = renderGraphDslNodes(fields)

    internal fun buildNodes(): List\<GraphDslNode> = fields.toList()
}
"""
)