package com.hexreviewer.hexeditor.structure.parsers

import com.hexreviewer.hexeditor.structure.*

class JavaClassStructureParser : BinaryStructureParser {
    override val formatName: String = "Java Class File"

    override fun supports(reader: BinaryReader, fileName: String): Boolean {
        return reader.size >= 10L && reader.u32BE(0L) == 0xCAFEBABEL
    }

    override fun parse(reader: BinaryReader, fileName: String): StructureNode? {
        if (!supports(reader, fileName)) return null
        val minor = reader.u16BE(4L)
        val major = reader.u16BE(6L)
        val cpCount = reader.u16BE(8L)
        val root = StructureNode(
            "Java Class File",
            "Classfile $major.$minor (${javaVersionName(major)})",
            0L,
            reader.size,
            StructureColorCategory.HEADER
        )

        val hdr = StructureNode("Class Header", "Magic 0xCAFEBABE, v$major.$minor", 0L, 10L, StructureColorCategory.HEADER)
        hdr.children.add(StructureNode("Magic", "0xCAFEBABE", 0L, 4L, StructureColorCategory.HEADER))
        hdr.children.add(StructureNode("Minor Version", "$minor", 4L, 2L, StructureColorCategory.METADATA))
        hdr.children.add(StructureNode("Major Version", "$major (${javaVersionName(major)})", 6L, 2L, StructureColorCategory.METADATA))
        hdr.children.add(StructureNode("Constant Pool Count", "$cpCount (${(cpCount - 1).coerceAtLeast(0)} entries)", 8L, 2L, StructureColorCategory.METADATA))
        root.children.add(hdr)

        val cpStrings = HashMap<Int, String>()
        val cpClassNames = HashMap<Int, Int>()
        val cpStart = 10L
        var pos = 10L
        val cpNode = StructureNode("Constant Pool", "${(cpCount - 1).coerceAtLeast(0)} entries", cpStart, 0L, StructureColorCategory.TABLE)

        var idx = 1
        while (idx < cpCount && pos < reader.size && reader.canAddNode()) {
            val tag = reader.u8(pos)
            if (tag < 0) break
            val entryStart = pos
            pos++
            var slotWidth = 1
            val (tagName, detail) = when (tag) {
                1 -> {
                    val len = reader.u16BE(pos)
                    val s = reader.readUtf8(pos + 2, len)
                    cpStrings[idx] = s
                    pos += 2 + len
                    "Utf8" to "\"$s\""
                }
                3 -> { val v = reader.u32BE(pos).toInt(); pos += 4; "Integer" to "$v" }
                4 -> { val v = java.lang.Float.intBitsToFloat(reader.u32BE(pos).toInt()); pos += 4; "Float" to "$v" }
                5 -> { val v = reader.u64BE(pos); pos += 8; slotWidth = 2; "Long" to "$v" }
                6 -> { val v = java.lang.Double.longBitsToDouble(reader.u64BE(pos)); pos += 8; slotWidth = 2; "Double" to "$v" }
                7 -> { val ni = reader.u16BE(pos); cpClassNames[idx] = ni; pos += 2; "Class" to "#$ni" }
                8 -> { val si = reader.u16BE(pos); pos += 2; "String" to "#$si" }
                9 -> { val c = reader.u16BE(pos); val nt = reader.u16BE(pos + 2); pos += 4; "Fieldref" to "#$c.#$nt" }
                10 -> { val c = reader.u16BE(pos); val nt = reader.u16BE(pos + 2); pos += 4; "Methodref" to "#$c.#$nt" }
                11 -> { val c = reader.u16BE(pos); val nt = reader.u16BE(pos + 2); pos += 4; "InterfaceMethodref" to "#$c.#$nt" }
                12 -> { val n = reader.u16BE(pos); val d = reader.u16BE(pos + 2); pos += 4; "NameAndType" to "#$n:#$d" }
                15 -> { val k = reader.u8(pos); val r = reader.u16BE(pos + 1); pos += 3; "MethodHandle" to "kind=$k ref=#$r" }
                16 -> { val d = reader.u16BE(pos); pos += 2; "MethodType" to "#$d" }
                17 -> { val b = reader.u16BE(pos); val nt = reader.u16BE(pos + 2); pos += 4; "Dynamic" to "bsm=$b #$nt" }
                18 -> { val b = reader.u16BE(pos); val nt = reader.u16BE(pos + 2); pos += 4; "InvokeDynamic" to "bsm=$b #$nt" }
                19 -> { val n = reader.u16BE(pos); pos += 2; "Module" to "#$n" }
                20 -> { val n = reader.u16BE(pos); pos += 2; "Package" to "#$n" }
                else -> break
            }
            cpNode.children.add(
                StructureNode("#$idx $tagName", detail, entryStart, pos - entryStart, StructureColorCategory.TABLE)
            )
            idx += slotWidth
        }

        if (pos > cpStart) {
            root.children.add(cpNode.copy(length = pos - cpStart))
        }

        fun resolveClass(cpIdx: Int): String {
            val nameIdx = cpClassNames[cpIdx] ?: return "#$cpIdx"
            return cpStrings[nameIdx] ?: "#$cpIdx"
        }

        if (pos + 8L <= reader.size) {
            val accessFlags = reader.u16BE(pos)
            val thisClass = reader.u16BE(pos + 2)
            val superClass = reader.u16BE(pos + 4)
            val ifaceCount = reader.u16BE(pos + 6)
            val metaEnd = pos + 8L + ifaceCount * 2L
            val classMeta = StructureNode(
                "Class Metadata",
                "${resolveClass(thisClass)} extends ${if (superClass == 0) "<none>" else resolveClass(superClass)}",
                pos,
                minOf(metaEnd - pos, reader.size - pos),
                StructureColorCategory.METADATA
            )
            classMeta.children.add(StructureNode("Access Flags", "0x${accessFlags.toString(16).uppercase().padStart(4, '0')}", pos, 2L, StructureColorCategory.METADATA))
            classMeta.children.add(StructureNode("This Class", resolveClass(thisClass), pos + 2, 2L, StructureColorCategory.METADATA))
            classMeta.children.add(StructureNode("Super Class", if (superClass == 0) "None" else resolveClass(superClass), pos + 4, 2L, StructureColorCategory.METADATA))
            classMeta.children.add(StructureNode("Interfaces", "$ifaceCount interfaces", pos + 6, 2L + ifaceCount * 2L, StructureColorCategory.TABLE))
            root.children.add(classMeta)
            pos = metaEnd
        }

        // Parse Fields
        if (pos + 2L <= reader.size) {
            pos = parseMemberTable(reader, pos, "Fields", cpStrings, root)
        }
        // Parse Methods
        if (pos + 2L <= reader.size) {
            pos = parseMemberTable(reader, pos, "Methods", cpStrings, root)
        }
        // Parse Class Attributes
        if (pos + 2L <= reader.size) {
            parseAttributes(reader, pos, "Class Attributes", cpStrings, root)
        }

        return root
    }

