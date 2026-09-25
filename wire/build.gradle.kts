plugins {
    id("conventions.kotlin")
    id("conventions.graphdsl-publishing")
}

dependencies {
    implementation(kotlin("stdlib"))
    // Deliberately no project(:utils) etc. — wire is published standalone, and
    // unpublished sibling modules must not leak into its POM. graphql-java is
    // its only external dependency.
    api(libs.graphql.java)

    testImplementation(libs.kotlin.test)
}

graphDslPublishing {
    artifactId.set("wire")
    name.set("Wire Format")
    description.set(
        "Compact reversible wire format for GraphQL operations: backend translator " +
            "that turns GraphDSL compiled payloads back into GraphQL query strings.",
    )
}
