package com.btr.next.core.blueprint

import com.btr.next.core.ChunkKey
import com.btr.next.core.ChunkTag
import com.btr.next.core.LevelDbStore
import com.btr.next.core.Nbt
import com.btr.next.core.PaletteSubChunk
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 结构写入器 —— 对标 Buildings for Minecraft 的「一键放置 + 可撤销」。
 *
 * 原理：MCPE 存档里每个 16×16×16 子区块是一段调色板编码字节流。
 * 放置建筑 = 把蓝图方块覆盖写进受影响子区块：
 *   1. 按 (区块X, 区块Z, 子区块Y) 聚合所有要改的方块；
 *   2. 逐个子区块：解码旧数据 → 调色板追加/复用 → 覆盖索引 → 重新编码写回；
 *   3. 删除区块的 DATA_2D（高度图缓存），游戏下次进入自动重算光照/高度；
 *   4. 每个子区块写入前的原始字节整体快照进 [UndoRecord] —— 一键撤销即完整还原。
 *
 * Y 坐标体系（1.18+）：世界 Y = 子区块序号×16 + 维度最低 Y。
 *   主世界 minY=-64（序号 0..23），下界 0（0..7），末地 0（0..15）。
 */
class StructureWriter(private val db: LevelDbStore) {

    // ---------- 调色板子区块编码 ----------

    /** 把「4096 索引 → 注册名」编码为 MCPE 版本 9 子区块（索引顺序 (x<<8)|(z<<4)|y） */
    fun encodeSubChunk(indices: IntArray, blockNames: List<String>, subIndex: Int): ByteArray {
        require(indices.size == 4096)
        require(subIndex in 0..23) { "子区块序号越界: $subIndex" }
        val bits = when {
            blockNames.size <= 2 -> 1
            blockNames.size <= 4 -> 2
            blockNames.size <= 16 -> 4
            blockNames.size <= 64 -> 6
            blockNames.size <= 256 -> 8
            else -> 16
        }
        val out = ByteArrayOutputStream(2048)
        out.write(9)          // 版本 9
        out.write(1)          // 单层
        out.write(subIndex)   // Y 偏移

        // 位压缩：每 32bit LE 字装 floor(32/bits) 个索引，LSB 在前，尾槽丢弃
        val perWord = 32 / bits
        out.write(bits)       // ★ 层头：bitsPerBlock（解码器按 [bits][words][palette] 切层，缺了就错位）
        val words = (4096 + perWord - 1) / perWord
        val wbuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(words) { w ->
            var word = 0
            for (i in 0 until perWord) {
                val idx = w * perWord + i
                if (idx >= 4096) break
                word = word or (((indices[idx] and ((1 shl bits) - 1))) shl (i * bits))
            }
            wbuf.clear(); wbuf.putInt(0, word)
            out.write(wbuf.array())
        }

        // 调色板：小端 NBT Compound（tag10 + 空名 + {name, states, version}）
        blockNames.forEach { name ->
            Nbt.Writer(littleEndian = true).also {
                it.writeRootCompound("", linkedMapOf(
                    "name" to name,
                    "states" to emptyMap<String, Any>(),
                    "version" to 17879556,
                ))
            }.let { out.write(it.toByteArray()) }
        }
        return out.toByteArray()
    }

    // ---------- 安装 ----------

