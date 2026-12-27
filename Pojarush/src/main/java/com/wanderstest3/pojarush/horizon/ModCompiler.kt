package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.system.Os
import android.system.OsConstants
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.Paths
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/**
 * Compiles a mod's Rust source to WebAssembly on the phone: the official Rust compiler of the
 * engine's version and Horizon's mod tool, in a small Alpine Linux that `proot` runs without root.
 * The same steps as tools/mods/compile_mods.py. The mod API comes in the APK (`mod-sdk.zip`,
 * tools/mods/sdk-files.txt), so it is always the one of the engine in it.
 */
object ModCompiler {
    enum class Step { DOWNLOAD, UNPACK, SOURCE, PACKAGES, BUILD }

    fun interface Report {
        fun update(step: Step, detail: String)
    }

    enum class Refusal { NO_SOURCE, MIXIN, BUILD_SCRIPT, DEPENDENCY, SPACE }

    class Refused(val why: Refusal, val note: String = "") : IOException("$why $note".trim())

    private class Part(val path: String, val sha256: String, val size: Long)

    private class Arch(val triple: String, val alpine: String, val alpineSha256: String, val alpineSize: Long, val parts: List<Part>)

    private const val RUST = "https://static.rust-lang.org/dist/2026-10-15/"
    private const val ALPINE = "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/"
    private const val SDK = "mod-sdk.zip"

    private val SHARED = listOf(
        Part("rust-std-1.99.1-wasm32-unknown-unknown.tar.xz", "5f628f857dd00a8aa3fcac2e275665d2782066a5795274ed124c5b560f46423c", 23_180_912),
        Part("rust-src-1.99.1.tar.xz", "e485a88c45db546b73571df7bebfcb4454ba4fb552c492e25fc5b00eeb5bf22d", 5_863_216),
    )

    private val AARCH64 = Arch(
        "aarch64-unknown-linux-musl", "aarch64", "ec3045bc27d4fdb0a6f4405f7f8a71058477832225c03f853f062e949d442964", 4_048_131,
        listOf(
            Part("rustc-1.99.1-aarch64-unknown-linux-musl.tar.xz", "4c80eab52764172618197bd23000c739fdf561ae9415caa2a5ef62ab5c785175", 116_397_484),
            Part("cargo-1.99.1-aarch64-unknown-linux-musl.tar.xz", "50f323ec9e1e60c41d42ef4dd988cc87d0a79f7b4ea10fd364df177212b89106", 11_738_916),
            Part("rust-std-1.99.1-aarch64-unknown-linux-musl.tar.xz", "2f3eb0d0610e2b7f6b2121d106e2490ac648decfa0c09b30873bdfc60de6c1ab", 31_162_764),
        ),
    )

    private val X86_64 = Arch(
        "x86_64-unknown-linux-musl", "x86_64", "b1382140c8e6c1b83d2aa7a1e2f1ea96d049110e9e75f79ea64af63ec0fa5a53", 3_722_961,
        listOf(
            Part("rustc-1.99.1-x86_64-unknown-linux-musl.tar.xz", "034e2cfea9551483c8cedbf89e52d045b89dcf860ab73aae618c89b1a87b0f18", 108_931_484),
            Part("cargo-1.99.1-x86_64-unknown-linux-musl.tar.xz", "f70f6f9b251a2d9cbb0f5792c612fde478e06cfa76abb639aceaada2c6453b1f", 12_334_640),
            Part("rust-std-1.99.1-x86_64-unknown-linux-musl.tar.xz", "1dd241eaeb19ff3b5180461c77bdee93d6cafc669eda9de834e7c06b0ec3ca95", 41_325_128),
        ),
    )

    /** What the first compile downloads, in MB, and takes of the storage, in GB. */
    const val DOWNLOAD_MB = 210
    const val SPACE_GB = 3

    private val arch: Arch get() = if (Paths.nativeDir.name.startsWith("x86")) X86_64 else AARCH64
    private val proot: File get() = File(Paths.nativeDir, "libproot.so")
    private val loader: File get() = File(Paths.nativeDir, "libprootloader.so")
    private val tool: File get() = File(Paths.nativeDir, "libcargohorizonmod.so")

    /** What cargo says of a compiler that Android ended, and of a connection that failed. */
    private val ENDED = Regex("signal: 9|SIGKILL|signal: 7|SIGBUS|memory allocation of \\d+ bytes failed")
    private val OFFLINE = listOf("failed to download", "Couldn't resolve host", "Could not resolve host", "Timeout was reached", "network failure", "download of config.json failed")

