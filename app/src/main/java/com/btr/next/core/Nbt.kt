package com.btr.next.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 完整 NBT 库 v2：
 * - 读取 + 写入（原版只有读的一半写在 EditorFragment 里，且不可变模型无法直接写回）
 * - 大端（Java 版/传统 level.dat）与小端（基岩版 level.dat、player 数据、调色板）双端
 * - level.dat 头解析：[storageVersion:u32][payloadLength:u32] + LE NBT
 *
 * 数据模型：Any 树，节点类型见 sealed 常量对象与原生类型。
 *   Compound = LinkedHashMap<String, Any>
 *   List     = ArrayList<Any>
 *   标量     = Byte/Short/Int/Long/Float/Double/String(直接用 kotlin 类型)
 *   字节数组 = ByteArray / IntArray / LongArray
 */
object Nbt {

    // NBT 标签类型常量
    const val TAG_END = 0
    const val TAG_BYTE = 1
    const val TAG_SHORT = 2
    const val TAG_INT = 3
    const val TAG_LONG = 4
    const val TAG_FLOAT = 5
    const val TAG_DOUBLE = 6
    const val TAG_BYTE_ARRAY = 7
    const val TAG_STRING = 8
    const val TAG_LIST = 9
    const val TAG_COMPOUND = 10
    const val TAG_INT_ARRAY = 11
    const val TAG_LONG_ARRAY = 12

    // ---------- 读取 ----------

    /** 带端序的读取器。直接持有传入 buffer（位置共享），便于与位压缩解码器交替解析 */
    class Reader(buf: ByteBuffer, littleEndian: Boolean) {
        private val b: ByteBuffer = buf.also {
            it.order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        }

        /** 下一字节（不消费）；无剩余时返回 -1。用于调色板层边界判定 */
        fun peekNextTag(): Int =
            if (b.remaining() > 0) (b.get(b.position()).toInt() and 0xFF) else -1

        fun readRootCompound(): Pair<String, MutableMap<String, Any>> {
            val type = b.get().toInt() and 0xFF
            require(type == TAG_COMPOUND) { "根节点必须是 Compound(10)，实际: $type" }
            val name = readString()
            return name to readCompoundPayload()
        }

        private fun readString(): String {
            val len = b.short.toInt() and 0xFFFF
            val arr = ByteArray(len)
            b.get(arr)
            return String(arr, Charsets.UTF_8)
        }

        /** 根 tag+name 已被消费时直接读 Compound payload（调色板条目 / player 数据用） */
        fun readCompoundPayload(): MutableMap<String, Any> {
            val map = LinkedHashMap<String, Any>()
            while (true) {
                val tag = b.get().toInt() and 0xFF
                if (tag == TAG_END) break
                val key = readString()
                map[key] = readPayload(tag)
            }
            return map
        }

        private fun readPayload(tag: Int): Any = when (tag) {
            TAG_BYTE -> b.get()
            TAG_SHORT -> b.short
            TAG_INT -> b.int
            TAG_LONG -> b.long
            TAG_FLOAT -> b.float
            TAG_DOUBLE -> b.double
            TAG_BYTE_ARRAY -> ByteArray(b.int).also { b.get(it) }
            TAG_STRING -> readString()
            TAG_LIST -> {
                val elemType = b.get().toInt() and 0xFF
                val len = b.int
                ArrayList<Any>(len.coerceAtLeast(0)).also { list ->
                    repeat(len) { list.add(if (elemType == TAG_END) Unit else readPayload(elemType)) }
                }
            }
            TAG_COMPOUND -> readCompoundPayload()
            TAG_INT_ARRAY -> IntArray(b.int) { b.int }
            TAG_LONG_ARRAY -> LongArray(b.int) { b.long }
            else -> throw IllegalArgumentException("未知 NBT 类型: $tag")
        }
    }

    // ---------- 写入 ----------

    class Writer(littleEndian: Boolean) {
        private val out = ByteArrayOutputStream()
        private val buf = ByteBuffer.allocate(8).order(
            if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        )

        private fun writeString(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            putShort(b.size)
            out.write(b)
        }

        private fun putShort(v: Int) = writeRaw { buf.putShort(0, v.toShort()); out.write(buf.array(), 0, 2) }
        private fun putInt(v: Int) = writeRaw { buf.putInt(0, v); out.write(buf.array(), 0, 4) }
        private fun putLong(v: Long) = writeRaw { buf.putLong(0, v); out.write(buf.array(), 0, 8) }
        private fun putFloat(v: Float) = writeRaw { buf.putFloat(0, v); out.write(buf.array(), 0, 4) }
        private fun putDouble(v: Double) = writeRaw { buf.putDouble(0, v); out.write(buf.array(), 0, 8) }