    /**
     * 把蓝图安装到世界。
     * @param replaceSolid false 时跳过蓝图里的 air（只叠加实体），true 时整块覆盖（可挖山）
     * @return 撤销记录；失败抛异常且不留半成品（先全部算好再落盘）
     */
    fun install(
        bp: Blueprint, dimension: Int,
        originX: Int, originY: Int, originZ: Int,
        replaceSolid: Boolean = true,
    ): UndoRecord {
        val minY = minYOf(dimension)

        // 1. 按 (cx, cz, subIndex) 聚合要改的方块
        val groups = LinkedHashMap<Long, MutableList<Pair<Int, String>>>() // gKey → (pos, name)
        for (x in 0 until bp.sizeX) for (y in 0 until bp.sizeY) for (z in 0 until bp.sizeZ) {
            val palIdx = bp.blocks[(x * bp.sizeY + y) * bp.sizeZ + z]
            if (palIdx == 0 && !replaceSolid) continue
            val wx = originX + x; val wy = originY + y; val wz = originZ + z
            val subIndex = (wy - minY).floorDiv(16)
            if (subIndex < 0 || subIndex > 23) throw IllegalArgumentException("Y=$wy 超出维度 $dimension 的高度范围")
            val gKey = gKey(dimension, wx.floorDiv(16), wz.floorDiv(16), subIndex)
            groups.getOrPut(gKey) { ArrayList() }
                .add(applyOrder(wx, wy, wz) to bp.palette[palIdx])
        }

        // 2. 先解码+覆盖全部内存副本，确认无误再统一落盘（事务语义）
        val staged = LinkedHashMap<ByteArray, Pair<IntArray, List<String>>>() // key → (indices, names)
        val undo = UndoRecord(bp.name)
        groups.forEach { (gKey, cells) ->
            val (cx, cz, subIndex) = unGKey(gKey)
            val key = ChunkKey.build(cx, cz, ChunkTag.TERRAIN, dimension, subIndex)
            undo.recordKey(key, db.get(key)) // 快照旧值（含"原本不存在"=null）

            val (indices, names) = loadSubChunk(dimension, cx, cz, subIndex)
            cells.forEach { (pos, cellName) ->
                val nameIdx = names.indexOf(cellName).takeIf { it >= 0 } ?: run {
                    names.add(cellName); names.size - 1
                }
                indices[pos] = nameIdx
            }
            staged[key] = indices to names
        }

        // 3. 落盘
        staged.forEach { (key, payload) ->
            val (indices, names) = payload
            val subIndex = subIndexOfKey(key, dimension)
            db.put(key, encodeSubChunk(indices, names, subIndex))
        }

        // 4. 删除高度图缓存（游戏自动重算）；同样快照进撤销
        staged.keys.map { chunkXZOfTerrainKey(it, dimension) }.distinct()
            .forEach { (cx, cz) ->
                val key2d = ChunkKey.build(cx, cz, ChunkTag.DATA_2D, dimension)
                undo.recordKey(key2d, db.get(key2d))
                db.delete(key2d)
            }
        persistUndo(undo)
        return undo
    }

    /** 方块在 4096 数组中的位置：(x<<8)|(z<<4)|y —— 与解码器位序一致 */
    private fun applyOrder(wx: Int, wy: Int, wz: Int): Int =
        ((wx.and(15)) shl 8) or ((wz.and(15)) shl 4) or (wy.and(15))

    /** 解码既有子区块，或起一个全 air 的底（新子区块路径） */
    private fun loadSubChunk(
        dimension: Int, cx: Int, cz: Int, subIndex: Int,
    ): Pair<IntArray, MutableList<String>> {
        val raw = db.get(ChunkKey.build(cx, cz, ChunkTag.TERRAIN, dimension, subIndex))
            ?: return IntArray(4096) to mutableListOf("minecraft:air")
        val version = raw[0].toInt() and 0xFF
        require(version == 8 || version == 9) {
            "该存档是旧版区块格式（版本 $version）。请先在游戏内打开一次该世界，" +
                "让存档升级到 1.18+ 后再安装建筑。"
        }
        val sub = PaletteSubChunk.decode(raw, subIndex * 16 + minYOf(dimension), version == 9)
        val layer = requireNotNull(sub.layerAt(0)) { "子区块($cx,$cz,$subIndex)没有层" }
        val names = layer.palette.map { it["name"] as? String ?: "minecraft:air" }
            .toMutableList()
        return layer.indices.copyOf() to names
    }

    // ---------- 撤销 ----------

    /** 安装撤销记录：子区块原始字节快照（null = 原本不存在 → 撤销即删除） */
    class UndoRecord(val label: String) {
        val snapshots = LinkedHashMap<ByteArray, ByteArray?>()
        val size get() = snapshots.size
        internal fun recordKey(key: ByteArray, old: ByteArray?) {
            if (!snapshots.containsKey(key)) snapshots[key] = old
        }
    }

    /** 一键撤销：把安装前的所有子区块字节原样写回 */
    fun undo(record: UndoRecord) {
        record.snapshots.forEach { (key, old) ->
            if (old == null) db.delete(key) else db.put(key, old)
        }
    }

