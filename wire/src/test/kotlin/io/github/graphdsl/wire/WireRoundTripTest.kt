package io.github.graphdsl.wire

import graphql.parser.Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WireRoundTripTest {
    private val sdl = """
        type Query {
            greeting: String
            author(id: ID!): Author
            authors: [Author!]!
            searchPosts(filter: PostFilterInput!): [Post!]!
            node(id: ID!): Node
        }

        type Mutation {
            createPost(input: CreatePostInput!): Post
            deletePost(id: ID!): Boolean
        }

        interface Node { id: ID! }

        type Author implements Node {
            id: ID!
            name: String!
            email: String!
        }

        type Post implements Node {
            id: ID!
            title: String!
            author: Author!
            published: Boolean!
            status: PostStatus!
        }

        enum PostStatus { DRAFT, PUBLISHED, ARCHIVED }

        input PostFilterInput {
            authorId: ID
            titleContains: String
            published: Boolean
            status: PostStatus
            nested: NestedInput
        }

        input NestedInput { tag: String }

        input CreatePostInput {
            title: String!
            authorId: ID!
        }
    """.trimIndent()

    private val tables = SchemaTables.fromSdl(sdl)
    private val encoder = WireEncoder(tables)
    private val decoder = WireDecoder(tables)

    private fun roundTrip(op: WireOperation): String {
        val decoded = decoder.decode(encoder.encode(op))
        // Decoded output must always be parseable GraphQL
        Parser().parseDocument(decoded)
        return decoded
    }

    @Test
    fun `scalar field round-trips`() {
        val out = roundTrip(
            WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("greeting"))),
        )
        assertEquals("query { greeting }", out)
    }

    @Test
    fun `operation name round-trips`() {
        val out = roundTrip(
            WireOperation(WireOperationKind.QUERY, "Hello", listOf(WireNode("greeting"))),
        )
        assertEquals("query Hello { greeting }", out)
    }

    @Test
    fun `field with args and children round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode(
                        "author",
                        args = listOf("id" to "42"),
                        children = listOf(WireNode("name"), WireNode("email")),
                    ),
                ),
            ),
        )
        assertEquals("""query { author(id: "42") { name email } }""", out)
    }

    @Test
    fun `alias round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode("author", alias = "a", args = listOf("id" to "1"), children = listOf(WireNode("name"))),
                    WireNode("author", alias = "b", args = listOf("id" to "2"), children = listOf(WireNode("name"))),
                ),
            ),
        )
        assertEquals("""query { a: author(id: "1") { name } b: author(id: "2") { name } }""", out)
    }

    @Test
    fun `input object with enum and nested input round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode(
                        "searchPosts",
                        args = listOf(
                            "filter" to mapOf(
                                "titleContains" to "kotlin",
                                "published" to true,
                                "status" to "PUBLISHED",
                                "nested" to mapOf("tag" to "jvm"),
                            ),
                        ),
                        children = listOf(WireNode("id"), WireNode("title")),
                    ),
                ),
            ),
        )
        assertEquals(
            """query { searchPosts(filter: {titleContains: "kotlin", published: true, status: PUBLISHED, nested: {tag: "jvm"}}) { id title } }""",
            out,
        )
    }

    @Test
    fun `mutation round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.MUTATION,
                "CreateIt",
                listOf(
                    WireNode(
                        "createPost",
                        args = listOf("input" to mapOf("title" to "Hi", "authorId" to "7")),
                        children = listOf(WireNode("id"), WireNode("title")),
                    ),
                ),
            ),
        )
        assertEquals("""mutation CreateIt { createPost(input: {title: "Hi", authorId: "7"}) { id title } }""", out)
    }

    @Test
    fun `inline fragment round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode(
                        "node",
                        args = listOf("id" to "5"),
                        children = listOf(
                            WireNode("id"),
                            WireNode("", children = listOf(WireNode("title")), fragmentOn = "Post"),
                        ),
                    ),
                ),
            ),
        )
        assertEquals("""query { node(id: "5") { id ... on Post { title } } }""", out)
    }

    @Test
    fun `string escaping round-trips`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode(
                        "searchPosts",
                        args = listOf("filter" to mapOf("titleContains" to """say "hi" \ bye""")),
                        children = listOf(WireNode("id")),
                    ),
                ),
            ),
        )
        assertTrue(out.contains("""\"hi\""""))
        assertTrue(out.contains("""\\"""))
    }

    @Test
    fun `null and list values round-trip`() {
        val out = roundTrip(
            WireOperation(
                WireOperationKind.QUERY,
                null,
                listOf(
                    WireNode(
                        "searchPosts",
                        args = listOf("filter" to mapOf("authorId" to null)),
                        children = listOf(WireNode("id")),
                    ),
                ),
            ),
        )
        assertEquals("query { searchPosts(filter: {authorId: null}) { id } }", out)
    }

    @Test
    fun `base64 round-trips`() {
        val op = WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("greeting")))
        assertEquals("query { greeting }", decoder.decodeBase64(encoder.encodeToBase64(op)))
    }

    // =========================================================================
    // Error paths
    // =========================================================================

    @Test
    fun `fingerprint mismatch is rejected`() {
        val otherTables = SchemaTables.fromSdl("type Query { hello: String }")
        val payload = encoder.encode(
            WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("greeting"))),
        )
        assertFailsWith<GraphDslWireException.FingerprintMismatch> {
            WireDecoder(otherTables).decode(payload)
        }
    }

    @Test
    fun `unsupported version is rejected`() {
        val payload = encoder.encode(
            WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("greeting"))),
        )
        payload[0] = 99
        assertFailsWith<GraphDslWireException.UnsupportedVersion> { decoder.decode(payload) }
    }

    @Test
    fun `truncated payload is rejected`() {
        val payload = encoder.encode(
            WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("greeting"))),
        )
        assertFailsWith<GraphDslWireException.MalformedPayload> {
            decoder.decode(payload.copyOf(payload.size - 1))
        }
    }

    @Test
    fun `unknown field is rejected at encode time`() {
        assertFailsWith<GraphDslWireException.MalformedPayload> {
            encoder.encode(WireOperation(WireOperationKind.QUERY, null, listOf(WireNode("nope"))))
        }
    }

    @Test
    fun `fingerprint is stable across derivations`() {
        assertEquals(tables.fingerprintHex, SchemaTables.fromSdl(sdl).fingerprintHex)
    }

    @Test
    fun `payload is smaller than raw query`() {
        val op = WireOperation(
            WireOperationKind.QUERY,
            null,
            listOf(
                WireNode(
                    "searchPosts",
                    args = listOf("filter" to mapOf("titleContains" to "kotlin", "published" to true)),
                    children = listOf(WireNode("id"), WireNode("title"), WireNode("author", children = listOf(WireNode("name")))),
                ),
            ),
        )
        val payload = encoder.encode(op)
        val raw = decoder.decode(payload)
        assertTrue(payload.size < raw.toByteArray().size, "wire ${payload.size}B should beat raw ${raw.toByteArray().size}B")
    }
}
