package com.yibiaotong.cluster.data.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

/**
 * 第三方 4G 电池云端接口：小哈换电（哈啰换电，不是小哈智电）。
 *
 * 出处（逐项核对，非猜测）：
 *  · 换电 action 与模型：哈啰 App 6.91.0（com.jingyao.easybike）classes5.dex 的
 *    com.hellobike.routerprotocol.service.changebattery —— network.a 是 Retrofit 接口（@POST + @MustLogin + @Body），
 *    请求模型上的 @ActionValue 注解给出 action：
 *      · GetBatteryListRequest  → switchpower.user.getReceiveBatteryInfoV3（返回 MyBatteryBean.batteryList: BatteryBean[]）
 *      · GetBindBatteryDetailRequest（batteries:[{batteryNo,batteryLife}]）
 *                                → switchpower.user.getBindBatteryDetail（返回 BindBatteryDetailBean.bindBatteries: BatteryStatusBean[]）
 *    BatteryBean 字段：batteryNo / batteryType / batteryLife / level / reportTime / reasonCode / reasonCodeText；
 *    BatteryStatusBean 字段：batteryNo / errorCode / info{electricity} / success。
 *  · 域名与网关：classes18 的 gateway/enviroment.b 把 BizTypeEnum.SWITCHPOWER 映射到
 *    https://switchpowerapi.hellobike.com/api（与小O 智电同一域名）。
 *  · 公共参数：classes4 的 networking.http.core.w$b（SignConverter.autoWireBasicParameter）把
 *    systemCode / version / token / clientId / ticket 等自动写进请求 JSON 体；
 *    请求头签名见 classes18 的 library.encrypt.RequestCrypto.signRequest：chaos=true、timestamp、nonce、signature。
 *  · 实测（2026-12-22，/tmp/hb/HB.java，小O 同款 AES-128-CBC + HmacSHA1 签名）：下列 action 用假 token 请求均返回
 *    {"code":103,"msg":"登录信息已失效, 请重新登录"} 而不是 104「route not set」→ 路由存在且服务端接受这套加密/签名：
 *    switchpower.user.getReceiveBatteryInfoV3 / getReceiveBatteryInfoV2 / getBindBatteryDetail / info /
 *    history.package / effecive.package / getHistoryOrderList / cabinet.info / cabinet.newInfo / getReturnBatteryHint /
 *    get.bluetooth.data / show.hint / common / city.config / book.info / insurance.list / installmentDetails。
 *  · 登录仍走 https://api.hellobike.com/api?user.account.weixinMobileLogin（与 小O 智电相同，alpha76 真机已登录成功）。
 *  · 未验证：这套 token 能否直接过 getReceiveBatteryInfoV3 的登录态；batteryLife / level 的确切含义（只原样展示，不换算）。
 *
 * 所有方法都是阻塞网络调用，必须在 IO 线程里执行；读不到的字段一律 null，不补数。
 */
object HelloPower {

    private const val HOST_BIZ = "https://switchpowerapi.hellobike.com"
    private const val HOST_LOGIN = "https://api.hellobike.com"
    private const val SYSTEM_CODE = "LB64"
    private const val VERSION = "2.1.1"
    private const val APP_VERSION = "8.0.80"
    private const val CITY_CODE = "010"
    private const val CHAOS_ENV = "pro-1.1.3-beta.1"
    // 开源版：第三方 App 的签名参数已移除（留空即云端功能不可用，不影响其余功能）
    private const val PRO_KEY = ""
    private const val SIGN_SECRET = ""
    private const val UA = "Mozilla/5.0 (Linux; Android 16; PJF110 Build/UKQ1.231108.001; wv) AppleWebKit/537.36 (KHTML, like Gecko) MicroMessenger/8.0.80 NetType/WIFI Language/zh_CN"
    private const val REFERER = "https://servicewechat.com/wx9d7f582059211357/12/page-frame.html"
    private const val SSID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val RAND = SecureRandom()

    const val ACTION_SWAP_LIST = "switchpower.user.getReceiveBatteryInfoV3"
    const val ACTION_SWAP_DETAIL = "switchpower.user.getBindBatteryDetail"

    /** 接口返回的错误（code != 0；103 = 登录已失效） */
    class ApiError(val code: Int, message: String) : Exception(message)

