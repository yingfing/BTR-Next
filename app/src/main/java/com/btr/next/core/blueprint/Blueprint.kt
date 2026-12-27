package com.btr.next.core.blueprint

/**
 * 建筑蓝图 —— 对标 Buildings for Minecraft 的核心数据模型。
 *
 * 设计决策：
 *  - 方块用「调色板 + 索引数组」存储（与 MCPE 子区块调色板格式同构，写回时零转换）；
 *  - 索引顺序固定为 X→Y→Z 行主序：idx = (x * sizeY + y) * sizeZ + z；
 *  - 序列化用自研二进制格式 .bpb（BTR Blueprint）：magic + RLE，百万级建筑也能秒开；
 *    不用 JSON 是为了避免 1M 建筑场景下的解析开销与依赖。
 *
 * 竞品支持的外部格式在 [BlueprintImport] 中统一转入本模型：
 *  - .mcstructure（基岩版结构方块导出，LE NBT）
 *  - .schem（Sponge Schematic v2/v3，BE NBT + gzip，WorldEdit/FAWE 生态）
 */
data class Blueprint(
    val name: String,
    val sizeX: Int,
    val sizeY: Int,
    val sizeZ: Int,
    /** 方块注册名列表（如 "minecraft:stone"）；下标 0 恒为 minecraft:air */
    val palette: List<String>,
    /** 长度 sizeX*sizeY*sizeZ，值为 palette 下标 */
    val blocks: IntArray,
    /** 子区域（Litematica 投影的 Region 概念），坐标为相对本蓝图的偏移与尺寸 */
    val subRegions: List<SubRegion> = emptyList(),
) {
    val blockCount: Int get() = sizeX * sizeY * sizeZ

    fun blockAt(x: Int, y: Int, z: Int): String {
        require(x in 0 until sizeX && y in 0 until sizeY && z in 0 until sizeZ) { "越界 ($x,$y,$z)" }
        return palette[blocks[(x * sizeY + y) * sizeZ + z]]
    }

    /** 实际方块数（非 air），用于 UI 展示与进度估算 */
    val solidCount: Int get() = blocks.count { it != 0 }

    /** 裁剪出一个轴对齐子盒（闭区间，越界自动截断），返回独立蓝图 */
    fun crop(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, name: String = this.name): Blueprint {
        val ax1 = x1.coerceIn(0, sizeX - 1); val ax2 = x2.coerceIn(0, sizeX - 1)
        val ay1 = y1.coerceIn(0, sizeY - 1); val ay2 = y2.coerceIn(0, sizeY - 1)
        val az1 = z1.coerceIn(0, sizeZ - 1); val az2 = z2.coerceIn(0, sizeZ - 1)
        val w = ax2 - ax1 + 1; val h = ay2 - ay1 + 1; val l = az2 - az1 + 1
        val out = IntArray(w * h * l)
        for (x in 0 until w) for (y in 0 until h) for (z in 0 until l) {
            out[(x * h + y) * l + z] = blocks[((ax1 + x) * sizeY + (ay1 + y)) * sizeZ + (az1 + z)]
        }
        return Blueprint(name, w, h, l, palette, out)
    }

    /**
     * 玩家裁决后的调色板重映射。
     * @param mapping 旧名 → 新名；"minecraft:air" 表示丢弃为空气（块删除 + 调色板项剔除）
     */
    fun remapPalette(mapping: Map<String, String>): Blueprint {
        if (mapping.isEmpty()) return this
        // 重建调色板：每个旧项 → 新名；丢弃项的下标整体归 0（air）
        val newPalette = ArrayList<String>()
        val idxMap = IntArray(palette.size) { -1 }
        // air 固定占 0
        newPalette.add("minecraft:air")
        palette.forEachIndexed { i, old ->
            val target = mapping[old] ?: old
            if (target == "minecraft:air") {
                idxMap[i] = 0
            } else {
                val existing = newPalette.indexOf(target)
                if (existing >= 0) idxMap[i] = existing
                else { newPalette.add(target); idxMap[i] = newPalette.size - 1 }
            }
        }
        val out = IntArray(blocks.size)
        for (j in blocks.indices) out[j] = idxMap.getOrElse(blocks[j]) { 0 }
        return Blueprint(name, sizeX, sizeY, sizeZ, newPalette, out, subRegions)
    }

    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

/** 投影文件的子区域（Region）：相对蓝图的包围盒 + 原名 */
data class SubRegion(
    val name: String,
    val x: Int, val y: Int, val z: Int,
    val sizeX: Int, val sizeY: Int, val sizeZ: Int,
)

/** 统计信息（UI 用） */
fun Blueprint.stats(): Triple<Int, Int, Int> = Triple(sizeX, sizeY, sizeZ)

/**
 * .bpb 二进制序列化：
 * [magic "BTRB"][ver u8][nameLen u16][name utf8][sx u16][sy u16][sz u16]
 * [paletteLen u16]{[len u16][name utf8]}...
 * [rleLen u32]{[paletteIdx varint u32][runLen varint u32]}...
 */
object BlueprintCodec {

    private val MAGIC = "BTRB".toByteArray(Charsets.US_ASCII)

    fun encode(bp: Blueprint): ByteArray {
        val out = java.io.ByteArrayOutputStream(bp.blockCount / 4 + 256)
        out.write(MAGIC)
        out.write(1)
        writeUtf16(out, bp.name)
        writeU16(out, bp.sizeX); writeU16(out, bp.sizeY); writeU16(out, bp.sizeZ)
        writeU16(out, bp.palette.size)
        bp.palette.forEach { writeUtf16(out, it) }

        // RLE 压缩（YZX 顺序 + air 占多数，压缩比高）
        val rle = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < bp.blocks.size) {
            val v = bp.blocks[i]
            var run = 1
            while (i + run < bp.blocks.size && bp.blocks[i + run] == v) run++
            writeVarint(rle, v)
            writeVarint(rle, run)
            i += run
        }
        val rleBytes = rle.toByteArray()
        val lenBuf = java.nio.ByteBuffer.allocate(4)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(rleBytes.size).array()
        out.write(lenBuf)
        out.write(rleBytes)
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray, fallbackName: String = "未命名"): Blueprint {
        val buf = java.nio.ByteBuffer.wrap(bytes)
        val magic = ByteArray(4).also { buf.get(it) }
        require(String(magic, Charsets.US_ASCII) == "BTRB") { "不是有效的 .bpb 蓝图文件" }
        val ver = buf.get().toInt()
        require(ver == 1) { "不支持的蓝图版本: $ver" }
        val name = readUtf16(buf)
        val sx = readU16(buf); val sy = readU16(buf); val sz = readU16(buf)
        val palLen = readU16(buf)
        val palette = ArrayList<String>(palLen)
        repeat(palLen) { palette.add(readUtf16(buf)) }
        if (palette.isEmpty()) palette.add("minecraft:air")

        // rleLen 用显式小端（ByteBuffer 默认大端，与 encode 的 putInt LE 不对称会导致负数）
        // rleLen 是 RLE 段的字节数（校验用）；按剩余字节解码（每条 = 索引 varint + 游程 varint）
        val rleLen = java.nio.ByteBuffer.wrap(
            ByteArray(4).also { buf.get(it) }
        ).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        require(rleLen == buf.remaining()) { "RLE 段长度不符" }
        val blocks = IntArray(sx * sy * sz)
        var pos = 0
        while (buf.remaining() > 0 && pos < blocks.size) {
            val v = readVarint(buf)
            val run = readVarint(buf)
            blocks.fill(v, pos, (pos + run).coerceAtMost(blocks.size))
            pos += run
        }
        require(pos == blocks.size) { "RLE 数据长度不符: $pos / ${blocks.size}" }
        return Blueprint(name.ifEmpty { fallbackName }, sx, sy, sz, palette, blocks)
    }

    // ---------- 变长编码 ----------
    private fun writeVarint(out: java.io.ByteArrayOutputStream, v: Int) {
        var x = v
        while (true) {
            if (x and 0x7F.inv() == 0) { out.write(x); return }
            out.write((x and 0x7F) or 0x80)
            x = x ushr 7
        }
    }

    private fun readVarint(buf: java.nio.ByteBuffer): Int {
        var result = 0; var shift = 0
        while (true) {
            val b = buf.get().toInt() and 0xFF
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            require(shift <= 28) { "varint 过长" }
        }
    }

    private fun writeU16(out: java.io.ByteArrayOutputStream, v: Int) {
        require(v in 0..0xFFFF) { "u16 溢出: $v" }
        out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
    }

    private fun readU16(buf: java.nio.ByteBuffer): Int {
        val b0 = buf.get().toInt() and 0xFF
        val b1 = buf.get().toInt() and 0xFF
        return b0 or (b1 shl 8)   // 与 writeU16 一致：小端（不能用 buf.short，默认大端）
    }

    private fun writeUtf16(out: java.io.ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeU16(out, b.size); out.write(b)
    }

    private fun readUtf16(buf: java.nio.ByteBuffer): String {
        val len = readU16(buf)
        val arr = ByteArray(len).also { buf.get(it) }
        return String(arr, Charsets.UTF_8)
    }
}