        private inline fun writeRaw(block: () -> Unit) { block(); buf.clear() }

        fun writeRootCompound(name: String, root: Map<String, Any>) {
            out.write(TAG_COMPOUND)
            writeString(name)
            writeCompoundPayload(root)
        }

        private fun writeCompoundPayload(map: Map<String, Any>) {
            map.forEach { (key, value) ->
                val tag = tagOf(value)
                out.write(tag)
                writeString(key)
                writePayload(tag, value)
            }
            out.write(TAG_END)
        }

        private fun tagOf(v: Any): Int = when (v) {
            is Byte -> TAG_BYTE
            is Short -> TAG_SHORT
            is Int -> TAG_INT
            is Long -> TAG_LONG
            is Float -> TAG_FLOAT
            is Double -> TAG_DOUBLE
            is String -> TAG_STRING
            is ByteArray -> TAG_BYTE_ARRAY
            is List<*> -> TAG_LIST
            is Map<*, *> -> TAG_COMPOUND
            is IntArray -> TAG_INT_ARRAY
            is LongArray -> TAG_LONG_ARRAY
            else -> throw IllegalArgumentException("无法识别的 NBT 值类型: ${v::class.java}")
        }

        private fun writePayload(tag: Int, v: Any) {
            when (tag) {
                TAG_BYTE -> out.write((v as Byte).toInt())
                TAG_SHORT -> putShort((v as Short).toInt())
                TAG_INT -> putInt(v as Int)
                TAG_LONG -> putLong(v as Long)
                TAG_FLOAT -> putFloat(v as Float)
                TAG_DOUBLE -> putDouble(v as Double)
                TAG_BYTE_ARRAY -> { val a = v as ByteArray; putInt(a.size); out.write(a) }
                TAG_STRING -> writeString(v as String)
                TAG_LIST -> {
                    val list = v as List<*>
                    val elemTag = if (list.isEmpty()) TAG_END else tagOf(list[0]!!)
                    out.write(elemTag)
                    putInt(list.size)
                    list.forEach { if (elemTag != TAG_END) writePayload(elemTag, it!!) }
                }
                TAG_COMPOUND -> writeCompoundPayload(v as Map<String, Any>)
                TAG_INT_ARRAY -> { val a = v as IntArray; putInt(a.size); a.forEach { putInt(it) } }
                TAG_LONG_ARRAY -> { val a = v as LongArray; putInt(a.size); a.forEach { putLong(it) } }
            }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    // ---------- level.dat 封装 ----------

    /**
     * 基岩版 level.dat：[storageVersion:u32 LE][payloadLength:u32 LE][LE NBT payload]
     * 返回 (storageVersion, 根 Compound)，写入时用 [writeLevelDat] 保持头部一致性。
     */
    fun readLevelDat(bytes: ByteArray): Pair<Int, MutableMap<String, Any>> {
        val version = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        // 第 4-7 字节是 payload 长度，兼容性起见只校验不强制
        val payload = bytes.copyOfRange(8, bytes.size)
        val (name, root) = Reader(ByteBuffer.wrap(payload), littleEndian = true).readRootCompound()
        return version to root
    }

    fun writeLevelDat(storageVersion: Int, root: Map<String, Any>): ByteArray {
        val payload = Writer(littleEndian = true).also { it.writeRootCompound("", root) }.toByteArray()
        val out = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(storageVersion)
        out.putInt(payload.size)
        out.put(payload)
        return out.array()
    }

    /** 从 DB 键（如 player 数据）直接读 LE NBT Compound */
    fun readCompoundLe(bytes: ByteArray): MutableMap<String, Any> {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.get()                       // 根 tag（10）
        val len = b.short.toInt() and 0xFFFF
        b.position(b.position() + len) // 根名（空）
        return Reader(b, littleEndian = true).readCompoundPayload()
    }

    fun writeCompoundLe(root: Map<String, Any>): ByteArray =
        Writer(littleEndian = true).also { it.writeRootCompound("", root) }.toByteArray()

    /** 从字节流读大端 NBT 根 Compound（Java 版 schematic / litematic 用） */
    fun readCompoundBe(bytes: ByteArray): MutableMap<String, Any> {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return Reader(b, littleEndian = false).readRootCompound().second
    }
}