    data class Session(
        val mobile: String, val token: String, val ticket: String,
        val guid: String, val userId: String, val key: String
    )

    /** 小哈换电「我的电池」一条，字段名照哈啰 App BatteryBean / BatteryStatusBean */
    data class SwapBattery(
        val batteryNo: String,
        val batteryType: String? = null,
        val batteryLife: Int? = null,
        val level: Int? = null,
        val reportTime: Long? = null,
        val reasonCode: Int? = null,
        val reasonCodeText: String? = null,
        val electricity: String? = null,   // getBindBatteryDetail → bindBatteries[].info.electricity
        val detailSuccess: Boolean? = null,
        val detailErrorCode: Int? = null
    )

    /** 云端读回来的一帧电池数据；换电接口只给到 SOC 候选，其余字段为 null（界面显示 --） */
    data class Snapshot(
        val soc: Int?,
        val socFrom: String?,          // "batteryLife" / "electricity" / null
        val batteryType: String?,
        val level: Int?,
        val reportTime: Long?,
        val reasonCodeText: String?
    )

    // ------------------------------------------------------------ 加解密 / 签名

    private fun aesDo(mode: Int, data: ByteArray, keyText: String = PRO_KEY): ByteArray {
        if (keyText.length != 16) throw ApiError(-1, "开源版未配置云端签名参数（HelloPower.PRO_KEY），4G 云端功能未启用")
        val kb = keyText.toByteArray(Charsets.UTF_8)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(mode, SecretKeySpec(kb, "AES"), IvParameterSpec(kb))
        return c.doFinal(data)
    }

