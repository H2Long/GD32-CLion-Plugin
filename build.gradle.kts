import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import java.util.Properties

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.gd32assistant"
version = "2.0.0"

// Build against a locally installed CLion when GD32_CLION_HOME is set, otherwise resolve
// CLion 2026.2.2 from the IntelliJ repositories. No personal absolute paths are stored here.
val clionHome: String? = providers.environmentVariable("GD32_CLION_HOME").orNull
    ?: providers.gradleProperty("gd32.clionPath").orNull
val clionVersion: String = providers.gradleProperty("gd32.clionVersion").getOrElse("2026.2.2")

repositories {
    // Optional mirror for slow networks; opt in from local.properties (gd32.mirrors=aliyun).
    val localProperties = Properties().apply {
        val file = rootProject.file("local.properties")
        if (file.isFile) file.inputStream().use { load(it) }
    }
    if (localProperties.getProperty("gd32.mirrors") == "aliyun") {
        maven("https://maven.aliyun.com/repository/public")
    }
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    if (clionHome != null && file(clionHome).isDirectory) {
        intellijPlatform {
            local(clionHome)
            // CLion's native project-wizard base class lives in the "Native Build Tools" plugin.
            bundledPlugin("com.intellij.clion")
            bundledPlugin("com.intellij.cmake")
        }
    } else {
        intellijPlatform {
            clion(clionVersion)
            bundledPlugin("com.intellij.clion")
            bundledPlugin("com.intellij.cmake")
        }
    }

    // Apache-2.0 dual-licensed serial library (also available under LGPL-3). It ships the
    // Linux x86_64 native library inside the JAR; see THIRD-PARTY-NOTICES in the plugin docs.
    implementation("com.fazecast:jSerialComm:2.11.0")

    testImplementation("junit:junit:4.13.2")
    // The IntelliJ Platform bundles Gson for the main sources; the tests are plain JVM tests and
    // need their own copy of the same public API.
    testImplementation("com.google.code.gson:gson:2.11.0")
}

// CLion 2026.2 runs on JBR 25, which is also the Gradle JVM used for this build. The IntelliJ
// Platform Gradle Plugin derives the Java/Kotlin bytecode level from the target IDE, so both
// compile tasks stay at the same JVM level without provisioning an extra toolchain.

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false

    pluginConfiguration {
        ideaVersion {
            sinceBuild = "262"
            untilBuild = "262.*"
        }
    }
}

tasks {
    test {
        useJUnit()
        systemProperty("gd32.integration", providers.gradleProperty("gd32Integration").getOrElse("false"))
        testLogging {
            events("passed", "failed", "skipped")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    // Evidence runs may execute in a nested X server (Xvfb) so screenshots are real and
    // reproducible even on a Wayland desktop: ./gradlew runIde -Pgd32.evidenceX11=true
    if (providers.gradleProperty("gd32.evidenceX11").orNull == "true") {
        matching { it.name == "runIde" }.configureEach {
            if (this is JavaExec) {
                jvmArgs("-Dawt.toolkit.name=XToolkit")
            }
        }
    }

    // VerifyPlugin uses the platform's default failure level. The plugin id intentionally keeps
    // its already-installed name (io.github.gd32assistant.clion); JetBrains' Marketplace-only
    // "plugin id must not contain clion" style rule is muted so the remaining structural/API
    // findings are still reviewed instead of aborting at the descriptor check.
    named<VerifyPluginTask>("verifyPlugin") {
        freeArgs.addAll("-mute", "TemplateWordInPluginId")
    }
}
