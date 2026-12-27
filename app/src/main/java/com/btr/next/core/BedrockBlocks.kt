package com.btr.next.core

import kotlin.math.max

/**
 * 现代基岩（1.18+）方块注册名集合 —— 判断「导入的建筑里有没有我不认识的方块」的依据。
 *
 * 不是完整官方列表，而是覆盖常见建筑方块的高频集合（约 250 个）。
 * 不在表内的名字会被 UI 标为「未识别」，由玩家手动裁决映射到哪里。
 */
object BedrockBlocks {

    val all: Set<String> = buildSet {
        // 基础地形
        addAll(listOf(
            "minecraft:air", "minecraft:stone", "minecraft:granite", "minecraft:polished_granite",
            "minecraft:diorite", "minecraft:polished_diorite", "minecraft:andesite", "minecraft:polished_andesite",
            "minecraft:grass", "minecraft:dirt", "minecraft:coarse_dirt", "minecraft:podzol",
            "minecraft:cobblestone", "minecraft:mossy_cobblestone", "minecraft:bedrock",
            "minecraft:water", "minecraft:flowing_water", "minecraft:lava", "minecraft:flowing_lava",
            "minecraft:sand", "minecraft:red_sand", "minecraft:sandstone", "minecraft:chiseled_sandstone",
            "minecraft:cut_sandstone", "minecraft:smooth_sandstone", "minecraft:red_sandstone",
            "minecraft:chiseled_red_sandstone", "minecraft:cut_red_sandstone", "minecraft:smooth_red_sandstone",
            "minecraft:gravel", "minecraft:clay", "minecraft:snow", "minecraft:ice", "minecraft:packed_ice",
            "minecraft:blue_ice", "minecraft:frosted_ice", "minecraft:iron_ore", "minecraft:gold_ore",
            "minecraft:coal_ore", "minecraft:diamond_ore", "minecraft:redstone_ore", "minecraft:lapis_ore",
            "minecraft:emerald_ore", "minecraft:copper_ore", "minecraft:deepslate", "minecraft:cobbled_deepslate",
            "minecraft:polished_deepslate", "minecraft:deepslate_bricks", "minecraft:deepslate_tiles",
            "minecraft:tuff", "minecraft:calcite", "minecraft:dripstone_block", "minecraft:smooth_basalt",
            "minecraft:obsidian", "minecraft:crying_obsidian", "minecraft:netherrack", "minecraft:soul_sand",
            "minecraft:soul_soil", "minecraft:basalt", "minecraft:polished_basalt", "minecraft:blackstone",
            "minecraft:netherite_block", "minecraft:ancient_debris", "minecraft:quartz_ore", "minecraft:magma",
            "minecraft:glowstone", "minecraft:end_stone", "minecraft:end_stone_bricks", "minecraft:purpur_block",
            "minecraft:mycelium", "minecraft:crimson_nylium", "minecraft:warped_nylium",
        ))
        // 木材家族
        for (wood in listOf("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "crimson", "warped")) {
            addAll(listOf(
                "minecraft:${wood}_log", "minecraft:stripped_${wood}_log", "minecraft:${wood}_wood",
                "minecraft:stripped_${wood}_wood", "minecraft:${wood}_planks", "minecraft:${wood}_leaves",
                "minecraft:${wood}_sapling", "minecraft:${wood}_stairs", "minecraft:${wood}_slab",
            ))
        }
        addAll(listOf(
            "minecraft:oak_pressure_plate", "minecraft:wooden_pressure_plate",
            "minecraft:oak_button", "minecraft:wooden_button", "minecraft:oak_trapdoor", "minecraft:wooden_trapdoor",
            "minecraft:oak_door", "minecraft:wooden_door", "minecraft:oak_fence", "minecraft:fence",
            "minecraft:oak_fence_gate", "minecraft:fence_gate", "minecraft:oak_sign", "minecraft:standing_sign",
            "minecraft:oak_wall_sign", "minecraft:wall_sign", "minecraft:oak_hanging_sign",
        ))
        // 石砖/加工石
        addAll(listOf(
            "minecraft:bricks", "minecraft:stone_bricks", "minecraft:mossy_stone_bricks",
            "minecraft:chiseled_stone_bricks", "minecraft:cracked_stone_bricks", "minecraft:smooth_stone",
            "minecraft:granite_stairs", "minecraft:diorite_stairs", "minecraft:andesite_stairs",
            "minecraft:granite_slab", "minecraft:diorite_slab", "minecraft:andesite_slab",
            "minecraft:deepslate_bricks", "minecraft:deepslate_tiles", "minecraft:polished_deepslate_stairs",
            "minecraft:blackstone_bricks", "minecraft:polished_blackstone", "minecraft:polished_blackstone_bricks",
            "minecraft:quartz_block", "minecraft:smooth_quartz", "minecraft:quartz_bricks",
            "minecraft:prismarine", "minecraft:prismarine_bricks", "minecraft:dark_prismarine",
            "minecraft:sea_lantern", "minecraft:nether_bricks", "minecraft:red_nether_bricks",
            "minecraft:purpur_stairs", "minecraft:purpur_pillar", "minecraft:end_bricks",
            "minecraft:polished_blackstone_wall", "minecraft:cobblestone_wall", "minecraft:mossy_cobblestone_wall",
            "minecraft:brick_stairs", "minecraft:stone_brick_stairs", "minecraft:stone_brick_slab",
            "minecraft:brick_slab", "minecraft:sandstone_stairs", "minecraft:red_sandstone_stairs",
        ))
        // 羊毛/染色系
        for (color in listOf(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black")) {
            addAll(listOf(
                "minecraft:colored_$color", "minecraft:colored_carpet_$color",
                "minecraft:stained_hardened_clay_$color", "minecraft:stained_glass_$color",
                "minecraft:stained_glass_pane_$color", "minecraft:concrete_$color",
                "minecraft:concrete_powder_$color", "minecraft:glazed_terracotta_$color",
            ))
        }
        addAll(listOf(
            "minecraft:hardened_clay", "minecraft:stained_hardened_clay", "minecraft:terracotta",
            "minecraft:glass", "minecraft:tinted_glass", "minecraft:glass_pane",
        ))
        // 常用功能/装饰
        addAll(listOf(
            "minecraft:torch", "minecraft:redstone_torch", "minecraft:soul_torch", "minecraft:lantern",
            "minecraft:soul_lantern", "minecraft:campfire", "minecraft:soul_campfire", "minecraft:candle",
            "minecraft:ladder", "minecraft:vine", "minecraft:glow_lichen", "minecraft:web", "minecraft:web_straight_down",
            "minecraft:crafting_table", "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
            "minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel",
            "minecraft:hopper", "minecraft:dropper", "minecraft:dispenser", "minecraft:observer",
            "minecraft:piston", "minecraft:sticky_piston", "minecraft:piston_head", "minecraft:slime",
            "minecraft:honey_block", "minecraft:hay_block", "minecraft:bookshelf", "minecraft:lectern",
            "minecraft:composter", "minecraft:noteblock", "minecraft:jukebox", "minecraft:bell",
            "minecraft:beacon", "minecraft:shroomlight", "minecraft:respawn_anchor", "minecraft:lodestone",
            "minecraft:enchanting_table", "minecraft:anvil", "minecraft:cauldron", "minecraft:brewing_stand",
            "minecraft:spawner", "minecraft:skull", "minecraft:liker_block", "minecraft:amethyst_block",
            "minecraft:budding_amethyst", "minecraft:copper_block", "minecraft:oxidized_copper",
            "minecraft:cut_copper", "minecraft:cut_copper_stairs", "minecraft:cut_copper_slab",
            "minecraft:moss_block", "minecraft:moss_carpet", "minecraft:azalea", "minecraft:flowering_azalea",
            "minecraft:dirt_with_roots", "minecraft:hanging_roots", "minecraft:big_dripleaf",
            "minecraft:small_dripleaf_block", "minecraft:spore_blossom", "minecraft:cave_vines",
            "minecraft:glow_berries", "minecraft:chorus_plant", "minecraft:chorus_flower",
            "minecraft:sniffer_egg", "minecraft:cherry_leaves", "minecraft:pink_petals",
        ))
        // 植被/农业
        addAll(listOf(
            "minecraft:farmland", "minecraft:grass_path", "minecraft:wheat", "minecraft:carrots",
            "minecraft:potatoes", "minecraft:beetroot", "minecraft:sugar_cane", "minecraft:cactus",
            "minecraft:bamboo", "minecraft:pumpkin", "minecraft:lit_pumpkin", "minecraft:carved_pumpkin",
            "minecraft:melon_block", "minecraft:tallgrass", "minecraft:tall_grass", "minecraft:fern",
            "minecraft:dead_bush", "minecraft:dandelion", "minecraft:poppy", "minecraft:blue_orchid",
            "minecraft:allium", "minecraft:azure_bluet", "minecraft:red_tulip", "minecraft:orange_tulip",
            "minecraft:white_tulip", "minecraft:pink_tulip", "minecraft:oxeye_daisy", "minecraft:cornflower",
            "minecraft:lily_of_the_valley", "minecraft:wither_rose", "minecraft:sunflower", "minecraft:lilac",
            "minecraft:rose_bush", "minecraft:peony", "minecraft:large_fern", "minecraft:double_plant",
            "minecraft:red_mushroom", "minecraft:brown_mushroom", "minecraft:red_mushroom_block",
            "minecraft:brown_mushroom_block", "minecraft:mushroom_stem", "minecraft:lily_pad",
            "minecraft:crimson_fungus", "minecraft:warped_fungus", "minecraft:crimson_roots",
            "minecraft:warped_roots", "minecraft:nether_wart", "minecraft:kelp", "minecraft:seagrass",
            "minecraft:sweet_berry_bush", "minecraft:lever", "minecraft:tripwire_hook", "minecraft:tripwire_wire",
            "minecraft:stone_pressure_plate", "minecraft:heavy_weighted_pressure_plate",
            "minecraft:light_weighted_pressure_plate", "minecraft:oak_standing_sign",
        ))
        // 轨道/交通
        addAll(listOf(
            "minecraft:rail", "minecraft:golden_rail", "minecraft:detector_rail", "minecraft:activator_rail",
            "minecraft:stone_button", "minecraft:polished_blackstone_button", "minecraft:oak_boat",
        ))
        // 门类补充
        for (w in listOf("spruce", "birch", "jungle", "acacia", "dark_oak", "crimson", "warped")) {
            add("minecraft:${w}_door")
        }
        // 台阶（含双台阶别名兜底）
        for (m in listOf("stone", "smooth_stone", "cobblestone", "stone_bricks", "brick_block", "sandstone",
            "red_sandstone", "purpur", "quartz_block", "prismarine", "prismarine_bricks", "dark_prismarine",
            "deepslate_bricks", "deepslate_tiles", "polished_blackstone")) {
            add("minecraft:${m}_double_slab")
        }
        // 玻璃板/楼梯别名兜底
        addAll(listOf("minecraft:glass_pane", "minecraft:monster_egg", "minecraft:silver", "minecraft:reeds"))
    }

    /** 判断是否为已知可识别方块 */
    fun isKnown(name: String): Boolean = name.lowercase() in all

    /** 模糊建议：取同词尾（最后一个 _ 段）匹配的已知方块，最多 5 个 */
    fun suggest(name: String): List<String> {
        val tail = name.substringAfterLast('_')
        val stem = name.substringBeforeLast('_').substringAfterLast('_', name.substringBeforeLast('_'))
        return all.filter { it != name && (it.endsWith("_$tail") || it.endsWith("_$stem")) }
            .sortedByDescending { it.endsWith("_$tail") }
            .take(5)
    }
}
