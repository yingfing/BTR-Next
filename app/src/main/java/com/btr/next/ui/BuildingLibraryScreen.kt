@file:OptIn(ExperimentalMaterial3Api::class)

package com.btr.next.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.btr.next.core.BlockColorTable
import com.btr.next.core.blueprint.Blueprint
import com.btr.next.core.blueprint.BlueprintCodec
import com.btr.next.data.WorldRepository

/**
 * 建筑库 —— 对标 Buildings for Minecraft 的核心交互闭环：
 * 浏览/导入蓝图 → 等距 3D 预览 → 调整落点坐标 → 一键安装（自动备份）→ 可撤销。
 *
 * 蓝图来源：App 私有 buildings/ 目录，支持 .bpb（自研）/ .mcstructure / .schem，
 * 由 MainActivity 的 SAF 文件选择器导入。
 */
@Composable
fun BuildingLibraryScreen(
    repo: WorldRepository,
    blueprints: List<Blueprint>,
    importing: Boolean,
    message: String?,
    onImportClick: () -> Unit,
    onRefresh: () -> Unit,
    dimension: Int,
) {
    var selected by remember { mutableStateOf<Blueprint?>(null) }
    var ox by remember { mutableStateOf("0") }
    var oy by remember { mutableStateOf("64") }
    var oz by remember { mutableStateOf("0") }
    var replaceSolid by remember { mutableStateOf(true) }

    Scaffold(topBar = { TopAppBar(title = { Text("建筑库 · 安装到世界") }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onImportClick, enabled = !importing) {
                    Text(if (importing) "导入中…" else "导入蓝图")
                }
                Spacer(Modifier.width(12.dp))
                Text("支持 .mcstructure / .schem / .litematic / .nbt / .bpb", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                var showManage by remember { mutableStateOf(false) }
                TextButton(onClick = { showManage = true }) { Text("映射管理") }
                if (showManage) {
                    ManageMappingsDialog(
                        ctx = androidx.compose.ui.platform.LocalContext.current,
                        onDismiss = { showManage = false },
                    )
                }
                if (selected != null) {
                    TextButton(onClick = { repo.undoLastBuild() }) { Text("撤销上次") }
                }
            }

            message?.let {
                Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
            }

            if (blueprints.isEmpty() && !importing) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "还没有蓝图\n点击「导入蓝图」选择 .mcstructure 或 .schem 文件\n（结构方块导出 / WorldEdit 建筑均可）",
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(blueprints) { bp ->
                        BlueprintCard(
                            bp = bp,
                            selected = selected == bp,
                            onClick = { selected = bp },
                        )
                    }
                }
            }

            selected?.let { bp ->
                // 子区域选择：-1 = 整图；≥0 = 某个投影 Region（Litematica）
                var subIdx by remember(bp) { mutableStateOf(-1) }
                val effective = if (subIdx >= 0 && subIdx < bp.subRegions.size) {
                    val s = bp.subRegions[subIdx]
                    bp.crop(s.x, s.y, s.z, s.x + s.sizeX - 1, s.y + s.sizeY - 1, s.z + s.sizeZ - 1, s.name)
                } else bp

                // 未知方块裁决：不静默应用任何旧决定——预填草稿 + 每次由玩家确认
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val unknown = bp.palette.filter { it != "minecraft:air" && !com.btr.next.core.BedrockBlocks.isKnown(it) }
                if (unknown.isNotEmpty()) {
                    var showResolve by remember(bp) { mutableStateOf(false) }
                    val savedCount = remember(bp) {
                        BlueprintStore.loadNameMap(ctx).count { it.key in unknown }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            "⚠ 检测到 ${unknown.size} 个未识别方块（安装后可能变成 update!）" +
                                if (savedCount > 0) " · 已存 ${savedCount} 条旧决定待确认" else "",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { showResolve = true }) { Text("手动处理") }
                    }
                    if (showResolve) {
                        ResolveUnknownBlocksDialog(
                            bp = bp,
                            unknown = unknown,
                            onDismiss = { showResolve = false },
                            onApply = { mapping ->
                                // 本次决定覆盖旧草稿：先清掉这批方块的全部旧条目（含玩家清空的行），
                                // 再写入实际填写的行——「清空」也是玩家的决定，不能留着旧值
                                val store = BlueprintStore.loadNameMap(ctx).toMutableMap()
                                unknown.forEach { store.remove(it) }
                                store.putAll(mapping)
                                BlueprintStore.saveNameMap(ctx, store)
                                val remapped = bp.remapPalette(mapping)
                                selected = remapped
                                onRefresh()
                                showResolve = false
                            },
                        )
                    }
                }

                BlueprintDetail(
                    effective, bp.subRegions.map { it.name },
                    subIdx, { subIdx = it },
                    ox, oy, oz, replaceSolid,
                    onOx = { ox = it }, onOy = { oy = it }, onOz = { oz = it },
                    onReplace = { replaceSolid = it },
                ) {
                    val x = ox.toIntOrNull() ?: 0
                    val y = (oy.toIntOrNull() ?: 64).coerceIn(-60, 320)
                    val z = oz.toIntOrNull() ?: 0
                    repo.installBlueprint(effective, dimension, x, y, z, replaceSolid)
                }
            }
        }
    }
}

