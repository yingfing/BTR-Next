package com.btr.next.core.blueprint

import com.btr.next.core.Nbt
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * 外部建筑格式导入器 —— 让 BTR Next 直接吃下两大生态的存量内容：
 *
 * 1. .mcstructure —— 基岩版「结构方块」导出格式（LE NBT）：
 *    format_version:int, size:[int×3], structure_world_origin:[int×3],
 *    palette.default.block_palette:[{name,states,version}], palette.default.block_indices:[[int...],[int...]]
 *    （两层索引：layer0 主层 / layer1 水体层；-1 表示不放置）
 *
 * 2. .schem —— Sponge Schematic v2/v3（gzip + BE NBT，WorldEdit / FAWE 全生态通用）：
 *    Width/Height/Length:int, Palette:{名称→下标}, BlockData:byte[](变长 varint)
 *    v3 还在根下多包一层 Schematic/Compound —— 兼容处理。
 */
object BlueprintImport {

    // ---------- .mcstructure ----------

    fun fromMcStructure(bytes: ByteArray, name: String): Blueprint {
        val root = Nbt.readCompoundLe(bytes)

        val size = (root["size"] as? List<*>)?.map { (it as Int) }
            ?: throw IllegalArgumentException("缺少 size")
        val (sx, sy, sz) = Triple(size[0], size[1], size[2])

        val paletteNode = ((root["palette"] as? Map<*, *>)?.get("default") as? Map<*, *>)
            ?: throw IllegalArgumentException("缺少 palette.default")
        val blockPalette = paletteNode["block_palette"] as? List<*>
            ?: throw IllegalArgumentException("缺少 block_palette")
        val indices = (paletteNode["block_indices"] as? List<*>)?.filterIsInstance<List<*>>()
            ?: throw IllegalArgumentException("缺少 block_indices")

        // 调色板 → 注册名（结构方块格式无数据值，方块状态全在 states 里，取注册名即可）
        val names = ArrayList<String>(blockPalette.size + 1).apply { add("minecraft:air") }
        blockPalette.forEach { entry ->
            val e = entry as Map<*, *>
            names.add(e["name"] as String)
        }

        // 主层索引 → 统一调色板；水体层（layer1）里的 water 也合并进来（防止鱼缸/河道丢水）
        val blocks = IntArray(sx * sy * sz)
        val layer0 = indices[0]
        val layer1: List<*> = indices.getOrNull(1) ?: emptyList<Any>()
        val waterIdx = names.indexOfFirst { it == "minecraft:water" }
        for (i in blocks.indices) {
            val main = layer0[i] as Int
            val extra = (layer1.getOrNull(i) as? Int) ?: -1
            blocks[i] = when {
                main >= 0 && extra >= 0 && extra != -1 && names[main] == "minecraft:air" && waterIdx >= 0 ->
                    waterIdx            // 主层空气 + 水层有水 → 放水
                main >= 0 -> main + 1  // 调色板整体后移 1（我们的 0 恒为 air）
                else -> 0              // -1 = 不放置 → air
            }
        }
        return Blueprint(name, sx, sy, sz, names, blocks)
    }

    // ---------- .schem (Sponge v2/v3) ----------

    fun fromSchem(bytes: ByteArray, name: String): Blueprint {
        val root = decompressAndRead(bytes)

        // v3 把数据包在 "Schematic" 子 Compound 里
        val s: Map<*, *> = (root["Schematic"] as? Map<*, *>) ?: root
        val w = s["Width"] as? Int ?: throw IllegalArgumentException("缺少 Width")
        val h = s["Height"] as? Int ?: throw IllegalArgumentException("缺少 Height")
        val l = s["Length"] as? Int ?: throw IllegalArgumentException("缺少 Length")

        val paletteMap = (s["Palette"] as? Map<*, *>)
            ?: throw IllegalArgumentException("缺少 Palette")
        // Sponge 调色板：注册名 → 下标。反排得到 下标 → 注册名
        val maxIdx = paletteMap.values.filterIsInstance<Int>().maxOrNull() ?: 0
        val names = arrayOfNulls<String>(maxIdx + 1)
        paletteMap.forEach { (k, v) ->
            if (v is Int) {
                // Sponge 调色板键可能带内联状态：minecraft:wool[color=red] —— 拆出属性做颜色映射
                val raw = k as String
                val namePart = raw.substringBefore('[')
                val props = raw.substringAfter('[', "").removeSuffix("]")
                    .split(',').filter { '=' in it }
                    .associate { it.substringBefore('=') to it.substringAfter('=') }
                    .takeIf { it.isNotEmpty() }
                names[v] = BlockNameMap.canonical(namePart, props)
            }
        }

        // BlockData：varint（7bit/字节，LSB 优先），与我们的 .bpb varint 同规则
        val data = s["BlockData"] as? ByteArray ?: throw IllegalArgumentException("缺少 BlockData")
        val blocks = IntArray(w * h * l)
        var pos = 0
        var i = 0
        while (i < blocks.size && pos < data.size) {
            var result = 0; var shift = 0
            while (true) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            // Sponge 用 -1 表示结构空（DataFixerUpper 版本可能带符号偏移，v2 直接是 id）
            blocks[i++] = result.takeIf { it >= 0 && names.getOrNull(it) != null } ?: 0
        }

        // 统一调色板：0=air，其余按出现顺序映射
        return normalize(name, w, h, l, blocks, names)
    }

