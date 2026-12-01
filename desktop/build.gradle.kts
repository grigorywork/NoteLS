import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.compose") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

val androidSources = layout.projectDirectory.dir("../app/src/main/java")
val sharedPackage = "com/notessync/app"
val templateStore = androidSources.file("$sharedPackage/data/board/BoardTemplateStore.kt")
val diaryPrivacy = androidSources.file("$sharedPackage/notes/diary/DiaryPrivacy.kt")
val taskDeadline = androidSources.file("$sharedPackage/ui/tasks/TaskDeadline.kt")
val sharedSources = tasks.register<Sync>("prepareSharedSources") {
    from(androidSources) {
        include(
            "$sharedPackage/notes/board/*.kt",
            "$sharedPackage/notes/drawing/NoteDrawing.kt",
            "$sharedPackage/notes/subtasks/Subtasks.kt",
            "$sharedPackage/tasks/running/RunningTaskEntry.kt",
            "$sharedPackage/ui/calendar/CalendarMath.kt",
            "$sharedPackage/ui/tasks/TaskTimer.kt",
            "$sharedPackage/security/PasswordProtector.kt",
            "$sharedPackage/data/json/JsonDepth.kt",
            "$sharedPackage/sync/protocol/*.kt",
            "$sharedPackage/sync/crypto/*.kt",
            "$sharedPackage/sync/core/*.kt",
            "$sharedPackage/sync/qr/SyncQr.kt",
            "$sharedPackage/i18n/UiStrings.kt",
            "$sharedPackage/i18n/UiCatalog.kt",
            "$sharedPackage/i18n/English*.kt"
        )
    }
    inputs.files(templateStore, diaryPrivacy, taskDeadline)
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
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
    runtimeOnly("org.slf4j:slf4j-nop:1.7.36")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        mainClass = "com.notessync.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "NoteLS"
            packageVersion = "1.10.75"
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
