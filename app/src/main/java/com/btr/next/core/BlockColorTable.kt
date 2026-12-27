package com.btr.next.core

/**
 * 方块注册名 → 颜色映射。
 *
 * 关键认知（黑图的第二个根因）：1.16+ 存档不再存数字方块 ID，只存注册名 + 状态。
 * 旧版渲染器拿着「数字 ID → 颜色」的 assets 表去查新版世界，查不到就画黑。
 * 新版统一以注册名为渲染键，旧版数字 ID 通过 legacy 表反向兼容。
 */
object BlockColorTable {

    private fun argb(rgb: Int) = 0xFF000000.toInt() or rgb

    private val colors: Map<String, Int> = mapOf(
        "minecraft:stone" to argb(0x7d7d7d),
        "minecraft:grass_block" to argb(0x5d923b),
        "minecraft:dirt" to argb(0x8b6144),
        "minecraft:sand" to argb(0xdbd3a0),
        "minecraft:sandstone" to argb(0xd9cead),
        "minecraft:water" to argb(0x3f76e4),
        "minecraft:oak_log" to argb(0x6a5432),
        "minecraft:birch_log" to argb(0x6a5432),
        "minecraft:oak_leaves" to argb(0x489530),
        "minecraft:birch_leaves" to argb(0x489530),
        "minecraft:spruce_log" to argb(0x3b2f16),
        "minecraft:bedrock" to argb(0x333333),
        "minecraft:gravel" to argb(0x847e77),
        "minecraft:coal_ore" to argb(0x393939),
        "minecraft:iron_ore" to argb(0xaf8e77),
        "minecraft:gold_ore" to argb(0xfcee4b),
        "minecraft:diamond_ore" to argb(0x5decf5),
        "minecraft:redstone_ore" to argb(0xd63927),
        "minecraft:lapis_ore" to argb(0x1a4fb0),
        "minecraft:ice" to argb(0xa0c2f8),
        "minecraft:packed_ice" to argb(0xa0c2f8),
        "minecraft:snow" to argb(0xf0fbfb),
        "minecraft:obsidian" to argb(0x120d1c),
        "minecraft:cobblestone" to argb(0x7a7a7a),
        "minecraft:andesite" to argb(0x888888),
        "minecraft:diorite" to argb(0x888888),
        "minecraft:granite" to argb(0x888888),
        "minecraft:deepslate" to argb(0x48474a),
        "minecraft:netherrack" to argb(0x722026),
        "minecraft:end_stone" to argb(0xdbdf9c),
    )

    private val legacy: Map<Int, Int> = mapOf(
        0 to 0, 1 to argb(0x7d7d7d), 2 to argb(0x5d923b), 3 to argb(0x8b6144),
        4 to argb(0x7a7a7a), 7 to argb(0x333333), 8 to argb(0x3f76e4), 9 to argb(0x3f76e4),
        12 to argb(0xdbd3a0), 13 to argb(0x847e77), 14 to argb(0xaf8e77), 15 to argb(0x7d7d7d),
        16 to argb(0x393939), 17 to argb(0x6a5432), 18 to argb(0x489530), 24 to argb(0xd9cead),
        49 to argb(0x120d1c), 56 to argb(0x5decf5), 73 to argb(0xd63927),
    )

    private val legacyNames: Map<Int, String> = mapOf(
        0 to "minecraft:air", 1 to "minecraft:stone", 2 to "minecraft:grass_block",
        3 to "minecraft:dirt", 4 to "minecraft:cobblestone", 7 to "minecraft:bedrock",
        8 to "minecraft:water", 9 to "minecraft:water", 12 to "minecraft:sand",
        13 to "minecraft:gravel", 14 to "minecraft:iron_ore", 15 to "minecraft:stone",
        16 to "minecraft:coal_ore", 17 to "minecraft:oak_log", 18 to "minecraft:oak_leaves",
        24 to "minecraft:sandstone", 49 to "minecraft:obsidian", 56 to "minecraft:diamond_ore",
        73 to "minecraft:redstone_ore"
    )

    fun colorOf(name: String): Int = colors[name.substringBefore('[')] ?: argb(0x000000)

    /** 带兜底色版本（建筑 3D 预览里未知方块显示中灰而不是黑） */
    fun colorOf(name: String, default: Int): Int =
        colors[name.substringBefore('[')] ?: default
    fun legacyName(id: Int): String? = legacyNames[id]

    /** 已知可识别（非未知黑）的方块数 */
    val knownCount: Int get() = colors.size
}
