package com.circuitlab.app.data

import com.circuitlab.app.domain.model.ComponentType
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.editor.EditorState
import com.circuitlab.app.ui.editor.PlacedComponent
import com.circuitlab.app.ui.editor.WireLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务8 实验室自动保存：序列化往返、空状态不复活、旧存档格式兼容、
 * 转入残留裁决、保存/读取失败不崩。全部离线（假 key-value 存储注入）。
 */
class LabAutosaveStoreTest {

    /** 内存假存储：模拟 SharedPreferences 的 key 存在性语义。 */
    private class FakeStorage : LabAutosaveStore.Storage {
        val strings = mutableMapOf<String, String>()
        val booleans = mutableMapOf<String, Boolean>()
        var failOnPut = false
        var failOnGet = false

        override fun string(key: String): String? {
            if (failOnGet) throw IllegalStateException("read failed")
            return strings[key]
        }

        override fun boolean(key: String): Boolean? {
            if (failOnGet) throw IllegalStateException("read failed")
            return booleans[key]
        }

        override fun put(strings: Map<String, String?>, booleans: Map<String, Boolean?>) {
            if (failOnPut) throw IllegalStateException("write failed")
            strings.forEach { (key, value) ->
                if (value == null) this.strings.remove(key) else this.strings[key] = value
            }
            booleans.forEach { (key, value) ->
                if (value == null) this.booleans.remove(key) else this.booleans[key] = value
            }
        }
    }

    private fun sampleEditor(): EditorState = EditorState(
        components = listOf(
            PlacedComponent(
                id = "c1", type = ComponentType.POWER_SOURCE, x = 0.15f, y = 0.5f,
                label = "电源\"E\"", voltage = 9.0
            ),
            PlacedComponent(
                id = "c2", type = ComponentType.SWITCH, x = 0.375f, y = 0.175f,
                label = "S1", closed = false
            ),
            PlacedComponent(
                id = "c3", type = ComponentType.RHEOSTAT, x = 0.625f, y = 0.85f,
                label = "RP1", sliderPosition = 0.35, maxResistance = 50.0,
                resistance = 17.5, confidence = 0.9
            ),
            PlacedComponent(
                id = "c4", type = ComponentType.LAMP, x = 0.85f, y = 0.5f,
                label = "L1", resistance = 12.0, ratedVoltage = 6.0, ratedPower = 3.0
            )
        ),
        wires = listOf(
            WireLink("w1", "c1", true, "c2", true),
            WireLink("w2", "c2", false, "c3", true),
            WireLink("w3", "c3", false, "c4", false),
            WireLink("w4", "c4", true, "c1", false)
        )
    )

    @Test
    fun roundTripPreservesEditorNameOrientationsAndFlags() {
        val storage = FakeStorage()
        val store = LabAutosaveStore(storage)
        val autosave = LabAutosave(
            editor = sampleEditor(),
            name = "我的串联实验",
            orientations = mapOf(
                "c1" to ComponentOrientation.VERTICAL,
                "c3" to ComponentOrientation.HORIZONTAL
            ),
            rectangularLayout = false,
            sourceInitialJson = "{\"version\":1,\"components\":[],\"wires\":[]}"
        )

        assertTrue(store.save(autosave))
        // 编辑器本体存的是现有 EditorState 格式，与手动保存实验一致
        assertEquals(
            autosave.editor.encode(),
            storage.strings[LabAutosaveStore.KEY_EDITOR_JSON]
        )
        assertEquals(autosave, store.load())
    }

    @Test
    fun neverSavedIsNullButClearedCanvasRestoresEmpty() {
        val store = LabAutosaveStore(FakeStorage())
        // 从未保存：null，调用方才用示例实验
        assertNull(store.load())
        assertNull(store.resolveInitial(null))

        // 先存一份非空，再清空画布保存空状态
        assertTrue(store.save(LabAutosave(editor = sampleEditor(), name = "实验A")))
        assertTrue(
            store.save(
                LabAutosave(editor = EditorState(), name = "未命名实验")
            )
        )
        val restored = store.load()
        assertNotNull("清空后必须恢复为空，不能当作从未保存回退示例", restored)
        assertTrue(restored!!.editor.components.isEmpty())
        assertTrue(restored.editor.wires.isEmpty())
        assertEquals("未命名实验", restored.name)
        // 无转入重进实验室：恢复的仍是空状态，旧实验不复活
        assertEquals(restored, store.resolveInitial(null))
    }

    @Test
    fun legacyEditorJsonWithMissingFieldsLoadsWithDefaults() {
        // 早期 EditorState 存档：无 version、无 confidence/rated* 等新字段
        val legacy = """
            {"components":[
              {"id":"c1","type":"POWER_SOURCE","x":0.2,"y":0.5,"label":"电源","voltage":6.0},
              {"id":"c2","type":"RESISTOR","x":0.8,"y":0.5,"label":"R1","resistance":20.0}
            ],"wires":[
              {"id":"w1","fromComponent":"c1","fromTerminalA":true,
               "toComponent":"c2","toTerminalA":true}
            ]}
        """.trimIndent()
        val storage = FakeStorage()
        storage.strings[LabAutosaveStore.KEY_EDITOR_JSON] = legacy

        val restored = LabAutosaveStore(storage).load()
        assertNotNull(restored)
        assertEquals(2, restored!!.editor.components.size)
        assertEquals(1, restored.editor.wires.size)
        val resistor = restored.editor.component("c2")!!
        assertEquals(20.0, resistor.resistance, 0.0)
        assertEquals(1.0, resistor.confidence, 0.0) // 缺字段走默认值
        assertNull(restored.name) // 旧存档无实验名 key，由调用方给默认名
        assertTrue(restored.orientations.isEmpty())
        assertNull(restored.rectangularLayout)
    }

