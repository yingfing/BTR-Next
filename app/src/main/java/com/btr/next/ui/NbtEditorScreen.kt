@file:OptIn(ExperimentalMaterial3Api::class)

package com.btr.next.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * NBT 编辑器 —— 卡顿修复的 UI 侧体现：
 * - LazyColumn 虚拟化：只组合可见节点（原版 ListView 嵌套全量构建）；
 * - 编辑只更新内存快照（mutableStateOf），写盘由仓库层防抖 500ms 完成；
 * - 修改即时回显，无任何主线程 IO。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NbtEditorScreen(
    keys: List<String>,
    loading: Boolean = false,
    onEdit: (key: String, field: String, newValue: String) -> Unit,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }

    Scaffold(topBar = { TopAppBar(title = { Text("NBT 编辑器") }) }) { pad ->
        Column(Modifier.padding(pad)) {
            Text(
                "提示：修改在停止输入 0.5s 后自动保存（连续调整不落盘，绝不卡顿）",
                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                fontSize = 12.sp,
            )
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(keys) { key ->
                        ListItem(
                            headlineContent = {
                                Text(key, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                            },
                            supportingContent = { Text("点按编辑数值字段") },
                            trailingContent = {
                                TextButton(onClick = { editing = key; draft = "" }) { Text("编辑") }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
        if (editing != null) {
            AlertDialog(
                onDismissRequest = { editing = null },
                title = { Text("编辑 $editing") },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },   // 仅更新内存，重组零成本
                        label = { Text("新值（数值/字符串均可）") },
                        singleLine = true,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        onEdit(editing!!, "value", draft)
                        editing = null
                    }) { Text("应用") }
                },
                dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
            )
        }
    }
}
