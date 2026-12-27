package com.yibiaotong.cluster.data.cloud

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 小哈换电云端数据的**持久化 + 全局共享**：
 *
 *  - 登录态（mobile / token / ticket / guid / userId / key）落 SharedPreferences，退出页面、杀进程、重启都还在，
 *    再进来直接拿这条会话去拉 `getReceiveBatteryInfoV3`，不用重新收验证码；
 *  - 电池列表与最后一帧快照一起落盘，进页面先用缓存秒显，再后台刷新（离线也有东西看，不显示 "--" 骗人）；
 *  - 全 App 只有这一份状态：4G 页、数据页、仪表页读的是同一个 [state]，不会各存一套。
 *
 * 会话失效（服务端 code=103）只做标记 [State.sessionDead]，不偷偷清空 —— 用户重新登录才覆盖。
 */
object SwapCloud {

    private const val SP = "cluster.v2.swap"
    private const val K_MOBILE = "mobile"
    private const val K_TOKEN = "token"
    private const val K_TICKET = "ticket"
    private const val K_GUID = "guid"
    private const val K_USER = "userId"
    private const val K_KEY = "key"
    private const val K_LIST = "batteries"
    private const val K_PICKED = "picked"
    private const val K_AT = "fetchedAt"
    private const val K_RAW = "raw"
    private const val K_DEAD = "sessionDead"

    data class State(
        val session: HelloPower.Session? = null,
        val batteries: List<HelloPower.SwapBattery> = emptyList(),
        val picked: String? = null,
        val snapshot: HelloPower.Snapshot? = null,
        /** 上次成功从服务器读到数据的时间（0 = 从没成功过） */
        val fetchedAt: Long = 0L,
        /** 接口最后一次的明文返回（原样展示，不做换算） */
        val raw: String = "",
        /** 服务端说过「登录信息已失效」（code=103）；重新登录成功后清零 */
        val sessionDead: Boolean = false
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var ctx: Context? = null

    /** 进程启动时调一次（Application 里），把上次的登录态与缓存读回来 */
    fun init(context: Context) {
        val app = context.applicationContext
        ctx = app
        val sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE)
        val mobile = sp.getString(K_MOBILE, null)
        val token = sp.getString(K_TOKEN, null)
        val key = sp.getString(K_KEY, null)
        val session = if (!mobile.isNullOrBlank() && !token.isNullOrBlank() && !key.isNullOrBlank()) {
            HelloPower.Session(
                mobile = mobile,
                token = token,
                ticket = sp.getString(K_TICKET, "") ?: "",
                guid = sp.getString(K_GUID, "") ?: "",
                userId = sp.getString(K_USER, "") ?: "",
                key = key
            )
        } else null
        val batteries = parseList(sp.getString(K_LIST, null))
        val picked = sp.getString(K_PICKED, null)
        _state.value = State(
            session = session,
            batteries = batteries,
            picked = picked ?: batteries.firstOrNull()?.batteryNo,
            snapshot = batteries.firstOrNull { it.batteryNo == (picked ?: batteries.firstOrNull()?.batteryNo) }
                ?.let { HelloPower.swapSnapshot(it) },
            fetchedAt = sp.getLong(K_AT, 0L),
            raw = sp.getString(K_RAW, "") ?: "",
            sessionDead = sp.getBoolean(K_DEAD, false)
        )
    }

    /** 登录成功：会话落盘，同时清掉「失效」标记 */
    fun saveSession(s: HelloPower.Session) {
        val sp = sp() ?: return
        sp.edit()
            .putString(K_MOBILE, s.mobile)
            .putString(K_TOKEN, s.token)
            .putString(K_TICKET, s.ticket)
            .putString(K_GUID, s.guid)
            .putString(K_USER, s.userId)
            .putString(K_KEY, s.key)
            .putBoolean(K_DEAD, false)
            .apply()
        _state.value = _state.value.copy(session = s, sessionDead = false)
    }

