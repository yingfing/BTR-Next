package com.btr.next.core

/**
 * 区块渲染器：把子区块字节流渲染成 16×16 像素（每方块一像素，俯视）。
 *
 * 与原版差异：
 * - 统一通过 SubChunk.blockName() 取方块，天然支持调色板格式；
 * - 纯 Kotlin 实现，无 Android 依赖，方便单元测试与后续多平台移植。
 */
object ChunkRenderer {

    enum class Mode { SURFACE, CAVE, XRAY, HEIGHTMAP }

    /** 最高子区块索引（1.18 = 23；旧版 = 15）。由仓库按存档实际情况传入。 */
    fun render(
        chunk: ChunkSnapshot,
        mode: Mode,
        topSubChunk: Int,
    ): IntArray {
        val pixels = IntArray(256)
        for (z in 0 until 16) {
            for (x in 0 until 16) {
                pixels[z * 16 + x] = renderColumn(chunk, mode, x, z, topSubChunk)
            }
        }
        return pixels
    }

    private fun renderColumn(
        chunk: ChunkSnapshot,
        mode: Mode,
        x: Int, z: Int,
        topSubChunk: Int,
    ): Int {
        // 从最高子区块向下找到第一个「实心」方块（SURFACE/XRAY/HEIGHTMAP 逻辑）
        for (sc in topSubChunk downTo 0) {
            val sub = chunk.subChunk(sc) ?: continue
            val bottom = sub.yBase
            val yStart = if (mode == Mode.HEIGHTMAP) 15 else 15
            for (wy in bottom + yStart downTo bottom) {
                val name = sub.blockName(x, wy, z) ?: continue
                val id = name.substringBefore('[')
                when {
                    id == "minecraft:air" -> if (mode == Mode.CAVE) {
                        // 洞穴模式：透出下方第一个非空气方块并压暗
                        val below = firstSolidBelow(chunk, x, wy - 1, z)
                        return below?.let { dim(BlockColorTable.colorOf(it), 0.45f) } ?: 0
                    }
                    mode == Mode.XRAY && !isOre(id) -> continue
                    else -> return BlockColorTable.colorOf(name)
                }
            }
        }
        return 0
    }

    private fun firstSolidBelow(chunk: ChunkSnapshot, x: Int, y: Int, z: Int): String? {
        var top = y
        while (top >= 0) {
            val sc = top / 16
            val sub = chunk.subChunk(sc) ?: run { top = sc * 16 - 1; return@run null } ?: continue
            for (wy in top downTo sub.yBase) {
                val name = sub.blockName(x, wy, z)
                if (name != null && name.substringBefore('[') != "minecraft:air") return name
            }
            top = sub.yBase - 1
        }
        return null
    }

    private fun isOre(id: String) = id.endsWith("_ore")

    private fun dim(color: Int, factor: Float): Int {
        val r = ((color shr 16) and 0xFF) * factor
        val g = ((color shr 8) and 0xFF) * factor
        val b = (color and 0xFF) * factor
        return 0xFF000000.toInt() or
            ((r.toInt() and 0xFF) shl 16) or
            ((g.toInt() and 0xFF) shl 8) or
            (b.toInt() and 0xFF)
    }
}

/**
 * 渲染用的区块快照：惰性持有各子区块（由仓库缓存，编辑后定向失效）。
 */
class ChunkSnapshot(
    private val loader: (Int) -> SubChunk?,
) {
    private val cache = HashMap<Int, SubChunk?>()
    fun subChunk(index: Int): SubChunk? = cache.getOrPut(index) { loader(index) }
    fun invalidate(index: Int) = cache.remove(index)
}
