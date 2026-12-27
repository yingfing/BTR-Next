package com.btr.next.core.blueprint

/**
 * 跨版本 / 跨版（Java↔基岩）方块名归一化。
 *
 * 场景：老版本地图的建筑、Java 版 .litematic/.schem，导入到 1.18+ 基岩存档。
 * 不做映射的后果：玩家安装后满地「update!」方块或直接消失。
 *
 * 已知映射（方向统一为：一切来源 → 当前基岩 1.18+ 注册名）：
 *  - Java 扁平化前的旧名：log/log2/planks/leaves/wool...
 *  - Java 与基岩的命名分歧：grass_block→grass、dirt_path→grass_path、
 *    oak_door→wooden_door、oak_fence→fence、oak_sign→standing_sign...
 *  - air 变体：cave_air/void_air/structure_void → air
 *
 * 注意：方块状态（朝向/上半下半/含水）本应用 Properties 重建，当前版本有意
 * 不携带状态（见 Blueprint 调色板设计），楼梯门台阶会保持默认朝向——这是
 * 已知限制，不是本映射能解决的。
 */
object BlockNameMap {

    /** 纯名称映射（无状态歧义的改名） */
    private val renames: Map<String, String> = mapOf(
        // ---- 空气变体 ----
        "minecraft:cave_air" to "minecraft:air",
        "minecraft:void_air" to "minecraft:air",
        // ---- Java 扁平化前旧名（1.13 前的 .schem/.litematic）----
        "minecraft:log" to "minecraft:oak_log",
        "minecraft:log2" to "minecraft:acacia_log",
        "minecraft:planks" to "minecraft:oak_planks",
        "minecraft:sapling" to "minecraft:oak_sapling",
        "minecraft:leaves" to "minecraft:oak_leaves",
        "minecraft:leaves2" to "minecraft:dark_oak_leaves",
        "minecraft:wooden_slab" to "minecraft:oak_slab",
        "minecraft:double_stone_slab" to "minecraft:smooth_stone",
        "minecraft:tallgrass" to "minecraft:tall_grass",
        // ---- Java → 基岩命名分歧 ----
        "minecraft:grass_block" to "minecraft:grass",
        "minecraft:short_grass" to "minecraft:tallgrass",
        "minecraft:dirt_path" to "minecraft:grass_path",
        "minecraft:oak_door" to "minecraft:wooden_door",
        "minecraft:oak_fence" to "minecraft:fence",
        "minecraft:spruce_fence" to "minecraft:fence",
        "minecraft:birch_fence" to "minecraft:fence",
        "minecraft:jungle_fence" to "minecraft:fence",
        "minecraft:acacia_fence" to "minecraft:fence",
        "minecraft:dark_oak_fence" to "minecraft:fence",
        "minecraft:oak_fence_gate" to "minecraft:fence_gate",
        "minecraft:spruce_fence_gate" to "minecraft:fence_gate",
        "minecraft:oak_button" to "minecraft:wooden_button",
        "minecraft:spruce_button" to "minecraft:wooden_button",
        "minecraft:oak_pressure_plate" to "minecraft:wooden_pressure_plate",
        "minecraft:spruce_pressure_plate" to "minecraft:wooden_pressure_plate",
        "minecraft:oak_trapdoor" to "minecraft:wooden_trapdoor",
        "minecraft:spruce_trapdoor" to "minecraft:wooden_trapdoor",
        "minecraft:oak_sign" to "minecraft:standing_sign",
        "minecraft:oak_wall_sign" to "minecraft:wall_sign",
        "minecraft:spruce_sign" to "minecraft:spruce_standing_sign",
        "minecraft:spruce_wall_sign" to "minecraft:spruce_wall_sign",
        "minecraft:infested_stone" to "minecraft:monster_egg",
        "minecraft:player_head" to "minecraft:skull",
        "minecraft:zombie_head" to "minecraft:skull",
        "minecraft:creeper_head" to "minecraft:skull",
        "minecraft:skeleton_skull" to "minecraft:skull",
        "minecraft:piston_extension" to "minecraft:piston_head",
        // ---- 基岩旧版被移除的特殊方块 ----
        "minecraft:camera" to "minecraft:air",
        "minecraft:glowingobsidian" to "minecraft:obsidian",
        "minecraft:glowing_reed" to "minecraft:reeds",
        "minecraft:reeds" to "minecraft:sugar_cane", // 旧基岩甘蔗名 → 现名
        "minecraft:snow_layer" to "minecraft:snow",
    )