    private fun parseMemberTable(
        reader: BinaryReader,
        startPos: Long,
        title: String,
        cpStrings: Map<Int, String>,
        parent: StructureNode
    ): Long {
        var pos = startPos
        val count = reader.u16BE(pos)
        pos += 2
        val tableNode = StructureNode(title, "$count items", startPos, 0L, StructureColorCategory.PAYLOAD)

        for (i in 0 until count) {
            if (pos + 8L > reader.size || !reader.canAddNode()) break
            val mStart = pos
            val flags = reader.u16BE(pos)
            val nameIdx = reader.u16BE(pos + 2)
            val descIdx = reader.u16BE(pos + 4)
            val attrCount = reader.u16BE(pos + 6)
            pos += 8
            val name = cpStrings[nameIdx] ?: "#$nameIdx"
            val desc = cpStrings[descIdx] ?: "#$descIdx"
            val memberNode = StructureNode(name, "$desc (flags=0x${flags.toString(16).uppercase()})", mStart, 0L, StructureColorCategory.PAYLOAD)
            for (a in 0 until attrCount) {
                if (pos + 6L > reader.size) break
                val aStart = pos
                val aNameIdx = reader.u16BE(pos)
                val aLen = reader.u32BE(pos + 2)
                pos += 6 + aLen
                val aName = cpStrings[aNameIdx] ?: "#$aNameIdx"
                memberNode.children.add(StructureNode("Attribute: $aName", "$aLen bytes", aStart, pos - aStart, StructureColorCategory.METADATA))
            }
            tableNode.children.add(memberNode.copy(length = (pos - mStart).coerceAtLeast(8L)))
        }
        parent.children.add(tableNode.copy(length = (pos - startPos).coerceAtLeast(2L)))
        return pos
    }

    private fun parseAttributes(
        reader: BinaryReader,
        startPos: Long,
        title: String,
        cpStrings: Map<Int, String>,
        parent: StructureNode
    ): Long {
        var pos = startPos
        val count = reader.u16BE(pos)
        pos += 2
        val attrNode = StructureNode(title, "$count attributes", startPos, 0L, StructureColorCategory.TRAILER)
        for (i in 0 until count) {
            if (pos + 6L > reader.size || !reader.canAddNode()) break
            val aStart = pos
            val nameIdx = reader.u16BE(pos)
            val len = reader.u32BE(pos + 2)
            pos += 6 + len
            val aName = cpStrings[nameIdx] ?: "#$nameIdx"
            attrNode.children.add(StructureNode(aName, "$len bytes", aStart, minOf(pos - aStart, reader.size - aStart), StructureColorCategory.TRAILER))
        }
        parent.children.add(attrNode.copy(length = minOf(pos - startPos, reader.size - startPos).coerceAtLeast(2L)))
        return pos
    }

    private fun javaVersionName(major: Int): String = when (major) {
        52 -> "Java 8"
        55 -> "Java 11"
        61 -> "Java 17"
        65 -> "Java 21"
        67 -> "Java 23"
        68 -> "Java 24"
        69 -> "Java 25"
        else -> "JDK ${major - 44}"
    }
}
