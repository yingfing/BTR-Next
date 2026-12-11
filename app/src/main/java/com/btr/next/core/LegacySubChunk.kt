package com.btr.next.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 旧版定长布局（版本字节 1~4，对应原版 V1_1_TerrainChunkData 等）。
 *
 * V1.1 布局:
 * [ver:1][blockIds:4096][meta:2048][skyLight:2048]
 * V1.0 布局:
 * [ver:1][blockIds:4096][meta:2048][skyLight:2048][blockLight:2048]
 * v0.9 及更早: 128 高整段，另行兼容处理。
 */
class LegacySubChunk(
    private val version: Int,
    data: ByteArray,
    override val yBase: Int,
) : SubChunk {

    private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private val ids: ByteArray
    private val meta: ByteArray

    init {
        val p = 1
        val idLen = 4096
        val metaLen = 2048
        ids = buf.array().copyOfRange(p, p + idLen)
        meta = buf.array().copyOfRange(p + idLen, p + idLen + metaLen)
    }

    private fun idx(x: Int, y: Int, z: Int) = ((x and 15) shl 8) or ((z and 15) shl 4) or (y and 15)

    override fun blockName(x: Int, y: Int, z: Int): String? {
        val id = ids[idx(x, y, z)].toInt() and 0xFF
        // 旧版只有数字 ID：通过遗留映射表转成注册名（BlockColorTable 提供反向兼容）
        return BlockColorTable.legacyName(id) ?: "minecraft:legacy_$id"
    }
}