    @Test
    fun legacyCircuitJsonLoadsWithConnectionsRebuilt() {
        // CircuitJson 存档（节点模型，无坐标/导线列表）：连接关系必须重建
        val legacy = """
            {"groundNodeId":"n2",
             "nodes":[{"id":"n1"},{"id":"n2"}],
             "components":[
               {"id":"c1","type":"POWER_SOURCE","nodeA":"n1","nodeB":"n2",
                "label":"电源","voltage":6.0},
               {"id":"c2","type":"RESISTOR","nodeA":"n1","nodeB":"n2",
                "label":"R1","resistance":10.0}
             ]}
        """.trimIndent()

        val editor = LabAutosaveCodec.decodeEditor(legacy)
        assertNotNull(editor)
        assertEquals(2, editor!!.components.size)
        // 同节点端子链式连线：n1、n2 各一条
        assertEquals(2, editor.wires.size)
        val circuit = editor.toCircuit()
        val power = circuit.components.first { it.id == "c1" }
        val resistor = circuit.components.first { it.id == "c2" }
        assertEquals(power.nodeA, resistor.nodeA)
        assertEquals(power.nodeB, resistor.nodeB)
    }

    @Test
    fun staleInitialJsonDoesNotOverwriteAutosavedEdits() {
        val store = LabAutosaveStore(FakeStorage())
        val transferred = sampleEditor().encode()
        // 首次转入：载入转入电路
        val first = store.resolveInitial(transferred)
        assertEquals(sampleEditor(), first!!.editor)
        assertEquals(transferred, first.sourceInitialJson)

        // 用户在实验室改了实验（删掉灯泡）并自动保存
        val edited = sampleEditor().withoutComponent("c4")
        assertTrue(
            store.save(
                first.copy(editor = edited, name = "改过的实验")
            )
        )
        // 离开再进：initialEditorJson 仍是旧转入值（残留），必须恢复编辑结果
        val reentered = store.resolveInitial(transferred)
        assertEquals(edited, reentered!!.editor)
        assertEquals("改过的实验", reentered.name)
        // 杀进程重开：无转入，同样恢复编辑结果
        assertEquals(edited, store.resolveInitial(null)!!.editor)
    }

    @Test
    fun freshInitialJsonWinsOverAutosave() {
        val store = LabAutosaveStore(FakeStorage())
        assertTrue(
            store.save(
                LabAutosave(
                    editor = sampleEditor(),
                    name = "旧实验",
                    sourceInitialJson = "old-transfer"
                )
            )
        )
        val fresh = EditorState(
            components = listOf(
                PlacedComponent("c9", ComponentType.RESISTOR, 0.5f, 0.5f, label = "R9")
            )
        ).encode()
        val resolved = store.resolveInitial(fresh)
        assertEquals(1, resolved!!.editor.components.size)
        assertEquals("c9", resolved.editor.components[0].id)
        assertNull(resolved.name) // 新转入重置实验名/朝向/矩形标记
        assertTrue(resolved.orientations.isEmpty())
        assertEquals(false, resolved.rectangularLayout)
        assertEquals(fresh, resolved.sourceInitialJson)
    }

    @Test
    fun corruptInitialJsonKeepsAutosaveAndCorruptAutosaveIsNull() {
        val store = LabAutosaveStore(FakeStorage())
        assertTrue(store.save(LabAutosave(editor = sampleEditor(), name = "保住我")))
        // 损坏的新转入不能冲掉自动保存
        val resolved = store.resolveInitial("{not json")
        assertEquals(sampleEditor(), resolved!!.editor)
        assertEquals("{not json", resolved.sourceInitialJson)

        // 自动保存本身损坏：返回 null（示例兜底），不抛异常
        val corruptStorage = FakeStorage()
        corruptStorage.strings[LabAutosaveStore.KEY_EDITOR_JSON] = "{broken"
        assertNull(LabAutosaveStore(corruptStorage).load())
        assertNull(LabAutosaveCodec.decodeEditor(""))
        assertNull(LabAutosaveCodec.decodeEditor(null))
    }

    @Test
    fun orientationsForDeletedOrUnknownComponentsAreDropped() {
        val storage = FakeStorage()
        val store = LabAutosaveStore(storage)
        assertTrue(
            store.save(
                LabAutosave(
                    editor = sampleEditor(),
                    orientations = mapOf(
                        "c1" to ComponentOrientation.VERTICAL,
                        "deleted" to ComponentOrientation.VERTICAL
                    )
                )
            )
        )
        assertEquals(
            mapOf("c1" to ComponentOrientation.VERTICAL),
            store.load()!!.orientations
        )
        // 损坏的朝向 JSON / 未知枚举：丢弃，不拖垮整份恢复
        storage.strings[LabAutosaveStore.KEY_ORIENTATIONS_JSON] =
            "{\"c1\":\"DIAGONAL\",\"c2\":\"VERTICAL\"}"
        assertEquals(
            mapOf("c2" to ComponentOrientation.VERTICAL),
            store.load()!!.orientations
        )
        storage.strings[LabAutosaveStore.KEY_ORIENTATIONS_JSON] = "not json"
        assertTrue(store.load()!!.orientations.isEmpty())
    }

    @Test
    fun saveAndLoadFailuresDegradeWithoutCrashing() {
        val storage = FakeStorage()
        val store = LabAutosaveStore(storage)
        storage.failOnPut = true
        assertFalse(store.save(LabAutosave(editor = sampleEditor())))
        storage.failOnPut = false
        storage.failOnGet = true
        assertNull(store.load())
        assertNull(store.resolveInitial(null))
    }
}
