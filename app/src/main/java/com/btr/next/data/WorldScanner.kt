package com.btr.next.data

import com.btr.next.core.shizuku.ShizukuAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 世界扫描器：Shizuku 主路径 + SAF 兜底。
 *
 * - Shizuku 可用时：直接 shell 列出 MCPE 私有目录的世界，点开后整体复制到应用缓存再直读
 *   （LevelDB mmap 需要真实文件路径，这也是先 cp 后读的原因，代价是一次性 I/O）。
 * - Shizuku 不可用时：调用方传入 SAF 授权后的世界目录列表（旧式手机/已 root 的场景）。
 */
class WorldScanner(private val cacheRoot: File) {

    data class ScannedWorld(
        val folderName: String,
        val displayName: String,
        val sizeMb: Long,
        val lastModified: Long,
    )

    /** Shizuku 模式扫描 */
    suspend fun scanViaShizuku(): List<ScannedWorld> = withContext(Dispatchers.IO) {
        ShizukuAccess.listWorldFolders().mapNotNull { folder ->
            val info = ShizukuAccess.shell(
                "du -sm '$SHIZUKU_DIR/$folder' 2>/dev/null | cut -f1; " +
                "stat -c %Y '$SHIZUKU_DIR/$folder/level.dat' 2>/dev/null"
            ) ?: return@mapNotNull null
            val lines = info.split('\n').map { it.trim() }
            val sizeMb = lines.getOrNull(0)?.toLongOrNull() ?: 0L
            val mtime = lines.getOrNull(1)?.toLongOrNull() ?: 0L
            ScannedWorld(
                folderName = folder,
                displayName = readDisplayNameFromLevelDat(folder) ?: folder.take(12),
                sizeMb = sizeMb,
                lastModified = mtime * 1000L,
            )
        }
    }

    /** SAF 模式扫描：调用方给出每个世界的目录 URI 映射后的本地 File（SAF 拷贝而来） */
    suspend fun scanLocalFolders(folders: List<File>): List<ScannedWorld> = withContext(Dispatchers.IO) {
        folders.mapNotNull { f ->
            if (!File(f, "level.dat").exists()) return@mapNotNull null
            ScannedWorld(
                folderName = f.name,
                displayName = f.name.take(12),
                sizeMb = f.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_000_000,
                lastModified = f.lastModified(),
            )
        }
    }

    /** 同步世界到应用缓存，返回本地 db 目录路径（交给 WorldRepository.open） */
    suspend fun sync(folderName: String): String? = withContext(Dispatchers.IO) {
        val path = ShizukuAccess.syncWorldToCache(folderName, cacheRoot.absolutePath)
            ?: return@withContext null
        File(path, "db").takeIf { it.isDirectory }?.absolutePath
    }

    /** 编辑完成后写回 MCPE 原目录 */
    suspend fun writeBack(folderName: String): Boolean = withContext(Dispatchers.IO) {
        ShizukuAccess.writeBack(folderName, cacheRoot.absolutePath)
    }

    // ---------- .mcworld 导入（手机版能导出整个世界，无需 Shizuku） ----------

    /** 导入目录：cacheRoot/mcworlds/，导入的世界从这里扫描与打开 */
    private val mcWorldDir get() = File(cacheRoot, "mcworlds").apply { mkdirs() }

