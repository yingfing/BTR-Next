package com.btr.next.core

/**
 * LevelDB JNI 接口。
 *
 * 修复点（对应原版卡顿问题之一）：
 * 原版在每次编辑时都可能重复 open/close DB（WorldData.load/openDB 各处调用）。
 * 新版由 WorldRepository 持有唯一句柄，open 一次终身复用，所有调用都在 IO 线程。
 */
interface LevelDbStore : AutoCloseable {
    fun open(path: String)
    fun get(key: ByteArray): ByteArray?
    fun put(key: ByteArray, value: ByteArray)
    fun delete(key: ByteArray)
    fun keysWithPrefix(prefix: ByteArray): List<ByteArray>
    override fun close()
}

/** Native 实现，由 leveldb-mcpe（Mojang 魔改版）提供，经 JNI 绑定。 */
class NativeLevelDb : LevelDbStore {

    private external fun nativeOpen(path: String)
    private external fun nativeGet(key: ByteArray): ByteArray?
    private external fun nativePut(key: ByteArray, value: ByteArray)
    private external fun nativeDelete(key: ByteArray)
    private external fun nativeKeysWithPrefix(prefix: ByteArray): Array<ByteArray>
    private external fun nativeClose()

    companion object { init { System.loadLibrary("btrleveldb") } }

    override fun open(path: String) = nativeOpen(path)
    override fun get(key: ByteArray) = nativeGet(key)
    override fun put(key: ByteArray, value: ByteArray) = nativePut(key, value)
    override fun delete(key: ByteArray) = nativeDelete(key)
    override fun keysWithPrefix(prefix: ByteArray) = nativeKeysWithPrefix(prefix).toList()
    override fun close() = nativeClose()}
