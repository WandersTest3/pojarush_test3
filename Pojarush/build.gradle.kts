import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun secret(env: String, file: String): String =
    System.getenv(env) ?: rootProject.file(file).takeIf { it.isFile }?.readText()?.trim() ?: ""

android {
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
        buildConfigField("String", "ENGINE", "\"${rootProject.file("horizon/ENGINE").readText().trim().take(7)}\"")
        // The engine's source the phone's mod compiler builds against (ModCompiler.kt).
        buildConfigField("String", "SDK_COMMIT", "\"${project.property("pojarush_sdk_commit")}\"")
        buildConfigField("String", "OAUTH_CLIENT_ID", "\"${secret("OAUTH_CLIENT_ID", ".oauth_client_id.txt")}\"")
        // Obtain approval and a project key from CurseForge before distributing API-enabled builds.
        val curseforgeKey = secret("CURSEFORGE_API_KEY", ".curseforge_api_key.txt")
            .replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "").replace("\r", "")
        buildConfigField("String", "CURSEFORGE_API_KEY", "\"$curseforgeKey\"")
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
        noCompress += listOf("xz")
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

// AGP 9 does not expose a supported output-name API here. Rename the finished artifacts so
// releases and CI use the launcher's Peak name without changing the application ID.
afterEvaluate {
    val releaseApks = layout.buildDirectory.dir("outputs/apk/release")
    tasks.matching { it.name == "assembleRelease" }.configureEach {
        doLast {
            releaseApks.get().asFile.listFiles()?.forEach { apk ->
                if (apk.isFile && apk.name.startsWith("Pojarush-")) {
                    val target = File(apk.parentFile, "Peak-" + apk.name.removePrefix("Pojarush-"))
                    if (target.isFile) target.delete()
                    apk.renameTo(target)
                }
            }
        }
    }
}

/** The licenses of the engine and of the code in it, which the Others page shows. */
abstract class StageLicenses : DefaultTask() {
    @get:InputFiles
    abstract val texts: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun stage() {
        val folder = output.get().asFile.resolve("licenses")
        folder.deleteRecursively()
        texts.files.forEach { it.copyTo(folder.resolve(if (it.name == "LICENSE") "Horizon (LGPL-3.0-or-later).txt" else it.name)) }
    }
}

val stageLicenses = tasks.register<StageLicenses>("stageLicenses") {
    val engine = rootProject.file("horizon")
    texts.from(engine.resolve("LICENSE"), engine.resolve("THIRD_PARTY_NOTICES.md"), engine.resolve("LICENSES/MIT.txt"))
    texts.from(rootProject.fileTree("tools/mods/licenses"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(stageLicenses, StageLicenses::output)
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
    implementation(libs.commons.compress)
    implementation(libs.xz)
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
