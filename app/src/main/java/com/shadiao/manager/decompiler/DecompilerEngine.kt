package com.shadiao.manager.decompiler

import com.android.tools.smali.baksmali.Adaptors.ClassDefinition
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.baksmali.formatter.BaksmaliWriter
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.strobel.decompiler.DecompilerSettings
import com.strobel.decompiler.PlainTextOutput
import jadx.api.JadxArgs
import jadx.api.JadxDecompiler
import org.benf.cfr.reader.api.CfrDriver
import org.benf.cfr.reader.api.OutputSinkFactory
import org.jetbrains.java.decompiler.api.Decompiler as VineflowerDecompiler
import org.jetbrains.java.decompiler.main.extern.IResultSaver
import java.io.File
import java.io.StringWriter
import java.util.jar.Manifest
import java.util.zip.ZipFile

enum class JavaDecompilerEngine(val label: String) {
    JADX("JADX"),
    CFR("CFR"),
    VINEFLOWER("Vineflower"),
    PROCYON("Procyon")
}

data class DexClassItem(
    val descriptor: String,
    val fullName: String
)

class DecompilerEngine {

    fun verifyEnginesLoaded(): String {
        val baksmaliOpts = BaksmaliOptions()
        val jadxArgs = JadxArgs().apply {
            isDeobfuscationOn = true
            threadsCount = 2
        }
        return "baksmali(api=${baksmaliOpts.apiLevel}) + jadx(threads=${jadxArgs.threadsCount}) + CFR + Vineflower + Procyon"
    }

    fun listDexFiles(apkFile: File): List<String> {
        ZipFile(apkFile).use { zip ->
            return zip.entries().asSequence()
                .map { it.name }
                .filter { it.matches(Regex("^classes\\d*\\.dex$")) }
                .sortedWith(compareBy<String> { it.length }.thenBy { it })
                .toList()
        }
    }

    fun listDexClasses(apkFile: File, dexEntryName: String, filter: String = ""): List<DexClassItem> {
        val dexFile = DexFileFactory.loadDexEntry(
            apkFile,
            dexEntryName,
            true,
            Opcodes.getDefault()
        ).dexFile

        val query = filter.trim().lowercase()
        return dexFile.classes
            .asSequence()
            .map { cls ->
                val full = descriptorToJavaName(cls.type)
                DexClassItem(descriptor = cls.type, fullName = full)
            }
            .filter { query.isEmpty() || it.fullName.lowercase().contains(query) }
            .sortedBy { it.fullName }
            .toList()
    }

    fun decompileClassToSmali(apkFile: File, dexEntryName: String, classDescriptor: String): String {
        val dexFile = DexFileFactory.loadDexEntry(
            apkFile,
            dexEntryName,
            true,
            Opcodes.getDefault()
        ).dexFile

        val targetClass = dexFile.classes.firstOrNull { it.type == classDescriptor }
            ?: throw IllegalArgumentException("在 $dexEntryName 中找不到类: $classDescriptor")

        val options = BaksmaliOptions()
        val sw = StringWriter()
        val writer = BaksmaliWriter(sw)
        ClassDefinition(options, targetClass).writeTo(writer)
        writer.flush()
        return sw.toString()
    }

    fun decompileClassToJava(
        apkFile: File,
        dexEntryName: String,
        classFullName: String,
        workDir: File,
        engine: JavaDecompilerEngine = JavaDecompilerEngine.JADX
    ): String {
        val normalizedName = if (classFullName.startsWith("L") && classFullName.endsWith(";")) {
            descriptorToJavaName(classFullName)
        } else {
            classFullName
        }
        if (engine == JavaDecompilerEngine.JADX) {
            return decompileWithJadx(apkFile, dexEntryName, normalizedName, workDir)
        }
        val cachedJar = ensureDexJarCached(apkFile, dexEntryName, workDir)
        val internalPath = normalizedName.replace('.', '/') + ".class"
        return decompileJarClassToJava(cachedJar, internalPath, workDir, engine)
    }

    fun decompileClassFileToJava(
        classFile: File,
        workDir: File,
        engine: JavaDecompilerEngine = JavaDecompilerEngine.CFR
    ): String {
        require(classFile.isFile) { "Class 文件不存在: ${classFile.absolutePath}" }
        val actualEngine = if (engine == JavaDecompilerEngine.JADX) JavaDecompilerEngine.CFR else engine
        return when (actualEngine) {
            JavaDecompilerEngine.CFR -> decompileSingleClassWithCfr(classFile)
            JavaDecompilerEngine.VINEFLOWER -> decompileDirWithVineflower(classFile.parentFile ?: workDir, classFile.nameWithoutExtension)
            JavaDecompilerEngine.PROCYON -> decompileSingleClassWithProcyon(classFile)
            JavaDecompilerEngine.JADX -> decompileSingleClassWithCfr(classFile)
        }
    }

