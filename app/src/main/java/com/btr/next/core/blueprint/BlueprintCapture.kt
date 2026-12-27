package com.btr.next.core.blueprint

import com.btr.next.core.ChunkKey
import com.btr.next.core.ChunkTag
import com.btr.next.core.LevelDbStore
import com.btr.next.core.PaletteSubChunk

/**
 * 蓝图截取器 —— 解决「基岩手机版没有结构方块导出」的根本痛点。
 *
 * 手机版结构方块只能存档内保存/加载，拿不到 .mcstructure 文件。
 * 本功能直接从存档读取任意长方体区域的方块，生成蓝图 ——
 * 即竞品的招牌功能「把你的建筑在不同世界之间搬运」，且不依赖任何游戏内机制。
 *
 * 用法：在地图页选两个角坐标（或从游戏中目测报坐标）→ 截取 → 得到 .bpb 蓝图 →
 * 可在任意其他世界（乃至别人的世界）一键安装。
 */
object BlueprintCapture {

    /**
     * 从存档截取 [x1..x2]×[y1..y2]×[z1..z2] 闭区间区域为蓝图。
     * 空气与截不到的方块（超出维度高度）统一记为 air。
     */
    fun capture(
        db: LevelDbStore, dimension: Int,
        x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int,
        name: String,
    ): Blueprint {
        val minX = x1.coerceAtMost(x2); val maxX = x1.coerceAtLeast(x2)
        val minYc = y1.coerceAtMost(y2); val maxYc = y1.coerceAtLeast(y2)
        val minZ = z1.coerceAtMost(z2); val maxZ = z1.coerceAtLeast(z2)
        val sx = maxX - minX + 1; val sy = maxYc - minYc + 1; val sz = maxZ - minZ + 1
        require(sx * sy * sz <= 16_000_000) { "区域过大（${sx}×$sy×$sz），上限 1600 万方块" }

        val worldMinY = when (dimension) { 0 -> -64; else -> 0 }
        val names = mutableListOf("minecraft:air")
        val nameIndex = HashMap<String, Int>().apply { this["minecraft:air"] = 0 }
        val blocks = IntArray(sx * sy * sz)

        // 子区块解码缓存：同 (cx,cz,subIndex) 只解码一次
        val cache = HashMap<Long, PaletteSubChunk?>()

        for (x in 0 until sx) for (y in 0 until sy) for (z in 0 until sz) {
            val wx = minX + x; val wy = minYc + y; val wz = minZ + z
            val subIndex = (wy - worldMinY).floorDiv(16)
            val palIdx = if (subIndex !in 0..23) 0 else {
                val sub = cache.getOrPut(subKey(dimension, wx.floorDiv(16), wz.floorDiv(16), subIndex)) {
                    decodeSub(db, dimension, wx.floorDiv(16), wz.floorDiv(16), subIndex, worldMinY)
                }
                val layer = sub?.layerAt(0)
                if (sub == null || layer == null) 0 else {
                    val pos = ((wx.and(15)) shl 8) or ((wz.and(15)) shl 4) or (wy.and(15))
                    val n = layer.blockAt(layer.indices[pos])
                    if (n == "minecraft:air") 0 else nameIndex.getOrPut(n) {
                        names.add(n); names.size - 1
                    }
                }
            }
            blocks[(x * sy + y) * sz + z] = palIdx
        }
        return Blueprint(name, sx, sy, sz, names.toList(), blocks)
    }

    private fun subKey(dim: Int, cx: Int, cz: Int, sub: Int): Long =
        (dim.toLong() and 0xFF) shl 56 or
            ((cx.toLong() and 0xFFFFF) shl 36) or
            ((cz.toLong() and 0xFFFFF) shl 16) or
            (sub.toLong() and 0xFFFF)

    private fun decodeSub(
        db: LevelDbStore, dimension: Int, cx: Int, cz: Int, subIndex: Int, worldMinY: Int,
    ): PaletteSubChunk? {
        val raw = db.get(ChunkKey.build(cx, cz, ChunkTag.TERRAIN, dimension, subIndex)) ?: return null
        val version = raw[0].toInt() and 0xFF
        return runCatching {
            when (version) {
                8 -> PaletteSubChunk.decode(raw, subIndex * 16 + worldMinY, hasYHeader = false)
                9 -> PaletteSubChunk.decode(raw, 0, hasYHeader = true)
                else -> null // 旧版 legacy 格式暂不参与截取（1.18+ 存档不受影响）
            }
        }.getOrNull()
    }
}
