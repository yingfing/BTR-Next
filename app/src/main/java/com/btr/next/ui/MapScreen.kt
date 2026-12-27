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
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.btr.next.core.ChunkRenderer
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