    // ---------- .litematic (Litematica 投影原理图，gzip + BE NBT) ----------

    /**
     * 格式要点（与 litematica/litemapy 实现核对过）：
     *  root["Regions"] = Compound{ 区域名 → 区域Compound }
     *  区域：Position{x,y,z}（可为负）、Size{x,y,z}（可为负）、BlockStatePalette:[{Name,...}]、
     *        BlockStates: LongArray（LitematicaBitArray 打包）
     *  打包：nbits = max(ceil(log2(palette.size)), 2)；第 i 项占第 [i*nbits, (i+1)*nbits) 位，
     *        从 LongArray 的最低位起连续排布（可跨 long 边界，LSB 优先）
     *  索引：ind = (y * |W*L|) + z * |W| + x（y 最外层，x 最内层）
     *  palette 下标 0 恒为 air。
     * 多区域投影：合并进整体包围盒，并把每个 Region 记录为 SubRegion 供 UI 单独查看/安装。
     */
    fun fromLitematic(bytes: ByteArray, name: String): Blueprint {
        val root = decompressAndRead(bytes)
        val regionsNode = root["Regions"] as? Map<*, *>
            ?: (root["SubRegions"] as? List<*>)
                ?.mapIndexed { i, v -> i.toString() to v }?.toMap()
            ?: throw IllegalArgumentException("缺少 Regions（不是有效的 .litematic）")

        data class Reg(val name: String, val ox: Int, val oy: Int, val oz: Int, val sx: Int, val sy: Int, val sz: Int,
                       val raw: IntArray, val names: List<String>)

        val parsed = ArrayList<Reg>()
        for (entry in regionsNode.entries) {
            val rname = entry.key
            val rv = entry.value
            val reg = rv as? Map<*, *> ?: continue
            val pos = reg["Position"] as? Map<*, *> ?: continue
            val size = reg["Size"] as? Map<*, *> ?: continue
            val px = (pos["x"] as? Int) ?: 0; val py = (pos["y"] as? Int) ?: 0; val pz = (pos["z"] as? Int) ?: 0
            val w = (size["x"] as? Int) ?: 0; val h = (size["y"] as? Int) ?: 0; val l = (size["z"] as? Int) ?: 0
            if (w == 0 || h == 0 || l == 0) continue
            val aw = kotlin.math.abs(w); val ah = kotlin.math.abs(h); val al = kotlin.math.abs(l)
            // 尺寸为负时，区域实际原点在 pos + size + 1（litemapy 的坐标换算规则）
            val bx = if (w < 0) px + w + 1 else px
            val by = if (h < 0) py + h + 1 else py
            val bz = if (l < 0) pz + l + 1 else pz

            val pal = reg["BlockStatePalette"] as? List<*> ?: throw IllegalArgumentException("区域缺少 BlockStatePalette")
            val names = pal.map { entry ->
                val e = entry as Map<*, *>
                BlockNameMap.canonical((e["Name"] as? String) ?: "minecraft:air", e["Properties"] as? Map<*, *>)
            }
            val longs = reg["BlockStates"] as? LongArray ?: throw IllegalArgumentException("区域缺少 BlockStates")
            val nbits = maxOf(32 - Integer.numberOfLeadingZeros((names.size - 1).coerceAtLeast(1)), 2)

            val raw = IntArray(aw * ah * al)
            for (i in raw.indices) {
                val startOff = i.toLong() * nbits
                val startArr = (startOff shr 6).toInt()
                val endArr = (((i + 1).toLong() * nbits - 1) shr 6).toInt()
                val startBit = (startOff and 0x3F).toInt()
                var v: Long
                if (startArr == endArr) {
                    v = longs[startArr] ushr startBit
                } else {
                    val endOff = 64 - startBit
                    v = (longs[startArr] ushr startBit) or (longs[endArr] shl endOff)
                }
                val idx = (v.toInt() and ((1 shl nbits) - 1))
                // ind = (y*|W*L|) + z*|W| + x → 转成 X→Y→Z 行主序
                val x = i % aw; val z = (i / aw) % al; val y = i / (aw * al)
                raw[(x * ah + y) * al + z] = idx
            }
            parsed.add(Reg((rname ?: "region").toString(), bx, by, bz, aw, ah, al, raw, names))
        }
        if (parsed.isEmpty()) throw IllegalArgumentException("投影中没有任何有效区域")

        // 合并到整体包围盒
        val minX = parsed.minOf { it.ox }; val minY = parsed.minOf { it.oy }; val minZ = parsed.minOf { it.oz }
        val maxX = parsed.maxOf { it.ox + it.sx - 1 }
        val maxY = parsed.maxOf { it.oy + it.sy - 1 }
        val maxZ = parsed.maxOf { it.oz + it.sz - 1 }
        val w = maxX - minX + 1; val h = maxY - minY + 1; val l = maxZ - minZ + 1
        if (w.toLong() * h.toLong() * l.toLong() > 64_000_000) throw IllegalArgumentException("投影体积过大")

        // 全局调色板：0=air，其余按首次出现合并
        val palette = ArrayList<String>().apply { add("minecraft:air") }
        val subRegions = ArrayList<SubRegion>()
        val out = IntArray(w * h * l) // 默认 0 = air
        for (r in parsed) {
            // 区域内局部调色板 → 全局调色板
            val remap = IntArray(r.names.size)
            for (i in r.names.indices) {
                remap[i] = when (r.names[i]) {
                    "minecraft:air", "minecraft:structure_void" -> 0
                    else -> {
                        val g = palette.indexOf(r.names[i]).let { if (it >= 0) it else { palette.add(r.names[i]); palette.size - 1 } }
                        g
                    }
                }
            }
            for (x in 0 until r.sx) for (y in 0 until r.sy) for (z in 0 until r.sz) {
                val v = remap[r.raw[(x * r.sy + y) * r.sz + z]]
                if (v != 0) out[((r.ox - minX + x) * h + (r.oy - minY + y)) * l + (r.oz - minZ + z)] = v
            }
            subRegions.add(SubRegion(r.name, r.ox - minX, r.oy - minY, r.oz - minZ, r.sx, r.sy, r.sz))
        }
        return Blueprint(name, w, h, l, palette, out, subRegions)
    }

