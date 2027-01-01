import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun secret(env: String, file: String): String =
    System.getenv(env) ?: rootProject.file(file).takeIf { it.isFile }?.readText()?.trim() ?: ""

val discord = rootProject.file("discord/discord_partner_sdk.aar").takeIf { it.isFile && rootProject.file("discord/jniLibs").isDirectory }

android {
    if (discord != null) sourceSets["main"].jniLibs.directories.add(rootProject.file("discord/jniLibs").path)
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    namespace = "com.wanderstest3.pojarush"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.wanderstest3.pojarush"
        minSdk = 26
        targetSdk = 34
        versionCode = (project.property("pojarush_version_code") as String).toInt()
        versionName = project.property("pojarush_version_name") as String
        // The engine the compiled mods are for: their release is mods-<this> (.github/workflows/mods.yml).
        // Without Discord's library (discord/README.md) the launcher is built without its pages.
        buildConfigField("boolean", "DISCORD", "${discord != null}")
        buildConfigField("String", "ENGINE", "\"${rootProject.file("horizon/ENGINE").readText().trim().take(7)}\"")
    }

    signingConfigs {
        create("release") {
            val store = rootProject.file("pojarush.jks")
            if (store.isFile) {
                storeFile = store
                storePassword = secret("STORE_PASSWORD", ".store_password.txt")
                keyAlias = secret("KEY_ALIAS", ".key_alias.txt").ifEmpty { "pojarush" }
                keyPassword = secret("KEY_PASSWORD", ".key_password.txt")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            // Another one, such as x86_64 for an emulator: -Ppojarush_abis=x86_64
            include(*(project.findProperty("pojarush_abis") as String? ?: "arm64-v8a,armeabi-v7a").split(",").toTypedArray())
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += listOf("xz", "zip")
        // The launcher's own languages (Locales.kt): the libraries bring some eighty.
        localeFilters += listOf(
            "en", "ar", "de", "es", "fr", "in", "it", "ja", "ko", "pl", "pt", "pt-rBR", "ru", "th", "tr", "uk", "vi", "zh-rCN", "zh-rTW",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

/** The licenses of everything in the APK, and of what the Java area downloads, which the launcher shows. */
abstract class StageLicenses : DefaultTask() {
    @get:InputFiles
    abstract val texts: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun stage() {
        val folder = output.get().asFile.resolve("licenses")
        folder.deleteRecursively()
        val named = mapOf("horizon/LICENSE" to "Horizon (LGPL-3.0-or-later).txt", "falcon/LICENSE" to "Falcon (GPL-3.0).txt", "falcon/NOTICE" to "Falcon notice.txt", "terracotta/LICENSE" to "Terracotta (AGPL-3.0).txt")
        texts.files.forEach { it.copyTo(folder.resolve(named["${it.parentFile.name}/${it.name}"] ?: it.name)) }
    }
}

val stageLicenses = tasks.register<StageLicenses>("stageLicenses") {
    val engine = rootProject.file("horizon")
    texts.from(engine.resolve("LICENSE"), engine.resolve("THIRD_PARTY_NOTICES.md"), engine.resolve("LICENSES/MIT.txt"), engine.resolve("LICENSES/GPL-3.0.txt"))
    texts.from(fileTree("licenses"))
    texts.from(rootProject.fileTree("tools/mods/licenses"))
    texts.from(rootProject.fileTree("java-engine/licenses"))
    texts.from(rootProject.files("falcon/LICENSE", "falcon/NOTICE", "terracotta/LICENSE"))
}

/** What a mod compiled on the phone is built against (tools/mods/sdk-files.txt): the mod API of this very engine. */
abstract class PackModSdk : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val patterns: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val files: ConfigurableFileCollection

    @get:Internal
    abstract val engine: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun pack() {
        val root = engine.get().asFile
        val sorted = files.files.filter { it.isFile }.associateBy { it.relativeTo(root).invariantSeparatorsPath }.toSortedMap()
        check("crates/horizon-mod-api/Cargo.toml" in sorted) { "horizon/ is incomplete: the mod SDK can't be packed" }
        val target = output.get().asFile.resolve("mod-sdk.zip")
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.setLevel(9)
            for ((name, file) in sorted) {
                zip.putNextEntry(ZipEntry(name).apply { time = 315_532_800_000L })
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
}

val packModSdk = tasks.register<PackModSdk>("packModSdk") {
    val list = rootProject.file("tools/mods/sdk-files.txt")
    patterns.set(list)
    engine.set(rootProject.file("horizon"))
    files.from(rootProject.fileTree("horizon") {
        include(list.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") })
        exclude("target", "crates/*/target", "crates/*/tests", "crates/*/dispatch-tests")
    })
}

/** What Minecraft Java is started with to show the other players (java-agent/): a jar for the game's own Java, from version 8 on. */
abstract class BuildAgent : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        val classes = temporaryDir.resolve("classes").apply {
            deleteRecursively()
            mkdirs()
        }
        val compiler = checkNotNull(javax.tools.ToolProvider.getSystemJavaCompiler()) { "java-agent/ needs a JDK" }
        val arguments = listOf("-nowarn", "-Xlint:-options", "--release", "8", "-encoding", "UTF-8", "-d", classes.path) + sources.files.map { it.path }.sorted()
        check(compiler.run(null, null, null, *arguments.toTypedArray()) == 0) { "java-agent/ did not compile" }
        val target = output.get().asFile.resolve("java/agent.jar")
        target.parentFile.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name).apply { time = 315_532_800_000L })
                zip.write(bytes)
                zip.closeEntry()
            }
            put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nPremain-Class: com.wanderstest3.pojarush.agent.Agent\r\nCan-Redefine-Classes: true\r\n\r\n".toByteArray())
            classes.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { put(it.relativeTo(classes).invariantSeparatorsPath, it.readBytes()) }
        }
    }
}

