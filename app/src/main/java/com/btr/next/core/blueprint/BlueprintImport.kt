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
        paletteMap.forEach { (k, v) -> if (v is Int) names[v] = k as String }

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

    /** 按扩展名自动选择导入器；未知扩展名尝试嗅探（gzip → schem / LE NBT magic → mcstructure） */
    fun fromFile(fileName: String, bytes: ByteArray): Blueprint {
        val base = fileName.substringBeforeLast('.')
        return when {
            fileName.endsWith(".mcstructure", true) ->
                fromMcStructure(bytes, base)
            fileName.endsWith(".schem", true) || fileName.endsWith(".schematic", true) ->
                fromSchem(bytes, base)
            fileName.endsWith(".bpb", true) ->
                BlueprintCodec.decode(bytes, base)
            isMcStructure(bytes) -> fromMcStructure(bytes, base)
            else -> fromSchem(bytes, base)
        }
    }

    private fun isMcStructure(bytes: ByteArray): Boolean =
        bytes.size > 8 && bytes[0].toInt() == 10 // LE NBT 根 Compound，schem 是 gzip(0x1F 0x8B)
}