    /** 撤销记录持久化（进程被杀也不丢备份；Base64 快照存 DB 前缀键下） */
    private fun persistUndo(undo: UndoRecord) {
        val metaKey = "btrundo_${System.currentTimeMillis()}".toByteArray()
        val payload = undo.snapshots.entries.joinToString("\u0000") { (k, v) ->
            java.util.Base64.getEncoder().encodeToString(k) + "|" +
                (v?.let { java.util.Base64.getEncoder().encodeToString(it) } ?: "-")
        }.toByteArray()
        db.put(metaKey, payload)
    }

    // ---------- 世界编辑器（对标竞品 v23.3：单方块/长方体/区块重生） ----------

    /** 设置单个方块 */
    fun setBlock(dimension: Int, x: Int, y: Int, z: Int, name: String): UndoRecord =
        install(single(name), dimension, x, y, z)

    /** 长方体填充（坐标为闭区间：两端都包含） */
    fun fillCuboid(
        dimension: Int,
        x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, name: String,
    ): UndoRecord {
        val sx = (x2 - x1).coerceAtLeast(0) + 1
        val sy = (y2 - y1).coerceAtLeast(0) + 1
        val sz = (z2 - z1).coerceAtLeast(0) + 1
        return install(
            Blueprint(
                name = "填充$name",
                sizeX = sx, sizeY = sy, sizeZ = sz,
                palette = listOf("minecraft:air", name),
                blocks = IntArray(sx * sy * sz) { 1 },
            ),
            dimension,
            x1.coerceAtMost(x2), y1.coerceAtMost(y2), z1.coerceAtMost(z2),
        )
    }

    /**
     * 删除整个区块，游戏进入时重新生成 —— 竞品「区块重生」功能。
     * 覆盖：全部子区块 + 2D 高度图 + 方块实体 + 生物群系状态。
     */
    fun deleteChunk(dimension: Int, cx: Int, cz: Int): UndoRecord {
        val undo = UndoRecord("区块($cx,$cz)")
        val terrainPrefix = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cx).putInt(cz).put(ChunkTag.TERRAIN.id.toByte()).array()
        db.keysWithPrefix(terrainPrefix).forEach { key ->
            undo.recordKey(key, db.get(key))
            db.delete(key)
        }
        listOf(ChunkTag.DATA_2D, ChunkTag.BLOCK_ENTITY, ChunkTag.BIOME_STATE).forEach { tag ->
            val key = ChunkKey.build(cx, cz, tag, dimension)
            undo.recordKey(key, db.get(key))
            db.delete(key)
        }
        persistUndo(undo)
        return undo
    }

    // ---------- 工具 ----------

    private fun single(name: String) = Blueprint(
        name = "单方块", sizeX = 1, sizeY = 1, sizeZ = 1,
        palette = listOf("minecraft:air", name), blocks = intArrayOf(1),
    )

    /** 各维度的世界最低 Y（1.18+）：主世界 -64，下界/末地 0 */
    fun minYOf(dimension: Int): Int = when (dimension) {
        0 -> -64
        else -> 0
    }

    /** 子区块聚合键（维度 + cx + cz + subIndex 打包） */
    private fun gKey(dim: Int, cx: Int, cz: Int, sub: Int): Long =
        (dim.toLong() and 0xFF) shl 56 or
            ((cx.toLong() and 0x7FFFFFFF) shl 37) or
            ((cz.toLong() and 0x7FFFFFFF) shl 9) or
            (sub.toLong() and 0x1F)

    private fun unGKey(k: Long): Triple<Int, Int, Int> {
        val dim = ((k shr 56) and 0xFF).toInt()
        val cx = ((k shr 37) and 0x7FFFFFFF).toInt()
        val cz = ((k shr 9) and 0x7FFFFFFF).toInt()
        val sub = (k and 0x1F).toInt()
        return Triple(cx, cz, sub)
    }

    /** 从地形键反解子区块序号（键尾字节） */
    private fun subIndexOfKey(key: ByteArray, dimension: Int): Int =
        key[key.size - 1].toInt()

    /** 从地形键反解 (cx, cz) */
    private fun chunkXZOfTerrainKey(key: ByteArray, dimension: Int): Pair<Int, Int> {
        val buf = ByteBuffer.wrap(key).order(ByteOrder.LITTLE_ENDIAN)
        return buf.int to buf.int
    }
}
