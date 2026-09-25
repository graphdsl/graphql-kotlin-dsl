package io.github.graphdsl.codegen

import io.github.graphdsl.codegen.st.STContents
import io.github.graphdsl.codegen.st.stTemplate
import io.github.graphdsl.schema.GraphDslSchema

// =============================================================================
// Public API
// =============================================================================

/**
 * Generates a DSL builder class for a GraphQL Object type.
 *
 * @param pkg The target package name for the generated DSL classes
 * @param objectDef The GraphQL Object type definition
 * @param baseTypeMapper The type mapper for GraphQL to Kotlin type conversion
 * @return STContents ready to be written to a file
 */
fun objectDslGen(
    pkg: String,
    objectDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper
): STContents = STContents(
    OBJECT_DSL_TEMPLATE,
    ObjectDslModelImpl(pkg, objectDef, baseTypeMapper)
)

// =============================================================================
// Template Model Interface
// =============================================================================

private interface ObjectDslModel {
    val pkg: String
    val typeName: String
    val className: String
    val scalarFields: List<ObjectScalarFieldModel>
    val complexFields: List<ObjectComplexFieldModel>
}

// =============================================================================
// Field Model Classes
// =============================================================================
@Suppress("UNUSED")
private class ObjectScalarFieldModel(fieldDef: GraphDslSchema.Field) {
    val escapedName: String = getEscapedFieldName(fieldDef.name)
    val fieldName: String = fieldDef.name
    val graphqlType: String = fieldDef.type.toString()
}

@Suppress("UNUSED")
private class ObjectComplexFieldModel(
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

    val selectionBuilderType: String? =
        if (needsSelection) "${returnTypeDef.name}DslBuilder" else null

    val hasArgs: Boolean = fieldDef.args.isNotEmpty()
    val parameterSignature: String = buildParameterSignature(parameters, includeAlias = false)
    val parameterPairs: String = buildParameterPairs(parameters)
}

// =============================================================================
// Template Model Implementation
// =============================================================================

private class ObjectDslModelImpl(
    override val pkg: String,
    objectDef: GraphDslSchema.Object,
    baseTypeMapper: BaseTypeMapper
) : ObjectDslModel {

    override val typeName: String = objectDef.name
    override val className: String = "${objectDef.name}DslBuilder"

    override val scalarFields: List<ObjectScalarFieldModel>
    override val complexFields: List<ObjectComplexFieldModel>

    init {
        val scalars = mutableListOf<ObjectScalarFieldModel>()
        val complex = mutableListOf<ObjectComplexFieldModel>()

        for (field in objectDef.fields) {
            val returnType = field.type.baseTypeDef
            val isSimpleScalar = returnType.isScalarOrEnum() && field.args.isEmpty()

            if (isSimpleScalar) {
                scalars.add(ObjectScalarFieldModel(field))
            } else {
                complex.add(ObjectComplexFieldModel(field, pkg, baseTypeMapper))
            }
        }

        scalarFields = scalars
        complexFields = complex
    }
}

// =============================================================================
// StringTemplate Definition
// =============================================================================

private val OBJECT_DSL_TEMPLATE = stTemplate(
    """
@file:Suppress("warnings")

package <mdl.pkg>

/**
 * DSL builder for selecting fields from the `<mdl.typeName>` GraphQL type.
 */
open class <mdl.className> internal constructor() {
    protected val fields = mutableListOf\<GraphDslNode>()

    protected fun addField(node: GraphDslNode) {
        fields.add(node)
    }

<mdl.scalarFields: { f |
    val <f.escapedName>: Unit
        get() {
            addField(GraphDslNode("<f.fieldName>"))
        \}
}; separator="\n">

<mdl.complexFields: { f |
    fun <f.escapedName>(<f.parameterSignature><if(f.needsSelection)><if(f.hasArgs)>, <endif>block: <f.selectionBuilderType>.() -> Unit<endif>) {
<if(f.needsSelection)>
        val nestedBuilder = <f.selectionBuilderType>()
        nestedBuilder.block()
        addField(GraphDslNode("<f.fieldName>", null, listOf(<f.parameterPairs>), nestedBuilder.buildNodes()))
<else>
        addField(GraphDslNode("<f.fieldName>", null, listOf(<f.parameterPairs>)))
<endif>
    \}
}; separator="\n">

    internal open fun buildNodes(): List\<GraphDslNode> = fields.toList()
}
"""
)