val buildAgent = tasks.register<BuildAgent>("buildAgent") {
    sources.from(rootProject.fileTree("java-agent/src") { include("**/*.java") })
}

/** The program that runs Terracotta beside the game (terracotta/), for Android's own Java. */
abstract class BuildTerracotta : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val sdk: DirectoryProperty

    @get:Input
    abstract val tools: Property<String>

    @get:Input
    abstract val platform: Property<String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:javax.inject.Inject
    abstract val programs: ExecOperations

    @TaskAction
    fun build() {
        val classes = temporaryDir.resolve("classes").apply {
            deleteRecursively()
            mkdirs()
        }
        val android = sdk.get().asFile.resolve("platforms/${platform.get()}/android.jar")
        val compiler = checkNotNull(javax.tools.ToolProvider.getSystemJavaCompiler()) { "terracotta/ needs a JDK" }
        val arguments = listOf("-nowarn", "-Xlint:-options", "--release", "8", "-encoding", "UTF-8", "-classpath", android.path, "-d", classes.path) + sources.files.map { it.path }.sorted()
        check(compiler.run(null, null, null, *arguments.toTypedArray()) == 0) { "terracotta/ did not compile" }
        val folder = output.get().asFile.resolve("terracotta").apply {
            deleteRecursively()
            mkdirs()
        }
        programs.javaexec {
            classpath(sdk.get().asFile.resolve("build-tools/${tools.get()}/lib/d8.jar"))
            mainClass.set("com.android.tools.r8.D8")
            args("--release", "--min-api", "26", "--lib", android.path, "--output", folder.resolve("terracotta.jar").path)
            args(classes.walkTopDown().filter { it.extension == "class" }.map { it.path }.sorted().toList())
        }
    }
}

val buildTerracotta = tasks.register<BuildTerracotta>("buildTerracotta") {
    sources.from(rootProject.fileTree("terracotta/src") { include("**/*.java") })
    sdk.set(androidComponents.sdkComponents.sdkDirectory)
    tools.set(android.buildToolsVersion)
    platform.set("android-37.2")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(buildTerracotta, BuildTerracotta::output)
        variant.sources.assets?.addGeneratedSourceDirectory(stageLicenses, StageLicenses::output)
        variant.sources.assets?.addGeneratedSourceDirectory(packModSdk, PackModSdk::output)
        variant.sources.assets?.addGeneratedSourceDirectory(buildAgent, BuildAgent::output)
        val base = (project.property("pojarush_version_code") as String).toInt()
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI }?.identifier
            val offset = when (abi) {
                "arm64-v8a" -> 2
                "armeabi-v7a" -> 1
                else -> 0
            }
            output.versionCode.set(base * 10 + offset)
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.games.activity)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.xz)
    if (discord != null) {
        implementation(files(discord))
        implementation("androidx.browser:browser:1.8.0")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// The preparation bundle (research-lock.json, the exporters' sources and their precompiled classes) lives in
// src/main/assets/horizon, outside Git. An APK without all of it cannot prepare the game ("VanillaHeightmapOracle.java:
// No such file or directory"), so the build stops instead of shipping one.
val verifyPrepareBundle = tasks.register("verifyPrepareBundle") {
    val root = file("src/main/assets/horizon")
    inputs.dir(root).optional()
    doLast {
        fun fail(why: String): Nothing = throw GradleException(
            "Preparation bundle incomplete: $why.\nPut the full bundle in ${root.path} " +
                "(research-lock.json, crates/horizon-prepare/src/exporters.rs, mods/horizon/src/test/java/dev/horizonlab/parity/*.java " +
                "and exporters/ with manifest.json and its classes), for example from the last release APK's assets/horizon."
        )
        val parity = File(root, "mods/horizon/src/test/java/dev/horizonlab/parity")
        val compiler = File(root, "crates/horizon-prepare/src/exporters.rs")
        val lock = File(root, "research-lock.json")
        val manifestFile = File(root, "exporters/manifest.json")
        for (f in listOf(compiler, lock, manifestFile)) if (!f.isFile) fail("${f.relativeTo(root)} is missing")
        val sources = parity.walkTopDown().filter { it.isFile && it.extension == "java" }.toList()
        if (sources.isEmpty()) fail("no exporter sources in ${parity.relativeTo(root)}")
        @Suppress("UNCHECKED_CAST")
        val manifest = groovy.json.JsonSlurper().parse(manifestFile) as Map<String, Any?>
        val classes = manifest["classes"] as? Map<String, String> ?: fail("exporters/manifest.json lists no classes")
        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        for ((name, hash) in classes) {
            val cls = File(root, "exporters/$name")
            if (!cls.isFile) fail("exporters/$name is missing")
            if (sha256(cls.readBytes()) != hash) fail("exporters/$name does not match the manifest")
        }
        // horizon-prepare's key (crates/horizon-prepare/src/exporters.rs): the classes are used only when it matches.
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("exporters-v1 --release -proc:none -encoding UTF-8".toByteArray())
        digest.update(compiler.readText().replace("\r", "").toByteArray())
        for (f in sources.sortedBy { it.relativeTo(root).invariantSeparatorsPath } + lock) {
            val data = f.readBytes().filter { it != '\r'.code.toByte() }.toByteArray()
            digest.update("${f.relativeTo(root).invariantSeparatorsPath}\u0000${data.size}\u0000".toByteArray())
            digest.update(data)
        }
        val key = digest.digest().joinToString("") { "%02x".format(it) }
        if (manifest["key"] != key) fail("the exporters' classes were built from other sources (key $key)")
    }
}
tasks.named("preBuild") { dependsOn(verifyPrepareBundle) }
