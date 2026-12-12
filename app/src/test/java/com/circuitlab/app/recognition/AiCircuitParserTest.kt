package com.circuitlab.app.recognition

import com.circuitlab.app.domain.model.ComponentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V7 电路 JSON 解析容错 + 图片预处理纯函数离线测试（不发网络、不碰 Bitmap）。
 */
class AiCircuitParserTest {

    private val standardJson = """
        {
          "problemText": "电源6V，R1=10Ω",
          "knownConditions": ["电源电压6V", "R1=10Ω"],
          "asked": ["电路电流"],
          "groundNodeId": "gnd",
          "components": [
            {"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","label":"电源","voltage":6,"confidence":0.95},
            {"id":"R1","type":"RESISTOR","nodeA":"pos","nodeB":"gnd","label":"R1","resistance":10,"confidence":0.9}
          ],
          "uncertainties": []
        }
    """.trimIndent()

    @Test fun parseStandardJson() {
        val r = AiCircuitParser.parseJson(standardJson)
        assertFalse(r.parseFailed)
        assertNotNull(r.circuit)
        assertEquals(2, r.circuit!!.components.size)
        assertEquals("gnd", r.circuit.groundNodeId)
        assertEquals(10.0, r.circuit.component("R1")!!.resistance, 1e-9)
        assertEquals(2, r.knownConditions.size)
    }

    @Test fun parseMarkdownFencedWithProse() {
        val raw = "识别结果如下：\n```json\n$standardJson\n```\n请确认。"
        val r = AiCircuitParser.parseJson(raw)
        assertNotNull(r.circuit)
        assertEquals(2, r.circuit!!.components.size)
    }

    @Test fun parseNonJsonFailsExplicitly() {
        val r = AiCircuitParser.parseJson("抱歉，我无法看清这张图片中的电路。", "OCR文字")
        assertNull(r.circuit)
        assertTrue(r.parseFailed)
        assertEquals("OCR文字", r.problemText)
        assertTrue(r.uncertainties.any { it.contains("识别没成功") })
        assertTrue(r.uncertainties.any { it.contains("自己动手搭电路") })
    }

    @Test fun parseEmptyComponentsFailsExplicitly() {
        val r = AiCircuitParser.parseJson("""{"components":[],"uncertainties":["图太糊"]}""")
        assertNull(r.circuit)
        assertTrue(r.parseFailed)
        assertTrue(r.uncertainties.any { it.contains("一个元件都没认出来") })
    }

    @Test fun parseUnitStringsAndPercentAndSynonyms() {
        val raw = """
        {"problemText":"题","knownConditions":"电源电压6V；R1=10Ω","asked":"电路电流",
         "components":[
           {"id":"P","type":"BATTERY","nodeA":"pos","nodeB":"gnd","voltage":"6V","confidence":95},
           {"id":"R1","type":"电阻","nodes":["pos","mid"],"resistance":"10Ω","confidence":"0.9"},
           {"id":"R2","type":"滑动变阻器","from":"mid","to":"gnd","maxResistance":"20欧","sliderPosition":"50%","confidence":0.85},
           {"id":"S","type":"SWITCH","a":"pos","b":"mid","closed":"闭合","confidence":0.99}
         ]}
        """.trimIndent()
        val r = AiCircuitParser.parseJson(raw)
        assertNotNull(r.circuit)
        val c = r.circuit!!
        assertEquals(ComponentType.POWER_SOURCE, c.component("P")!!.type)
        assertEquals(6.0, c.component("P")!!.voltage, 1e-9)
        assertEquals(0.95, c.component("P")!!.confidence, 1e-9)
        assertEquals(10.0, c.component("R1")!!.resistance, 1e-9)
        assertEquals("mid", c.component("R1")!!.nodeB)
        assertEquals(20.0, c.component("R2")!!.maxResistance, 1e-9)
        assertEquals(0.5, c.component("R2")!!.sliderPosition, 1e-9)
        assertTrue(c.component("S")!!.closed)
        // knownConditions 单字符串按；拆，asked 单字符串成一项
        assertEquals(2, r.knownConditions.size)
        assertEquals(listOf("电路电流"), r.askedQuantities)
        // ground 缺失时取电源负极
        assertEquals("gnd", c.groundNodeId)
    }

    @Test fun parseWrappedRootAndComponentMap() {
        val raw = """
        {"circuit":{"components":{
           "P":{"type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","voltage":3},
           "L1":{"type":"BULB","nodeA":"pos","nodeB":"gnd","resistance":5}
        }},"problemText":"小灯泡题"}
        """.trimIndent()
        val r = AiCircuitParser.parseJson(raw)
        assertNotNull(r.circuit)
        assertEquals(2, r.circuit!!.components.size)
        assertEquals(ComponentType.LAMP, r.circuit.component("L1")!!.type)
        assertEquals("小灯泡题", r.problemText)
    }

