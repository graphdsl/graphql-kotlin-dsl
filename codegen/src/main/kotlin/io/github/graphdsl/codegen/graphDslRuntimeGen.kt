/**
 * GraphDsl Runtime Generator.
 *
 * Generates GraphDslRuntime.kt — the shared per-package support file for all
 * generated DSL builders. It contains the selection tree model ([GraphDslNode])
 * and the renderer that turns a tree into a GraphQL query string.
 *
 * Builders construct a tree of nodes instead of concatenating strings; the tree
 * is rendered to the exact same string output the DSL always produced, and is
 * also the basis for the compact wire encoding of queries.
 */
package io.github.graphdsl.codegen

import io.github.graphdsl.codegen.st.STContents
import io.github.graphdsl.codegen.st.stTemplate

// =============================================================================
// Public API
// =============================================================================

/**
 * Generates the GraphDslRuntime.kt support file.
 *
 * @param pkg The target package name for the generated DSL classes
 * @return STContents ready to be written to a file
 */
fun graphDslRuntimeGen(pkg: String): STContents = STContents(
    GRAPHDSL_RUNTIME_TEMPLATE,
    GraphDslRuntimeModel(pkg)
)

private class GraphDslRuntimeModel(val pkg: String)

// =============================================================================
// StringTemplate Definition
// =============================================================================

private val GRAPHDSL_RUNTIME_TEMPLATE = stTemplate(
    """
@file:Suppress("warnings")

package <mdl.pkg>

/**
 * A node in the GraphQL selection tree built by the DSL builders.
 *
 * @property name The GraphQL field name (empty for inline fragments)
 * @property alias Optional field alias
 * @property args Ordered argument name/value pairs (values are raw, serialized at render time)
 * @property children Nested selection set nodes
 * @property fragmentOn Type name for inline fragments (`... on Type`), null for regular fields
 */
class GraphDslNode internal constructor(
    val name: String,
    val alias: String? = null,
    val args: List\<Pair\<String, Any?\>> = emptyList(),
    val children: List\<GraphDslNode> = emptyList(),
    val fragmentOn: String? = null,
)

/** Renders a list of selection nodes to a GraphQL selection set body. */
internal fun renderGraphDslNodes(nodes: List\<GraphDslNode>): String =
    nodes.joinToString(" ") { renderGraphDslNode(it) }

private fun renderGraphDslNode(node: GraphDslNode): String {
    if (node.fragmentOn != null) {
        return "... on ${'$'}{node.fragmentOn} { ${'$'}{renderGraphDslNodes(node.children)} }"
    }
    val aliasPrefix = if (node.alias != null) node.alias + ": " else ""
    val argsSection = if (node.args.isEmpty()) {
        ""
    } else {
        "(" + node.args.joinToString(", ") { (k, v) -> "${'$'}k: ${'$'}{serializeGraphDslValue(v)}" } + ")"
    }
    val childrenSection = if (node.children.isEmpty()) {
        ""
    } else {
        " { " + renderGraphDslNodes(node.children) + " }"
    }
    return aliasPrefix + node.name + argsSection + childrenSection
}

/** Serializes a Kotlin value to its GraphQL literal representation. */
internal fun serializeGraphDslValue(value: Any?): String {
    return when (value) {
        null -> "null"
        is String -> "\\"" + value.replace("\\\\", "\\\\\\\\").replace("\\"", "\\\\\\"") + "\\""
        is Boolean -> value.toString()
        is Number -> value.toString()
        is Enum\<*> -> value.name
        is Map\<*, *> -> value.entries.joinToString(", ", "{", "}") { (k, v) ->
            "${'$'}k: ${'$'}{serializeGraphDslValue(v)}"
        }
        is List\<*> -> "[" + value.joinToString(", ") { serializeGraphDslValue(it) } + "]"
        else -> value.toString()
    }
}
"""
)
