package com.shadiao.manager.decompiler

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Pure-Kotlin ELF32/ELF64 parser (#7):
 * Parses header, program headers, section headers, dynamic/static symbols,
 * DT_NEEDED libraries, readable strings, and basic AArch64/hex disassembly of .text.
 */
object ElfParser {

    data class ElfHeaderInfo(
        val is64Bit: Boolean,
        val isLittleEndian: Boolean,
        val elfType: String,
        val machine: String,
        val entryPoint: Long,
        val phOffset: Long,
        val phCount: Int,
        val shOffset: Long,
        val shCount: Int
    )

    data class ElfProgramHeader(
        val type: String,
        val flags: String,
        val offset: Long,
        val vaddr: Long,
        val fileSize: Long,
        val memSize: Long
    )

    data class ElfSection(
        val index: Int,
        val name: String,
        val type: String,
        val addr: Long,
        val offset: Long,
        val size: Long,
        val flags: String,
        val link: Int,
        val entSize: Long
    )

    data class ElfSymbol(
        val name: String,
        val binding: String,
        val type: String,
        val value: Long,
        val size: Long,
        val sectionIndex: Int,
        val isDynamic: Boolean
    )

    data class ElfStringEntry(
        val sectionName: String,
        val offset: Long,
        val value: String
    )

    data class ElfInfo(
        val fileName: String,
        val fileSize: Long,
        val header: ElfHeaderInfo,
        val neededLibraries: List<String>,
        val programHeaders: List<ElfProgramHeader>,
        val sections: List<ElfSection>,
        val symbols: List<ElfSymbol>,
        val strings: List<ElfStringEntry>,
        val textDisassembly: String
    )

    fun isElf(file: File): Boolean {
        if (!file.isFile || file.length() < 16) return false
        val magic = ByteArray(4)
        file.inputStream().use { it.read(magic) }
        return magic[0] == 0x7F.toByte() && magic[1] == 'E'.code.toByte() &&
            magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte()
    }

    fun parse(file: File, maxBytesForInMemory: Long = 32L * 1024 * 1024): ElfInfo {
        require(file.isFile) { "ELF 文件不存在: ${file.absolutePath}" }
        require(file.length() <= maxBytesForInMemory) { "ELF 文件过大 (${file.length()} B)" }
        return parseBytes(file.name, file.readBytes())
    }

    fun parseBytes(fileName: String, bytes: ByteArray): ElfInfo {
        require(bytes.size >= 52) { "文件过小，不是有效 ELF" }
        require(
            bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
                bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
        ) { "无效 ELF 魔数" }

        val eiClass = bytes[4].toInt() and 0xFF
        val is64 = when (eiClass) {
            1 -> false
            2 -> true
            else -> throw IllegalArgumentException("未知 ELF Class: $eiClass")
        }
        val eiData = bytes[5].toInt() and 0xFF
        val isLittle = eiData != 2
        val buf = ByteBuffer.wrap(bytes).order(if (isLittle) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)

        val eType = buf.getShort(16).toInt() and 0xFFFF
        val eMachine = buf.getShort(18).toInt() and 0xFFFF

        val eEntry: Long
        val ePhOff: Long
        val eShOff: Long
        val ePhEntSize: Int
        val ePhNum: Int
        val eShEntSize: Int
        val eShNum: Int
        val eShStrNdx: Int

        if (is64) {
            eEntry = buf.getLong(24)
            ePhOff = buf.getLong(32)
            eShOff = buf.getLong(40)
            ePhEntSize = buf.getShort(54).toInt() and 0xFFFF
            ePhNum = buf.getShort(56).toInt() and 0xFFFF
            eShEntSize = buf.getShort(58).toInt() and 0xFFFF
            eShNum = buf.getShort(60).toInt() and 0xFFFF
            eShStrNdx = buf.getShort(62).toInt() and 0xFFFF
        } else {
            eEntry = buf.getInt(24).toLong() and 0xFFFFFFFFL
            ePhOff = buf.getInt(28).toLong() and 0xFFFFFFFFL
            eShOff = buf.getInt(32).toLong() and 0xFFFFFFFFL
            ePhEntSize = buf.getShort(42).toInt() and 0xFFFF
            ePhNum = buf.getShort(44).toInt() and 0xFFFF
            eShEntSize = buf.getShort(46).toInt() and 0xFFFF
            eShNum = buf.getShort(48).toInt() and 0xFFFF
            eShStrNdx = buf.getShort(50).toInt() and 0xFFFF
        }

        val header = ElfHeaderInfo(
            is64Bit = is64,
            isLittleEndian = isLittle,
            elfType = elfTypeName(eType),
            machine = machineName(eMachine),
            entryPoint = eEntry,
            phOffset = ePhOff,
            phCount = ePhNum,
            shOffset = eShOff,
            shCount = eShNum
        )

        // Program headers
        val pHeaders = mutableListOf<ElfProgramHeader>()
        if (ePhOff > 0 && ePhEntSize > 0) {
            for (i in 0 until ePhNum) {
                val off = (ePhOff + i.toLong() * ePhEntSize).toInt()
                if (off < 0 || off + ePhEntSize > bytes.size) break
                if (is64) {
                    val pType = buf.getInt(off)
                    val pFlags = buf.getInt(off + 4)
                    val pOffset = buf.getLong(off + 8)
                    val pVaddr = buf.getLong(off + 16)
                    val pFileSz = buf.getLong(off + 32)
                    val pMemSz = buf.getLong(off + 40)
                    pHeaders.add(ElfProgramHeader(phTypeName(pType), phFlagsStr(pFlags), pOffset, pVaddr, pFileSz, pMemSz))
                } else {
                    val pType = buf.getInt(off)
                    val pOffset = buf.getInt(off + 4).toLong() and 0xFFFFFFFFL
                    val pVaddr = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
                    val pFileSz = buf.getInt(off + 16).toLong() and 0xFFFFFFFFL
                    val pMemSz = buf.getInt(off + 20).toLong() and 0xFFFFFFFFL
                    val pFlags = buf.getInt(off + 24)
                    pHeaders.add(ElfProgramHeader(phTypeName(pType), phFlagsStr(pFlags), pOffset, pVaddr, pFileSz, pMemSz))
                }
            }
        }

        // Raw sections first (to resolve .shstrtab)
        data class RawSec(
            val nameIdx: Int,
            val type: Int,
            val flags: Long,
            val addr: Long,
            val offset: Long,
            val size: Long,
            val link: Int,
            val entSize: Long
        )

        val rawSecs = mutableListOf<RawSec>()
        if (eShOff > 0 && eShEntSize > 0) {
            for (i in 0 until eShNum) {
                val off = (eShOff + i.toLong() * eShEntSize).toInt()
                if (off < 0 || off + eShEntSize > bytes.size) break
                if (is64) {
                    rawSecs.add(
                        RawSec(
                            nameIdx = buf.getInt(off),
                            type = buf.getInt(off + 4),
                            flags = buf.getLong(off + 8),
                            addr = buf.getLong(off + 16),
                            offset = buf.getLong(off + 24),
                            size = buf.getLong(off + 32),
                            link = buf.getInt(off + 40),
                            entSize = buf.getLong(off + 56)
                        )
                    )
                } else {
                    rawSecs.add(
                        RawSec(
                            nameIdx = buf.getInt(off),
                            type = buf.getInt(off + 4),
                            flags = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL,
                            addr = buf.getInt(off + 12).toLong() and 0xFFFFFFFFL,
                            offset = buf.getInt(off + 16).toLong() and 0xFFFFFFFFL,
                            size = buf.getInt(off + 20).toLong() and 0xFFFFFFFFL,
                            link = buf.getInt(off + 24),
                            entSize = buf.getInt(off + 36).toLong() and 0xFFFFFFFFL
                        )
                    )
                }
            }
        }

        val shStrTab = rawSecs.getOrNull(eShStrNdx)
        val sections = rawSecs.mapIndexed { idx, r ->
            val secName = if (shStrTab != null) readCString(bytes, shStrTab.offset, shStrTab.size, r.nameIdx) else ""
            ElfSection(
                index = idx,
                name = secName.ifEmpty { "<sec_$idx>" },
                type = shTypeName(r.type),
                addr = r.addr,
                offset = r.offset,
                size = r.size,
                flags = shFlagsStr(r.flags),
                link = r.link,
                entSize = r.entSize
            )
        }

        // Symbols (.dynsym type=11, .symtab type=2)
        val symbols = mutableListOf<ElfSymbol>()
        rawSecs.forEachIndexed { idx, r ->
            if (r.type == 11 || r.type == 2) {
                val isDyn = (r.type == 11)
                val strSec = rawSecs.getOrNull(r.link)
                val entSize = r.entSize.toInt().coerceAtLeast(if (is64) 24 else 16)
                val count = (r.size / entSize).toInt().coerceAtMost(20_000)
                for (i in 0 until count) {
                    val off = (r.offset + i.toLong() * entSize).toInt()
                    if (off < 0 || off + entSize > bytes.size) break
                    val stName: Int
                    val stInfo: Int
                    val stShndx: Int
                    val stValue: Long
                    val stSize: Long
                    if (is64) {
                        stName = buf.getInt(off)
                        stInfo = bytes[off + 4].toInt() and 0xFF
                        stShndx = buf.getShort(off + 6).toInt() and 0xFFFF
                        stValue = buf.getLong(off + 8)
                        stSize = buf.getLong(off + 16)
                    } else {
                        stName = buf.getInt(off)
                        stValue = buf.getInt(off + 4).toLong() and 0xFFFFFFFFL
                        stSize = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
                        stInfo = bytes[off + 12].toInt() and 0xFF
                        stShndx = buf.getShort(off + 14).toInt() and 0xFFFF
                    }
                    val symName = if (strSec != null) readCString(bytes, strSec.offset, strSec.size, stName) else ""
                    if (symName.isNotEmpty()) {
                        symbols.add(
                            ElfSymbol(
                                name = symName,
                                binding = symBindName(stInfo ushr 4),
                                type = symTypeName(stInfo and 0x0F),
                                value = stValue,
                                size = stSize,
                                sectionIndex = stShndx,
                                isDynamic = isDyn
                            )
                        )
                    }
                }
            }
        }

        // Needed libraries from .dynamic (SHT_DYNAMIC = 6)
        val needed = mutableListOf<String>()
        rawSecs.firstOrNull { it.type == 6 }?.let { dynSec ->
            val strSec = rawSecs.getOrNull(dynSec.link)
            val entSize = if (is64) 16 else 8
            val count = (dynSec.size / entSize).toInt().coerceAtMost(2000)
            for (i in 0 until count) {
                val off = (dynSec.offset + i.toLong() * entSize).toInt()
                if (off < 0 || off + entSize > bytes.size) break
                val tag = if (is64) buf.getLong(off) else buf.getInt(off).toLong()
                val valWord = if (is64) buf.getLong(off + 8) else (buf.getInt(off + 4).toLong() and 0xFFFFFFFFL)
                if (tag == 0L) break
                if (tag == 1L && strSec != null) { // DT_NEEDED
                    val lib = readCString(bytes, strSec.offset, strSec.size, valWord.toInt())
                    if (lib.isNotEmpty()) needed.add(lib)
                }
            }
        }

        // Strings from .rodata and .dynstr
        val strings = mutableListOf<ElfStringEntry>()
        for (sec in sections) {
            if (sec.name == ".rodata" || sec.name == ".dynstr") {
                extractStrings(bytes, sec.name, sec.offset, sec.size, strings, limit = 1500)
            }
        }

        // Basic disassembly of .text (first 512 instructions)
        val textSec = sections.firstOrNull { it.name == ".text" }
        val disasm = if (textSec != null) {
            disassembleText(bytes, buf, textSec, eMachine)
        } else {
            "// 未找到 .text 代码节区"
        }

        return ElfInfo(
            fileName = fileName,
            fileSize = bytes.size.toLong(),
            header = header,
            neededLibraries = needed,
            programHeaders = pHeaders,
            sections = sections,
            symbols = symbols,
            strings = strings,
            textDisassembly = disasm
        )
    }

    private fun disassembleText(
        bytes: ByteArray,
        buf: ByteBuffer,
        textSec: ElfSection,
        eMachine: Int,
        maxLines: Int = 400
    ): String {
        val sb = StringBuilder()
        sb.append("; Section: ${textSec.name}  addr=0x${textSec.addr.toString(16)}  size=${textSec.size} B\n")
        val start = textSec.offset.toInt().coerceAtLeast(0)
        val end = (textSec.offset + textSec.size).toInt().coerceAtMost(bytes.size)
        val isArm64 = (eMachine == 183)
        var pos = start
        var lines = 0
        while (pos + 4 <= end && lines < maxLines) {
            val vaddr = textSec.addr + (pos - start)
            val word = buf.getInt(pos)
            val hexBytes = String.format(
                Locale.US,
                "%02X %02X %02X %02X",
                bytes[pos].toInt() and 0xFF,
                bytes[pos + 1].toInt() and 0xFF,
                bytes[pos + 2].toInt() and 0xFF,
                bytes[pos + 3].toInt() and 0xFF
            )
            val mnem = if (isArm64) decodeAArch64Basic(word, vaddr) else String.format(Locale.US, ".word 0x%08X", word)
            sb.append(String.format(Locale.US, "0x%08X:  %s    %s\n", vaddr, hexBytes, mnem))
            pos += 4
            lines++
        }
        if (pos < end) {
            sb.append("; ... 其余 ${(end - pos)} 字节已省略 ...\n")
        }
        return sb.toString()
    }

    private fun decodeAArch64Basic(insn: Int, vaddr: Long): String {
        return when {
            insn == 0xD503201F.toInt() -> "NOP"
            insn == 0xD65F03C0.toInt() -> "RET"
            (insn and 0xFFE0001F.toInt()) == 0xD4000001.toInt() -> {
                val imm16 = (insn ushr 5) and 0xFFFF
                "SVC #0x${imm16.toString(16)}"
            }
            (insn and 0xFC000000.toInt()) == 0x14000000 -> {
                val imm26 = ((insn and 0x03FFFFFF) shl 6) shr 4
                "B 0x${(vaddr + imm26).toString(16)}"
            }
            (insn and 0xFC000000.toInt()) == 0x94000000.toInt() -> {
                val imm26 = ((insn and 0x03FFFFFF) shl 6) shr 4
                "BL 0x${(vaddr + imm26).toString(16)}"
            }
            (insn and 0xFFFFFC1F.toInt()) == 0xD63F0000.toInt() -> {
                val rn = (insn ushr 5) and 0x1F
                "BLR X$rn"
            }
            (insn and 0xFFFFFC1F.toInt()) == 0xD61F0000.toInt() -> {
                val rn = (insn ushr 5) and 0x1F
                "BR X$rn"
            }
            (insn and 0x7F800000) == 0x52800000 -> {
                val rd = insn and 0x1F
                val imm16 = (insn ushr 5) and 0xFFFF
                val prefix = if ((insn ushr 31) == 1) "X" else "W"
                "MOVZ $prefix$rd, #0x${imm16.toString(16)}"
            }
            (insn and 0x7F800000) == 0x11000000 -> {
                val rd = insn and 0x1F
                val rn = (insn ushr 5) and 0x1F
                val imm12 = (insn ushr 10) and 0xFFF
                val prefix = if ((insn ushr 31) == 1) "X" else "W"
                "ADD $prefix$rd, $prefix$rn, #0x${imm12.toString(16)}"
            }
            (insn and 0x7F800000) == 0x51000000 -> {
                val rd = insn and 0x1F
                val rn = (insn ushr 5) and 0x1F
                val imm12 = (insn ushr 10) and 0xFFF
                val prefix = if ((insn ushr 31) == 1) "X" else "W"
                "SUB $prefix$rd, $prefix$rn, #0x${imm12.toString(16)}"
            }
            (insn and 0x7FC00000) == 0x29800000 || (insn and 0x7FC00000) == 0x29000000 -> {
                val rt = insn and 0x1F
                val rn = (insn ushr 5) and 0x1F
                val rt2 = (insn ushr 10) and 0x1F
                val isLoad = ((insn ushr 22) and 1) == 1
                val prefix = if ((insn ushr 31) == 1) "X" else "W"
                "${if (isLoad) "LDP" else "STP"} $prefix$rt, $prefix$rt2, [X$rn, ...]"
            }
            else -> String.format(Locale.US, ".word 0x%08X", insn)
        }
    }

    private fun readCString(bytes: ByteArray, secOffset: Long, secSize: Long, strIdx: Int): String {
        if (strIdx < 0) return ""
        val start = (secOffset + strIdx).toInt()
        val limit = (secOffset + secSize).toInt().coerceAtMost(bytes.size)
        if (start < 0 || start >= limit) return ""
        var end = start
        while (end < limit && bytes[end] != 0.toByte()) end++
        return String(bytes, start, end - start, Charsets.UTF_8)
    }

    private fun extractStrings(
        bytes: ByteArray,
        secName: String,
        secOffset: Long,
        secSize: Long,
        out: MutableList<ElfStringEntry>,
        limit: Int
    ) {
        val start = secOffset.toInt().coerceAtLeast(0)
        val end = (secOffset + secSize).toInt().coerceAtMost(bytes.size)
        val sb = StringBuilder()
        var strStart = start
        for (i in start until end) {
            if (out.size >= limit) break
            val b = bytes[i].toInt() and 0xFF
            if (b in 0x20..0x7E) {
                if (sb.isEmpty()) strStart = i
                sb.append(b.toChar())
            } else {
                if (sb.length >= 4) {
                    out.add(ElfStringEntry(secName, strStart.toLong(), sb.toString()))
                }
                sb.setLength(0)
            }
        }
        if (sb.length >= 4 && out.size < limit) {
            out.add(ElfStringEntry(secName, strStart.toLong(), sb.toString()))
        }
    }

    private fun elfTypeName(t: Int) = when (t) {
        1 -> "ET_REL (可重定位)"
        2 -> "ET_EXEC (可执行文件)"
        3 -> "ET_DYN (动态共享库 .so)"
        4 -> "ET_CORE (Core Dump)"
        else -> "TYPE_$t"
    }

    private fun machineName(m: Int) = when (m) {
        3 -> "x86 (32-bit)"
        40 -> "ARM (armeabi-v7a)"
        62 -> "x86_64"
        183 -> "AArch64 (arm64-v8a)"
        243 -> "RISC-V"
        else -> "EM_$m"
    }

    private fun phTypeName(t: Int) = when (t) {
        1 -> "LOAD"
        2 -> "DYNAMIC"
        3 -> "INTERP"
        4 -> "NOTE"
        6 -> "PHDR"
        7 -> "TLS"
        0x6474e550 -> "GNU_EH_FRAME"
        0x6474e551 -> "GNU_STACK"
        0x6474e552 -> "GNU_RELRO"
        else -> "0x${t.toString(16)}"
    }

    private fun phFlagsStr(f: Int) = buildString {
        if ((f and 4) != 0) append('R')
        if ((f and 2) != 0) append('W')
        if ((f and 1) != 0) append('X')
    }.ifEmpty { "-" }

    private fun shTypeName(t: Int) = when (t) {
        0 -> "NULL"
        1 -> "PROGBITS"
        2 -> "SYMTAB"
        3 -> "STRTAB"
        4 -> "RELA"
        5 -> "HASH"
        6 -> "DYNAMIC"
        7 -> "NOTE"
        8 -> "NOBITS"
        9 -> "REL"
        11 -> "DYNSYM"
        14 -> "INIT_ARRAY"
        15 -> "FINI_ARRAY"
        else -> "0x${t.toString(16)}"
    }

    private fun shFlagsStr(f: Long) = buildString {
        if ((f and 1L) != 0L) append('W')
        if ((f and 2L) != 0L) append('A')
        if ((f and 4L) != 0L) append('X')
    }.ifEmpty { "-" }

    private fun symBindName(b: Int) = when (b) {
        0 -> "LOCAL"
        1 -> "GLOBAL"
        2 -> "WEAK"
        else -> "B$b"
    }

    private fun symTypeName(t: Int) = when (t) {
        0 -> "NOTYPE"
        1 -> "OBJECT"
        2 -> "FUNC"
        3 -> "SECTION"
        4 -> "FILE"
        else -> "T$t"
    }
}
