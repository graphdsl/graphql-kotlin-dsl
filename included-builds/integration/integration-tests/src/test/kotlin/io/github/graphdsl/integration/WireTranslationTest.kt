package io.github.graphdsl.integration

import io.github.graphdsl.integration.dsl.compiledMutation
import io.github.graphdsl.integration.dsl.compiledQuery
import io.github.graphdsl.integration.dsl.mutation
import io.github.graphdsl.integration.dsl.query
import io.github.graphdsl.wire.GraphDslTranslator
import io.github.graphdsl.wire.GraphDslWireException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Full translation-layer round trip: the generated client DSL encodes a compiled
 * operation, the backend [GraphDslTranslator] (from io.github.graphdsl:wire, fed
 * only the .graphqls files) translates it back — and the result must be
 * byte-identical to what the DSL renders directly.
 */
class WireTranslationTest {
    private val translator = GraphDslTranslator(
        File("src/main/graphql").listFiles { f -> f.extension == "graphqls" }!!.toList(),
    )

    @Test
    fun `compiled query translates back to the exact DSL string`() {
        val direct = query {
            product(id = "42") {
                id
                name
                category { name }
            }
        }
        val compiled = compiledQuery {
            product(id = "42") {
                id
                name
                category { name }
            }
        }
        assertEquals(direct, translator.translate(compiled.asBytes()))
        assertEquals(direct, compiled.toGraphQL())
    }

    @Test
    fun `compiled query with input object translates back`() {
        val direct = query("Filtered") {
            products {
                filter {
                    categoryId = "cat-1"
                    available = true
                }
                id
                name
            }
        }
        val compiled = compiledQuery("Filtered") {
            products {
                filter {
                    categoryId = "cat-1"
                    available = true
                }
                id
                name
            }
        }
        assertEquals(direct, translator.translate(compiled.asBase64()))
    }

    @Test
    fun `compiled mutation translates back`() {
        val direct = mutation("Create") {
            createProduct {
                input {
                    name = "Widget"
                    categoryId = "c-9"
                }
                id
                name
            }
        }
        val compiled = compiledMutation("Create") {
            createProduct {
                input {
                    name = "Widget"
                    categoryId = "c-9"
                }
                id
                name
            }
        }
        assertEquals(direct, translator.translate(compiled.asBytes()))
    }

    @Test
    fun `aliases survive translation`() {
        val direct = query {
            product(id = "1", alias = "first") { name }
            product(id = "2", alias = "second") { name }
        }
        val compiled = compiledQuery {
            product(id = "1", alias = "first") { name }
            product(id = "2", alias = "second") { name }
        }
        assertEquals(direct, translator.translate(compiled.asBytes()))
    }

    @Test
    fun `payload is significantly smaller than the query string`() {
        val compiled = compiledQuery("Dashboard") {
            greeting
            products {
                filter { available = true }
                id
                name
                available
                category {
                    id
                    name
                }
            }
        }
        val wireSize = compiled.asBytes().size
        val rawSize = compiled.toGraphQL().toByteArray().size
        assertTrue(wireSize < rawSize, "wire $wireSize B should be smaller than raw $rawSize B")
    }

    @Test
    fun `translator rejects payloads from a different schema`() {
        val foreign = GraphDslTranslator.fromSdl("type Query { hello: String }")
        val compiled = compiledQuery { greeting }
        assertFailsWith<GraphDslWireException.FingerprintMismatch> {
            foreign.translate(compiled.asBytes())
        }
    }
}
