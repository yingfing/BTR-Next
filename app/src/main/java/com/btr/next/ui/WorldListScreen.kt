@file:OptIn(ExperimentalMaterial3Api::class)

package com.btr.next.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class WorldEntry(
    val name: String,
    val folderName: String,
    val lastPlayed: Long,
    val seed: Long,
)

/**
 * 世界列表页 —— 直接扫描 minecraftWorlds 目录（经 SAF 授权）。
 * 原版 worldlist 包的手写 RecyclerView + Fragment 样板被压缩成一个组合函数。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldListScreen(
    worlds: List<WorldEntry>,
    loading: Boolean = false,
    errorMsg: String? = null,
    onWorldClick: (WorldEntry) -> Unit,
    onImportMcWorld: () -> Unit = {},
) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("BTR Next · 我的世界存档") },
            actions = {
                TextButton(onClick = onImportMcWorld) { Text("导入 .mcworld") }
            },
        )
    }) { pad ->
        when {
            loading -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            errorMsg != null -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(errorMsg, fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "提示：手机版没有结构方块导出，可用「导入 .mcworld」打开别人分享的世界取建筑",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            worlds.isEmpty() -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("未找到存档\n请先在 MCPE 中至少游玩并保存一个世界", fontSize = 16.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onImportMcWorld) { Text("导入 .mcworld 世界文件") }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                modifier = Modifier.padding(pad).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(worlds) { w ->
                    Card(onClick = { onWorldClick(w) }) {
                        Column(Modifier.padding(14.dp)) {
                            Text(w.name, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text("种子: ${w.seed}", style = MaterialTheme.typography.bodySmall)
                            Text("修改: ${java.text.SimpleDateFormat("yyyy-MM-dd").format(w.lastPlayed)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