    @Test fun parseDuplicateIdsRenamedAndUnknownTypeSkipped() {
        val raw = """
        {"components":[
          {"id":"R1","type":"RESISTOR","nodeA":"a","nodeB":"gnd","resistance":10},
          {"id":"R1","type":"RESISTOR","nodeA":"a","nodeB":"gnd","resistance":20},
          {"id":"X","type":"TRANSISTOR","nodeA":"a","nodeB":"gnd"},
          {"id":"Y","type":"RESISTOR","nodeA":"","nodeB":"gnd"}
        ]}
        """.trimIndent()
        val r = AiCircuitParser.parseJson(raw)
        assertNotNull(r.circuit)
        assertEquals(2, r.circuit!!.components.size)
        assertNotNull(r.circuit.component("R1-2"))
        assertTrue(r.uncertainties.any { it.contains("重复") })
        assertTrue(r.uncertainties.any { it.contains("没认出来是什么") })
        assertTrue(r.uncertainties.any { it.contains("两头没接完整") })
        assertTrue(r.uncertainties.any { it.contains("没认出电源") })
    }

    @Test fun parseTrailingCommas() {
        val raw = """{"components":[{"id":"P","type":"POWER_SOURCE","nodeA":"pos","nodeB":"gnd","voltage":6,},],}"""
        val r = AiCircuitParser.parseJson(raw)
        assertNotNull(r.circuit)
        assertEquals(1, r.circuit!!.components.size)
    }

    @Test fun numberValueUnits() {
        assertEquals(10.0, AiCircuitParser.numberValue("10Ω", 0.0), 1e-9)
        assertEquals(1500.0, AiCircuitParser.numberValue("1.5kΩ", 0.0), 1e-9)
        assertEquals(0.5, AiCircuitParser.numberValue("500mA", 0.0), 1e-9)
        assertEquals(6.0, AiCircuitParser.numberValue(6, 0.0), 1e-9)
        assertEquals(0.0, AiCircuitParser.numberValue("看不清", 0.0), 1e-9)
        assertEquals(0.0, AiCircuitParser.numberValue(null, 0.0), 1e-9)
    }

    @Test fun ratioAndBooleanValues() {
        assertEquals(0.5, AiCircuitParser.ratioValue("50%", 0.0), 1e-9)
        assertEquals(0.95, AiCircuitParser.ratioValue(95, 0.0), 1e-9)
        assertEquals(0.9, AiCircuitParser.ratioValue("0.9", 0.0), 1e-9)
        assertTrue(AiCircuitParser.booleanValue("闭合", false))
        assertFalse(AiCircuitParser.booleanValue("断开", true))
        assertFalse(AiCircuitParser.booleanValue("open", true))
        assertTrue(AiCircuitParser.booleanValue(null, true))
    }

    @Test fun componentTypeSynonyms() {
        assertEquals(
            ComponentType.POWER_SOURCE, AiCircuitParser.parseComponentType("battery")
        )
        assertEquals(
            ComponentType.RHEOSTAT, AiCircuitParser.parseComponentType("滑动变阻器")
        )
        assertEquals(
            ComponentType.AMMETER, AiCircuitParser.parseComponentType("电流表")
        )
        assertNull(AiCircuitParser.parseComponentType("TRANSISTOR"))
        assertNull(AiCircuitParser.parseComponentType(""))
    }

    // ---------- 图片预处理纯函数（EXIF 方向 / 采样） ----------

    @Test fun orientationTransformAllDirections() {
        // EXIF orientation 常量值：1 正常 2 水平翻 3 180 4 垂直翻
        // 5 转置 6 顺时针90 7 横转 8 逆时针90
        assertTrue(OcrEngine.orientationTransform(1).isIdentity)
        assertEquals(90f, OcrEngine.orientationTransform(6).rotationDegrees)
        assertEquals(180f, OcrEngine.orientationTransform(3).rotationDegrees)
        assertEquals(270f, OcrEngine.orientationTransform(8).rotationDegrees)
        assertTrue(OcrEngine.orientationTransform(2).flipHorizontal)
        assertTrue(OcrEngine.orientationTransform(4).flipVertical)
        assertTrue(OcrEngine.orientationTransform(0).isIdentity)
        assertTrue(OcrEngine.orientationTransform(99).isIdentity)
    }

    @Test fun sampleSizePowersOfTwo() {
        assertEquals(1, OcrEngine.sampleSize(1000, 800, 2048))
        assertEquals(2, OcrEngine.sampleSize(4000, 3000, 2048))
        assertEquals(4, OcrEngine.sampleSize(8000, 6000, 2048))
        assertEquals(1, OcrEngine.sampleSize(0, 0, 2048))
    }
}