    // ---------- .nbt (Java 版结构方块导出，gzip + BE NBT) ----------

    /**
     * Java 版结构方块：size:[int×3], palette:[{Name,Properties}], block_indices:[[...],[...]]，
     * 与基岩 .mcstructure 同构但为 BE NBT、调色板键名是大写 Name。
     */
    fun fromNbtStructure(bytes: ByteArray, name: String): Blueprint {
        val root = decompressAndRead(bytes)
        val size = (root["size"] as? List<*>)?.filterIsInstance<Int>() ?: throw IllegalArgumentException("缺少 size")
        if (size.size < 3) throw IllegalArgumentException("size 不完整")
        val (sx, sy, sz) = Triple(size[0], size[1], size[2])
        val blockPalette = root["palette"] as? List<*> ?: throw IllegalArgumentException("缺少 palette")
        val indices = (root["block_indices"] as? List<*>)?.filterIsInstance<List<*>>()
            ?: throw IllegalArgumentException("缺少 block_indices")

        val names = ArrayList<String>(blockPalette.size + 1).apply { add("minecraft:air") }
        blockPalette.forEach { entry ->
            val e = entry as Map<*, *>
            names.add(BlockNameMap.canonical((e["Name"] as? String) ?: "minecraft:air", e["Properties"] as? Map<*, *>))
        }

        // Java 结构模板索引顺序：y 外层 → z → x 最内（与基岩的 X-Y-Z 不同！）
        // i → x = i % sx, z = (i / sx) % sz, y = i / (sx * sz)
        val blocks = IntArray(sx * sy * sz)
        val layer0 = indices[0]
        val layer1: List<*> = indices.getOrNull(1) ?: emptyList<Any>()
        val waterIdx = names.indexOfFirst { it == "minecraft:water" }
        for (i in layer0.indices) {
            val x = i % sx; val z = (i / sx) % sz; val y = i / (sx * sz)
            val outI = (x * sy + y) * sz + z
            val main = (layer0.getOrNull(i) as? Int) ?: -1
            val extra = (layer1.getOrNull(i) as? Int) ?: -1
            blocks[outI] = when {
                main >= 0 && extra >= 0 && names.getOrNull(main) == "minecraft:air" && waterIdx >= 0 -> waterIdx
                main >= 0 -> main + 1
                else -> 0
            }
        }
        return Blueprint(name, sx, sy, sz, names, blocks)
    }

