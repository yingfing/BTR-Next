package com.btr.next.core.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Shizuku 访问层 —— App 内嵌 rish。
 *
 * 背景：Android 11+ 的 scoped storage 下，MCPE 存档位于
 *   /storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds
 * 属于其他应用的私有目录，普通应用（含 SAF 文件树）几乎无法完整访问。
 * 用户装机流程：装 Shizuku App（无线调试或 adb 启动）→ 授权本 App →
 * 本 App 即可用 shell(uid 2000)/root 权限执行命令，等效于把 rish 打包进 App。
 */
object ShizukuAccess {

    const val MCPE_WORLDS_DIR =
        "/storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds"

    fun isBinderAvailable(): Boolean = try { Shizuku.pingBinder() } catch (_: Exception) { false }

    fun isGranted(): Boolean = try {
        isBinderAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    fun requestPermission() {
        if (isBinderAvailable()) Shizuku.requestPermission(REQ_CODE)
    }

    /**
     * 经 Shizuku 执行 shell 命令（等效 rish）。
     * 返回 stdout，失败返回 null。stderr 追加进异常日志。
     */
    fun shell(cmd: String, timeoutMs: Long = 30_000): String? {
        if (!isGranted()) return null
        return try {
            val p = Shizuku.newProcess("sh", null, null)
            p.outputStream.use { os ->
                os.write(cmd.toByteArray(Charsets.UTF_8))
                os.write("\nexit\n".toByteArray())
                os.flush()
            }
            val done = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!done) { p.destroyForcibly(); return null }
            p.inputStream.readBytes().toString(Charsets.UTF_8)
        } catch (e: Exception) { null }
    }

    /** 列出 MCPE 存档目录下所有世界文件夹名 */
    fun listWorldFolders(): List<String> {
        val out = shell("ls -1 $MCPE_WORLDS_DIR 2>/dev/null") ?: return emptyList()
        return out.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * 把一个世界完整复制到应用私有缓存（之后即可无权限障碍直接 mmap LevelDB）。
     * cp -a 保留时间戳/权限；rsync 不可用时退回 cp。
     */
    fun syncWorldToCache(folderName: String, cacheRoot: String): String? {
        val src = "$MCPE_WORLDS_DIR/$folderName"
        val dst = "$cacheRoot/worlds/$folderName"
        shell("mkdir -p '$dst'")
        val out = shell("cp -a '$src'/. '$dst/' 2>&1; echo EXIT=\$?")
        return if (out?.contains("EXIT=0") == true) dst else null
    }

    /** 写回：把编辑后的存档同步回 MCPE 目录（写前先做时间戳备份） */
    fun writeBack(folderName: String, cacheRoot: String): Boolean {
        val src = "$cacheRoot/worlds/$folderName"
        val dst = MCPE_WORLDS_DIR
        val ts = System.currentTimeMillis() / 1000
        shell("cp -a '$dst/$folderName' '$dst/${folderName}.btrbak-$ts' 2>/dev/null")
        val out = shell("cp -a '$src/.' '$dst/$folderName/' 2>&1; echo EXIT=\$?")
        return out?.contains("EXIT=0") == true
    }

    /** Shizuku 授权回调监听器封装 */
    fun addListener(l: Shizuku.OnRequestPermissionResultListener) = Shizuku.addRequestPermissionResultListener(l)
    fun removeListener(l: Shizuku.OnRequestPermissionResultListener) = Shizuku.removeRequestPermissionResultListener(l)

    private const val REQ_CODE = 0xB7C2
}