    /** 读到列表：列表 + 快照 + 原值一起落盘（[raw] 传 HelloPower.lastRaw） */
    fun saveResult(list: List<HelloPower.SwapBattery>, raw: String) {
        val keep = _state.value.picked?.takeIf { p -> list.any { it.batteryNo == p } } ?: list.firstOrNull()?.batteryNo
        val snap = list.firstOrNull { it.batteryNo == keep }?.let { HelloPower.swapSnapshot(it) }
        val sp = sp()
        sp?.edit()
            ?.putString(K_LIST, toJson(list).toString())
            ?.putString(K_PICKED, keep)
            ?.putLong(K_AT, System.currentTimeMillis())
            ?.putString(K_RAW, raw)
            ?.apply()
        _state.value = _state.value.copy(
            batteries = list, picked = keep, snapshot = snap,
            fetchedAt = System.currentTimeMillis(), raw = raw
        )
    }

    fun pick(batteryNo: String) {
        val snap = _state.value.batteries.firstOrNull { it.batteryNo == batteryNo }?.let { HelloPower.swapSnapshot(it) }
        sp()?.edit()?.putString(K_PICKED, batteryNo)?.apply()
        _state.value = _state.value.copy(picked = batteryNo, snapshot = snap)
    }

    /** 服务端说登录失效：只标记，不清数据 */
    fun markSessionDead() {
        sp()?.edit()?.putBoolean(K_DEAD, true)?.apply()
        _state.value = _state.value.copy(sessionDead = true)
    }

    /** 退出登录：会话与缓存全清（换账号时用） */
    fun clear() {
        sp()?.edit()?.clear()?.apply()
        _state.value = State()
    }

    /**
     * 用已保存的会话拉一次（阻塞，**必须在 IO 线程**调用）。
     * 返回 null = 成功；否则返回给用户看的一句话。code=103 会标记 sessionDead。
     */
    fun refreshBlocking(): String? {
        val s = _state.value.session ?: return "还没有登录小哈账号"
        return try {
            val list = HelloPower.swapList(s)
            saveResult(list, HelloPower.lastRaw)
            null
        } catch (e: HelloPower.ApiError) {
            if (e.code == 103) {
                markSessionDead()
                "登录信息已失效，请重新登录"
            } else {
                "读取失败：${e.message}（code=${e.code}）"
            }
        } catch (e: Throwable) {
            "读取失败：${e.message}"
        }
    }

    // ------------------------------------------------------------ 序列化

    private fun sp() = ctx?.getSharedPreferences(SP, Context.MODE_PRIVATE)

    private fun toJson(list: List<HelloPower.SwapBattery>): JSONArray {
        val arr = JSONArray()
        for (b in list) {
            arr.put(JSONObject().apply {
                put("batteryNo", b.batteryNo)
                put("batteryType", b.batteryType ?: "")
                b.batteryLife?.let { put("batteryLife", it) }
                b.level?.let { put("level", it) }
                b.reportTime?.let { put("reportTime", it) }
                b.reasonCode?.let { put("reasonCode", it) }
                put("reasonCodeText", b.reasonCodeText ?: "")
                put("electricity", b.electricity ?: "")
            })
        }
        return arr
    }

    private fun parseList(s: String?): List<HelloPower.SwapBattery> {
        if (s.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
        val out = ArrayList<HelloPower.SwapBattery>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val no = o.optString("batteryNo", "")
            if (no.isBlank()) continue
            out.add(
                HelloPower.SwapBattery(
                    batteryNo = no,
                    batteryType = o.optString("batteryType", "").takeIf { it.isNotBlank() },
                    batteryLife = if (o.has("batteryLife")) o.optInt("batteryLife") else null,
                    level = if (o.has("level")) o.optInt("level") else null,
                    reportTime = if (o.has("reportTime")) o.optLong("reportTime") else null,
                    reasonCode = if (o.has("reasonCode")) o.optInt("reasonCode") else null,
                    reasonCodeText = o.optString("reasonCodeText", "").takeIf { it.isNotBlank() },
                    electricity = o.optString("electricity", "").takeIf { it.isNotBlank() }
                )
            )
        }
        return out
    }
}
