plugins {
    id("conventions.kotlin")
}

dependencies {
    implementation(kotlin("stdlib"))
    implementation(project(":schema"))
    implementation(project(":utils"))
    implementation(project(":mapper"))
    implementation(project(":shared"))
    implementation(project(":wire"))
    implementation(libs.graphql.java)
    implementation(libs.kotlinx.metadata.jvm)
}