    fun decompileJarClassToJava(
        jarFile: File,
        entryPath: String,
        workDir: File,
        engine: JavaDecompilerEngine = JavaDecompilerEngine.CFR
    ): String {
        val actualEngine = if (engine == JavaDecompilerEngine.JADX) JavaDecompilerEngine.CFR else engine
        val tempDir = File(workDir, "cls_decomp_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val basePrefix = entryPath.removeSuffix(".class")
            var mainClassFile: File? = null
            ZipFile(jarFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (!e.isDirectory && e.name.endsWith(".class") &&
                        (e.name == entryPath || e.name.startsWith("$basePrefix$"))
                    ) {
                        val out = File(tempDir, e.name)
                        out.parentFile?.mkdirs()
                        zip.getInputStream(e).use { inp -> out.outputStream().use { o -> inp.copyTo(o) } }
                        if (e.name == entryPath) mainClassFile = out
                    }
                }
            }
            val target = mainClassFile ?: throw IllegalArgumentException("JAR 中找不到类: $entryPath")
            when (actualEngine) {
                JavaDecompilerEngine.CFR -> decompileSingleClassWithCfr(target)
                JavaDecompilerEngine.VINEFLOWER -> decompileDirWithVineflower(tempDir, basePrefix)
                JavaDecompilerEngine.PROCYON -> decompileSingleClassWithProcyon(target)
                JavaDecompilerEngine.JADX -> decompileSingleClassWithCfr(target)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun ensureDexJarCached(apkFile: File, dexEntryName: String, workDir: File): File {
        val cacheDir = File(workDir, "dex2jar_cache").apply { mkdirs() }
        val key = "${apkFile.name}_${apkFile.lastModified()}_${dexEntryName.replace('/', '_')}.jar"
        val cachedJar = File(cacheDir, key)
        if (!cachedJar.isFile || cachedJar.length() == 0L) {
            DexJarConverter.apkDexToJar(apkFile, dexEntryName, cachedJar, workDir)
        }
        return cachedJar
    }

    private fun decompileWithJadx(
        apkFile: File,
        dexEntryName: String,
        classFullName: String,
        workDir: File
    ): String {
        val tempDex = File(workDir, "jadx_single_${System.currentTimeMillis()}.dex")
        return try {
            ZipFile(apkFile).use { zip ->
                val entry = zip.getEntry(dexEntryName)
                    ?: throw IllegalArgumentException("找不到 DEX 文件: $dexEntryName")
                zip.getInputStream(entry).use { input ->
                    tempDex.outputStream().use { output -> input.copyTo(output) }
                }
            }

            val args = JadxArgs().apply {
                setInputFile(tempDex)
                isDeobfuscationOn = true
                isShowInconsistentCode = true
                threadsCount = 2
            }

            JadxDecompiler(args).use { jadx ->
                jadx.load()
                val javaClass = jadx.searchJavaClassByOrigFullName(classFullName)
                    ?: jadx.searchJavaClassOrItsParentByOrigFullName(classFullName)
                    ?: throw IllegalArgumentException("jadx 未找到类: $classFullName")
                javaClass.code
            }
        } finally {
            tempDex.delete()
        }
    }

    private fun decompileSingleClassWithCfr(classFile: File): String {
        val sb = StringBuilder()
        val sink = object : OutputSinkFactory {
            override fun getSupportedSinks(
                sinkType: OutputSinkFactory.SinkType,
                collection: MutableCollection<OutputSinkFactory.SinkClass>
            ): List<OutputSinkFactory.SinkClass> {
                return listOf(OutputSinkFactory.SinkClass.STRING, OutputSinkFactory.SinkClass.DECOMPILED)
            }

            override fun <T> getSink(
                sinkType: OutputSinkFactory.SinkType,
                sinkClass: OutputSinkFactory.SinkClass
            ): OutputSinkFactory.Sink<T> {
                return OutputSinkFactory.Sink { item ->
                    if (sinkType == OutputSinkFactory.SinkType.JAVA) {
                        if (item is org.benf.cfr.reader.api.SinkReturns.Decompiled) {
                            sb.append(item.java)
                        } else if (item != null) {
                            sb.append(item.toString())
                        }
                    }
                }
            }
        }
        val driver = CfrDriver.Builder().withOutputSink(sink).build()
        driver.analyse(listOf(classFile.absolutePath))
        return sb.toString().ifBlank { "// CFR 未输出反编译代码" }
    }

    private fun decompileDirWithVineflower(classDir: File, targetPrefix: String): String {
        val outputs = LinkedHashMap<String, String>()
        val saver = object : IResultSaver {
            override fun saveFolder(path: String?) {}
            override fun copyFile(source: String?, path: String?, entryName: String?) {}
            override fun saveClassFile(
                path: String?,
                qualifiedName: String?,
                entryName: String?,
                content: String?,
                mapping: IntArray?
            ) {
                if (content != null) {
                    outputs[qualifiedName ?: entryName.orEmpty()] = content
                }
            }

            override fun createArchive(path: String?, archiveName: String?, manifest: Manifest?) {}
            override fun saveDirEntry(path: String?, archiveName: String?, entryName: String?) {}
            override fun copyEntry(source: String?, path: String?, archiveName: String?, entry: String?) {}
            override fun saveClassEntry(
                path: String?,
                archiveName: String?,
                qualifiedName: String?,
                entryName: String?,
                content: String?
            ) {
                if (content != null) {
                    outputs[qualifiedName ?: entryName.orEmpty()] = content
                }
            }

            override fun closeArchive(path: String?, archiveName: String?) {}
        }

        VineflowerDecompiler.builder()
            .inputs(classDir)
            .output(saver)
            .build()
            .decompile()

        return outputs[targetPrefix]
            ?: outputs.entries.firstOrNull { it.key.endsWith(targetPrefix.substringAfterLast('/')) }?.value
            ?: outputs.values.firstOrNull()
            ?: "// Vineflower 未输出反编译代码"
    }

    private fun decompileSingleClassWithProcyon(classFile: File): String {
        val out = PlainTextOutput()
        val settings = DecompilerSettings.javaDefaults()
        com.strobel.decompiler.Decompiler.decompile(classFile.absolutePath, out, settings)
        return out.toString().ifBlank { "// Procyon 未输出反编译代码" }
    }

    fun descriptorToJavaName(descriptor: String): String {
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            return descriptor.substring(1, descriptor.length - 1).replace('/', '.')
        }
        return descriptor
    }
}
