// @version 1.0.2
package com.perchanceshell.app.j2me

import android.graphics.Bitmap
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import javax.microedition.lcdui.Canvas
import javax.microedition.lcdui.Display
import javax.microedition.lcdui.Displayable
import javax.microedition.lcdui.Screen
import javax.microedition.midlet.MIDlet
import javax.microedition.shell.J2meRuntimeBridge

/**
 * Lõi chạy MIDlet dùng chung cho tiến trình cô lập (:j2me) và chế độ dự phòng nội bộ.
 * Hỗ trợ:
 *  - Tệp .jar chuẩn (tự chuyển DEX bằng dexlib kiểu J2ME-Loader)
 *  - Tệp .dex đã chuyển sẵn (kèm res.jar / .jar / thư mục tài nguyên + MANIFEST.MF cùng thư mục)
 *  - Thư mục game đã convert (chứa converted.dex + res.jar / .jar)
 */
class J2meEngine(
    private val filesDir: File,
    private val parentClassLoader: ClassLoader,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onFrame(bitmap: Bitmap)
        fun onLog(step: String, message: String, isError: Boolean, stack: String = "")
        fun onProgress(step: String, message: String, percent: Int) {}
        fun onState(
            state: String,
            step: String,
            name: String,
            midletClass: String,
            width: Int,
            height: Int,
            error: String = "",
            stack: String = ""
        )
    }

    data class ConvertOutput(
        val dexFile: File,
        val resJarFile: File,
        val classCount: Int,
        val midletName: String,
        val midletClass: String
    )

    private data class LaunchBundle(
        val label: String,
        val prebuiltDex: File?,
        val jarToConvert: File?,
        val resourceJar: File?,
        val resourceDir: File?,
        val classCount: Int
    )

    private val worker = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)

    @Volatile private var currentName: String = ""
    @Volatile private var currentClass: String = ""
    @Volatile private var currentWidth: Int = 240
    @Volatile private var currentHeight: Int = 320

    fun isRunning(): Boolean = running.get()

    fun startJarAsync(
        jarPath: String,
        rmsPath: String,
        reqWidth: Int,
        reqHeight: Int,
        companionJarPath: String = ""
    ) {
        worker.execute {
            var step = "read_jar"
            currentWidth = reqWidth
            currentHeight = reqHeight
            try {
                stopCurrentMidletInternal()

                // 1. Đọc JAR / DEX / thư mục game
                step = "read_jar"
                val inputFile = File(jarPath)
                callbacks.onProgress(step, "Đang kiểm tra ${inputFile.name}...", 4)
                if (!inputFile.exists()) {
                    throw IllegalStateException("Không tìm thấy tệp/thư mục: $jarPath")
                }

                val bundle = resolveLaunchBundle(inputFile, companionJarPath)
                callbacks.onLog(
                    step,
                    "Chuẩn bị nguồn chạy '${bundle.label}': " +
                        "dex=${bundle.prebuiltDex?.name ?: "convert_from_jar"}, " +
                        "resJar=${bundle.resourceJar?.name ?: "none"}, " +
                        "classes=${bundle.classCount}",
                    false
                )

                // 2. Đọc Manifest (từ resourceJar hoặc META-INF/MANIFEST.MF rời)
                step = "manifest"
                callbacks.onProgress(step, "Đang đọc MANIFEST.MF...", 10)
                val manifestProps = readManifestProps(bundle.resourceJar, bundle.resourceDir)
                    ?: throw IllegalStateException(
                        "Không tìm thấy META-INF/MANIFEST.MF trong JAR đi kèm hoặc thư mục ${bundle.resourceDir?.name ?: inputFile.name}"
                    )

                val (midletName, midletClass) = resolveMidletInfo(manifestProps)
                currentName = midletName.ifBlank { bundle.label }
                currentClass = midletClass
                if (currentClass.isBlank()) {
                    throw IllegalStateException(
                        "MANIFEST.MF thiếu MIDlet-1 hoặc Main-Class (MIDlet-1='${manifestProps["MIDlet-1"].orEmpty()}')"
                    )
                }
                callbacks.onLog(step, "Manifest OK: name='$currentName', class='$currentClass'", false)

                // 3. Chuẩn bị file DEX (dùng DEX sẵn hoặc chuyển bằng dexlib)
                step = "convert_dex"
                callbacks.onState("installing", step, currentName, currentClass, reqWidth, reqHeight)
                val dexFile: File = if (bundle.prebuiltDex != null) {
                    callbacks.onProgress(step, "Đang nạp DEX sẵn (${bundle.prebuiltDex.name})...", 68)
                    val importedDex = prepareReadableDexCache(bundle.prebuiltDex)
                    callbacks.onLog(
                        step,
                        "Dùng DEX có sẵn: ${bundle.prebuiltDex.name} (${bundle.prebuiltDex.length()} bytes)",
                        false
                    )
                    importedDex
                } else {
                    val srcJar = bundle.jarToConvert
                        ?: throw IllegalStateException("Không có file .jar chứa mã nguồn hoặc .dex để chạy")
                    callbacks.onProgress(step, "Chuẩn bị chuyển DEX (${bundle.classCount} class)...", 14)
                    ensureConvertedDex(srcJar, bundle.classCount, callbacks::onProgress, callbacks::onLog)
                }

                // 4. Nạp class
                step = "load_class"
                callbacks.onProgress(step, "Đang nạp lớp $currentClass...", 78)
                val optDir = File(filesDir, "j2me_opt").apply { mkdirs() }
                dexFile.setReadOnly()

                val rmsBase = currentName.ifBlank { inputFile.nameWithoutExtension }.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val rmsDir = if (rmsPath.isNotBlank()) {
                    File(rmsPath)
                } else {
                    File(filesDir, "j2me_rms/$rmsBase")
                }

                val frameCount = AtomicInteger(0)
                J2meRuntimeBridge.initSession(
                    bundle.resourceJar,
                    bundle.resourceDir,
                    rmsDir,
                    manifestProps,
                    reqWidth,
                    reqHeight,
                    { frame ->
                        frameCount.incrementAndGet()
                        callbacks.onFrame(frame)
                    },
                    { logMsg, err -> callbacks.onLog("runtime", logMsg, err) },
                    {
                        running.set(false)
                        callbacks.onLog("runtime", "MIDlet $currentName đã notifyDestroyed()", false)
                        callbacks.onState("stopped", "runtime", currentName, currentClass, reqWidth, reqHeight)
                    }
                )
                Display.clearDisplays()

                val loader = DexClassLoader(
                    dexFile.absolutePath,
                    optDir.absolutePath,
                    null,
                    parentClassLoader
                )
                val clazz = loader.loadClass(currentClass)
                val ctor = clazz.getDeclaredConstructor().apply { isAccessible = true }
                val instance = ctor.newInstance()
                val midlet = instance as? MIDlet
                    ?: throw IllegalStateException("$currentClass không kế thừa javax.microedition.midlet.MIDlet")
                callbacks.onLog(step, "Đã nạp lớp & khởi tạo $currentClass", false)

                // 5. Khởi động MIDlet trên luồng J2meGameLoop và chờ startApp() hoàn tất
                step = "start_midlet"
                callbacks.onProgress(step, "Đang khởi chạy $currentName...", 88)
                val startErrRef = AtomicReference<Throwable?>(null)
                val startLatch = CountDownLatch(1)
                J2meRuntimeBridge.postToGame {
                    try {
                        midlet.hostStartApp()
                    } catch (t: Throwable) {
                        startErrRef.set(t)
                    } finally {
                        startLatch.countDown()
                    }
                }
                if (!startLatch.await(12_000, TimeUnit.MILLISECONDS)) {
                    throw IllegalStateException("Timeout 12s khi chạy $currentClass.startApp()")
                }
                startErrRef.get()?.let { t -> throw t }
                callbacks.onLog(step, "MIDlet.startApp() hoàn tất", false)

                // 6. Gắn khung hình (Render Display đầu tiên & xác nhận frame)
                step = "attach_frame"
                callbacks.onProgress(step, "Đang gắn khung hình ${reqWidth}x${reqHeight}...", 95)
                val renderErrRef = AtomicReference<Throwable?>(null)
                val frameLatch = CountDownLatch(1)
                J2meRuntimeBridge.postToGame {
                    try {
                        val d = J2meRuntimeBridge.getActiveDisplay() ?: Display.getDisplay(midlet)
                        if (d.getCurrent() != null) {
                            d.renderNow()
                        }
                    } catch (t: Throwable) {
                        renderErrRef.set(t)
                    } finally {
                        frameLatch.countDown()
                    }
                }
                frameLatch.await(3_000, TimeUnit.MILLISECONDS)
                renderErrRef.get()?.let { t -> throw t }

                // Nếu startApp() tự tạo Thread nền để gọi setCurrent() chậm vài trăm ms thì chờ thêm ngắn
                if (frameCount.get() == 0) {
                    var waited = 0
                    while (waited < 600 && frameCount.get() == 0) {
                        Thread.sleep(60)
                        waited += 60
                    }
                    if (frameCount.get() == 0) {
                        val flushLatch = CountDownLatch(1)
                        J2meRuntimeBridge.postToGame {
                            try {
                                val d = J2meRuntimeBridge.getActiveDisplay() ?: Display.getDisplay(midlet)
                                if (d.getCurrent() != null) {
                                    d.renderNow()
                                }
                            } finally {
                                flushLatch.countDown()
                            }
                        }
                        flushLatch.await(1_000, TimeUnit.MILLISECONDS)
                    }
                }

                running.set(true)
                callbacks.onProgress("running", "Đang chạy $currentName (${frameCount.get()} frame)", 100)
                callbacks.onState("running", "attach_frame", currentName, currentClass, reqWidth, reqHeight)
                callbacks.onLog(
                    "attach_frame",
                    "Đang chạy $currentName ($currentClass) [${reqWidth}x${reqHeight}] · frames=${frameCount.get()}",
                    false
                )
            } catch (t: Throwable) {
                running.set(false)
                val stack = J2meIpcContract.stackTraceOf(t)
                val errMsg = "Lỗi bước [$step]: ${t.javaClass.simpleName}: ${t.message ?: "(không có thông điệp)"}"
                callbacks.onProgress("error", errMsg, -1)
                callbacks.onLog(step, errMsg, true, stack)
                callbacks.onState("error", step, currentName, currentClass, reqWidth, reqHeight, errMsg, stack)
            }
        }
    }

    private fun countJarClasses(jarFile: File): Int {
        var count = 0
        JarFile(jarFile).use { jf ->
            val entries = jf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (!e.isDirectory && e.name.endsWith(".class", ignoreCase = true)) {
                    count++
                }
            }
        }
        return count
    }

    private fun findCompanionJar(dir: File?, preferredBaseName: String, explicitPath: String): File? {
        if (explicitPath.isNotBlank()) {
            val f = File(explicitPath)
            if (f.isFile && f.extension.equals("jar", true)) return f
        }
        if (dir == null || !dir.isDirectory) return null
        val jars = dir.listFiles()?.filter { it.isFile && it.extension.equals("jar", true) }.orEmpty()
        if (jars.isEmpty()) return null

        val exactMatch = jars.firstOrNull { it.nameWithoutExtension.equals(preferredBaseName, ignoreCase = true) }
        if (exactMatch != null) return exactMatch

        val resJar = jars.firstOrNull {
            it.name.equals("res.jar", true) || it.name.equals("resources.jar", true)
        }
        if (resJar != null) return resJar

        val withManifest = jars.filter { f ->
            try {
                JarFile(f).use { it.manifest != null }
            } catch (_: Exception) {
                false
            }
        }
        val nonSample = withManifest.filterNot {
            it.name.equals("demo.jar", true) || it.name.equals("hello.jar", true)
        }
        return (nonSample.maxByOrNull { it.length() }
            ?: withManifest.firstOrNull()
            ?: jars.firstOrNull())
    }

    private fun findCompanionDex(dir: File?, jarBaseName: String, allowGenericNames: Boolean): File? {
        if (dir == null || !dir.isDirectory) return null
        val dexes = dir.listFiles()?.filter { it.isFile && it.extension.equals("dex", true) && it.length() > 128L }.orEmpty()
        if (dexes.isEmpty()) return null

        val exact = dexes.firstOrNull { it.nameWithoutExtension.equals(jarBaseName, ignoreCase = true) }
        if (exact != null) return exact

        if (!allowGenericNames) return null
        return dexes.firstOrNull { it.name.equals("converted.dex", true) }
            ?: dexes.firstOrNull { it.name.equals("classes.dex", true) }
            ?: dexes.firstOrNull()
    }

    private fun resolveLaunchBundle(inputFile: File, explicitCompanionJarPath: String): LaunchBundle {
        if (inputFile.isDirectory) {
            val dex = findCompanionDex(inputFile, inputFile.name, allowGenericNames = true)
            val jar = findCompanionJar(inputFile, inputFile.name, explicitCompanionJarPath)
            if (dex != null) {
                return LaunchBundle(
                    label = inputFile.name,
                    prebuiltDex = dex,
                    jarToConvert = null,
                    resourceJar = jar,
                    resourceDir = inputFile,
                    classCount = 0
                )
            }
            if (jar != null) {
                if (jar.length() <= 0L) throw IllegalStateException("Tệp JAR rỗng (0 bytes): ${jar.name}")
                val clsCount = countJarClasses(jar)
                if (clsCount == 0) {
                    throw IllegalStateException("Thư mục '${inputFile.name}' có ${jar.name} (0 class) nhưng thiếu tệp .dex đi kèm")
                }
                return LaunchBundle(
                    label = jar.nameWithoutExtension,
                    prebuiltDex = null,
                    jarToConvert = jar,
                    resourceJar = jar,
                    resourceDir = inputFile,
                    classCount = clsCount
                )
            }
            throw IllegalStateException("Thư mục '${inputFile.name}' không chứa tệp .dex hay .jar nào")
        }

        if (inputFile.extension.equals("dex", ignoreCase = true)) {
            if (!inputFile.isFile || inputFile.length() <= 128L) {
                throw IllegalStateException("Tệp DEX không hợp lệ hoặc quá nhỏ: ${inputFile.name}")
            }
            val parent = inputFile.parentFile
            val companionJar = findCompanionJar(parent, inputFile.nameWithoutExtension, explicitCompanionJarPath)
            return LaunchBundle(
                label = inputFile.nameWithoutExtension,
                prebuiltDex = inputFile,
                jarToConvert = null,
                resourceJar = companionJar,
                resourceDir = parent,
                classCount = 0
            )
        }

        if (!inputFile.isFile) {
            throw IllegalStateException("Không tìm thấy tệp JAR: ${inputFile.absolutePath}")
        }
        if (inputFile.length() <= 0L) {
            throw IllegalStateException("Tệp JAR rỗng (0 bytes): ${inputFile.name}")
        }

        val classCount = countJarClasses(inputFile)
        val parent = inputFile.parentFile
        val jarsInDir = parent?.listFiles()?.count { it.isFile && it.extension.equals("jar", true) } ?: 0
        val companionDex = findCompanionDex(
            parent,
            inputFile.nameWithoutExtension,
            allowGenericNames = (classCount == 0 || jarsInDir <= 1)
        )

        if (classCount == 0) {
            if (companionDex == null) {
                throw IllegalStateException(
                    "Tệp '${inputFile.name}' có 0 tệp .class (dạng res.jar) và không tìm thấy tệp .dex đi kèm trong cùng thư mục"
                )
            }
            return LaunchBundle(
                label = inputFile.nameWithoutExtension,
                prebuiltDex = companionDex,
                jarToConvert = null,
                resourceJar = inputFile,
                resourceDir = parent,
                classCount = 0
            )
        }

        return LaunchBundle(
            label = inputFile.nameWithoutExtension,
            prebuiltDex = companionDex,
            jarToConvert = inputFile,
            resourceJar = inputFile,
            resourceDir = parent,
            classCount = classCount
        )
    }

    private fun readManifestProps(resourceJar: File?, resourceDir: File?): Map<String, String>? {
        if (resourceJar != null && resourceJar.isFile) {
            try {
                JarFile(resourceJar).use { jf ->
                    val mf = jf.manifest
                    if (mf != null) {
                        val props = linkedMapOf<String, String>()
                        for ((k, v) in mf.mainAttributes) {
                            props[k.toString()] = v?.toString()?.trim().orEmpty()
                        }
                        if (props.isNotEmpty()) return props
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (resourceDir != null && resourceDir.isDirectory) {
            val candidates = listOf(
                File(resourceDir, "META-INF/MANIFEST.MF"),
                File(resourceDir, "MANIFEST.MF")
            )
            for (mfFile in candidates) {
                if (mfFile.isFile) {
                    mfFile.inputStream().use { ins ->
                        val mf = Manifest(ins)
                        val props = linkedMapOf<String, String>()
                        for ((k, v) in mf.mainAttributes) {
                            props[k.toString()] = v?.toString()?.trim().orEmpty()
                        }
                        if (props.isNotEmpty()) return props
                    }
                }
            }
        }
        return null
    }

    private fun prepareReadableDexCache(sourceDex: File): File {
        val dexCache = File(filesDir, "j2me_dex_cache").apply { mkdirs() }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        sourceDex.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                md.update(buf, 0, n)
            }
        }
        val sha = md.digest().take(8).joinToString("") { "%02x".format(it) }
        val safeName = sourceDex.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val cached = File(dexCache, "import_${safeName}_$sha.dex")
        if (!cached.isFile || cached.length() != sourceDex.length()) {
            if (cached.exists()) {
                cached.setWritable(true)
                cached.delete()
            }
            sourceDex.copyTo(cached, overwrite = true)
        }
        cached.setReadOnly()
        return cached
    }

    companion object {
        fun ensureConvertedDex(
            filesDir: File,
            jarFile: File,
            classCount: Int,
            onProgress: (step: String, msg: String, pct: Int) -> Unit,
            onLog: (step: String, msg: String, isError: Boolean, stack: String) -> Unit
        ): File {
            val dexCache = File(filesDir, "j2me_dex_cache").apply { mkdirs() }
            val md = java.security.MessageDigest.getInstance("SHA-256")
            jarFile.inputStream().use { input ->
                val buf = ByteArray(8192)
                var n: Int
                while (input.read(buf).also { n = it } != -1) {
                    md.update(buf, 0, n)
                }
            }
            val sha = md.digest().take(8).joinToString("") { "%02x".format(it) }
            val safeName = jarFile.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val key = "${safeName}_v3_$sha"
            val cachedDex = File(dexCache, "$key.dex")
            if (cachedDex.isFile && cachedDex.length() > 128L) {
                cachedDex.setReadOnly()
                onProgress("convert_dex", "Dùng lại DEX đã cache ($classCount class)", 72)
                onLog("convert_dex", "Dùng lại DEX đã cache (${cachedDex.length()} bytes)", false, "")
                return cachedDex
            }

            dexCache.listFiles()?.filter { it.name.endsWith(".tmp.dex") }?.forEach { it.delete() }
            if (classCount > 80) {
                System.gc()
            }

            val rt = Runtime.getRuntime()
            val heapMaxMb = rt.maxMemory() / (1024L * 1024L)
            val heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
            val lowMemFlags = classCount > 150
            onLog(
                "convert_dex",
                "Bắt đầu chuyển ${jarFile.name} ($classCount class) sang DEX [heap=${heapUsedMb}/${heapMaxMb}MB, lowMem=${lowMemFlags}]",
                false,
                ""
            )
            val tmpDex = File(dexCache, "${key}_${System.currentTimeMillis()}.tmp.dex")
            if (tmpDex.exists()) tmpDex.delete()

            try {
                val dxOut = ByteArrayOutputStream()
                val dxErr = ByteArrayOutputStream()
                val dxContext = com.android.dx.command.dexer.DxContext(dxOut, dxErr)
                val dxArgs = arrayOf(
                    "--no-optimize",
                    "--no-locals",
                    if (lowMemFlags) "--positions=none" else "--positions=important",
                    "--core-library",
                    "--output=${tmpDex.absolutePath}",
                    jarFile.absolutePath
                )

                var lastReported = 0
                var lastLoggedMilestone = 0
                val listener = com.android.dx.command.dexer.Main.ProgressListener { processed, total, className ->
                    val safeTotal = total.coerceAtLeast(classCount).coerceAtLeast(1)
                    if (processed == 1 || processed >= safeTotal || processed - lastReported >= 15) {
                        lastReported = processed
                        val pct = (15 + ((processed * 57L) / safeTotal).toInt()).coerceIn(15, 72)
                        val shortCls = className.substringAfterLast('/')
                        onProgress("convert_dex", "Chuyển DEX ($processed/$safeTotal): $shortCls", pct)
                    }
                    if (processed - lastLoggedMilestone >= 200) {
                        lastLoggedMilestone = processed
                        val r = Runtime.getRuntime()
                        val u = (r.totalMemory() - r.freeMemory()) / (1024L * 1024L)
                        val m = r.maxMemory() / (1024L * 1024L)
                        onLog("convert_dex", "Tiến độ DEX: $processed/$safeTotal class (RAM ${u}/${m}MB)", false, "")
                    }
                }

                val rc = com.android.dx.command.dexer.Main.runWithContext(dxContext, dxArgs, listener)
                val errText = dxErr.toString("UTF-8").trim()
                val outText = dxOut.toString("UTF-8").trim()
                if (rc != 0 || !tmpDex.isFile || tmpDex.length() == 0L) {
                    val detail = listOf(errText, outText).filter { it.isNotEmpty() }.joinToString("\n").take(1500)
                    throw IllegalStateException("dexlib thất bại (code=$rc)${if (detail.isNotEmpty()) ": $detail" else ""}")
                }
                if (cachedDex.exists()) {
                    cachedDex.setWritable(true)
                    cachedDex.delete()
                }
                if (!tmpDex.renameTo(cachedDex)) {
                    tmpDex.copyTo(cachedDex, overwrite = true)
                    tmpDex.delete()
                }
                cachedDex.setReadOnly()
                onProgress("convert_dex", "Chuyển DEX hoàn tất (${cachedDex.length() / 1024} KB)", 74)
                onLog("convert_dex", "Chuyển đổi DEX thành công (${cachedDex.length()} bytes)", false, "")
                return cachedDex
            } catch (oom: OutOfMemoryError) {
                val r = Runtime.getRuntime()
                val u = (r.totalMemory() - r.freeMemory()) / (1024L * 1024L)
                val m = r.maxMemory() / (1024L * 1024L)
                System.gc()
                throw IllegalStateException(
                    "Tràn bộ nhớ JVM khi chuyển DEX $classCount class (RAM ${u}/${m}MB): ${oom.message ?: "OutOfMemoryError"}",
                    oom
                )
            } finally {
                if (tmpDex.exists()) tmpDex.delete()
            }
        }

        fun convertJarToFolder(
            filesDir: File,
            jarFile: File,
            outDir: File,
            onProgress: (step: String, msg: String, pct: Int) -> Unit,
            onLog: (step: String, msg: String, isError: Boolean, stack: String) -> Unit
        ): ConvertOutput {
            require(jarFile.isFile && jarFile.length() > 0L) { "Tệp JAR không tồn tại hoặc rỗng: ${jarFile.name}" }
            var classCount = 0
            val props = linkedMapOf<String, String>()
            JarFile(jarFile).use { jf ->
                val entries = jf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!e.isDirectory && e.name.endsWith(".class", ignoreCase = true)) {
                        classCount++
                    }
                }
                val mf = jf.manifest ?: throw IllegalStateException("${jarFile.name} thiếu META-INF/MANIFEST.MF")
                for ((k, v) in mf.mainAttributes) {
                    props[k.toString()] = v?.toString()?.trim().orEmpty()
                }
            }
            require(classCount > 0) { "${jarFile.name} không chứa tệp .class nào để convert" }

            val m1 = props["MIDlet-1"].orEmpty().split(',').map { it.trim() }
            val midletName = props["MIDlet-Name"].orEmpty().ifBlank { m1.getOrNull(0).orEmpty() }.ifBlank { jarFile.nameWithoutExtension }
            val midletClass = m1.getOrNull(2).orEmpty().ifBlank { props["Main-Class"].orEmpty() }

            val cachedDex = ensureConvertedDex(filesDir, jarFile, classCount, onProgress, onLog)
            outDir.mkdirs()

            val outDex = File(outDir, "converted.dex")
            if (outDex.exists()) outDex.setWritable(true)
            cachedDex.copyTo(outDex, overwrite = true)

            onProgress("convert_dex", "Đang đóng gói res.jar...", 88)
            val outResJar = File(outDir, "res.jar")
            val buf = ByteArray(8192)
            JarFile(jarFile).use { jf ->
                JarOutputStream(FileOutputStream(outResJar)).use { jos ->
                    val entries = jf.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (e.isDirectory) continue
                        val name = e.name
                        if (name.endsWith(".class", ignoreCase = true)) continue
                        if (name.startsWith("META-INF/", true) && !name.equals("META-INF/MANIFEST.MF", true)) {
                            val upper = name.uppercase()
                            if (upper.endsWith(".SF") || upper.endsWith(".DSA") || upper.endsWith(".RSA")) continue
                        }
                        jos.putNextEntry(JarEntry(name))
                        jf.getInputStream(e).use { ins ->
                            var n: Int
                            while (ins.read(buf).also { n = it } != -1) {
                                jos.write(buf, 0, n)
                            }
                        }
                        jos.closeEntry()
                    }
                }
            }
            onProgress("convert_dex", "Convert hoàn tất -> ${outDir.name}/", 100)
            onLog("convert_dex", "Đã convert ${jarFile.name} -> ${outDir.name}/converted.dex + res.jar", false, "")
            return ConvertOutput(outDex, outResJar, classCount, midletName, midletClass)
        }
    }

    private fun ensureConvertedDex(
        jarFile: File,
        classCount: Int,
        onProgress: (String, String, Int) -> Unit,
        onLog: (String, String, Boolean, String) -> Unit
    ): File = Companion.ensureConvertedDex(filesDir, jarFile, classCount, onProgress, onLog)

    private fun resolveMidletInfo(props: Map<String, String>): Pair<String, String> {
        val m1 = props["MIDlet-1"].orEmpty()
        val parts = m1.split(',').map { it.trim() }
        val name = props["MIDlet-Name"].orEmpty().ifBlank { parts.getOrNull(0).orEmpty() }
        val cls = parts.getOrNull(2).orEmpty().ifBlank { props["Main-Class"].orEmpty() }
        return name to cls
    }

    fun dispatchKey(keyCode: Int, action: Int) {
        if (!running.get()) return
        J2meRuntimeBridge.postToGame {
            val cur: Displayable = J2meRuntimeBridge.getActiveDisplay()?.getCurrent() ?: return@postToGame
            try {
                when (cur) {
                    is Canvas -> when (action) {
                        J2meIpcContract.KEY_DOWN -> cur.hostKeyPressed(keyCode)
                        J2meIpcContract.KEY_REPEAT -> cur.hostKeyRepeated(keyCode)
                        J2meIpcContract.KEY_UP -> cur.hostKeyReleased(keyCode)
                    }
                    is Screen -> if (action == J2meIpcContract.KEY_DOWN) {
                        cur.hostKeyPressed(keyCode)
                    }
                }
            } catch (t: Throwable) {
                callbacks.onLog("runtime", "Lỗi xử lý phím $keyCode: ${t.message}", true, J2meIpcContract.stackTraceOf(t))
            }
        }
    }

    fun dispatchPointer(action: Int, x: Int, y: Int) {
        if (!running.get()) return
        J2meRuntimeBridge.postToGame {
            val cur: Displayable = J2meRuntimeBridge.getActiveDisplay()?.getCurrent() ?: return@postToGame
            try {
                when (cur) {
                    is Canvas -> when (action) {
                        J2meIpcContract.POINTER_DOWN -> cur.hostPointerPressed(x, y)
                        J2meIpcContract.POINTER_MOVE -> cur.hostPointerDragged(x, y)
                        J2meIpcContract.POINTER_UP -> cur.hostPointerReleased(x, y)
                    }
                    is Screen -> if (action == J2meIpcContract.POINTER_DOWN) {
                        cur.hostPointerPressed(x, y)
                    }
                }
            } catch (t: Throwable) {
                callbacks.onLog("runtime", "Lỗi xử lý chạm ($x,$y): ${t.message}", true, J2meIpcContract.stackTraceOf(t))
            }
        }
    }

    fun flushRender() {
        if (!running.get()) return
        J2meRuntimeBridge.postToGame {
            try {
                J2meRuntimeBridge.getActiveDisplay()?.renderNow()
            } catch (t: Throwable) {
                callbacks.onLog("attach_frame", "Lỗi renderNow(): ${t.message}", true, J2meIpcContract.stackTraceOf(t))
            }
        }
    }

    fun stopCurrentMidletInternal() {
        running.set(false)
        val m = J2meRuntimeBridge.getActiveMidlet()
        if (m != null) {
            try {
                m.hostDestroyApp(true)
            } catch (_: Throwable) {
            }
        }
        J2meRuntimeBridge.cancelAllTimers()
    }

    fun shutdown() {
        stopCurrentMidletInternal()
        worker.shutdownNow()
    }
}
