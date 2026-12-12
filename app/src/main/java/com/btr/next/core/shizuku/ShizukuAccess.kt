package com.btr.next.core.shizuku

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

/**
 * Shizuku 访问层 —— App 内嵌 rish。
 *
 * 背景：Android 11+ 的 scoped storage 下，MCPE 存档位于
 *   /storage/emulated/0/Android/data/com.mojang.minecraftpe/files/games/com.mojang/minecraftWorlds
 * 属于其他应用的私有目录，普通应用（含 SAF 文件树）几乎无法完整访问。
 * 用户装机流程：装 Shizuku App（无线调试或 adb 启动）→ 授权本 App →
 * 本 App 即可用 shell(uid 2000)/root 权限执行命令，等效于把 rish 打包进 App。
 *
 * 实现：经 ShizukuBinderWrapper 远程调用 IShizukuService.newProcess（rish 的底层通道，
 * Shizuku.newProcess 快捷方法在 v13.1.x 已私有化，此为官方文档认可的低层写法）。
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
     * 经 Shizuku 执行 shell 命令（等效 rish）。返回 stdout，失败返回 null。
     */
    fun shell(cmd: String, timeoutMs: Long = 30_000): String? {
        if (!isGranted()) return null
        val binder = Shizuku.getBinder() ?: return null
        return try {
            val service = IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
            val process = service.newProcess(arrayOf("sh"), null, null)

            // 写入命令后关闭写端 → 远程 sh 收到 EOF 自动退出
            ParcelFileDescriptor.AutoCloseOutputStream(process.getOutputStream()).use { os ->
                os.write(cmd.toByteArray(Charsets.UTF_8))
                os.write("\nexit\n".toByteArray())
                os.flush()
            }

            val output = process.getInputStream().let { pfd ->
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            }
            // 带超时的等待；大文件复制可能较慢，超时则放弃
            val deadline = System.currentTimeMillis() + timeoutMs
            while (process.alive() && System.currentTimeMillis() < deadline) { Thread.sleep(50) }
            if (process.alive()) { process.destroy(); return null }
            output.toString(Charsets.UTF_8)
        } catch (e: Exception) { null }
    }

    /** 列出 MCPE 存档目录下所有世界文件夹名 */
    fun listWorldFolders(): List<String> {
        val out = shell("ls -1 $MCPE_WORLDS_DIR 2>/dev/null") ?: return emptyList()
        return out.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * 把一个世界完整复制到应用私有缓存（之后即可无权限障碍直接 mmap LevelDB）。
     * cp -a 保留时间戳/权限。
     */
    fun syncWorldToCache(folderName: String, cacheRoot: String): String? {
        val src = "$MCPE_WORLDS_DIR/$folderName"
        val dst = "$cacheRoot/worlds/$folderName"
        shell("mkdir -p '$dst'")
        val out = shell("cp -a '$src'/. '$dst/' 2>&1; echo EXIT=\$?", timeoutMs = 600_000)
        return if (out?.contains("EXIT=0") == true) dst else null
    }

    /** 写回：把编辑后的存档同步回 MCPE 目录（写前先做时间戳备份） */
    fun writeBack(folderName: String, cacheRoot: String): Boolean {
        val src = "$cacheRoot/worlds/$folderName"
        val dst = MCPE_WORLDS_DIR
        val ts = System.currentTimeMillis() / 1000
        shell("cp -a '$dst/$folderName' '$dst/${folderName}.btrbak-$ts' 2>/dev/null", timeoutMs = 600_000)
        val out = shell("cp -a '$src/.' '$dst/$folderName/' 2>&1; echo EXIT=\$?", timeoutMs = 600_000)
        return out?.contains("EXIT=0") == true
    }

    /** Shizuku 授权回调监听器封装（SAM：onRequestPermissionResult(requestCode, grantResult)） */
    fun addListener(l: Shizuku.OnRequestPermissionResultListener) =
        Shizuku.addRequestPermissionResultListener(l)

    fun removeListener(l: Shizuku.OnRequestPermissionResultListener) =
        Shizuku.removeRequestPermissionResultListener(l)

    private const val REQ_CODE = 0xB7C2
}
