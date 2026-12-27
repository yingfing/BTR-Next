package com.btr.next

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.btr.next.core.NativeLevelDb
import com.btr.next.core.blueprint.Blueprint
import com.btr.next.core.shizuku.ShizukuAccess
import com.btr.next.data.WorldRepository
import com.btr.next.data.WorldScanner
import com.btr.next.ui.*
import com.btr.next.ui.theme.BtrTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val repo by lazy { WorldRepository(NativeLevelDb()) }
    private val scanner by lazy { WorldScanner(cacheDir) }
    private var activeWorld: WorldScanner.ScannedWorld? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Shizuku 授权结果监听：授权后自动重新扫描
        val permListener = ShizukuAccess.addListener { _, grantResult ->
            _shizukuGranted = grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        _shizukuGranted = ShizukuAccess.isGranted()
        if (!_shizukuGranted) ShizukuAccess.requestPermission()

        setContent {
            BtrTheme {
                val nav = rememberNavController()
                val scope = rememberCoroutineScope()
                var worlds by remember { mutableStateOf<List<WorldEntry>>(emptyList()) }
                var loading by remember { mutableStateOf(false) }
                var errorMsg by remember { mutableStateOf<String?>(null) }
                var shizukuGranted by remember { mutableStateOf(_shizukuGranted) }

                // 进页面即扫描（Shizuku 授权状态变化时重扫）
                LaunchedEffect(shizukuGranted) {
                    loading = true; errorMsg = null
                    runCatching {
                        if (shizukuGranted) {
                            scanner.scanViaShizuku().map {
                                WorldEntry(it.displayName, it.folderName, it.lastModified, 0L)
                            }
                        } else {
                            // SAF 兜底：由用户选择 minecraftWorlds 目录后传入本地副本
                            emptyList()
                        }
                    }.onSuccess { worlds = it }
                        .onFailure { errorMsg = "扫描失败: ${it.message}" }
                    loading = false
                }

                NavHost(nav, "list") {
                    composable("list") {
                        WorldListScreen(
                            worlds = worlds,
                            loading = loading,
                            errorMsg = errorMsg
                                ?: if (!shizukuGranted) "未授权 Shizuku：请安装并启动 Shizuku（无线调试/adb），或改用 SAF 选择存档目录" else null,
                        ) { w ->
                            currentWorldName = w.folderName
                            scope.launch {
                                loading = true
                                val dbPath = scanner.sync(w.folderName)
                                loading = false
                                if (dbPath == null) {
                                    errorMsg = "复制存档失败（检查 Shizuku 是否运行、MCPE 是否已安装）"
                                } else {
                                    activeWorld = WorldScanner.ScannedWorld(w.folderName, w.name, 0, 0)
                                    repo.open(dbPath)
                                    nav.navigate("map")
                                }
                            }
                        }
                    }
                    composable("map") {
                        MapScreen(
                            repo = repo,
                            onEditNbt = { nav.navigate("nbt") },
                            onOpenBuildings = { nav.navigate("buildings") },
                            onSaveAndExit = { scope.launch { scanner.writeBack(currentWorldName ?: "") } },
                        )
                    }
                    composable("buildings") {
                        var blueprints by remember { mutableStateOf<List<Blueprint>>(emptyList()) }
                        var importing by remember { mutableStateOf(false) }
                        val buildMsg by repo.buildMessage.collectAsState()

                        // SAF 导入：mcstructure / schem / bpb
                        val importLauncher = rememberLauncherForActivityResult(
                            ActivityResultContracts.OpenDocument()
                        ) { uri ->
                            if (uri == null) return@rememberLauncherForActivityResult
                            importing = true
                            scope.launch {
                                val ok = runCatching {
                                    val bytes = contentResolver.openInputStream(uri)!!.readBytes()
                                    val name = uri.lastPathSegment ?: "imported.bpb"
                                    BlueprintStore.save(this@MainActivity, name, bytes)
                                }.getOrDefault(false)
                                if (ok) blueprints = BlueprintStore.loadAll(this@MainActivity)
                                importing = false
                            }
                        }

                        LaunchedEffect(Unit) {
                            blueprints = BlueprintStore.loadAll(this@MainActivity)
                        }

                        BuildingLibraryScreen(
                            repo = repo,
                            blueprints = blueprints,
                            importing = importing,
                            message = buildMsg,
                            onImportClick = {
                                importLauncher.launch(arrayOf("*/*"))
                            },
                            onRefresh = { blueprints = BlueprintStore.loadAll(this@MainActivity) },
                            dimension = 0,
                        )
                    }
                    composable("nbt") {
                        var keys by remember { mutableStateOf<List<String>>(emptyList()) }
                        var loadingKeys by remember { mutableStateOf(true) }
                        LaunchedEffect(Unit) {
                            keys = runCatching { repo.playerKeys() }.getOrDefault(emptyList())
                            loadingKeys = false
                        }
                        NbtEditorScreen(keys, loadingKeys) { key, field, value ->
                            repo.editNbtField(key, field, value)
                        }
                    }
                }
            }
        }
    }

    private var currentWorldName: String? = null
    private var _shizukuGranted: Boolean = false

    override fun onDestroy() {
        repo.flushNow()
        super.onDestroy()
    }
}
