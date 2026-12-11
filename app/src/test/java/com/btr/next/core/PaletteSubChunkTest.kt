package com.btr.next.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 调色板子区块解码算法单测。
 * 与独立 Python 对拍脚本（verify_palette.py）逻辑一致，四组用例全部镜像覆盖。
 */
class PaletteSubChunkTest {

    // ---------- 测试工具：构造标准调色板子区块字节流 ----------

    private fun leStr(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        return ByteArray(2).also { it[0] = b.size.toByte(); it[1] = (b.size shr 8).toByte() } + b
    }

    private fun paletteEntry(name: String): ByteArray {
        val body = ByteArrayOutputStream()
        body.write(8); body.write(leStr("name"))      // String "name"
        body.write(leStr(name))
        body.write(3); body.write(leStr("vers"))      // Int "vers"
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(17879556).let { body.write(it.array()) }
        body.write(0)                                  // End
        val payload = body.toByteArray()
        return byteArrayOf(10.toByte()) + leStr("") + payload   // Compound + 空名
    }

    /** bits/words/palette 组装一层；indexFn(blockIdx) -> 调色板下标 */
    private fun layer(bits: Int, indexFn: (Int) -> Int, palette: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(bits)
        val blocksPerWord = 32 / bits
        val wordCount = (4096 + blocksPerWord - 1) / blocksPerWord
        for (w in 0 until wordCount) {
            var word = 0
            for (i in 0 until blocksPerWord) {
                val idx = w * blocksPerWord + i
                if (idx >= 4096) break
                word = word or (((indexFn(idx) and ((1 shl bits) - 1))) shl (i * bits))
            }
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(word)
                .let { out.write(it.array()) }
        }
        palette.forEach { out.write(paletteEntry(it)) }
        return out.toByteArray()
    }

    private fun idxOf(x: Int, y: Int, z: Int) = (x shl 8) or (z shl 4) or y

    // ---------- 用例 1：版本 8 单层，2 bits 调色板 ----------
    @Test
    fun `decode version8 single layer`() {
        val names = listOf("minecraft:air", "minecraft:stone", "minecraft:grass_block", "minecraft:diamond_ore")
        val fn: (Int) -> Int = { i ->
            when (i) { idxOf(3, 5, 7) -> 1; idxOf(10, 2, 15) -> 2; idxOf(15, 9, 3) -> 3; else -> 0 }
        }
        val blob = byteArrayOf(8, 1) + layer(2, fn, names)
        val sub = PaletteSubChunk.decode(blob, yBase = 0, hasYHeader = false)
        assertEquals("minecraft:stone", sub.blockName(3, 5, 7))  // (x,z,y)=(3,7,5) → 索引885
        assertEquals("minecraft:grass_block", sub.blockName(10, 2, 15))
        assertEquals("minecraft:diamond_ore", sub.blockName(15, 9, 3))
        assertEquals("minecraft:air", sub.blockName(1, 1, 1))
    }

    // ---------- 用例 2：版本 9（1.18）带 y-offset 头 ----------
    @Test
    fun `decode version9 with y offset`() {
        val names = listOf("minecraft:deepslate", "minecraft:air")
        val fn: (Int) -> Int = { if (it == idxOf(0, 0, 0)) 1 else 0 }
        val blob = byteArrayOf(9, 1, 5) + layer(2, fn, names)   // yOffset=5 → yBase=80
        val sub = PaletteSubChunk.decode(blob, yBase = -1, hasYHeader = true)
        assertEquals(80, sub.yBase)
        // fn 映射：原点=air，其余=deepslate
        assertEquals("minecraft:air", sub.blockName(0, 80, 0))
        assertEquals("minecraft:deepslate", sub.blockName(1, 81, 1))
    }

    // ---------- 用例 3：17 项大调色板（6 bits）----------
    @Test
    fun `decode large palette 6 bits`() {
        val names = (0 until 17).map { "minecraft:fake_$it" }
        val fn: (Int) -> Int = { if (it == idxOf(7, 7, 7)) 16 else 0 }
        val blob = byteArrayOf(8, 1) + layer(6, fn, names)
        val sub = PaletteSubChunk.decode(blob, yBase = 0, hasYHeader = false)
        assertEquals("minecraft:fake_16", sub.blockName(7, 7, 7))
        assertTrue(sub.blockName(0, 0, 0) == "minecraft:fake_0")
    }

    // ---------- 用例 4：多层子区块，验证层边界判定 ----------
    @Test
    fun `decode multi layer`() {
        val a = listOf("minecraft:air", "minecraft:stone")
        val b = listOf("minecraft:air", "minecraft:water")
        val layerA = layer(2, { if (it == 0) 1 else 0 }, a)
        val layerB = layer(2, { if (it == 1) 1 else 0 }, b)
        val blob = byteArrayOf(8, 2) + layerA + layerB
        val sub = PaletteSubChunk.decode(blob, yBase = 0, hasYHeader = false)
        // 层 1（上层）：block0=(0,0,0) 是 stone
        assertEquals("minecraft:stone", sub.blockName(0, 0, 0))
        // 层 2（下层）：block1=(0,1,0) 是 water（上层该处为 air，落到下层取到）
        assertEquals("minecraft:water", sub.blockName(0, 1, 0))
    }
}