    /** 依赖 Properties（颜色等）的映射：名称 → (颜色属性键, 现代名模板) */
    private val colorFamilies: Map<String, String> = mapOf(
        // Java 旧 wool:"color" → 基岩 colored_*；老 .schem 常见
        "minecraft:wool" to "colored",
        "minecraft:carpet" to "colored_carpet",
        "minecraft:stained_hardened_clay" to "stained_hardened_clay",
        "minecraft:stained_glass" to "stained_glass",
        "minecraft:stained_glass_pane" to "stained_glass_pane",
        "minecraft:concrete_powder" to "concrete_powder",
        "minecraft:double_stone_slab2" to "red_sandstone", // 近似
    )

    private val colors = listOf(
        "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black",
    )

    /**
     * 归一化为基岩 1.18+ 注册名。
     * @param props 方块状态属性（可为 null）；仅用于 wool/carpet 等颜色族
     * @return 归一化后的名称；无法识别时原样返回（宁可保留也不静默丢块）
     */
    fun canonical(name: String, props: Map<*, *>? = null): String {
        val n = name.lowercase().let { if (":" in it) it else "minecraft:$it" }
        renames[n]?.let { return it }

        // 颜色族：旧名 + color 属性 → colored_<color>
        colorFamilies[n]?.let { template ->
            val color = (props?.get("color") as? String)?.lowercase()
                ?: "white" // 无属性时退化为白色（老文件丢属性的场景）
            if (color in colors) return "minecraft:${template}_$color"
        }

        // Java 的 light_gray 命名在旧文件里可能是 silver
        if (n.startsWith("minecraft:silver_")) {
            return n.replace("minecraft:silver_", "minecraft:light_gray_")
        }
        return n
    }

    /**
     * 安装前风险扫描：返回「安装后大概率异常」的方块名集合（用于 UI 警告）。
     *  - 含 TileEntity 的方块（箱子/熔炉/告示牌/刷怪笼）：内容不会随结构搬运
     *  - 两格方块（门/床/大花）：无状态时会缺一半或缺上半
     *  - 未注册的 legacy 块：会显示 update!
     */
    fun riskyBlocks(palette: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (name in palette) {
            val lower = name.lowercase()
            when {
                lower.contains("legacy_") ->
                    out[name] = "旧版本方块，新版本可能显示为「update!」"
                lower.contains("chest") || lower.contains("barrel") || lower.contains("furnace") ||
                    lower.contains("hopper") || lower.contains("dispenser") || lower.contains("shulker") ||
                    lower.contains("sign") || lower.contains("banner") || lower.contains("spawner") ||
                    lower.contains("lectern") || lower.contains("jukebox") ->
                    out[name] = "容器/界面方块：内容物（物品、文字）不会随结构搬运"
                lower.contains("door") || lower.contains("bed") ||
                    lower == "minecraft:sunflower" || lower == "minecraft:lilac" ||
                    lower == "minecraft:rose_bush" || lower == "minecraft:peony" ||
                    lower == "minecraft:large_fern" ->
                    out[name] = "两格方块：无状态数据可能缺上半/下半"
                lower.contains("torch") || lower.contains("flower") || lower.contains("sapling") ||
                    lower.contains("mushroom") || lower.contains("rails") || lower.contains("rail") ->
                    out[name] = "依附性方块：若落点无支撑，被触碰时可能弹出"
            }
        }
        return out
    }
}