    /** WebAssembly mods, and so this, exist on 64-bit phones only. */
    val supported: Boolean by lazy {
        Build.SUPPORTED_64_BIT_ABIS.isNotEmpty() && android.os.Process.is64Bit() && proot.isFile && loader.isFile && tool.isFile
    }

    private val home: File get() = File(Paths.privateRoot, "compiler")
    private val rootfs: File get() = File(home, "rootfs")
    private val downloads: File get() = File(home, "download")
    private val ready: File get() = File(home, ".ready")
    private const val STAMP = "rust-1.99.1 alpine-3.25.1"
    private val work: File get() = File(rootfs, "sdk/target/mods/mod")
    val log: File get() = File(home, "last-build.log")

    /** Earlier versions wrote the commit of the SDK they downloaded after the first word. */
    val installed: Boolean get() = ready.isFile && ready.readText().let { it == STAMP || it.startsWith("rust-1.99.1 ") }

    @Volatile private var running: Process? = null
    @Volatile private var cancelled = false

    /** What stopped a compile before the mod's own build, for the log that players send. */
    fun note(error: Throwable) {
        runCatching {
            home.mkdirs()
            log.appendText("\n== ${error.javaClass.simpleName}: ${error.message}\n")
        }
    }

    fun cancel() {
        cancelled = true
        running?.destroyForcibly()
    }

    fun remove() {
        ready.delete()
        deleteTree(home)
    }

    /** A file to put a package in before [compile]. */
    fun packageFile(): File = File(downloads.apply { mkdirs() }, "package.hmod")

    @Synchronized
    fun compile(context: Context, source: File, report: Report): PackEntry {
        cancelled = false
        val info = ModPackage.read(source) ?: throw IOException("horizon-mod.toml is missing or broken")
        prepare(context, report)
        need(1L shl 30)
        val folder = work
        folder.mkdirs()
        folder.listFiles().orEmpty().filter { it.name != "target" }.forEach(::deleteTree)
        unpack(source, folder)
        check(folder)
        val manifest = File(folder, "horizon-mod.toml")
        manifest.writeText(stripBuild(manifest.readText()))
        val cargo = File(folder, "Cargo.toml")
        var text = cargo.readText().replace(".horizon/sdk/api/", "../../../")
        if (!Regex("(?m)^\\s*\\[workspace").containsMatchIn(text)) text += "\n[workspace]\n"
        cargo.writeText(text)
        val result = File(folder, "target/horizon-mod/${info.id}.hmod")
        result.delete()
        resolver(context)
        log.bufferedWriter().use { out ->
            var jobs = jobs(context)
            var tries = 0
            while (true) {
                report.update(Step.BUILD, "")
                out.appendLine("== ${info.id} ${info.version}, $jobs jobs, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${freeMemory(context)}")
                val tail = ArrayDeque<String>()
                val errors = ArrayList<String>()
                var ended = false
                var offline = false
                val code = run(context, "/sdk/target/mods/mod", listOf("/usr/local/bin/cargo-horizon-mod", "horizon-mod", "build", "--wasm"), jobs = jobs) { line ->
                    out.appendLine(line)
                    tail.addLast(line)
                    if (tail.size > 6) tail.removeFirst()
                    val trimmed = line.trim()
                    if (ENDED.containsMatchIn(trimmed)) ended = true
                    if (OFFLINE.any { it in trimmed }) offline = true
                    if (trimmed.startsWith("error") && "could not compile" !in trimmed && errors.size < 4) errors += trimmed
                    if (trimmed.startsWith("Compiling ") || trimmed.startsWith("Downloaded ")) report.update(Step.BUILD, trimmed.substringAfter(' ').substringBefore(" ("))
                }
                if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
                if (code == 0 && result.isFile) break
                out.appendLine("== exit $code, ${freeMemory(context)}")
                out.flush()
                // Android ended a compiler for its memory (it goes on from there, one at a time), or
                // the connection dropped.
                if ((ended || code == 137) && tries < 2 || offline && tries < 3) {
                    tries++
                    if (ended || code == 137) jobs = 1 else Thread.sleep(3_000L * tries)
                    continue
                }
                throw IOException((errors.ifEmpty { tail.toList() }).joinToString("\n").take(900).ifEmpty { "exit $code" })
            }
        }
        HorizonManager.ensureFolders()
        val name = "${info.id}-${info.version}.hmod".replace(Regex("[^A-Za-z0-9._-]"), "_")
        val entry = GameFiles.install(PackKind.MOD, name, RustVersion.newest) { out -> result.inputStream().use { it.copyTo(out) } }
        result.delete()
        replaceCopies(info.id, entry.file)
        GameFiles.setEnabled(PackKind.MOD, entry.copy(id = info.id), true, RustVersion.newest)
        return entry
    }

