import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.compose") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

val desktopVersion = "1.10.79"
val sqliteDriver = "org.xerial:sqlite-jdbc:3.54.1.0"
val windowsHost = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val androidSources = layout.projectDirectory.dir("../app/src/main/java")
val sharedPackage = "com/notessync/app"
val templateStore = androidSources.file("$sharedPackage/data/board/BoardTemplateStore.kt")
val diaryPrivacy = androidSources.file("$sharedPackage/notes/diary/DiaryPrivacy.kt")
val taskDeadline = androidSources.file("$sharedPackage/ui/tasks/TaskDeadline.kt")
val settingsRepository = androidSources.file("$sharedPackage/settings/SettingsRepository.kt")
val glassSource = androidSources.file("$sharedPackage/ui/theme/Glass.kt")
val taskPriority = androidSources.file("$sharedPackage/ui/tasks/TaskPriority.kt")
val sharedSources = tasks.register<Sync>("prepareSharedSources") {
    from(androidSources) {
        include(
            "$sharedPackage/notes/board/*.kt",
            "$sharedPackage/notes/drawing/NoteDrawing.kt",
            "$sharedPackage/notes/history/EditorHistory.kt",
            "$sharedPackage/notes/tables/NoteTables.kt",
            "$sharedPackage/notes/text/TextFormatting.kt",
            "$sharedPackage/notes/search/NoteTextSearch.kt",
            "$sharedPackage/notes/subtasks/Subtasks.kt",
            "$sharedPackage/tasks/running/RunningTaskEntry.kt",
            "$sharedPackage/ui/calendar/CalendarMath.kt",
            "$sharedPackage/ui/tasks/TaskTimer.kt",
            "$sharedPackage/ui/tasks/TaskPalette.kt",
            "$sharedPackage/ui/notes/md/*.kt",
            "$sharedPackage/ui/notes/text/FormatStyles.kt",
            "$sharedPackage/ui/notes/text/FormattedText.kt",
            "$sharedPackage/security/PasswordProtector.kt",
            "$sharedPackage/data/json/JsonDepth.kt",
            "$sharedPackage/settings/GlassAppearance.kt",
            "$sharedPackage/data/backup/crypto/BackupIdentity.kt",
            "$sharedPackage/data/backup/crypto/BackupEnvelope.kt",
            "$sharedPackage/data/backup/crypto/BackupEncryptedIO.kt",
            "$sharedPackage/data/backup/crypto/EncryptedBackupStreams.kt",
            "$sharedPackage/data/backup/BackupPolicy.kt",
            "$sharedPackage/sync/protocol/*.kt",
            "$sharedPackage/sync/crypto/*.kt",
            "$sharedPackage/sync/core/*.kt",
            "$sharedPackage/sync/auto/AutoNetwork.kt",
            "$sharedPackage/sync/auto/AutomaticEngine.kt",
            "$sharedPackage/sync/trust/TrustedPeers.kt",
            "$sharedPackage/ai/TextTransform.kt",
            "$sharedPackage/ai/TransformSession.kt",
            "$sharedPackage/ai/OpenAiTransport.kt",
            "$sharedPackage/ai/GroqQwenTransport.kt",
            "$sharedPackage/ai/FreeModelsTransport.kt",
            "$sharedPackage/voice/TextStructurer.kt",
            "$sharedPackage/audio/AudioCapture.kt",
            "$sharedPackage/sync/qr/SyncQr.kt",
            "$sharedPackage/i18n/UiStrings.kt",
            "$sharedPackage/i18n/UiCatalog.kt",
            "$sharedPackage/i18n/English*.kt"
        )
    }
    inputs.files(templateStore, diaryPrivacy, taskDeadline, settingsRepository, glassSource, taskPriority)
    into(layout.buildDirectory.dir("generated/shared-kotlin"))
    doLast {
        // These two pure declarations currently share files with Android-only adapters.
        val template = templateStore.asFile.readText()
            .substringAfter("internal object BoardTemplatePayload", "")
            .substringBefore("internal fun validateBoardTemplates")
        val diary = diaryPrivacy.asFile.readText()
            .substringAfter("    fun validCredentials", "")
            .substringBefore("\n}")
        val deadlines = taskDeadline.asFile.readText()
            .substringAfter("object TaskDeadlines", "")
            .substringBefore("/** Recheck cached rows")
        require(template.isNotBlank() && diary.isNotBlank() && deadlines.isNotBlank())
        val generated = destinationDir.resolve(sharedPackage)
        val appFont = settingsRepository.asFile.readText().substringAfter("enum class AppFont", "")
            .substringBefore("// Этап 37: стиль интерфейса")
        require(appFont.isNotBlank())
        generated.resolve("settings/AppFont.kt").apply {
            parentFile.mkdirs()
            writeText(
                "package com.notessync.app.settings\n\nimport com.notessync.app.i18n.uiText\n" +
                    "import kotlinx.serialization.Serializable\n\n@Serializable\nenum class AppFont$appFont"
            )
        }
        val backupFrequency = settingsRepository.asFile.readText().substringAfter("enum class BackupFrequency", "")
            .substringBefore("\n}").takeIf { it.isNotBlank() } ?: error("Missing backup frequency options")
        generated.resolve("settings/BackupFrequency.kt").apply {
            parentFile.mkdirs()
            writeText("package com.notessync.app.settings\n\nimport com.notessync.app.i18n.uiText\n\n" +
                "enum class BackupFrequency$backupFrequency\n}")
        }
        val glass = glassSource.asFile.readText()
        val priorities = taskPriority.asFile.readText().substringAfter("enum class TaskPriority", "")
            .substringBefore("@Composable")
        require(priorities.isNotBlank())
        generated.resolve("ui/tasks/TaskPriority.kt").apply {
            parentFile.mkdirs()
            writeText("package com.notessync.app.ui.tasks\n\nimport com.notessync.app.i18n.uiText\n\nenum class TaskPriority$priorities")
        }
        val alphas = glass.substringAfter("object GlassAlphas", "").substringBefore("data class GlassTheme")
        val palette = glass.substringAfter("fun glassBaseColor", "").substringBefore("/** The platform effect")
        val layers = glass.substringAfter("fun ColorScheme.glassified", "").substringBefore("fun Modifier.glassBorder")
        require(alphas.isNotBlank() && palette.isNotBlank() && layers.isNotBlank())
        generated.resolve("ui/theme/GlassPalette.kt").apply {
            parentFile.mkdirs()
            writeText(
                "package com.notessync.app.ui.theme\n\n" +
                    "import androidx.compose.material3.ColorScheme\n" +
                    "import androidx.compose.ui.graphics.Color\n" +
                    "import androidx.compose.ui.graphics.lerp\n" +
                    "import com.notessync.app.settings.GlassAppearance\n" +
                    "import com.notessync.app.settings.GlassTint\n\n" +
                    "object GlassAlphas$alphas" + "fun glassBaseColor$palette" + "fun ColorScheme.glassified$layers"
            )
        }
        generated.resolve("data/board/BoardTemplatePayload.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.notessync.app.data.board

                import com.notessync.app.data.json.JsonDepth
                import com.notessync.app.notes.board.BoardTemplate
                import kotlinx.serialization.json.Json

                internal object BoardTemplatePayload$template
                """.trimIndent()
            )
        }
        generated.resolve("notes/diary/DiaryPrivacy.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.notessync.app.notes.diary

                import java.util.Base64

                internal object DiaryPrivacy {
                    fun validCredentials$diary
                }
                """.trimIndent()
            )
        }
        generated.resolve("ui/tasks/TaskDeadlines.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.notessync.app.ui.tasks

                import java.time.Instant
                import java.time.ZoneId

                object TaskDeadlines$deadlines
                """.trimIndent()
            )
        }
    }
}

kotlin {
    jvmToolchain(17)
    sourceSets.main {
        kotlin.srcDir(sharedSources)
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("com.google.zxing:core:3.5.3")
    if (windowsHost) {
        implementation("$sqliteDriver:without-natives")
        runtimeOnly("$sqliteDriver:natives-windows")
    } else implementation(sqliteDriver)
    runtimeOnly("org.slf4j:slf4j-nop:2.0.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("net.java.dev.jna:jna-platform:5.16.0")
    implementation("org.jmdns:jmdns:3.5.10")
    implementation("org.json:json:20250107")
    testImplementation(kotlin("test-junit"))
}

tasks.processResources {
    from("../app/src/main/res/font") {
        include("*.ttf")
        into("fonts")
    }
    from("../app/src/main/assets/font-licenses") {
        include("*.txt")
        into("font-licenses")
    }
}

compose.desktop {
    application {
        mainClass = "com.notessync.desktop.MainKt"
        jvmArgs += listOf("-Dnotels.version=$desktopVersion")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "NoteLS"
            packageVersion = desktopVersion
            description = "NoteLS for Windows"
            vendor = "NoteLS"
            modules("java.desktop", "java.logging", "java.sql", "jdk.crypto.ec", "jdk.localedata", "jdk.unsupported")
            windows {
                menuGroup = "NoteLS"
                iconFile.set(project.file("src/main/resources/notels.ico"))
                shortcut = true
                upgradeUuid = "d1f4466a-678f-46a1-b67e-96a1a5d48e8f"
            }
        }
    }
}

tasks.test {
    exclude("**/AndroidPeerTest.class")
}

tasks.register<Test>("androidPeerTest") {
    val testSuite = sourceSets.named("test")
    testClassesDirs = testSuite.get().output.classesDirs
    classpath = testSuite.get().runtimeClasspath
    include("**/AndroidPeerTest.class")
    outputs.upToDateWhen { false }
}
