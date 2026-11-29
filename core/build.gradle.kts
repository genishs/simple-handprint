// :core — 순수 Kotlin/JVM. 안드로이드 SDK 없이 빌드·시험된다(docs/tech/decisions.md 2절).
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(libs.junit)
}
