import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        jetbrainsRuntime()
        jetbrainsIdeInstallers()
        androidStudioInstallers()
        releases()
        snapshots()
        intellijDependencies()
        marketplace()
    }
    // Custom Local Ivy repository matching IntelliJ Platform Gradle Plugin's localPlatformArtifacts(),
    // restricted to active local drives on Windows so offline mapped network drives never cause kernel SMB hangs.
    ivy {
        name = "Local IntelliJ Platform Artifacts Repository"
        val localIvyRoot = layout.projectDirectory.dir(".intellijPlatform/localPlatformArtifacts").asFile
            .toURI().toString().trimEnd('/')
        ivyPattern("$localIvyRoot/[revision]/[organization]-[module]-[revision].[ext]")
        artifactPattern("/[artifact]")
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            val drives = linkedSetOf("c", "d", "e")
            projectDir.toPath().root?.toString()?.firstOrNull()?.lowercaseChar()?.let { drives.add(it.toString()) }
            gradle.gradleUserHomeDir.toPath().root?.toString()?.firstOrNull()?.lowercaseChar()?.let { drives.add(it.toString()) }
            drives.forEach { d -> artifactPattern("$d:/[artifact]") }
        }
        content {
            includeGroup("bundledModule")
            includeGroup("bundledPlugin")
            includeGroup("localIde")
            includeGroup("localPlugin")
            includeGroup("localJetBrainsRuntime")
        }
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity("2025.1.7.2")
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.4.21")
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
    }
}

intellijPlatform {
    pluginConfiguration {
        id = "com.hexreviewer.hexeditor"
        name = "Modern Hex Editor"
        version = providers.gradleProperty("pluginVersion")
        changeNotes = providers.zip(
            providers.gradleProperty("pluginVersion"),
            providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText
        ) { ver, changelog ->
            renderChangelogHtml(changelog, ver)
        }
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides {
            current()
        }
    }

    signing {
        certificateChain.set(providers.environmentVariable("CERTIFICATE_CHAIN"))
        privateKey.set(providers.environmentVariable("PRIVATE_KEY"))
        password.set(providers.environmentVariable("PRIVATE_KEY_PASSWORD"))
    }

    publishing {
        token.set(providers.environmentVariable("PUBLISH_TOKEN"))
    }

    buildSearchableOptions = false
}

fun renderChangelogHtml(markdown: String, targetVersion: String): String {
    fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace(Regex("`([^`]+)`")) { m -> "<code>${m.groupValues[1]}</code>" }

    val lines = markdown.lines()
    val startIdx = lines.indexOfFirst { it.trim().startsWith("## [$targetVersion]") }
    if (startIdx < 0) return "<p>Release ${escapeHtml(targetVersion)}</p>"

    val section = ArrayList<String>()
    for (i in (startIdx + 1) until lines.size) {
        val line = lines[i]
        if (line.trim().startsWith("## [")) break
        section.add(line)
    }

    val sb = StringBuilder()
    var inList = false
    for (raw in section) {
        val t = raw.trim()
        when {
            t.isEmpty() -> {
                if (inList) {
                    sb.append("</ul>\n")
                    inList = false
                }
            }
            t.startsWith("### ") -> {
                if (inList) {
                    sb.append("</ul>\n")
                    inList = false
                }
                sb.append("<h4>").append(escapeHtml(t.removePrefix("### ").trim())).append("</h4>\n")
            }
            t.startsWith("- ") -> {
                if (!inList) {
                    sb.append("<ul>\n")
                    inList = true
                }
                sb.append("<li>").append(escapeHtml(t.removePrefix("- ").trim())).append("</li>\n")
            }
            else -> {
                if (inList) {
                    sb.append("</ul>\n")
                    inList = false
                }
                sb.append("<p>").append(escapeHtml(t)).append("</p>\n")
            }
        }
    }
    if (inList) sb.append("</ul>\n")
    return sb.toString().ifBlank { "<p>Release ${escapeHtml(targetVersion)}</p>" }
}

tasks.jar {
    into("META-INF") {
        from(layout.projectDirectory.file("LICENSE"), layout.projectDirectory.file("NOTICE"))
    }
}

tasks.test {
    useJUnit()
}
