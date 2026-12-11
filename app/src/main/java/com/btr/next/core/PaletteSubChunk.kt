package com.btr.next.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ★ 修复「新版地图一片黑」的核心：调色板（palette）子区块格式解析。
 *
 * 格式（bedrock.dev SubChunk records）：
 *  版本 8: [ver:1][layers:1]{ 层... }
 *  版本 9: [ver:1][layers:1][yOffset:1]{ 层... }   —— 1.18+，16×24×16
 *
 *  每层 = [bitsPerBlock:1] + 位压缩索引(4096 个, 32bit LE 字打包) + 调色板 NBT(小端, Compound)
 *
 *  位压缩：每个 32 位字容纳 floor(32/bits) 个索引，LSB 在前；
 *          字内若有填充位（32 % bits != 0）则该槽位跳过。
 *  调色板数量不显式存储，由「层剩余字节 ÷ NBT 记录」推断。
 */
class PaletteSubChunk private constructor(
    private val layers: List<Layer>,
    override val yBase: Int,
) : SubChunk {

    /** 仅供测试/调试读取层内容 */
    @Suppress("unused")
    fun layerAt(i: Int): Layer? = layers.getOrNull(i)

    class Layer(val bits: Int, val indices: IntArray, val palette: List<Map<String, Any>>) {
        fun blockAt(index: Int): String {
            val pal = palette.getOrNull(index) ?: return "minecraft:air"
            return pal["name"] as? String ?: "minecraft:air"
        }
    }

    // 方块索引: (x<<8)|(z<<4)|y，y 为子区块内 0..15
    private fun idx(x: Int, y: Int, z: Int) = ((x and 15) shl 8) or ((z and 15) shl 4) or (y and 15)

    override fun blockName(x: Int, y: Int, z: Int): String? {
        val wy = y - yBase          // 世界 Y → 子区块内 Y
        if (wy < 0 || wy > 15) return null
        // 1.18 世界高度 384：优先取最低层（实际方块所在层）
        for (layer in layers) {
            // 方块索引 → 位压缩数组 → 调色板下标 → 方块名（两段映射缺一不可）
            val name = layer.blockAt(layer.indices[idx(x, wy, z)])
            if (name != "minecraft:air" || layers.size == 1) return name
        }
        return "minecraft:air"
    }

    companion object {

        fun decode(data: ByteArray, yBase: Int, hasYHeader: Boolean): PaletteSubChunk {
            val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val version = buf.get().toInt() and 0xFF
            val layerCount = buf.get().toInt() and 0xFF
            var base = yBase

            if (hasYHeader) {
                val yOffset = buf.get().toInt() and 0xFF // 0..23，世界高度 384
                base = yOffset * 16
                require(version == 9) { "带 y 头的必须是版本 9，实际: $version" }
            } else {
                require(version == 8) { "无 y 头的必须是版本 8，实际: $version" }
            }

            val layers = ArrayList<Layer>(layerCount)
            repeat(layerCount) {
                var bits = buf.get().toInt() and 0xFF
                // 存储值按 2 对齐（1/2/4/6/8/16），保险归一化
                if (bits != 1 && bits != 2 && bits != 4 && bits != 6 && bits != 8 && bits != 16) {
                    bits = (bits + 1) and 0xFE
                }

                val blocksPerWord = 32 / bits
                val wordCount = (4096 + blocksPerWord - 1) / blocksPerWord
                val indices = IntArray(4096)
                val mask = (1 shl bits) - 1

                var outIdx = 0
                repeat(wordCount) {
                    if (outIdx >= 4096) return@repeat
                    val word = buf.int // 32bit little-endian
                    var shift = 0
                    while (shift + bits <= 32 && outIdx < 4096) {
                        indices[outIdx++] = (word shr shift) and mask
                        shift += bits
                    }
                }

                // 调色板：小端 NBT Compound（标签字节恒为 10），逐条解析。
                // 层与层的边界判定：层头(bitsPerBlock ∈ {1,2,4,6,8,16})永远不会是 10，
                // 因此「下一字节 != 10」即本层调色板结束 —— 这同时兼容单层与多层子区块。
                val palette = ArrayList<Map<String, Any>>(mask + 1)
                val reader = Nbt.Reader(buf, littleEndian = true)
                while (reader.peekNextTag() == 10) {
                    palette.add(reader.readRootCompound().second)
                }
                layers.add(Layer(bits, indices, palette))
            }
            return PaletteSubChunk(layers, base)
        }
    }
}
