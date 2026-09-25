/**
 * Query DSL Generator.
 *
 * Generates type-safe Kotlin DSL code for building GraphQL queries.
 *
 * ## Generated Code Structure
 *
 * The generator produces:
 * 1. A top-level `query()` function that creates and executes the builder
 * 2. A `QueryDslBuilder` class with:
 *    - Scalar fields as Kotlin properties (get-only)
 *    - Complex fields (Objects, Interfaces, Unions) as functions with nested builder blocks
 *    - Support for field arguments and aliases
 *
 * ## Usage Example
 *
 * Given this GraphQL schema:
 * ```graphql
 * type Query {
 *     greeting: String
 *     user(id: ID!): User
 *     searchUsers(search: UserSearchInput!): [User]
 * }
 * ```
 *
 * The generated DSL allows:
 * ```kotlin
 * val queryString = query("GetUser") {
 *     greeting
 *     user(id = "123") {
 *         id
 *         name
 *     }
 *     searchUsers {
 *         search {
 *             name = "Luke"
 *         }
 *         id
 *         name
 *     }
 * }
 * ```
 *
 * Fields with input type arguments use specialized query builders for type-safe DSL usage.
 */
package io.github.graphdsl.codegen

import io.github.graphdsl.codegen.st.STContents
import io.github.graphdsl.codegen.st.stTemplate
import io.github.graphdsl.schema.GraphDslSchema

// =============================================================================
// Public API
// =============================================================================

/**
 * Generates the Query DSL code for a GraphQL Query type.
 *
 * @param pkg The target package name for the generated DSL classes
 * @param queryDef The GraphQL Query object type definition
 * @param baseTypeMapper The type mapper for GraphQL to Kotlin type conversion
 * @return STContents ready to be written to a file
 */
fun queryDslGen(
    pkg: String,
    queryDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper,
    withCompiled: Boolean = false
): STContents = STContents(
    QUERY_DSL_TEMPLATE,
    QueryDslModelImpl(pkg, queryDef, baseTypeMapper, withCompiled)
)

// =============================================================================
// Template Model Interface
// =============================================================================

/**
 * Template model interface for Query DSL generation.
 */
private interface QueryDslModel {
    val pkg: String
    val scalarFields: List<ScalarFieldModel>
    val complexFields: List<ComplexFieldModel>

    /** Whether to emit the `compiledQuery { }` wire-format entry point. */
    val withCompiled: Boolean
}

// =============================================================================
// Field Model Classes
// =============================================================================

/**
 * Model for scalar fields without arguments in the Query DSL.
 */
@Suppress("UNUSED")
private class ScalarFieldModel(fieldDef: GraphDslSchema.Field) {
    val escapedName: String = getEscapedFieldName(fieldDef.name)
    val fieldName: String = fieldDef.name
    val graphqlType: String = fieldDef.type.toString()
}

/**
 * Model for complex fields or scalar fields with arguments in the Query DSL.
 */
@Suppress("UNUSED")
private class ComplexFieldModel(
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

    val needsSelection: Boolean = returnTypeDef.requiresSelectionSet()

    // Check if this field has input type arguments - if so, use specialized builder
    val hasInputArgs: Boolean = fieldDef.args.any { it.type.baseTypeDef is GraphDslSchema.Input }

    // Use specialized query builder if has input args, otherwise use standard selection builder
    val selectionBuilderType: String = if (hasInputArgs && needsSelection) {
        getQueryFieldBuilderName(fieldDef.name)
    } else if (needsSelection) {
        "${returnTypeDef.name}DslBuilder"
    } else {
        ""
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

/**
 * Implementation of [QueryDslModel] that processes the GraphQL Query type
 * and classifies fields into scalar and complex categories.
 */
private class QueryDslModelImpl(
    override val pkg: String,
    queryDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper,
    override val withCompiled: Boolean
) : QueryDslModel {

    override val scalarFields: List<ScalarFieldModel>
    override val complexFields: List<ComplexFieldModel>

    init {
        val scalars = mutableListOf<ScalarFieldModel>()
        val complex = mutableListOf<ComplexFieldModel>()

        for (field in queryDef.fields) {
            val returnType = field.type.baseTypeDef
            val isSimpleScalar = returnType.isScalarOrEnum() && field.args.isEmpty()

            if (isSimpleScalar) {
                scalars.add(ScalarFieldModel(field))
            } else {
                complex.add(ComplexFieldModel(field, pkg, baseTypeMapper))
            }
        }

        scalarFields = scalars
        complexFields = complex
    }
}

// =============================================================================
// StringTemplate Definition
// =============================================================================

private val QUERY_DSL_TEMPLATE = stTemplate(
    """
@file:Suppress("warnings")

package <mdl.pkg>

/**
 * Creates a GraphQL query string using a type-safe DSL.
 *
 * @param name Optional operation name for the query
 * @param block DSL block to define query fields
 * @return The GraphQL query string
 */
fun query(name: String? = null, block: QueryDslBuilder.() -> Unit): String {
    val builder = QueryDslBuilder()
    builder.block()
    val operationName = name?.let { " ${'$'}it" } ?: ""
    return "query${'$'}operationName { ${'$'}{builder.build()} }"
}
<if(mdl.withCompiled)>
/**
 * Creates a GraphQL query in the compact GraphDSL wire format.
 *
 * Same DSL as [query], but returns a [CompiledOperation] whose payload
 * ([CompiledOperation.asBytes] / [CompiledOperation.asBase64]) a backend
 * `GraphDslTranslator` can translate back into the full query string.
 *
 * @param name Optional operation name for the query
 * @param block DSL block to define query fields
 * @return The compiled operation
 */
fun compiledQuery(name: String? = null, block: QueryDslBuilder.() -> Unit): CompiledOperation {
    val builder = QueryDslBuilder()
    builder.block()
    return CompiledOperation(false, name, builder.buildNodes())
}
<endif>

/**
 * DSL builder for constructing GraphQL queries.
 */
class QueryDslBuilder internal constructor() {
    private val fields = mutableListOf\<GraphDslNode>()

    private fun addField(node: GraphDslNode) {
        fields.add(node)
    }

<mdl.scalarFields: { f |
    val <f.escapedName>: Unit
        get() {
            addField(GraphDslNode("<f.fieldName>"))
        \}
}; separator="\n">

<mdl.complexFields: { f |
    fun <f.escapedName>(<f.parameterSignature><if(f.needsSelection)>, block: <f.selectionBuilderType>.() -> Unit<endif>) {
<if(f.hasInputArgs)>
        val nestedBuilder = <f.selectionBuilderType>()
        nestedBuilder.block()
        addField(GraphDslNode("<f.fieldName>", alias, nestedBuilder.buildArgs().toList(), nestedBuilder.buildNodes()))
<elseif(f.needsSelection)>
        val nestedBuilder = <f.selectionBuilderType>()
        nestedBuilder.block()
        addField(GraphDslNode("<f.fieldName>", alias, listOf(<f.parameterPairs>), nestedBuilder.buildNodes()))
<else>
        addField(GraphDslNode("<f.fieldName>", alias, listOf(<f.parameterPairs>)))
<endif>
    \}
}; separator="\n">

    internal fun build(): String = renderGraphDslNodes(fields)

    internal fun buildNodes(): List\<GraphDslNode> = fields.toList()
}
"""
)