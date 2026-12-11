package com.btr.next.core

/**
 * 子区块统一接口：无论旧版定长布局还是新版调色板布局，
 * 渲染器/编辑器只面对「按注册名取方块」这一个抽象。
 */
interface SubChunk {
    /** 该子区块的世界 Y 基准（yIndex * 16；1.18 后 yIndex 可达 23） */
    val yBase: Int

    /** 返回 (x,y,z) 处方块的注册名（如 "minecraft:stone"），越界返回 null */
    fun blockName(x: Int, y: Int, z: Int): String?
}

/**
 * 版本分派工厂 —— 修复黑图的核心入口。
 *
 * 原版 Version 枚举只认 1~4；本工厂额外支持 8/9（调色板格式），
 * 并对未知版本给出诊断信息而不是直接黑屏。
 */
object SubChunkFactory {

    const val UNKNOWN_VERSION = -1

    fun create(versionByte: Int, data: ByteArray, yIndex: Int): SubChunk = when (versionByte) {
        1, 2, 3, 4 -> LegacySubChunk(versionByte, data, yIndex)
        8 -> PaletteSubChunk.decode(data, yBase = yIndex * 16, hasYHeader = false)
        9 -> PaletteSubChunk.decode(data, yBase = -1, hasYHeader = true) // yOffset 在头部，覆盖 yIndex
        UNKNOWN_VERSION -> throw SubChunkFormatException("空数据或无法读取版本字节")
        else -> throw SubChunkFormatException(
            "不支持的子区块版本: $versionByte（原版 Blocktopograph 到 4 为止）"
        )
    }
}

class SubChunkFormatException(msg: String) : Exception(msg)
