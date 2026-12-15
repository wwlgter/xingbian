package io.github.wwlgter.xingbian.ui

import io.github.wwlgter.xingbian.core.Prefs
import org.json.JSONArray
import org.json.JSONObject

/** 首页的一个模块：id + 是否显示。顺序就是列表顺序。 */
data class HomeModule(val id: String, val enabled: Boolean)

/**
 * 首页布局配置。模块顺序、显示开关、工具入口、预设是否显示全部。
 * 只存 id，不存文案，改文案不会让旧配置失效。
 */
data class HomeLayout(
    val modules: List<HomeModule>,
    val tools: List<String>,
    val showAllPresets: Boolean
) {
    companion object {
        val MODULE_IDS = listOf("quick", "tools", "recent", "presets")
        val TOOL_IDS = listOf("convert", "audio", "video", "spatial")

        fun default() = HomeLayout(
            modules = MODULE_IDS.map { HomeModule(it, true) },
            tools = TOOL_IDS,
            showAllPresets = true
        )

        fun load(prefs: Prefs): HomeLayout {
            val raw = prefs.str(Prefs.K_HOME_LAYOUT, null)
            if (raw.isNullOrBlank()) return default()
            return try {
                val o = JSONObject(raw)
                val list = ArrayList<HomeModule>()
                val arr = o.optJSONArray("modules") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val id = m.optString("id", "")
                    if (id !in MODULE_IDS) continue
                    if (list.any { it.id == id }) continue
                    list.add(HomeModule(id, m.optBoolean("enabled", true)))
                }
                // 旧配置缺模块时补上，避免升级后模块凭空消失
                for (id in MODULE_IDS) if (list.none { it.id == id }) list.add(HomeModule(id, true))
                val toolsArr = o.optJSONArray("tools")
                val tools = if (toolsArr == null) TOOL_IDS else {
                    val ts = ArrayList<String>()
                    for (i in 0 until toolsArr.length()) {
                        val id = toolsArr.optString(i, "")
                        if (id in TOOL_IDS && id !in ts) ts.add(id)
                    }
                    ts
                }
                HomeLayout(list, tools, o.optBoolean("showAllPresets", true))
            } catch (e: Exception) {
                default()
            }
        }

        fun save(prefs: Prefs, layout: HomeLayout) {
            try {
                val o = JSONObject()
                val arr = JSONArray()
                for (m in layout.modules) {
                    arr.put(JSONObject().put("id", m.id).put("enabled", m.enabled))
                }
                o.put("modules", arr)
                val ta = JSONArray()
                for (id in layout.tools) ta.put(id)
                o.put("tools", ta)
                o.put("showAllPresets", layout.showAllPresets)
                prefs.put(Prefs.K_HOME_LAYOUT, o.toString())
            } catch (e: Exception) {
                // 配置写不进去不影响当前这次使用
            }
        }
    }
}