    fun encrypt(plain: String): String =
        Base64.encodeToString(aesDo(Cipher.ENCRYPT_MODE, plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    /** Base64 归一：去空白/引号、补尾部 '='（服务端有时省掉） */
    private fun b64(s0: String): String {
        var s = s0.trim().trim('"').trim('\'').replace(Regex("\\s"), "")
        when (s.length % 4) { 2 -> s += "=="; 3 -> s += "=" }
        return s
    }

    /** 标准 base64 与 URL-safe 两种都试（后者把 +/ 写成 -_） */
    private fun decodeB64(s: String): ByteArray =
        runCatching { Base64.decode(s, Base64.DEFAULT) }
            .getOrElse { Base64.decode(s.replace('+', '-').replace('/', '_'), Base64.URL_SAFE or Base64.NO_WRAP) }

    /**
     * 解密响应密文：**必须先把 Base64 解成字节，再喂给 AES**（alpha75 修）。
     */
    fun decrypt(cipher: String, keyText: String? = null): String {
        val raw = decodeB64(b64(cipher))
        return String(aesDo(Cipher.DECRYPT_MODE, raw, keyText?.takeIf { it.length == 16 } ?: PRO_KEY), Charsets.UTF_8)
    }

    /** HmacSHA1(secret, body + timestamp + nonce) → 十六进制；返回 (timestamp, nonce, signature) */
    fun sign(body: String): Triple<String, String, String> {
        if (SIGN_SECRET.isEmpty()) throw ApiError(-1, "开源版未配置云端签名参数（HelloPower.SIGN_SECRET），4G 云端功能未启用")
        val ts = System.currentTimeMillis().toString()
        val nonce = (RAND.nextInt(900_000) + 100_000).toString()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(SIGN_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        val raw = mac.doFinal((body + ts + nonce).toByteArray(Charsets.UTF_8))
        val hex = raw.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        return Triple(ts, nonce, hex)
    }

    fun ssid(): String {
        val sb = StringBuilder()
        repeat(15) { sb.append(SSID_CHARS[RAND.nextInt(62)]) }
        return sb.append("_").append(SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())).toString()
    }

    // ------------------------------------------------------------ HTTP

    private fun readJson(conn: HttpURLConnection, altKey: String? = null): JSONObject {
        val bytes = ByteArrayOutputStream()
        // 4xx/5xx 的正文在 errorStream 里，读 inputStream 会直接抛异常、丢掉服务端原话
        val ins0 = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
            ?: throw ApiError(-1, "接口没有返回内容（HTTP ${conn.responseCode}）")
        ins0.use { ins ->
            val buf = ByteArray(4096)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                bytes.write(buf, 0, n)
            }
        }
        val raw = String(bytes.toByteArray(), Charsets.UTF_8).trim()
        if (raw.startsWith("{")) return JSONObject(raw)
        // 有的接口会把密文再包成 JSON 字符串（带引号和转义），先脱一层壳再解密
        val body = if (raw.startsWith("\"")) {
            runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull() ?: raw
        } else raw
        val cipherBytes = runCatching { decodeB64(b64(body)) }.getOrNull()
        val keys = listOfNotNull(PRO_KEY, altKey?.takeIf { it.length == 16 && it != PRO_KEY })
        val plain = cipherBytes?.let { cb ->
            keys.firstNotNullOfOrNull { k ->
                runCatching { String(aesDo(Cipher.DECRYPT_MODE, cb, k), Charsets.UTF_8) }.getOrNull()
            }
        }
        plain?.let { txt ->
            runCatching { JSONObject(txt) }.getOrNull()?.let { return it }
        }
        // 解不开时把「字符数 / 解出的字节数 / 是否 16 的倍数」一起报出来，下次一眼看是格式问题还是密钥问题
        val n = cipherBytes?.size ?: 0
        throw ApiError(
            -1,
            "接口返回无法解析（HTTP ${conn.responseCode}，${raw.length} 字符 / $n 字节" +
                (if (n > 0 && n % 16 != 0) "，不是 16 的倍数" else "") +
                "，开头：${raw.take(40)}）"
        )
    }

    /** 登录域：明文 JSON POST，返回 data 对象 */
    private fun postPlain(url: String, body: JSONObject): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Referer", REFERER)
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)); it.flush() }
            val resp = readJson(conn)
            val code = requireCode(resp)
            if (code != 0) throw ApiError(code, resp.optString("msg", ""))
            return resp.optJSONObject("data") ?: JSONObject()
        } finally {
            conn.disconnect()
        }
    }

    /** 只发请求、把解好的 JSON 原样返回，不做 code 判定（诊断探测要拿原始 code/内容） */
    private fun sendSigned(payload: JSONObject, action: String, altKey: String? = null): JSONObject {
        val plain = payload.toString()
        val cipher = encrypt(plain)
        val (ts, nonce, sig) = sign(plain)
        val conn = URL("$HOST_BIZ/api?$action").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("chaos", "true")
            conn.setRequestProperty("x-chaos-env", CHAOS_ENV)
            conn.setRequestProperty("systemCode", SYSTEM_CODE)
            conn.setRequestProperty("timestamp", ts)
            conn.setRequestProperty("nonce", nonce)
            conn.setRequestProperty("signature", sig)
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Referer", REFERER)
            conn.doOutput = true
            conn.outputStream.use { it.write(cipher.toByteArray(Charsets.UTF_8)); it.flush() }
            return readJson(conn, altKey)
        } finally {
            conn.disconnect()
        }
    }

    /** 响应里必须有 code：没有 code 不能当成功（optInt 默认 0 会把异常返回吞成成功） */
    private fun requireCode(resp: JSONObject): Int {
        if (!resp.has("code") || resp.isNull("code")) {
            throw ApiError(-1, "接口没返回 code（原文开头：${resp.toString().take(80)}）")
        }
        return resp.optInt("code", 0)
    }

    private fun basePayload(action: String): JSONObject = JSONObject().apply {
        put("systemCode", SYSTEM_CODE)
        put("version", VERSION)
        put("appVersion", APP_VERSION)
        put("action", action)
        put("cityCode", CITY_CODE)
    }

    private fun authedPayload(s: Session, action: String): JSONObject = basePayload(action).apply {
        put("token", s.token)
        put("ticket", s.ticket)
    }

    // ------------------------------------------------------------ 业务接口

    /** 发短信验证码：user.account.sendCodeV2 */
    fun sendCode(mobile: String) {
        val body = JSONObject().apply {
            put("action", "user.account.sendCodeV2")
            put("systemCode", SYSTEM_CODE)
            put("env", "pro")
            put("mobile", mobile)
            put("ssid", ssid())
        }
        postPlain("$HOST_LOGIN/api?user.account.sendCodeV2", body)
    }

    /** 验证码登录：user.account.weixinMobileLogin（platform=1, channel=57） */
    fun login(mobile: String, code: String): Session {
        val body = JSONObject().apply {
            put("action", "user.account.weixinMobileLogin")
            put("platform", 1)
            put("env", "pro")
            put("systemCode", SYSTEM_CODE)
            put("channel", 57)
            put("mobile", mobile)
            put("code", code)
            put("ssid", ssid())
        }
        val d = postPlain("$HOST_LOGIN/api?user.account.weixinMobileLogin", body)
        var uid = d.optString("userId", "")
        if (uid.isEmpty()) uid = d.optString("newUserId", "")
        return Session(
            mobile = mobile,
            token = d.optString("token", ""),
            ticket = d.optString("ticket", ""),
            guid = d.optString("guid", ""),
            userId = uid,
            key = d.optString("key", "")
        )
    }

    /** 最近一次请求的完整明文返回（给 4G 页的「原始返回」看，不参与任何换算） */
    @Volatile
    var lastRaw: String = ""
        private set

    /** 一条探测结果：请求了哪个 action、服务端 code、里面找到几条数组元素、原文开头 */
    data class Probe(val label: String, val action: String, val code: Int, val count: Int, val head: String)

    private fun intOf(o: JSONObject, k: String): Int? {
        if (!o.has(k) || o.isNull(k)) return null
        return when (val v = o.opt(k)) {
            is Number -> v.toInt()
            else -> v?.toString()?.toIntOrNull()
        }
    }

    private fun longOf(o: JSONObject, k: String): Long? {
        if (!o.has(k) || o.isNull(k)) return null
        return when (val v = o.opt(k)) {
            is Number -> v.toLong()
            else -> v?.toString()?.toLongOrNull()
        }
    }

    /**
     * 小哈换电「我的电池」：先调 switchpower.user.getReceiveBatteryInfoV3 拿 batteryList（电池编号自动取，不用手填），
     * 再把拿到的 [{batteryNo, batteryLife}] 喂给 switchpower.user.getBindBatteryDetail 拿每块电池的 info.electricity。
     * 两步的明文返回都写进 [lastRaw]，界面上原样展示。
     */
    fun swapList(s: Session): List<SwapBattery> {
        val p = authedPayload(s, ACTION_SWAP_LIST)
        val resp = try {
            sendSigned(p, ACTION_SWAP_LIST, s.key)
        } catch (e: Throwable) {
            lastRaw = "请求失败：${e.message}"
            throw e
        }
        lastRaw = resp.toString()
        val code = requireCode(resp)
        if (code != 0) throw ApiError(code, resp.optString("msg", ""))
        val arr = resp.optJSONObject("data")?.optJSONArray("batteryList")
            ?: run {
                val all = ArrayList<JSONArray>()
                collectArrays(resp, all, 0)
                all.maxByOrNull { it.length() } ?: JSONArray()
            }
        val out = ArrayList<SwapBattery>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val no = o.optString("batteryNo", "").takeIf { it.isNotBlank() } ?: continue
            out.add(
                SwapBattery(
                    batteryNo = no,
                    batteryType = o.optString("batteryType", "").takeIf { it.isNotBlank() },
                    batteryLife = intOf(o, "batteryLife"),
                    level = intOf(o, "level"),
                    reportTime = longOf(o, "reportTime"),
                    reasonCode = intOf(o, "reasonCode"),
                    reasonCodeText = o.optString("reasonCodeText", "").takeIf { it.isNotBlank() }
                )
            )
        }
        if (out.isEmpty()) return out

        // 第二步：绑定电池详情
        val req = JSONArray()
        for (b in out) {
            req.put(JSONObject().apply {
                put("batteryNo", b.batteryNo)
                b.batteryLife?.let { put("batteryLife", it) }
            })
        }
        val dp = authedPayload(s, ACTION_SWAP_DETAIL).apply { put("batteries", req) }
        val dr = runCatching { sendSigned(dp, ACTION_SWAP_DETAIL, s.key) }
        lastRaw = lastRaw + "\n\n[" + ACTION_SWAP_DETAIL + "]\n" + (dr.getOrNull()?.toString() ?: "请求失败：${dr.exceptionOrNull()?.message}")
        val details = dr.getOrNull()?.optJSONObject("data")?.optJSONArray("bindBatteries") ?: return out
        val byNo = HashMap<String, JSONObject>()
        for (i in 0 until details.length()) {
            val o = details.optJSONObject(i) ?: continue
            val no = o.optString("batteryNo", "")
            if (no.isNotEmpty()) byNo[no] = o
        }
        // 真机实测（alpha78 截图）第二步返回的是**扁平字段**：{"batteryNo":"8911007467","batteryLife":83,"level":1,
        // "reportTime":1797935360261,"reasonCode":0,"reasonCodeText":"成功"}，没有 info 对象。
        // 所以列表项缺的字段一律用详情里的同名值补（详情没有才保持 null，界面显示 --）。
        return out.map { b ->
            val d = byNo[b.batteryNo] ?: return@map b
            val info = d.optJSONObject("info")
            b.copy(
                batteryLife = intOf(d, "batteryLife") ?: b.batteryLife,
                level = intOf(d, "level") ?: b.level,
                reportTime = longOf(d, "reportTime") ?: b.reportTime,
                reasonCode = intOf(d, "reasonCode") ?: b.reasonCode,
                reasonCodeText = d.optString("reasonCodeText", "").takeIf { it.isNotBlank() } ?: b.reasonCodeText,
                electricity = info?.optString("electricity", "")?.takeIf { it.isNotBlank() } ?: b.electricity,
                detailSuccess = if (d.has("success")) d.optBoolean("success", false) else null,
                detailErrorCode = intOf(d, "errorCode")
            )
        }
    }

    /** 列表读不到时，用同一个登录会话再问几个换电候选 action；只原样带回 code/条数/原文开头，不据此拼电池 */
    fun probeSwap(s: Session): List<Probe> {
        val cands = listOf(
            ACTION_SWAP_LIST to "我的电池 V3",
            "switchpower.user.getReceiveBatteryInfoV2" to "我的电池 V2",
            "switchpower.user.info" to "用户信息",
            "switchpower.user.history.package" to "历史套餐",
            "switchpower.user.effecive.package" to "当前套餐",
            "switchpower.user.getHistoryOrderList" to "换电历史订单"
        )
        val out = ArrayList<Probe>()
        for ((action, label) in cands) {
            val p = authedPayload(s, action)
            val r = runCatching { sendSigned(p, action, s.key) }
            val resp = r.getOrNull()
            out.add(
                Probe(
                    label = label,
                    action = action,
                    code = resp?.optInt("code", -1) ?: (r.exceptionOrNull() as? ApiError)?.code ?: -1,
                    count = resp?.let { r0 ->
                        val all = ArrayList<JSONArray>()
                        collectArrays(r0, all, 0)
                        all.maxByOrNull { it.length() }?.length() ?: 0
                    } ?: 0,
                    head = (resp?.toString() ?: r.exceptionOrNull()?.message ?: "").replace(Regex("\\s+"), " ").take(160)
                )
            )
        }
        return out
    }

    private fun collectArrays(o: JSONObject, out: MutableList<JSONArray>, depth: Int) {
        if (depth > 3) return
        val it = o.keys()
        while (it.hasNext()) {
            when (val v = o.opt(it.next())) {
                is JSONArray -> out.add(v)
                is JSONObject -> collectArrays(v, out, depth + 1)
            }
        }
    }

    /**
     * 把换电接口的一个 BatteryBean 映射成 Snapshot：
     * SOC 只取能确定是百分数的字段（batteryLife 0..100 优先，其次 electricity 数字 0..100），两个都不是就 null（界面 --）。
     * batteryLife / level 的确切含义未验证，所以原值另存 level，界面也会原样展示。
     */
    fun swapSnapshot(b: SwapBattery): Snapshot {
        val life = b.batteryLife?.takeIf { it in 0..100 }
        val elec = b.electricity?.replace(Regex("[^0-9.]"), "")?.toDoubleOrNull()
            ?.takeIf { it >= 0.0 && it <= 100.0 }?.toInt()
        val soc = life ?: elec
        val from = if (life != null) "batteryLife" else if (elec != null) "electricity" else null
        return Snapshot(
            soc = soc, socFrom = from,
            batteryType = b.batteryType, level = b.level,
            reportTime = b.reportTime, reasonCodeText = b.reasonCodeText
        )
    }
}