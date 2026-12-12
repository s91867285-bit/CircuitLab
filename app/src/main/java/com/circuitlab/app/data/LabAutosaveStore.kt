package com.circuitlab.app.data

import android.content.Context
import android.content.SharedPreferences
import com.circuitlab.app.ui.circuit.scene.ComponentOrientation
import com.circuitlab.app.ui.editor.EditorState
import org.json.JSONObject

/**
 * 实验室自动保存（任务8）：离开实验室页（PageHost 不保活实验室页，离开即销毁）
 * 或杀进程后，再进实验室恢复上次实验，而不是重置为示例/转入电路。
 *
 * 存储选型：复用实验室已在用的 SharedPreferences「circuit_lab」（引导标记
 * lab_guide_seen 同文件），只新增 key，不加依赖、不动 Room 表结构。
 * 编辑器本体直接存现有序列化 [EditorState.encode]（与手动「保存实验」落
 * Room ExperimentEntity.stateJson 的格式完全一致，不造新格式）；实验名 /
 * 元件朝向 / 矩形整理标记是 EditorState 之外的实验室层状态，分别存独立
 * key。朝向用 org.json 对象（元件id -> 枚举名），与 [CircuitJson] 同栈。
 *
 * 空状态语义：清空画布后保存的是合法的空 EditorState JSON，key 仍然存在；
 * 「从未保存过」是 key 不存在。两者靠 key 存在性区分，恢复时空就是空，
 * 不复活旧实验、也不回退示例。
 *
 * 转入电路语义：分析页「在实验室编辑」经 initialEditorJson 转入，MainActivity
 * 不清该值，离开再进时它仍是旧转入 JSON。若无条件优先 initial，用户在
 * 实验室的修改每次重进都会被旧转入电路覆盖。故保存时记录已消费的转入
 * JSON（[LabAutosave.sourceInitialJson]）：与已消费相同说明是残留值，
 * 恢复自动保存；不同才是新的转入，优先载入并在保存时记为已消费。
 * 唯一取舍：把内容完全相同的电路再次转入实验室时，会恢复上次编辑结果
 * 而非一份全新的转入副本（电路相同，差异只在后续编辑）。
 */

/** 防抖：变更停止后多久落盘。拖动/滑杆连续变更期间不写盘。 */
const val LAB_AUTOSAVE_DEBOUNCE_MS = 500L

/** 节流上限：连续变更超过此时长仍未停，也至少落盘一次。 */
const val LAB_AUTOSAVE_MAX_WAIT_MS = 2_000L

/**
 * 一份自动保存快照。[name] / [rectangularLayout] 为 null 表示旧存档没有
 * 该字段，由调用方给默认值；[sourceInitialJson] 见文件头转入语义。
 */
data class LabAutosave(
    val editor: EditorState,
    val name: String? = null,
    val orientations: Map<String, ComponentOrientation> = emptyMap(),
    val rectangularLayout: Boolean? = null,
    val sourceInitialJson: String? = null
)

/** 纯编解码（无 Android 依赖，可离线单测）：容错，损坏输入不抛异常。 */
object LabAutosaveCodec {

    /**
     * 解码编辑器 JSON，兼容两种现有存档格式：
     * - [EditorState.encode]（version/wires，含缺字段的早期版本，缺字段走默认值）；
     * - [CircuitJson.encode]（nodes/groundNodeId/nodeA，无坐标与导线列表，
     *   经 [EditorState.fromCircuit] 重建布局与导线，连接关系不变）。
     * null / 空白 / 损坏 / 过大一律返回 null，绝不编造电路。
     */
    fun decodeEditor(json: String?): EditorState? {
        if (json.isNullOrBlank() || json.length > 1_000_000) return null
        val isCircuitJson = runCatching {
            val root = JSONObject(json)
            !root.has("wires") && (
                root.has("nodes") || root.has("groundNodeId") ||
                    root.optJSONArray("components")
                        ?.optJSONObject(0)?.has("nodeA") == true
                )
        }.getOrDefault(false)
        return if (isCircuitJson) {
            CircuitJson.decode(json)?.let { runCatching { EditorState.fromCircuit(it) }.getOrNull() }
        } else {
            runCatching { EditorState.decode(json) }.getOrNull()
        }
    }

    fun encodeOrientations(orientations: Map<String, ComponentOrientation>): String =
        JSONObject().apply {
            orientations.forEach { (id, orientation) -> put(id, orientation.name) }
        }.toString()

