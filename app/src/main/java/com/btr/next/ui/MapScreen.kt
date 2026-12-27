@file:OptIn(ExperimentalMaterial3Api::class)

package com.btr.next.ui

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.btr.next.core.ChunkRenderer
import com.btr.next.core.blueprint.BlueprintCodec
import com.btr.next.data.WorldRepository

/**
 * 地图页：Canvas + transform 手势（缩放/拖动），瓦片按需异步渲染。
 *
 * 视口联动：Canvas 实际尺寸 → 计算可见区块范围 → requestTile
 * （IO 线程渲染，结果经 StateFlow 重组，UI 线程零阻塞）。
 */
@Composable
fun MapScreen(
    repo: WorldRepository,
    onEditNbt: () -> Unit,
    onOpenBuildings: () -> Unit = {},
    onSaveAndExit: () -> Unit = {},
) {
    val tiles by repo.tiles.collectAsState()
    val error by repo.error.collectAsState()
    val buildMsg by repo.buildMessage.collectAsState()
    var showCapture by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(6f) }        // 每方块像素
    var offset by remember { mutableStateOf(Offset(400f, 700f)) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var mode by remember { mutableStateOf(ChunkRenderer.Mode.SURFACE) }

    // 可见区块范围（offset/scale/尺寸驱动）
    val visible = remember(offset, scale, canvasSize) {
        if (canvasSize == IntSize.Zero) 0..0 to 0..0
        else {
            val firstCx = kotlin.math.floor((-offset.x) / (16 * scale)).toInt()
            val lastCx = kotlin.math.floor((canvasSize.width - offset.x) / (16 * scale)).toInt()
            val firstCz = kotlin.math.floor((-offset.y) / (16 * scale)).toInt()
            val lastCz = kotlin.math.floor((canvasSize.height - offset.y) / (16 * scale)).toInt()
            firstCx..lastCx to firstCz..lastCz
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("地图") },
                actions = {
                    TextButton(onClick = onSaveAndExit) { Text("写回存档") }
                    TextButton(onClick = onOpenBuildings) { Text("建筑库") }
                    TextButton(onClick = { showCapture = true }) { Text("截取建筑") }
                    TextButton(onClick = onEditNbt) { Text("NBT 编辑") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            LazyRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val modes = ChunkRenderer.Mode.entries.toList()
                items(modes) { m ->
                    FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.name) })
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
            buildMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp)) }

            Canvas(
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.5f, 64f)
                            offset += pan
                        }
                    },
            ) {
                drawRect(Color(0xFF0c0f0c))
                val bs = scale
                tiles.forEach { (key, pixels) ->
                    val cx = unpackCentered(key shr 31)
                    val cz = unpackCentered(key and 0x7FFFFFFFL)
                    if (cx !in visible.first || cz !in visible.second) return@forEach
                    val left = offset.x + cx * 16 * bs
                    val top = offset.y + cz * 16 * bs
                    drawIntoCanvas { c ->
                        c.nativeCanvas.drawBitmap(
                            toBitmap(pixels), null,
                            RectF(left, top, left + 16 * bs, top + 16 * bs), null,
                        )
                    }
                }
            }
        }
    }

    // 截取建筑对话框：手机版没有结构方块导出，直接从存档抽区域生成蓝图
    val context = androidx.compose.ui.platform.LocalContext.current
    if (showCapture) {
        CaptureDialog(
            onDismiss = { showCapture = false },
            onCapture = { name, x1, y1, z1, x2, y2, z2 ->
                showCapture = false
                repo.captureRegion(0, x1, y1, z1, x2, y2, z2, name) { result ->
                    result.getOrNull()?.let { bp ->
                        val ok = BlueprintStore.save(context, "${bp.name}.bpb", BlueprintCodec.encode(bp))
                        if (!ok) println("蓝图保存失败")
                    }
                }
            },
        )
    }

    LaunchedEffect(visible, mode) {
        if (visible.first.count() * visible.second.count() > 900) return@LaunchedEffect
        visible.first.forEach { cx -> visible.second.forEach { cz -> repo.requestTile(0, cx, cz, mode) } }
    }
    LaunchedEffect(mode) { repo.clearTiles() } // 图层切换重渲
}

/** 仓库层 tileKey 的居中 int32 解码 */
private fun unpackCentered(v: Long): Int {
    val i = v.toInt()
    return if (i >= 0x40000000) i - 0x80000000.toInt() else i
}

private val bmpCache = HashMap<Int, Bitmap>()
private fun toBitmap(pixels: IntArray): Bitmap {
    val key = pixels.contentHashCode()
    bmpCache[key]?.let { return it }
    return Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).also {
        it.setPixels(pixels, 0, 16, 0, 0, 16, 16)
        bmpCache[key] = it
    }
}

/**
 * 截取建筑对话框：输入蓝图名与两个角坐标（闭区间），
 * 提交后从当前世界存档抽取区域生成 .bpb 蓝图。
 */
@Composable
fun CaptureDialog(
    onDismiss: () -> Unit,
    onCapture: (name: String, x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int) -> Unit,
) {
    var name by remember { mutableStateOf("我的建筑") }
    val coords = listOf("X1", "Y1", "Z1", "X2", "Y2", "Z2").map {
        it to remember { mutableStateOf("") }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从世界截取建筑") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "站在建筑一角看坐标输入 XYZ1，走到对角输入 XYZ2（F3 关闭，游戏内屏幕顶部可见坐标）",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("蓝图名") }, singleLine = true,
                )
                coords.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (axis, state) ->
                            OutlinedTextField(
                                value = state.value,
                                onValueChange = { state.value = it },
                                label = { Text(axis) },
                                modifier = Modifier.weight(1f),
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    fontSize = 14.sp, fontFamily = FontFamily.Monospace,
                                ),
                                singleLine = true,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val v = coords.map { (_, s) -> s.value.toIntOrNull() }
                val xs = listOf(v[0], v[3], v[1], v[4], v[2], v[5])
                if (xs.all { it != null }) {
                    val xs6 = xs.map { it!! }
                    val x1 = xs6[0]; val y1 = xs6[1]; val z1 = xs6[2]
                    val x2 = xs6[3]; val y2 = xs6[4]; val z2 = xs6[5]
                    onCapture(name.ifBlank { "我的建筑" }, x1, y1, z1, x2, y2, z2)
                }
            }) { Text("截取") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
