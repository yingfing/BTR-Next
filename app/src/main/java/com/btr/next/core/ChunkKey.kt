package com.btr.next.core

/**
 * 区块键编码 —— 与原版 WorldData.getChunkDataKey 逻辑一致（逆向自 MCPE 存档格式）。
 *
 * 主世界: [X:i32le][Z:i32le][Tag:u8]                    (+ 子区块号)
 * 其他维度: [X:i32le][Z:i32le][Dim:i32le][Tag:u8]       (+ 子区块号)
 */
enum class ChunkTag(val id: Int) {
    DATA_2D(0x2D),
    DATA_2D_LEGACY(0x2E),
    TERRAIN(0x2F),
    LEGACY_TERRAIN(0x30),
    BLOCK_ENTITY(0x31),
    ENTITY(0x32),
    PENDING_TICKS(0x33),
    BLOCK_EXTRA_DATA(0x34),
    BIOME_STATE(0x35),
    VERSION(0x76),
    FINALIZATION(0x36); // 新版使用的 finalization 记录

    companion object {
        fun from(id: Int): ChunkTag? = entries.firstOrNull { it.id == id }
    }
}

object ChunkKey {

    fun build(
        x: Int, z: Int,
        tag: ChunkTag,
        dimensionId: Int = 0,
        subChunkIndex: Int? = null,
    ): ByteArray {
        val withSub = subChunkIndex != null
        val out = if (dimensionId == 0) ByteArray(if (withSub) 10 else 9)
                  else ByteArray(if (withSub) 14 else 13)
        putIntLe(out, 0, x)
        putIntLe(out, 4, z)
        var p = 8
        if (dimensionId != 0) { putIntLe(out, 8, dimensionId); p = 12 }
        out[p++] = tag.id.toByte()
        if (withSub) out[p] = subChunkIndex!!.toByte()
        return out
    }

    private fun putIntLe(b: ByteArray, off: Int, v: Int) {
        b[off] = v.toByte(); b[off + 1] = (v shr 8).toByte()
        b[off + 2] = (v shr 16).toByte(); b[off + 3] = (v shr 24).toByte()
    }
}