@Composable
private fun BlueprintCard(bp: Blueprint, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                 else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(bp.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    "${bp.sizeX}×${bp.sizeY}×${bp.sizeZ} · ${bp.solidCount} 方块 · ${bp.palette.size} 种方块",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MiniIsoPreview(bp, size = 64.dp)
        }
    }
}

@Composable
private fun BlueprintDetail(
    bp: Blueprint,
    regionNames: List<String> = emptyList(),
    regionIdx: Int = -1,
    onRegionChange: (Int) -> Unit = {},
    ox: String, oy: String, oz: String,
    replaceSolid: Boolean,
    onOx: (String) -> Unit, onOy: (String) -> Unit, onOz: (String) -> Unit,
    onReplace: (Boolean) -> Unit,
    onInstall: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        IsoPreview(bp, modifier = Modifier.fillMaxWidth().height(180.dp))
        if (regionNames.isNotEmpty()) {
            // 投影子区域切换（Litematica Region）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
            ) {
                FilterChip(
                    selected = regionIdx == -1,
                    onClick = { onRegionChange(-1) },
                    label = { Text("整图") },
                )
                regionNames.forEachIndexed { i, name ->
                    FilterChip(
                        selected = regionIdx == i,
                        onClick = { onRegionChange(i) },
                        label = { Text(name, maxLines = 1) },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("X" to ox, "Y" to oy, "Z" to oz).forEach { (axis, value) ->
                Text(axis, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                OutlinedTextField(
                    value = value,
                    onValueChange = when (axis) {
                        "X" -> onOx; "Y" -> onOy; else -> onOz
                    },
                    modifier = Modifier.weight(1f).height(56.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 14.sp, fontFamily = FontFamily.Monospace,
                    ),
                    singleLine = true,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(replaceSolid, onReplace)
            Text("覆盖空气（关闭=只叠加实体方块）", fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Button(onClick = onInstall) { Text("安装到世界") }
        }
    }
}

/**
 * 未知方块裁决对话框 —— 玩家决定每个陌生方块「到底对应什么」。
 *
 * 每行：原方块名（含出现次数）→ 输入框（预填模糊建议）+ 快捷按钮
 *   [保留原名] [设为空气]
 * 应用后：映射持久化到 blockmap.json，下次导入同名方块自动应用。
 */
@Composable
private fun ResolveUnknownBlocksDialog(
    bp: Blueprint,
    unknown: List<String>,
    onDismiss: () -> Unit,
    onApply: (Map<String, String>) -> Unit,
) {
    val suggestions = remember(unknown) {
        unknown.associateWith { com.btr.next.core.BedrockBlocks.suggest(it) }
    }
    fun countOf(name: String) = bp.blocks.count { bp.palette.getOrNull(it) == name }

    // 旧决定只做【预填草稿】，仍需玩家按「应用」确认——防手滑点错被永久记住
    val ctx2 = androidx.compose.ui.platform.LocalContext.current
    val edits = remember { mutableStateMapOf<String, String>().apply {
        unknown.forEach { put(it, "") }
        val prefill = runCatching { BlueprintStore.loadNameMap(ctx2) }.getOrDefault(mutableMapOf())
        unknown.forEach { name -> prefill[name]?.let { if (it.isNotBlank()) put(name, it) } }
    } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("未识别方块处理") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(320.dp)) {
                item {
                    Text(
                        "以下方块不在已知的基岩方块表里。填入你认为对应的方块名，或直接丢成空气；不填保留原名。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(unknown) { name ->
                    Column {
                        Text(
                            "$name · ${countOf(name)} 处",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedTextField(
                            value = edits[name] ?: "",
                            onValueChange = { edits[name] = it },
                            placeholder = { Text(suggestions[name]?.firstOrNull() ?: "保留原名", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                            singleLine = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            suggestions[name]?.take(2)?.forEach { s ->
                                SuggestionChip(
                                    onClick = { edits[name] = s },
                                    label = { Text(s.substringAfterLast(':'), fontSize = 11.sp) },
                                )
                            }
                            TextButton(onClick = { edits[name] = name }) { Text("保留原名", fontSize = 11.sp) }
                            TextButton(onClick = { edits[name] = "minecraft:air" }) { Text("设为空气", fontSize = 11.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                // 只提交实际填写了的行
                onApply(edits.filterValues { it.isNotBlank() })
            }) { Text("应用") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 映射管理面板 —— 玩家随时查看/修改/删除所有已保存的方块映射。
 * 每条都可编辑值或整条删除；改完点「保存」生效。
 */
@Composable
private fun ManageMappingsDialog(
    ctx: android.content.Context,
    onDismiss: () -> Unit,
) {
    val store = remember { BlueprintStore.loadNameMap(ctx) }
    val edits = remember { mutableStateMapOf<String, String>().apply { putAll(store) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("方块映射管理") },
        text = {
            if (edits.isEmpty()) {
                Text("还没有保存过任何映射。\n\n裁决对话框里「应用」过的方块对应关系会出现在这里，随时可改。")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.height(320.dp)) {
                    items(edits.keys.toList()) { key ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = edits[key] ?: "",
                                onValueChange = { edits[key] = it },
                                label = { Text(key.substringAfterLast(':'), fontSize = 10.sp) },
                                modifier = Modifier.weight(1f).height(60.dp),
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                                singleLine = true,
                            )
                            TextButton(onClick = { edits.remove(key) }) { Text("删除", fontSize = 12.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val out = edits.filterValues { it.isNotBlank() }
                BlueprintStore.saveNameMap(ctx, out)
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ---------- 等距 3D 预览（纯 Canvas，无第三方依赖） ----------

@Composable
fun MiniIsoPreview(bp: Blueprint, size: androidx.compose.ui.unit.Dp) {
    IsoPreview(bp, modifier = Modifier.size(size))
}

@Composable
fun IsoPreview(bp: Blueprint, modifier: Modifier = Modifier) {
    // 降采样：超过 32^3 的建筑每轴抽稀，保证预览 <15ms
    val step = maxOf(1, maxOf(bp.sizeX, bp.sizeY, bp.sizeZ) / 32)
    Canvas(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))) {
        drawIso(bp, step)
    }
}

private fun DrawScope.drawIso(bp: Blueprint, step: Int) {
    val sx = bp.sizeX / step + 1
    val sz = bp.sizeZ / step + 1
    val sy = bp.sizeY / step + 1

    // 单元尺寸按画布适配
    val unit = minOf(this.size.width / (sx + sz), this.size.height / (sx + sz + sy)) * 0.55f
    val ox = this.size.width / 2 - (sx - sz) * unit / 2
    val oyTop = (this.size.height - (sx + sz) * unit * 0.5f - sy * unit) / 2 + sy * unit * 0.2f

    // 等距投影：世界(x,z) 平面 + y 高度
    fun project(x: Int, y: Int, z: Int): Offset {
        val px = ox + (x - z) * unit * 0.866f
        val py = oyTop + (x + z) * unit * 0.5f - y * unit
        return Offset(px, py)
    }

    // 从后往前画（画家算法：x+z 小的先画，y 低的先画）
    val order = ArrayList<Triple<Int, Int, Int>>(sx * sy * sz / 8)
    for (x in sx - 1 downTo 0) for (z in 0 until sz) for (y in 0 until sy) {
        val bx = x * step; val by = y * step; val bz = z * step
        if (bx < bp.sizeX && by < bp.sizeY && bz < bp.sizeZ &&
            bp.blocks[(bx * bp.sizeY + by) * bp.sizeZ + bz] != 0
        ) order.add(Triple(x, y, z))
    }
    order.sortBy { it.first + it.second * 0.001f + it.third * 0.002f }

    order.forEach { (x, y, z) ->
        val bx = x * step; val by = y * step; val bz = z * step
        val name = bp.palette[bp.blocks[(bx * bp.sizeY + by) * bp.sizeZ + bz]]
        val base = runCatching { BlockColorTable.colorOf(name, 0xFF9E9E9E.toInt()) }
            .getOrDefault(0xFF9E9E9E.toInt())
        val top = Color(base).copy(alpha = 1f)
        val left = Color(base).copy(alpha = 1f).multiply(0.72f)
        val right = Color(base).copy(alpha = 1f).multiply(0.55f)

        val u = unit
        val p0 = project(x, y + 1, z)          // 顶面菱形
        val pT = listOf(
            p0,
            Offset(p0.x + u * 0.866f, p0.y + u * 0.5f),
            Offset(p0.x, p0.y + u),
            Offset(p0.x - u * 0.866f, p0.y + u * 0.5f),
        )
        drawFace(pT, top)
        val pl = listOf(pT[3], pT[2], Offset(pT[2].x, pT[2].y + u), Offset(pT[3].x, pT[3].y + u))
        drawFace(pl, left)
        val pr = listOf(pT[2], pT[1], Offset(pT[1].x, pT[1].y + u), Offset(pT[2].x, pT[2].y + u))
        drawFace(pr, right)
    }
}

private fun Color.multiply(f: Float) = Color(red * f, green * f, blue * f, alpha)

private fun DrawScope.drawFace(points: List<Offset>, color: Color) {
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, color)
}

// ---------- 本地蓝图目录工具 ----------

object BlueprintStore {
    fun dir(context: android.content.Context): java.io.File =
        java.io.File(context.filesDir, "buildings").apply { mkdirs() }

    // ---- 玩家裁决过的未知方块映射（跨导入记忆）----
    private fun mapFile(context: android.content.Context) =
        java.io.File(context.filesDir, "blockmap.json")

    fun loadNameMap(context: android.content.Context): MutableMap<String, String> {
        val f = mapFile(context)
        if (!f.exists()) return mutableMapOf()
        return runCatching {
            val org = org.json.JSONObject(f.readText())
            val out = mutableMapOf<String, String>()
            org.keys().forEach { out[it] = org.getString(it) }
            out
        }.getOrDefault(mutableMapOf())
    }

    fun saveNameMap(context: android.content.Context, map: Map<String, String>) {
        runCatching { mapFile(context).writeText(org.json.JSONObject(map as Map<*, *>).toString()) }
    }

    /**
     * 读目录下全部蓝图（损坏文件跳过）。
     * 注意：玩家的方块映射【不】在这里自动应用——万一当初点错了，静默应用就是错上加错。
     * 映射只在裁决对话框里作为预填草稿出现，由玩家确认后才生效。
     */
    fun loadAll(context: android.content.Context): List<Blueprint> =
        dir(context).listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in
                    setOf("bpb", "mcstructure", "schem", "schematic", "litematic", "nbt") }
            ?.mapNotNull { f ->
                runCatching {
                    com.btr.next.core.blueprint.BlueprintImport.fromFile(f.name, f.readBytes())
                }.onFailure { it.printStackTrace() }.getOrNull()
            }
            .orEmpty()
            .sortedByDescending { it.solidCount }

    fun save(context: android.content.Context, name: String, bytes: ByteArray): Boolean = runCatching {
        val safe = name.replace(Regex("[^A-Za-z0-9_\\-.\\u4e00-\\u9fa5]"), "_")
        java.io.File(dir(context), safe).writeBytes(bytes)
    }.isSuccess
}