    /** One copy of a mod in the game's folder: earlier builds go, and its source is kept beside it. */
    private fun replaceCopies(id: String, built: File) {
        for (old in GameFiles.list(PackKind.MOD, RustVersion.newest)) {
            if (old.id != id || old.file == built || !old.file.isFile) continue
            if (old.info?.kind != ModKind.NATIVE) {
                old.file.delete()
                continue
            }
            val sources = File(built.parentFile?.parentFile, "mod-sources").apply { mkdirs() }
            old.file.renameTo(File(sources, old.file.name))
        }
    }

    private fun freeMemory(context: Context): String {
        val memory = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
        return "${memory.availMem shr 20} of ${memory.totalMem shr 20} MB free"
    }

    /** A step of [prepare] that ended: what stopped halfway goes on from the last one. */
    private fun mark(name: String): File = File(home, ".done-$name")

    private fun prepare(context: Context, report: Report) {
        if (installed) {
            source(context, report)
            return
        }
        ready.delete()
        val begun = File(home, ".stamp")
        if (!begun.isFile || begun.readText() != STAMP) {
            home.listFiles().orEmpty().filter { it.name.startsWith(".done-") }.forEach { it.delete() }
            deleteTree(rootfs)
        }
        need(SPACE_GB.toLong() shl 30)
        rootfs.mkdirs()
        downloads.mkdirs()
        begun.writeText(STAMP)
        val a = arch
        val alpine = "alpine-minirootfs-3.25.1-${a.alpine}.tar.gz"
        val parts = listOf(Part(alpine, a.alpineSha256, a.alpineSize)) + a.parts + SHARED
        val total = parts.sumOf { it.size }
        var done = 0L
        for (part in parts) {
            val unpacked = mark(part.path)
            if (unpacked.isFile) {
                done += part.size
                continue
            }
            val base = if (part.path == alpine) "$ALPINE${a.alpine}/" else RUST
            val file = fetch(base + part.path, part) { have ->
                report.update(Step.DOWNLOAD, "${(done + have) / 1_048_576} / ${total / 1_048_576} MB")
            }
            done += part.size
            report.update(Step.UNPACK, part.path.substringBefore(".tar"))
            if (part.path == alpine) {
                GZIPInputStream(BufferedInputStream(file.inputStream())).use { untar(it, rootfs) { name -> name } }
            } else {
                // <package>/<component>/<files>: the files go under /opt/rust.
                XZCompressorInputStream(BufferedInputStream(file.inputStream())).use { input ->
                    untar(input, File(rootfs, "opt/rust").apply { mkdirs() }) { name ->
                        name.split('/', limit = 3).getOrNull(2)?.takeIf { it != "manifest.in" }
                    }
                }
            }
            unpacked.writeText("")
            file.delete()
        }
        source(context, report)
        File(rootfs, "tmp").mkdirs()
        File(rootfs, "usr/local/bin").mkdirs()
        File(rootfs, "usr/local/bin/cargo-horizon-mod").writeText("")
        wrapper(a.triple)
        resolver(context)
        report.update(Step.PACKAGES, "")
        val lines = ArrayDeque<String>()
        val add = listOf("/sbin/apk", "add", "--no-cache", "musl-dev", "libgcc")
        val keep: (String) -> Unit = { lines.addLast(it); if (lines.size > 6) lines.removeFirst() }
        // Without /proc apk writes with plain files and renames: Android refuses the link it uses otherwise.
        var code = run(context, "/", add, false, line = keep)
        // Some phones' kernels refuse proot's system call filter: it then traps every call.
        if (code != 0 && !cancelled && !noSeccomp(context)) {
            noSeccomp(context, true)
            code = run(context, "/", add, false, line = keep)
        }
        if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
        if (code != 0) throw IOException("apk: " + lines.joinToString("\n").take(600))
        val gcc = File(rootfs, "usr/lib/libgcc_s.so")
        if (!exists(gcc)) Os.symlink("libgcc_s.so.1", gcc.path)
        ready.writeText(STAMP)
    }

