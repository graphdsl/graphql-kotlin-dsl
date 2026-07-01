import org.gradle.api.attributes.Usage
import org.gradle.plugin.compatibility.compatibility
import org.gradle.plugin.devel.tasks.PluginUnderTestMetadata

plugins {
    `kotlin-dsl`
    id("conventions.kotlin")
    id("conventions.kotlin-static-analysis")
    id("com.gradle.plugin-publish") version "2.1.1"
    id("conventions.graphdsl-publishing")
}

java {
    withSourcesJar()
    withJavadocJar()
}

// Dependencies bundled INTO the plugin JAR (fat JAR). Deliberately NOT wired into
// `implementation`/`api`, for two reasons:
//  - `api` carries gradleApi() (added by java-gradle-plugin) — bundling it would blow
//    the JAR up to ~100MB and leak Gradle internals into consumer classpaths.
//  - anything on `implementation` ends up as a dependency in the published POM/module
//    metadata, but common/cli are no longer published — consumers couldn't resolve them.
// The published plugin must be fully self-contained: GraphDslPlugin forks a JVM whose
// classpath is the plugin's own classloader URLs, so the JAR has to carry cli, its
// transitive deps, and the Kotlin stdlib.
val bundle: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named<Usage>(Usage.JAVA_RUNTIME))
    }
}

// Main sources compile against the bundled classes without publishing them as deps.
configurations.compileOnly.get().extendsFrom(bundle)

dependencies {
    bundle(project(":common"))
    bundle("io.github.graphdsl:cli:${project.version}")

    // Do NOT leak the Kotlin Gradle Plugin at runtime
    compileOnly(libs.kotlin.gradle.plugin)

    // Testing
    testImplementation(gradleTestKit())
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.engine)
}

tasks.named<Jar>("jar") {
    // Self-contained fat JAR: bundles common, cli and their transitive runtime deps so
    // the published plugin has no external Maven dependencies to resolve at consumer
    // build time.
    inputs.files(bundle)
    from(provider { bundle.map { if (it.isDirectory) it else zipTree(it) } })
    // Exclude signing metadata — it becomes invalid once files are merged.
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes(
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version.toString(),
        )
    }
}

// TestKit resolves the plugin-under-test classpath from this metadata, not from the
// JAR — add the bundled deps so functional tests see the same classes consumers get.
tasks.named<PluginUnderTestMetadata>("pluginUnderTestMetadata") {
    pluginClasspath.from(bundle)
}

gradlePlugin {
    website = "https://github.com/graphdsl/graphql-kotlin-dsl"
    vcsUrl = "https://github.com/graphdsl/graphql-kotlin-dsl"

    plugins {
        create("graphDsl") {
            id = "$group.graphdsl-gradle-plugin"
            implementationClass = "io.github.graphdsl.gradle.GraphDslPlugin"
            displayName = "GraphDSL :: Gradle Plugin"
            description = "Generates type-safe Kotlin DSL query builders from GraphQL schema."
            tags.set(listOf("graphql", "kotlin", "dsl", "codegen"))
            compatibility {
                features {
                    configurationCache = false
                }
            }
        }
    }
}

graphDslPublishing {
    name.set("GraphDSL Gradle Plugin")
    description.set("Gradle plugin that generates Kotlin DSL query builders from GraphQL schema.")
    artifactId.set("graphdsl-gradle-plugin")
}
