plugins {
    `kotlin-dsl`
    // kotlin("jvm") version "2.1.0"
}

gradlePlugin {
    plugins {
        register("appakabarBuildPlugin") {
            id = "org.appakabar.build-plugin"
            implementationClass = "org.appakabar.plugin.AppakabarBuildPlugin"
        }
        register("appakabarBuildAppPlugin") {
            id = "org.appakabar.build-app-plugin"
            implementationClass = "org.appakabar.plugin.AppakabarBuildAppPlugin"
        }
        register("schemeTests") {
            id = "org.appakabar.scheme-tests"
            implementationClass = "org.appakabar.schemetests.SchemeTestsPlugin"
        }
    }
}

repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    incremental = false
}

dependencies {
    implementation(gradleApi())
    implementation("com.android.tools.build:gradle:9.5.2")

    implementation("com.squareup.moshi:moshi:1.15.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.0")
    implementation("com.github.javaparser:javaparser-core:3.25.4")
    implementation("com.squareup:kotlinpoet:1.15.0")
    implementation("com.google.code.gson:gson:2.11.0")
}