    /**
     * 解码朝向：损坏 JSON / 未知枚举 / 不在 [validIds] 内的元件（已删除元件
     * 的残留朝向，id 可能被新元件复用）一律丢弃，不抛异常。
     */
    fun decodeOrientations(
        json: String?,
        validIds: Set<String>
    ): Map<String, ComponentOrientation> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(json)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    if (id !in validIds) continue
                    val orientation = runCatching {
                        ComponentOrientation.valueOf(root.optString(id))
                    }.getOrNull() ?: continue
                    put(id, orientation)
                }
            }
        }.getOrDefault(emptyMap())
    }

    /**
     * 由各 key 的原始值组装快照。[editorJson] 为 null（从未保存）或损坏时
     * 返回 null；合法的空 EditorState 返回空快照（清空后恢复为空）。
     */
    fun decode(
        editorJson: String?,
        name: String?,
        orientationsJson: String?,
        rectangularLayout: Boolean?,
        sourceInitialJson: String?
    ): LabAutosave? {
        val editor = decodeEditor(editorJson) ?: return null
        return LabAutosave(
            editor = editor,
            name = name?.take(50),
            orientations = decodeOrientations(
                orientationsJson, editor.components.map { it.id }.toSet()
            ),
            rectangularLayout = rectangularLayout,
            sourceInitialJson = sourceInitialJson
        )
    }

    /**
     * 实验室初始状态决策（见文件头转入语义）：
     * - 无转入（null/空白）：恢复自动保存；从未保存返回 null（调用方用示例）。
     * - 转入与已消费相同：残留值，恢复自动保存（用户的后续编辑优先）。
     * - 新转入且可解码：载入转入电路，名/朝向/矩形标记重置，记为已消费。
     * - 新转入但损坏：不丢自动保存，保留它并把该转入记为已消费，避免每次
     *   进实验室都重试同一份损坏数据；无自动保存时返回 null（示例兜底）。
     */
    fun resolveInitial(initialEditorJson: String?, saved: LabAutosave?): LabAutosave? {
        if (initialEditorJson.isNullOrBlank()) return saved
        if (initialEditorJson == saved?.sourceInitialJson) return saved
        val decoded = decodeEditor(initialEditorJson)
        return if (decoded != null) {
            LabAutosave(
                editor = decoded,
                rectangularLayout = false,
                sourceInitialJson = initialEditorJson
            )
        } else {
            saved?.copy(sourceInitialJson = initialEditorJson)
        }
    }
}

/**
 * 自动保存的读写层。底层 key-value 抽象出来是为了离线单测（假存储注入）；
 * 生产实现是 SharedPreferences。所有读写都吞异常降级：保存失败返回 false、
 * 读取失败返回 null，绝不把存储异常抛到组合期/副作用里闪退。
 */
class LabAutosaveStore internal constructor(private val storage: Storage) {

    interface Storage {
        fun string(key: String): String?
        fun boolean(key: String): Boolean?

        /** 一次写入全部 key；值为 null 表示删除该 key。 */
        fun put(strings: Map<String, String?>, booleans: Map<String, Boolean?>)
    }

    /** 读取自动保存；从未保存 / 损坏 / 读取失败返回 null。 */
    fun load(): LabAutosave? = runCatching {
        LabAutosaveCodec.decode(
            editorJson = storage.string(KEY_EDITOR_JSON),
            name = storage.string(KEY_NAME),
            orientationsJson = storage.string(KEY_ORIENTATIONS_JSON),
            rectangularLayout = storage.boolean(KEY_RECTANGULAR),
            sourceInitialJson = storage.string(KEY_SOURCE_INITIAL_JSON)
        )
    }.getOrNull()

    /** 初始状态决策：读自动保存并与转入 JSON 按 [LabAutosaveCodec.resolveInitial] 裁决。 */
    fun resolveInitial(initialEditorJson: String?): LabAutosave? =
        LabAutosaveCodec.resolveInitial(initialEditorJson, load())

    /**
     * 落盘一份快照。编辑器 JSON 永远写入（空状态也写，key 存在即「保存过」）；
     * 朝向只保留现存元件的，防删除残留串到复用 id 的新元件上。
     * 返回是否成功；失败不抛异常（下一次变更/离开页面时还会再存）。
     */
    fun save(autosave: LabAutosave): Boolean = runCatching {
        val validIds = autosave.editor.components.map { it.id }.toSet()
        storage.put(
            strings = mapOf(
                KEY_EDITOR_JSON to autosave.editor.encode(),
                KEY_NAME to autosave.name?.take(50),
                KEY_ORIENTATIONS_JSON to LabAutosaveCodec.encodeOrientations(
                    autosave.orientations.filterKeys { it in validIds }
                ),
                KEY_SOURCE_INITIAL_JSON to autosave.sourceInitialJson
            ),
            booleans = mapOf(KEY_RECTANGULAR to autosave.rectangularLayout)
        )
        true
    }.getOrDefault(false)

    companion object {
        /** 与实验室引导标记共用的现有 SharedPreferences 文件。 */
        const val PREFS_NAME = "circuit_lab"
        const val KEY_EDITOR_JSON = "lab_autosave_editor_json"
        const val KEY_NAME = "lab_autosave_name"
        const val KEY_ORIENTATIONS_JSON = "lab_autosave_orientations_json"
        const val KEY_RECTANGULAR = "lab_autosave_rectangular"
        const val KEY_SOURCE_INITIAL_JSON = "lab_autosave_source_initial_json"

        fun create(context: Context): LabAutosaveStore = LabAutosaveStore(
            SharedPreferencesStorage(
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            )
        )
    }

    private class SharedPreferencesStorage(
        private val prefs: SharedPreferences
    ) : Storage {
        override fun string(key: String): String? = prefs.getString(key, null)

        override fun boolean(key: String): Boolean? =
            if (prefs.contains(key)) prefs.getBoolean(key, false) else null

        override fun put(strings: Map<String, String?>, booleans: Map<String, Boolean?>) {
            // apply：内存立即生效（同进程切页重进立刻读到新值），磁盘异步写，
            // 系统在 Activity 暂停/停止时 flush 队列；不在主线程做 fsync 免卡帧。
            prefs.edit().apply {
                strings.forEach { (key, value) ->
                    if (value == null) remove(key) else putString(key, value)
                }
                booleans.forEach { (key, value) ->
                    if (value == null) remove(key) else putBoolean(key, value)
                }
            }.apply()
        }
    }
}
