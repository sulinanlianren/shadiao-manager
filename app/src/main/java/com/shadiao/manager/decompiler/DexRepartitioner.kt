package com.shadiao.manager.decompiler

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import java.io.File
import java.util.zip.ZipFile

/** Rebuilds all DEX definitions into new contiguous DEX files, retrying smaller
 * buckets when the writer detects a 64K identifier-table overflow. */
class DexRepartitioner(private val decompiler: DecompilerEngine = DecompilerEngine()) {
    data class Result(
        val replacements: Map<String, File>,
        val removedEntries: Set<String>,
        val originalDexCount: Int,
        val outputDexCount: Int,
        val classCount: Int
    )

    fun repartition(apk: File, workDir: File, maxClassesPerDex: Int = 5000): Result {
        require(maxClassesPerDex in 100..10000) { "每个 DEX 初始分桶类数量必须在 100 到 10000 之间" }
        workDir.mkdirs()
        val dexNames = decompiler.listDexFiles(apk)
        require(dexNames.isNotEmpty()) { "APK 中未找到 DEX" }

        val allClasses = ArrayList<ClassDef>()
        var opcodes = Opcodes.getDefault()
        for (name in dexNames) {
            val dex = DexFileFactory.loadDexEntry(apk, name, true, Opcodes.getDefault()).dexFile
            if (dex.opcodes.api > opcodes.api) opcodes = dex.opcodes
            allClasses.addAll(dex.classes)
        }

        // A valid APK cannot contain two definitions of the same class. Do not
        // silently drop one: it would make the output different from the input.
        val duplicateTypes = allClasses.groupingBy { it.type }.eachCount().filterValues { it > 1 }.keys
        require(duplicateTypes.isEmpty()) {
            "发现重复类定义（${duplicateTypes.size} 个），停止重分包以免丢失代码：${duplicateTypes.take(8).joinToString()}"
        }
        require(allClasses.isNotEmpty()) { "DEX 中没有可重新划分的类" }

        val results = ArrayList<File>()
        var fileIndex = 0
        fun writeBucket(bucket: List<ClassDef>) {
            require(bucket.isNotEmpty())
            val out = File(workDir, "repartition_${++fileIndex}.dex")
            try {
                val pool = DexPool(opcodes)
                bucket.forEach { classDef -> pool.internClass(classDef) }
                pool.writeTo(FileDataStore(out))
                require(out.isFile && out.length() >= 112L) { "DEX 输出异常或为空" }
                results.add(out)
            } catch (e: Exception) {
                out.delete()
                if (bucket.size <= 1) {
                    throw IllegalStateException("单个类也无法写入有效 DEX：${bucket.firstOrNull()?.type}；${e.message}", e)
                }
                val middle = bucket.size / 2
                writeBucket(bucket.subList(0, middle))
                writeBucket(bucket.subList(middle, bucket.size))
            }
        }

        allClasses.chunked(maxClassesPerDex).forEach(::writeBucket)
        require(results.isNotEmpty()) { "没有生成 DEX 文件" }

        val replacements = linkedMapOf<String, File>()
        results.forEachIndexed { index, file ->
            val name = if (index == 0) "classes.dex" else "classes${index + 1}.dex"
            replacements[name] = file
        }
        val oldNames = dexNames.toSet()
        val removed = oldNames - replacements.keys

        // Post-write sanity: every output class is represented exactly once.
        var writtenClassCount = 0
        results.forEach { file ->
            writtenClassCount += DexFileFactory.loadDexFile(file, opcodes).classes.size
        }
        require(writtenClassCount == allClasses.size) {
            "DEX 输出类数量不一致：输入 ${allClasses.size}，输出 $writtenClassCount"
        }
        return Result(replacements, removed, dexNames.size, results.size, allClasses.size)
    }
}
