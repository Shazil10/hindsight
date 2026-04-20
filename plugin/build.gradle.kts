plugins {
    kotlin("jvm") version "2.3.20"
    kotlin("plugin.serialization") version "2.3.20"
    id("org.jetbrains.intellij.platform") version "2.14.0"
}

group = "com.hindsight"
version = "0.1.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.xerial:sqlite-jdbc:3.53.0.0")
    implementation("com.github.luben:zstd-jni:1.5.6-10")
    implementation("io.ktor:ktor-client-core:3.1.3")
    implementation("io.ktor:ktor-client-cio:3.1.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.1.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.1.3")

    intellijPlatform {
        // Dev sandbox target. Swap the line below to change which IDE `./gradlew runIde`
        // launches. The produced plugin .zip loads on any IntelliJ Platform IDE regardless
        // of this choice, because plugin.xml declares only `com.intellij.modules.platform`.
        //
        //   webstorm("2026.1")
        //   intellijIdeaCommunity("2026.1")
        //   intellijIdeaUltimate("2026.1")
        //   pycharmCommunity("2026.1")
        //   goland("2026.1")
        webstorm("2026.1")

        // Git4Idea is bundled in every JetBrains IDE we care about; we use it
        // for `project_id` derivation (git remote → UUIDv5). plugin.xml declares
        // the runtime dependency; this line puts the classes on the compile classpath.
        bundledPlugin("Git4Idea")

        pluginVerifier()
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }

    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "261"
        }
    }
}

tasks {
    patchPluginXml {
        sinceBuild.set("261")
    }
}
