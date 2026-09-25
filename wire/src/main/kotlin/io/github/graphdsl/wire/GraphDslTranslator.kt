/**
 * Backend edge API for the GraphDSL wire format.
 *
 * Sits in front of any GraphQL executor (graphql-java, DGS, Ktor...): clients send
 * compact wire payloads produced by the generated DSL's `compiledQuery { }`, and
 * this translator turns them back into plain GraphQL operation strings.
 *
 * ```kotlin
 * val translator = GraphDslTranslator(schemaFiles)
 * val graphql = translator.translate(requestBodyBytes)   // or translate(base64String)
 * executor.execute(graphql)
 * ```
 */
package io.github.graphdsl.wire

import java.io.File

class GraphDslTranslator(private val tables: SchemaTables) {
    constructor(schemaFiles: List<File>) : this(SchemaTables.fromFiles(schemaFiles))

    private val decoder = WireDecoder(tables)
    private val encoder = WireEncoder(tables)

    /** Hex fingerprint of the schema this translator decodes against. */
    val schemaFingerprint: String get() = tables.fingerprintHex

    /**
     * Translates a binary wire payload to a GraphQL operation string.
     *
     * @throws GraphDslWireException.UnsupportedVersion for unknown format versions
     * @throws GraphDslWireException.FingerprintMismatch when client and server schemas differ
     * @throws GraphDslWireException.MalformedPayload for structurally invalid payloads
     */
    fun translate(payload: ByteArray): String = decoder.decode(payload)

    /** Translates a base64url wire payload (as produced by `CompiledOperation.asBase64()`). */
    fun translate(payload: String): String = decoder.decodeBase64(payload)

    /** Encodes an operation — useful for tests and server-to-server calls. */
    fun encode(operation: WireOperation): ByteArray = encoder.encode(operation)

    companion object {
        fun fromSdl(sdl: String): GraphDslTranslator = GraphDslTranslator(SchemaTables.fromSdl(sdl))
    }
}