    /**
     * 导入 .mcworld（zip 格式，内含 level.dat + db/）。
     * @return 导入后的世界目录名；格式不符返回 null
     */
    suspend fun importMcWorld(fileName: String, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        val base = fileName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_\\-.\\u4e00-\\u9fa5]"), "_")
        val target = File(mcWorldDir, "${base}_${System.currentTimeMillis() % 100000}")
        runCatching {
            java.util.zip.ZipInputStream(bytes.inputStream()).use { zis ->
                var entry = zis.nextEntry
                var hasLevelDat = false
                while (entry != null) {
                    // 防 zip 路径穿越：跳过含 .. 的条目
                    if (entry.name.contains("..")) { entry = zis.nextEntry; continue }
                    val out = File(target, entry.name)
                    if (!out.canonicalPath.startsWith(target.canonicalPath)) { entry = zis.nextEntry; continue }
                    if (entry.isDirectory) out.mkdirs()
                    else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zis.copyTo(it) }
                        if (out.name == "level.dat") hasLevelDat = true
                    }
                    entry = zis.nextEntry
                }
                if (!hasLevelDat || !File(target, "db").isDirectory) throw IllegalArgumentException("不是有效的 .mcworld（缺 level.dat 或 db/）")
            }
        }.onFailure { target.deleteRecursively() }.getOrElse { return@withContext null }
        target.name
    }

    /** 列出已导入的 .mcworld 世界 */
    suspend fun scanImported(): List<ScannedWorld> = withContext(Dispatchers.IO) {
        mcWorldDir.listFiles()?.mapNotNull { f ->
            if (!File(f, "level.dat").exists()) return@mapNotNull null
            ScannedWorld(
                folderName = f.name,
                displayName = readLocalDisplayName(File(f, "level.dat")) ?: f.name.take(12),
                sizeMb = f.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_000_000,
                lastModified = f.lastModified(),
            )
        }.orEmpty()
    }

    /** 打开已导入世界：返回本地 db 目录路径（不经过 Shizuku） */
    fun openImported(folderName: String): String? =
        File(mcWorldDir, folderName).takeIf { it.isDirectory }?.let { File(it, "db").absolutePath }

    /** 本地 level.dat 的 LevelName（复用字节扫描，无 Shizuku 依赖） */
    private fun readLocalDisplayName(f: File): String? = runCatching {
        val bytes = f.readBytes()
        val key = "LevelName".toByteArray(Charsets.UTF_8)
        var i = indexOfBytes(bytes, key)
        while (i >= 0) {
            val p = i + key.size + 1
            if (p + 2 <= bytes.size) {
                val len = ((bytes[p].toInt() and 0xFF) shl 8) or (bytes[p + 1].toInt() and 0xFF)
                if (len in 1..64) {
                    val name = String(bytes, p + 2, len, Charsets.UTF_8)
                    if (name.isNotBlank() && name.none { it.code < 32 }) return name
                }
            }
            i = indexOfBytes(bytes, key, i + 1)
        }
        null
    }.getOrNull()

    /**
     * level.dat 名称解析：简版 NBT —— 找 "LevelName" 字符串标签。
     * level.dat 是大端 NBT，此处只做一次线性扫描，避免引入完整解析器依赖。
     */
    private fun readDisplayNameFromLevelDat(folder: String): String? {
        val bytes = ShizukuAccess.shell("cat '$SHIZUKU_DIR/$folder/level.dat' | base64")
            ?.trim()?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
            ?: return null
        val key = "LevelName".toByteArray(Charsets.UTF_8)
        var i = indexOfBytes(bytes, key)
        while (i >= 0) {
            val strLenPos = i + key.size + 1 // 1 字节标签(8) + 名称(9)后跟长度
            if (strLenPos + 2 <= bytes.size) {
                val len = ((bytes[strLenPos].toInt() and 0xFF) shl 8) or (bytes[strLenPos + 1].toInt() and 0xFF)
                if (len in 1..64) {
                    val name = String(bytes, strLenPos + 2, len, Charsets.UTF_8)
                    if (name.isNotBlank() && name.none { it.code < 32 }) return name
                }
            }
            i = indexOfBytes(bytes, key, i + 1)
        }
        return null
    }

    companion object {
        const val SHIZUKU_DIR = ShizukuAccess.MCPE_WORLDS_DIR

        /** 字节数组模式搜索（Kotlin 标准库只有单字节 indexOf） */
        fun indexOfBytes(data: ByteArray, pattern: ByteArray, from: Int = 0): Int {
            if (pattern.isEmpty() || data.size < pattern.size) return -1
            outer@ for (i in from..data.size - pattern.size) {
                for (j in pattern.indices) {
                    if (data[i + j] != pattern[j]) continue@outer
                }
                return i
            }
            return -1
        }
    }
}