    /** The mod API of the engine in this APK. An update of the launcher brings another one, and the compiler stays. */
    private fun source(context: Context, report: Report) {
        val sdk = File(rootfs, "sdk")
        val stamp = File(home, ".sdk")
        val hash = context.assets.open(SDK).use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        if (stamp.isFile && stamp.readText() == hash) return
        report.update(Step.SOURCE, "")
        stamp.delete()
        sdk.listFiles().orEmpty().filter { it.name != "target" }.forEach(::deleteTree)
        sdk.mkdirs()
        java.util.zip.ZipInputStream(BufferedInputStream(context.assets.open(SDK))).use { zip ->
            while (true) {
                if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val target = inside(sdk, entry.name)
                target.parentFile?.mkdirs()
                target.outputStream().use { zip.copyTo(it) }
            }
        }
        if (!File(sdk, "crates/horizon-mod-api/Cargo.toml").isFile) throw IOException("The mod SDK is incomplete")
        stamp.writeText(hash)
    }

    /** A connection that drops goes on from where it stopped, now or at the next compile. */
    private fun fetch(url: String, part: Part, progress: (Long) -> Unit): File {
        val target = File(downloads, part.path)
        var last: Exception? = null
        repeat(8) { attempt ->
            if (attempt > 0) Thread.sleep((1_500L * attempt * attempt).coerceAtMost(20_000L))
            if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
            try {
                if (target.length() > part.size) target.delete()
                var have = target.length()
                if (have < part.size) {
                    val request = okhttp3.Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                    Http.downloads.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            if (response.code == 416) target.delete()
                            throw IOException("HTTP ${response.code}")
                        }
                        val append = have > 0 && response.code == 206
                        if (!append) have = 0
                        var shown = -1L
                        java.io.FileOutputStream(target, append).use { out ->
                            val buffer = ByteArray(1 shl 16)
                            val input = response.body.byteStream()
                            while (true) {
                                if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                have += n
                                if (have > part.size) throw IOException("too much data")
                                if (have shr 20 != shown) {
                                    shown = have shr 20
                                    progress(have)
                                }
                            }
                        }
                    }
                    if (have < part.size) throw IOException("the download stopped at ${have shr 20} MB")
                }
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                target.inputStream().use { input ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                    }
                }
                val got = digest.digest().joinToString("") { "%02x".format(it) }
                if (got != part.sha256) {
                    target.delete()
                    throw IOException("wrong SHA-256")
                }
                return target
            } catch (e: IOException) {
                last = e
            }
        }
        throw IOException("${part.path}: ${last?.message}", last)
    }

    /**
     * Unpacks a tar under [dest], each entry at the path [map] gives (or not at all). Nothing is
     * written through a link, so a link can't send a later entry outside.
     */
    private fun untar(input: InputStream, dest: File, map: (String) -> String?) {
        val tar = TarArchiveInputStream(input)
        while (true) {
            if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
            val entry = tar.nextEntry ?: break
            val path = map(entry.name.removePrefix("./"))?.trimEnd('/')
            if (path.isNullOrEmpty() || path == ".") continue
            val target = inside(dest, path)
            when {
                entry.isDirectory -> target.mkdirs()
                entry.isSymbolicLink -> {
                    target.parentFile?.mkdirs()
                    target.delete()
                    Os.symlink(entry.linkName, target.path)
                }
                entry.isLink -> {
                    val from = map(entry.linkName.removePrefix("./")) ?: continue
                    target.parentFile?.mkdirs()
                    inside(dest, from).copyTo(target, overwrite = true)
                    Os.chmod(target.path, entry.mode and 0x1ED or 0x180)
                }
                entry.isFile -> {
                    target.parentFile?.mkdirs()
                    target.delete()
                    target.outputStream().use { tar.copyTo(it, 1 shl 16) }
                    Os.chmod(target.path, entry.mode and 0x1ED or 0x180)
                }
            }
        }
    }

    private fun inside(dest: File, path: String): File {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (path.startsWith("/") || parts.any { it == ".." }) throw IOException("Unsafe entry $path")
        var at = dest
        for ((i, part) in parts.withIndex()) {
            at = File(at, part)
            if (i < parts.lastIndex && isLink(at)) throw IOException("Unsafe entry $path")
        }
        return at
    }

    private fun isLink(file: File): Boolean = runCatching { OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) }.getOrDefault(false)

    private fun exists(file: File): Boolean = runCatching { Os.lstat(file.path) }.isSuccess

    /** Deletes a folder without following the links in it. */
    private fun deleteTree(file: File) {
        if (!isLink(file) && file.isDirectory) file.listFiles()?.forEach(::deleteTree)
        file.delete()
    }

    private fun need(bytes: Long) {
        home.mkdirs()
        val free = android.os.StatFs(home.path).availableBytes
        if (free < bytes) throw Refused(Refusal.SPACE, "${(bytes shr 20)} MB")
    }

    /** rustc links with its own lld: the phone has no C toolchain. */
    private fun wrapper(triple: String) {
        val file = File(rootfs, "opt/wrap/rustc")
        file.parentFile?.mkdirs()
        file.writeText(
            """
            |#!/bin/sh
            |real=/opt/rust/bin/rustc
            |link="-Clinker-flavor=ld.lld -Clinker=/opt/rust/lib/rustlib/$triple/bin/rust-lld -Clink-self-contained=yes"
            |case " $* " in
            |  *" --target "* | *" --target="*) exec ${'$'}real "$@" ;;
            |  *" --crate-type proc-macro "*) exec ${'$'}real "$@" ${'$'}link -Ctarget-feature=-crt-static -Lnative=/usr/lib ;;
            |  *" --crate-name "*) exec ${'$'}real "$@" ${'$'}link ;;
            |  *) exec ${'$'}real "$@" ;;
            |esac
            |
            """.trimMargin()
        )
        Os.chmod(file.path, 0x1ED)
    }

    private fun resolver(context: Context) {
        val network = context.getSystemService(ConnectivityManager::class.java)
        val phone = runCatching { network.getLinkProperties(network.activeNetwork)?.dnsServers }.getOrNull().orEmpty()
            .mapNotNull { it.hostAddress }.filter { '%' !in it }
        val file = File(rootfs, "etc/resolv.conf")
        file.parentFile?.mkdirs()
        file.delete()
        file.writeText((phone + "1.1.1.1" + "8.8.8.8").distinct().take(3).joinToString("") { "nameserver $it\n" })
    }

    private fun noSeccomp(context: Context): Boolean =
        context.getSharedPreferences("mod_compiler", Context.MODE_PRIVATE).getBoolean("no_seccomp", false)

    private fun noSeccomp(context: Context, value: Boolean) {
        context.getSharedPreferences("mod_compiler", Context.MODE_PRIVATE).edit().putBoolean("no_seccomp", value).apply()
    }

    /** Each job can take near 1 GB of memory, and Android ends what takes too much. */
    private fun jobs(context: Context): Int {
        val memory = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
        val cores = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        return (memory.totalMem / 2_500_000_000L).toInt().coerceIn(1, cores)
    }

    private fun run(context: Context, folder: String, command: List<String>, proc: Boolean = true, jobs: Int = 1, line: (String) -> Unit): Int {
        val tmp = File(home, "tmp").apply { mkdirs() }
        val builder = ProcessBuilder(
            listOf(proot.path, "--kill-on-exit", "-0", "-r", rootfs.path) +
                (if (proc) listOf("-b", "/proc") else emptyList()) +
                listOf("-b", "/dev", "-b", "/sys", "-b", "${tool.path}:/usr/local/bin/cargo-horizon-mod", "-w", folder) +
                command
        ).redirectErrorStream(true)
        builder.environment().apply {
            clear()
            put("PROOT_LOADER", loader.path)
            put("PROOT_TMP_DIR", tmp.path)
            if (noSeccomp(context)) put("PROOT_NO_SECCOMP", "1")
            put("PATH", "/opt/wrap:/opt/rust/bin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            put("HOME", "/root")
            put("USER", "root")
            put("TMPDIR", "/tmp")
            put("HORIZON_RUSTC", "/opt/wrap/rustc")
            put("CARGO_HOME", "/root/.cargo")
            put("CARGO_TERM_COLOR", "never")
            put("CARGO_HTTP_CAINFO", "/etc/ssl/certs/ca-certificates.crt")
            put("SSL_CERT_FILE", "/etc/ssl/certs/ca-certificates.crt")
            put("CARGO_BUILD_JOBS", jobs.toString())
            put("CARGO_NET_RETRY", "10")
            put("CARGO_HTTP_TIMEOUT", "60")
        }
        val process = builder.start()
        running = process
        try {
            if (cancelled) process.destroyForcibly()
            process.outputStream.close()
            process.inputStream.bufferedReader().forEachLine(line)
            return process.waitFor()
        } catch (e: IOException) {
            if (cancelled) throw kotlin.coroutines.cancellation.CancellationException()
            throw e
        } finally {
            process.destroyForcibly()
            running = null
        }
    }

    private fun unpack(source: File, folder: File) {
        ZipFile(source).use { zip ->
            var total = 0L
            for (e in zip.entries()) {
                total += e.size.coerceAtLeast(0)
                if (total > 512L shl 20) throw IOException("Unpacks to more than 512 MB")
                if (e.name.isEmpty()) continue
                val dest = inside(folder, e.name.trimEnd('/'))
                if (dest == folder) continue
                if (e.isDirectory) dest.mkdirs() else {
                    dest.parentFile?.mkdirs()
                    zip.getInputStream(e).use { input -> dest.outputStream().use { input.copyTo(it) } }
                }
            }
        }
    }

    /** What can't become a WebAssembly mod, or would run its own code while it compiles. */
    internal fun check(folder: File) {
        val manifest = File(folder, "horizon-mod.toml").takeIf { it.isFile }?.let { Toml.parse(it.readText()) }
            ?: throw IOException("horizon-mod.toml is missing")
        if (!File(folder, "src").isDirectory || !File(folder, "Cargo.toml").isFile) throw Refused(Refusal.NO_SOURCE)
        val native = Toml.table(manifest["native"])
        val rows = native.filterValues { it is List<*> && it.isNotEmpty() }.keys
        val internals = manifest["internals"]?.let { it != false && it != "" && !(it is List<*> && it.isEmpty()) } == true
        if (rows.isNotEmpty() || internals) throw Refused(Refusal.MIXIN, rows.joinToString(", ").ifEmpty { "internals" })
        // Settings of Cargo and of rustc in the package could run any program.
        deleteTree(File(folder, ".cargo"))
        deleteTree(File(folder, "rust-toolchain"))
        deleteTree(File(folder, "rust-toolchain.toml"))
        val root = folder.canonicalFile
        folder.walkTopDown().onEnter { it.name != "target" && it.name != ".horizon" }.forEach { file ->
            if (file.name == ".cargo" && file != folder) throw Refused(Refusal.BUILD_SCRIPT, ".cargo")
            if (file.name == "build.rs") throw Refused(Refusal.BUILD_SCRIPT, "build.rs")
            if (file.name != "Cargo.toml") return@forEach
            val cargo = Toml.parse(file.readText())
            val pack = Toml.table(cargo["package"])
            if (pack["build"] != null && pack["build"] != false) throw Refused(Refusal.BUILD_SCRIPT, "build")
            val lib = Toml.table(cargo["lib"])
            if (lib["proc-macro"] == true || lib["proc_macro"] == true) throw Refused(Refusal.BUILD_SCRIPT, "proc-macro")
            val tables = mutableListOf(Toml.table(cargo["dependencies"]), Toml.table(cargo["build-dependencies"]))
            Toml.table(cargo["target"]).values.forEach { tables += Toml.table(Toml.table(it)["dependencies"]) }
            tables += Toml.table(Toml.table(cargo["workspace"])["dependencies"])
            if (cargo["patch"] != null || cargo["replace"] != null) throw Refused(Refusal.DEPENDENCY, "patch")
            for ((name, spec) in tables.flatMap { it.entries }) {
                val table = Toml.table(spec)
                if ("git" in table || "registry" in table || "registry-index" in table) throw Refused(Refusal.DEPENDENCY, name)
                val path = (table["path"] as? String)?.replace('\\', '/') ?: continue
                if (path.startsWith(".horizon/sdk/api/crates/") && ".." !in path) continue
                val at = File(file.parentFile, path).canonicalFile
                if (at != root && !at.path.startsWith(root.path + File.separator)) throw Refused(Refusal.DEPENDENCY, name)
            }
        }
    }

    /** The manifest without `[native]` and its rows, and without the `[wasm]` table of an earlier build. */
    internal fun stripBuild(manifest: String): String {
        val table = Regex("\\[\\[?\\s*(native|wasm)\\s*[.\\]]")
        var skip = false
        return manifest.split('\n').filter { line ->
            val text = line.trim()
            if (text.startsWith("[")) skip = table.matchesAt(text, 0)
            !skip
        }.joinToString("\n")
    }
}
