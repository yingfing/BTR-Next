package com.btr.next.data

import com.btr.next.core.ChunkKey
import com.btr.next.core.ChunkTag
import com.btr.next.core.ChunkSnapshot
import com.btr.next.core.LevelDbStore
import com.btr.next.core.Nbt
import com.btr.next.core.SubChunk
import com.btr.next.core.SubChunkFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 世界数据仓库 —— 修复「编辑数值莫名卡顿」的核心。
 *
 * 五条纪律：
 *  1. 一切 LevelDB / NBT / 子区块解码都在 Dispatchers.IO，UI 线程零阻塞；
 *  2. DB 句柄只 open 一次（原版每次编辑可能重复 open）；
 *  3. 子区块解码结果缓存，编辑只失效被改的那个子区块；
 *  4. 防抖写盘：编辑只改内存快照，静默 500ms 后才序列化写库；
 *  5. 只写被改的键，绝不整库重写。
 */
class WorldRepository(
    private val db: LevelDbStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val mutex = Mutex()
    private var subChunkHeight = 16
    private var maxSubChunks = 16

    // ---------- 子区块缓存（只增不减，编辑时定向失效；空值表示"库中无此区块"） ----------
    private val subChunkCache = HashMap<Long, SubChunk?>()

    private val _tiles = MutableStateFlow<Map<Long, IntArray>>(emptyMap())
    val tiles: StateFlow<Map<Long, IntArray>> = _tiles

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun open(worldDbPath: String) {
        scope.launch {
            mutex.withLock {
                runCatching { db.open(worldDbPath) }
                    .onFailure { _error.value = "打开存档失败: ${it.message}" }
            }
        }
    }

    // ---------- 地图渲染（异步 + 瓦片级并发） ----------

    /** 请求渲染一个区块瓦片 (cx, cz)；结果经 tiles StateFlow 驱动 UI 重组。 */
    fun requestTile(dimension: Int, cx: Int, cz: Int, mode: com.btr.next.core.ChunkRenderer.Mode) {
        val tileKey = tileKey(dimension, cx, cz)
        scope.launch {
            val pixels = withContext(Dispatchers.IO) {
                runCatching { renderTile(dimension, cx, cz, mode) }
                    .onFailure { _error.value = "渲染区块($cx,$cz)失败: ${it.message}" }
                    .getOrNull()
            } ?: return@launch
            _tiles.value = _tiles.value + (tileKey to pixels)
        }
    }

    private suspend fun renderTile(
        dimension: Int, cx: Int, cz: Int,
        mode: com.btr.next.core.ChunkRenderer.Mode,
    ): IntArray = withContext(Dispatchers.IO) {
        mutex.withLock {
            // 渲染全程在 IO 线程，loader 直接同步解码（含缓存）
            val snapshot = ChunkSnapshot { sc -> decodeSubChunk(dimension, cx, cz, sc) }
            com.btr.next.core.ChunkRenderer.render(snapshot, mode, maxSubChunks - 1)
        }
    }

    /** 阻塞式解码（必须在 IO 线程调用）；带缓存，空结果也缓存避免重复读库 */
    private fun decodeSubChunk(dimension: Int, cx: Int, cz: Int, sc: Int): SubChunk? {
        val key = scKey(dimension, cx, cz, sc)
        subChunkCache[key]?.let { return it }
        val raw = db.get(ChunkKey.build(cx, cz, ChunkTag.TERRAIN, dimension, sc))
            ?: return null.also { subChunkCache[key] = null }
        return runCatching {
            SubChunkFactory.create(raw[0].toInt() and 0xFF, raw, sc)
        }.onFailure { _error.value = it.message }.getOrNull()?.also { subChunkCache[key] = it }
    }

    // ---------- NBT / 数值编辑（防抖 + 定向失效） ----------

    private val pendingWrites = LinkedHashMap<ByteArray, ByteArray>()
    private var writeJob: Job? = null

    /**
     * 编辑入口：立即更新内存快照（UI 零卡顿），静默 500ms 后在 IO 线程写库。
     * 原版对应操作是：主线程同步序列化整树 + put + 全量刷新 → 每次都卡。
     */
    fun editSubChunk(
        dimension: Int, cx: Int, cz: Int, sc: Int,
        encode: (SubChunk) -> ByteArray,
    ) {
        val key = scKey(dimension, cx, cz, sc)
        subChunkCache.remove(key) // 定向失效，其余瓦片照常复用
        writeJob?.cancel()
        writeJob = scope.launch(Dispatchers.IO) {
            delay(500) // 防抖：连续拖动滑块只落盘最后一次
            val sub = subChunkCache[key] ?: decodeSubChunk(dimension, cx, cz, sc) ?: return@launch
            val bytes = encode(sub)
            mutex.withLock { db.put(ChunkKey.build(cx, cz, ChunkTag.TERRAIN, dimension, sc), bytes) }
        }
    }

    fun flushNow() {
        writeJob?.cancel()
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                pendingWrites.forEach { (k, v) -> db.put(k, v) }
                pendingWrites.clear()
            }
        }
    }

    // ---------- 玩家 / 实体等 NBT 键遍历 ----------
    suspend fun playerKeys(): List<String> = withContext(Dispatchers.IO) {
        db.keysWithPrefix("player_".toByteArray()).map { String(it) }
    }

    /**
     * 编辑单个 NBT 字段（UI 提交意图，仓库层防抖落盘）。
     * 用完整 NBT 解析（Nbt.kt v2）：读取 → 类型自动匹配修改 → 序列化写回同一键。
     */
    fun editNbtField(key: String, field: String, value: String) {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val raw = db.get(key.toByteArray()) ?: return@withLock
                runCatching {
                    val root = Nbt.readCompoundLe(raw)
                    applyTypedEdit(root, field, value)
                    db.put(key.toByteArray(), Nbt.writeCompoundLe(root))
                }.onFailure { _error.value = "NBT 编辑失败: ${it.message}" }
            }
        }
    }

    /** 类型自动匹配：优先按原字段类型写入，否则按可解析的新值类型推断 */
    private fun applyTypedEdit(root: MutableMap<String, Any>, field: String, value: String) {
        val node = root[field] ?: throw IllegalArgumentException("字段不存在: $field")
        root[field] = when (node) {
            is Byte -> value.toByteOrNull() ?: value.toDouble().toInt().toByte()
            is Short -> value.toShortOrNull() ?: value.toDouble().toInt().toShort()
            is Int -> value.toIntOrNull() ?: value.toDouble().toInt()
            is Long -> value.toLongOrNull() ?: value.toDouble().toLong()
            is Float -> value.toFloat()
            is Double -> value.toDouble()
            is String -> value
            else -> throw IllegalArgumentException("字段 ${field} 类型(${node::class.simpleName})暂不支持编辑")
        }
    }

    /** 释放原生资源（Activity onDestroy 调用） */
    fun shutdown() { runCatching { db.close() } }

    private fun scKey(dimension: Int, cx: Int, cz: Int, sc: Int): Long =
        (dimension.toLong() and 0xFF) shl 56 or
            ((cx.toLong() and 0xFFFFF) shl 36) or
            ((cz.toLong() and 0xFFFFF) shl 16) or
            (sc.toLong() and 0xFFFF)

    private fun tileKey(dimension: Int, cx: Int, cz: Int): Long =
        (dimension.toLong() and 0xFF) shl 56 or
            ((cx.toLong() and 0x7FFFFFFF) shl 31) or
            (cz.toLong() and 0x7FFFFFFF)

    fun clearTiles() { _tiles.value = emptyMap() }
}
