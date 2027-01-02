import java.util.Properties
import java.util.TreeSet
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
}

val phone = rootProject.file("Pojarush/src/main")

/** The phone's resources as Kotlin sees them there: `R.string.play` and the like, and their names by number. */
abstract class GenerateR : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: DirectoryProperty

    /** The PC's own words. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val own: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = resources.get().asFile
        val found = sortedMapOf<String, TreeSet<String>>()
        fun add(kind: String, name: String) = found.getOrPut(kind) { TreeSet() }.add(name)
        for (kind in listOf("drawable", "font")) root.listFiles { f -> f.isDirectory && f.name.substringBefore('-') == kind }.orEmpty().forEach { folder ->
            folder.listFiles().orEmpty().forEach { add(kind, it.name.substringBefore('.')) }
        }
        Regex("<(string|plurals|color) name=\"([^\"]+)\"").findAll(listOf(root, own.get().asFile).flatMap { it.resolve("values").listFiles().orEmpty().toList() }.joinToString("\n") { it.readText() }).forEach { add(it.groupValues[1], it.groupValues[2]) }
        var next = 1
        val code = StringBuilder("package com.wanderstest3.pojarush\n\n@Suppress(\"ClassName\", \"unused\")\nobject R {\n")
        val names = StringBuilder()
        for ((kind, all) in found) {
            code.append("    object $kind {\n")
            for (name in all) {
                code.append("        const val $name = $next\n")
                names.append("$next $kind/$name\n")
                next++
            }
            code.append("    }\n")
        }
        code.append("}\n")
        val out = output.get().asFile.apply { deleteRecursively() }
        out.resolve("kotlin/com/wanderstest3/pojarush/R.kt").apply { parentFile.mkdirs() }.writeText(code.toString())
        out.resolve("resources/res/names.txt").apply { parentFile.mkdirs() }.writeText(names.toString())
    }
}

/** What the launcher says of itself (on a phone, Gradle's own BuildConfig). */
abstract class GenerateBuildConfig : DefaultTask() {
    @get:Input
    abstract val values: MapProperty<String, String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val lines = values.get().toSortedMap().map { (name, value) -> "    const val $name = $value" }
        output.get().asFile.resolve("com/wanderstest3/pojarush/BuildConfig.kt").apply { parentFile.mkdirs() }
            .writeText("package com.wanderstest3.pojarush\n\nobject BuildConfig {\n${lines.joinToString("\n")}\n}\n")
    }
}

val generateR = tasks.register<GenerateR>("generateR") {
    resources = phone.resolve("res")
    own = layout.projectDirectory.dir("src/main/res")
    output = layout.buildDirectory.dir("generated/r")
}
val launcher = Properties().apply { rootProject.file("Pojarush/gradle.properties").inputStream().use(::load) }
val version502 = launcher.getProperty("pojarush_version_name")
val generateBuildConfig = tasks.register<GenerateBuildConfig>("generateBuildConfig") {
    values.put("VERSION_NAME", "\"$version502\"")
    values.put("VERSION_CODE", launcher.getProperty("pojarush_version_code"))
    values.put("ENGINE", "\"${rootProject.file("horizon/ENGINE").readText().trim().take(7)}\"")
    values.put("DEBUG", "false")
    output = layout.buildDirectory.dir("generated/config")
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    sourceSets.main {
        kotlin.srcDir(phone.resolve("java"))
        kotlin.srcDir(generateR.map { it.output.dir("kotlin").get() })
        resources.srcDir(generateR.map { it.output.dir("resources").get() })
        kotlin.srcDir(generateBuildConfig.map { it.output.get() })
        // What only a phone has: desktop/src has its own of some of these.
        kotlin.exclude(file("phone-only.txt").readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.map { "com/wanderstest3/pojarush/$it" })
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    implementation(compose.desktop.windows_x64)
    implementation(compose.desktop.linux_x64)
    implementation(compose.material3)
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.coroutines.get()}")
    implementation(libs.okhttp)
    implementation(libs.xz)
    implementation("org.json:json:20240303")
}

// The phone's build makes two of the things that come beside the program.
evaluationDependsOn(":Pojarush")

/** What comes beside the program: the phone's assets, pictures and words, and the games' programs (desktop/games, outside Git). */
val stageResources = tasks.register<Sync>("stageResources") {
    into(layout.buildDirectory.dir("app-resources"))
    from(phone.resolve("assets")) {
        into("common/assets")
        exclude("controls/**", "game-defaults/**", "java/index.json", "falcon/**")
    }
    listOf("stageLicenses", "buildAgent").forEach { name -> from(project(":Pojarush").tasks.named(name)) { into("common/assets") } }
    from(layout.projectDirectory.dir("licenses")) { into("common/assets/licenses") }
    from(phone.resolve("res")) {
        into("common/res")
        include("drawable*/**", "font/**", "values*/strings.xml")
    }
    from(layout.projectDirectory.dir("src/main/res")) { into("common/res") }
    from(layout.projectDirectory.dir("games")) { into("windows/games") }
}

compose.desktop.application {
    mainClass = "com.wanderstest3.pojarush.desktop.MainKt"
}

tasks.register("printClasspath") {
    val path = sourceSets.main.get().runtimeClasspath
    doLast { println(path.asPath) }
}
