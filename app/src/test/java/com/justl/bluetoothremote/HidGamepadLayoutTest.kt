/*
 * Copyright 2026 Just L
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.justl.bluetoothremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手柄 HID 描述符与报告打包的一致性单测。
 *
 * 内联一个极简 HID item 解析器，在 JVM 上直接读取 Report 4 的真实声明，
 * 与 [HidReportBuilder.gamepadReport] 的实际打包结果对照，
 * 拦住「改了描述符忘了改打包」这类回归（本项目多次在轴/按钮位上踩过）。
 *
 * 断言按**当前方案**书写——8 字节、轴 X/Y/Z/Rx、无 Hat switch（[4] 为 Const 保留字节）、
 * 按钮位分布 byte5/byte6/byte7（按钮 1-8 / 9-16 / 17-24）。
 * 若将来再改描述符，这些断言会立刻失败，强制同步更新打包逻辑，正是本测试的价值。
 */
class HidGamepadLayoutTest {

    private data class Field(val page: Int, val usage: Int, val bits: Int, val isConst: Boolean)

    /**
     * 解析 [desc] 中指定 Report ID 的所有 Input 字段。
     * reportCount > 1 时按 usage 列表展开为多个字段；usage 不足则重复最后一个。
     * 关键点：每个 main item（含 Collection / End Collection）之后清空 local items，
     * 否则会把 Collection 的 Usage(Game Pad) 误当成第一个字段的 usage。
     */
    private fun parseInputs(desc: ByteArray, targetReportId: Int): List<Field> {
        val out = mutableListOf<Field>()
        var page = 0
        var size = 0
        var count = 0
        var rid = 0
        val locals = mutableListOf<Int>()
        var usageMin = -1
        var i = 0
        while (i < desc.size) {
            val prefix = desc[i].toInt() and 0xFF
            i++
            val len = prefix and 0x03
            val type = (prefix shr 2) and 0x03
            val tag = (prefix shr 4) and 0x0F
            var value = 0
            repeat(len) { value = value or ((desc[i].toInt() and 0xFF) shl (8 * it)); i++ }
            when (type) {
                1 -> when (tag) { // Global
                    0 -> page = value       // Usage Page
                    7 -> size = value       // Report Size
                    8 -> rid = value        // Report ID
                    9 -> count = value      // Report Count
                }
                2 -> when (tag) { // Local
                    0 -> locals.add(value)  // Usage
                    1 -> usageMin = value   // Usage Minimum
                    2 -> if (usageMin >= 0) { // Usage Maximum → 展开区间
                        for (u in usageMin..value) locals.add(u)
                        usageMin = -1
                    }
                }
                0 -> { // Main: Input / Output / Feature / Collection / End Collection
                    if (tag == 8 && rid == targetReportId && size > 0) {
                        val isConst = (value and 0x01) != 0
                        repeat(count) { idx ->
                            val usage = if (locals.isEmpty()) -1 else locals[minOf(idx, locals.lastIndex)]
                            out.add(Field(page, usage, size, isConst))
                        }
                    }
                    locals.clear()
                    usageMin = -1
                }
            }
        }
        return out
    }

    private val report4 by lazy { parseInputs(HidConstants.HID_DESCRIPTOR, 4) }
    private val axes get() = report4.filter { !it.isConst && it.page == 0x01 && it.usage in 0x30..0x35 }

    @Test
    fun `report4 轴 usage 顺序为 X Y Z Rx`() {
        assertEquals(listOf(0x30, 0x31, 0x32, 0x33), axes.map { it.usage })
    }

    @Test
    fun `轴 usage 无重复`() {
        val usages = axes.map { it.usage }
        assertEquals(usages.size, usages.distinct().size)
    }

    @Test
    fun `report4 位宽 64bit 且报告 8 字节`() {
        assertEquals(64, report4.sumOf { it.bits })
        assertEquals(8, HidReportBuilder.gamepadReport(0).size)
    }

    @Test
    fun `不声明 Hat switch 避免幽灵轴`() {
        assertEquals(0, report4.count { !it.isConst && it.page == 0x01 && it.usage == 0x39 })
        // [4] 必须是 Const 占位，保证报告仍 8 字节、按钮字节不移位。
        assertTrue(report4.any { it.isConst && it.bits == 8 })
    }

    @Test
    fun `按钮 usage 上限与按钮数常量一致`() {
        val maxUsage = report4.filter { !it.isConst && it.page == 0x09 }.maxOf { it.usage }
        assertEquals(HidConstants.GAMEPAD_BUTTON_COUNT, maxUsage)
    }

    @Test
    fun `padBit 落在正确的报告字节与位`() {
        for (bit in 0..16) {
            val r = HidReportBuilder.gamepadReport(1 shl bit)
            val (byteIdx, bitOff) = when {
                bit <= 7 -> 5 to bit
                bit <= 15 -> 6 to bit - 8
                else -> 7 to bit - 16
            }
            assertTrue("padBit $bit → byte$byteIdx bit$bitOff", (r[byteIdx].toInt() and 0xFF) and (1 shl bitOff) != 0)
        }
        assertTrue("padBit 最大值须小于按钮数常量", HidConstants.GAMEPAD_BUTTON_COUNT > 16)
    }

    @Test
    fun `摇杆值原样写入 byte0 到 byte3 且右摇杆两轴落在不同字节`() {
        val r = HidReportBuilder.gamepadReport(0, lx = 10, ly = 20, rx = 30, ry = 40)
        assertArrayEquals(byteArrayOf(10, 20, 30, 40), r.copyOfRange(0, 4))
        assertNotEquals(r[2], r[3])
        // 新方案无副本字节：byte5..7 全为按钮位，按钮全松开时应为 0。
        assertEquals(0.toByte(), r[5])
        assertEquals(0.toByte(), r[6])
        assertEquals(0.toByte(), r[7])
    }

    @Test
    fun `保留字节 4 恒为 0`() {
        assertEquals(0, HidReportBuilder.gamepadReport(0)[4].toInt() and 0xFF)
    }
}
