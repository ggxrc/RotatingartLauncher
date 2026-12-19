plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.plugin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.javasteam)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.protobuf.java)
    implementation("io.ktor:ktor-client-core-jvm:3.3.3")
    implementation("io.ktor:ktor-client-cio-jvm:3.3.3")
    implementation("io.ktor:ktor-client-websockets-jvm:3.3.3")
    implementation("org.apache.commons:commons-lang3:3.20.0")
    implementation("com.squareup.okio:okio-jvm:3.16.0")
}