    /** 把「下标→名称(可能 null)」数组规整成 Blueprint：输出调色板 0 恒为 air，air/void 一律映射 0 */
    private fun normalize(
        name: String, w: Int, h: Int, l: Int,
        raw: IntArray, rawNames: Array<String?>,
    ): Blueprint {
        val palette = ArrayList<String>().apply { add("minecraft:air") }
        val remap = HashMap<Int, Int>()
        raw.forEach { r ->
            if (remap.containsKey(r)) return@forEach
            val srcName = rawNames.getOrNull(r)
            remap[r] = when {
                srcName == null -> 0
                srcName == "minecraft:air" || srcName == "minecraft:structure_void" -> 0
                else -> { palette.add(srcName); palette.size - 1 }
            }
        }
        val out = IntArray(raw.size) { remap.getValue(raw[it]) }
        return Blueprint(name, w, h, l, palette, out)
    }

    private fun decompressAndRead(bytes: ByteArray): MutableMap<String, Any> {
        val raw = runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).readBytes() }
            .getOrDefault(bytes) // 未压缩的 .schem 也兜底接受
        return Nbt.readCompoundBe(raw)
    }

    // ---------- 文件类型分派 ----------

    /** 按扩展名自动选择导入器；未知扩展名尝试嗅探（gzip → litematic/schem/nbt，LE NBT magic → mcstructure） */
    fun fromFile(fileName: String, bytes: ByteArray): Blueprint {
        val base = fileName.substringBeforeLast('.')
        return when {
            fileName.endsWith(".mcstructure", true) ->
                fromMcStructure(bytes, base)
            fileName.endsWith(".schem", true) || fileName.endsWith(".schematic", true) ->
                fromSchem(bytes, base)
            fileName.endsWith(".litematic", true) ->
                fromLitematic(bytes, base)
            fileName.endsWith(".nbt", true) ->
                fromNbtStructure(bytes, base)
            fileName.endsWith(".bpb", true) ->
                BlueprintCodec.decode(bytes, base)
            isMcStructure(bytes) -> fromMcStructure(bytes, base)
            isGzipped(bytes) -> sniffGzipped(bytes, base)
            else -> fromSchem(bytes, base)
        }
    }

    private fun isMcStructure(bytes: ByteArray): Boolean =
        bytes.size > 8 && bytes[0].toInt() == 10 // LE NBT 根 Compound，schem 是 gzip(0x1F 0x8B)

    private fun isGzipped(bytes: ByteArray): Boolean =
        bytes.size > 2 && bytes[0].toInt() == 0x1F && bytes[1].toInt() == 0x8B

    /** gzip 容器里分不清 litematic / schem / 结构方块，解开看根键名 */
    private fun sniffGzipped(bytes: ByteArray, base: String): Blueprint = runCatching {
        val root = decompressAndRead(bytes)
        when {
            root.containsKey("Regions") || root.containsKey("SubRegions") -> fromLitematic(bytes, base)
            root.containsKey("BlockData") || root.containsKey("Schematic") -> fromSchem(bytes, base)
            root.containsKey("block_indices") -> fromNbtStructure(bytes, base)
            else -> fromSchem(bytes, base)
        }
    }.getOrElse { fromSchem(bytes, base) }
}
