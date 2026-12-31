package dev.prologue.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import dev.prologue.navigation.pageFocus
import kotlinx.coroutines.launch

private data class Credential(val label: String, val save: String)
private data class Account(
    val name: String, val status: List<String>, val scans: List<Pair<String, String>> = emptyList(),
    val credentials: List<Credential> = emptyList(), val clear: String,
)

private val accounts = listOf(
    Account("夸克", listOf("quarkCookie"), listOf("扫码登录" to "quark"), listOf(Credential("Cookie", "setQuarkCookie")), "clearQuarkCookie"),
    Account("UC", listOf("ucCookie", "ucTvToken"), listOf("扫码获取 Cookie" to "ucCookie", "扫码获取 TV Token" to "ucToken"),
        listOf(Credential("Cookie", "setUcCookie"), Credential("TV Token", "setUcToken")), "clearUc"),
    Account("百度网盘", listOf("baiduCookie"), listOf("扫码登录" to "baidu"), listOf(Credential("Cookie", "setBaiduCookie")), "clearBaiduCookie"),
    Account("115 网盘", listOf("pan115Cookie"), listOf("扫码登录" to "pan115"), listOf(Credential("Cookie", "setPan115Cookie")), "clearPan115Cookie"),
    Account("天翼网盘", listOf("pan189Cookie", "pan189RefreshCookie"), listOf("扫码登录" to "pan189"),
        listOf(Credential("Cookie", "setPan189Cookie"), Credential("刷新 Cookie", "setPan189RefreshCookie")), "clearPan189Cookie"),
    Account("哔哩哔哩", listOf("biliCookie"), listOf("扫码登录" to "bili"), listOf(Credential("Cookie", "setBiliCookie")), "clearBiliCookie"),
    Account("光鸭", listOf("guangYaToken"), listOf("扫码登录" to "guangya"), listOf(Credential("Token", "setGuangYaToken")), "clearGuangYaToken"),
    Account("123 分享社区", listOf("pan1MeCookie"), credentials = listOf(Credential("Cookie", "setPan1MeCookie")), clear = "clearPan1MeCookie"),
    Account("移动网盘", listOf("pan139Cookie"), clear = "clearPan139"),
    Account("迅雷", listOf("thunderConfigured"), clear = "clearThunder"),
    Account("123 网盘", listOf("pan123Configured"), clear = "clearPan123Account"),
    Account("蜗牛影视", listOf("woniu4kConfigured"), credentials = listOf(Credential("Cookie", "setWoNiu4KCookie")), clear = "clearWoNiu4K"),
)

@Composable
internal fun SpiderSettings(activity: Activity, url: String, section: SettingsSection) {
    val scope = rememberCoroutineScope()
    var status by remember(url) { mutableStateOf<org.json.JSONObject?>(null) }
    var busy by remember(url) { mutableStateOf(true) }
    var feedback by remember(url) { mutableStateOf("") }
    var selected by remember(url, section) { mutableStateOf<Account?>(null) }
    var restoreAccount by remember(url, section) { mutableStateOf<Account?>(null) }
    fun backToAccounts() {
        restoreAccount = selected
        selected = null
    }
    BackHandler(enabled = selected != null, onBack = ::backToAccounts)
    var logToSave by remember(url) { mutableStateOf<String?>(null) }
    val logDestination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val name = logToSave
        logToSave = null
        if (uri != null && name != null) scope.launch {
            feedback = if (activity.saveSpiderLog(url, name, uri)) "日志已保存" else "日志保存失败"
        }
    }
    suspend fun refresh() {
        status = spiderConfigurationJson(url, "status")
    }
    LaunchedEffect(url) {
        refresh()
        busy = false
    }
    fun save(action: String, vararg values: Pair<String, String>) {
        if (busy) return
        busy = true
        feedback = "正在提交…"
        scope.launch {
            val result = spiderConfigurationJson(url, action, *values)
            feedback = if (result?.optInt("code", -1) == 0) "" else "操作失败，请重试"
            if (feedback.isEmpty()) android.widget.Toast.makeText(activity, "操作成功", android.widget.Toast.LENGTH_SHORT).show()
            refresh()
            busy = false
        }
    }
    fun form(title: String, action: String, vararg fields: Pair<String, String>) {
        activity.spiderForm(title, fields.toList()) { values -> save(action, *values.toTypedArray()) }
    }
    fun confirm(title: String, action: String, vararg values: Pair<String, String>) {
        AlertDialog.Builder(activity, dev.prologue.R.style.PrologueDialog).setTitle(title).setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ -> save(action, *values) }.show()
    }
    val data = status
    if (busy && data == null) {
        SettingsNote("正在读取 Spider 设置…")
        return
    }
    if (data == null) {
        SettingsNote("暂时无法读取 Spider 状态")
        SettingsAction("重新读取", enabled = !busy) { scope.launch { busy = true; refresh(); busy = false } }
        return
    }
    if (feedback.isNotEmpty()) SettingsNote(feedback)
    when (section) {
        SettingsSection.Accounts -> {
            val account = selected
            fun status(entry: Account): String {
                val configured = entry.status.any { data.optBoolean(it) }
                val loginFlags = when (entry.name) {
                    "夸克" -> listOf("quarkLogin")
                    "UC" -> listOf("ucCookieLogin", "ucTvTokenLogin")
                    "百度网盘" -> listOf("baiduLogin")
                    "115 网盘" -> listOf("pan115Login")
                    "迅雷" -> listOf("thunderLogin")
                    "123 网盘" -> listOf("pan123Login")
                    else -> emptyList()
                }
                return when {
                    loginFlags.any { data.optBoolean(it) } -> "已登录"
                    configured -> "已保存授权"
                    else -> "未配置"
                }
            }
            if (account == null) {
                SettingsCard {
                    accounts.filter { it.status.any(data::has) }.forEach { entry ->
                        SettingsAction(entry.name, Modifier.pageFocus(entry == restoreAccount) { restoreAccount = null },
                            detail = status(entry), enabled = !busy) { selected = entry }
                    }
                    val registrations = listOf("夸克" to "qkRegister", "UC" to "ucRegister", "百度" to "baiduRegister",
                        "迅雷" to "xlRegister", "光鸭" to "gyRegister", "移动" to "ydRegister")
                        .mapNotNull { (name, key) ->
                            (data.opt(key) as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                                ?.let { name to it }
                        }
                    if (registrations.isNotEmpty()) SettingsAction("网盘注册链接二维码", enabled = !busy) {
                        activity.spiderChoice("网盘注册", registrations.map { it.first }) { index ->
                            val (name, address) = registrations[index]
                            scope.launch {
                                val bitmap = spiderConfigurationImage(url, address)
                                if (bitmap != null) activity.showSpiderImage("${name}注册", bitmap)
                                else feedback = "二维码加载失败"
                            }
                        }
                    }
                }
            } else {
                SettingsCard {
                    SettingsAction("返回账号列表", Modifier.pageFocus(true), onClick = ::backToAccounts)
                }
                SettingsGroup(account.name + " · " + status(account))
                SettingsCard {
                    account.scans.forEach { (label, provider) ->
                        SettingsAction(label, enabled = !busy) {
                            activity.showSpiderLogin(url, provider, account.name) {
                                scope.launch { refresh() }
                            }
                        }
                    }
                    account.credentials.forEach { credential ->
                        SettingsAction("配置 ${credential.label}", enabled = !busy) {
                            form("${account.name} · ${credential.label}", credential.save, "value" to credential.label)
                        }
                    }
                    when (account.clear) {
                        "clearPan123Account" -> SettingsAction("配置账号密码", enabled = !busy) {
                            form(account.name, "setPan123Account", "account" to "账号", "password" to "密码")
                        }
                        "clearPan189Cookie" -> SettingsAction("账号登录", enabled = !busy) {
                            form(account.name, "loginPan189Account", "account" to "账号", "password" to "密码", "code" to "验证码（可选）")
                        }
                        "clearPan139" -> {
                            SettingsAction("发送验证码", enabled = !busy) { form(account.name, "sendPan139Sms", "phone" to "手机号") }
                            SettingsAction("短信登录", enabled = !busy) { form(account.name, "loginPan139Sms", "phone" to "手机号", "code" to "验证码") }
                            SettingsAction("刷新授权", enabled = !busy) { save("refreshPan139") }
                        }
                        "clearWoNiu4K" -> SettingsAction("账号验证码登录", enabled = !busy) {
                            scope.launch {
                                val challenge = spiderConfigurationJson(url, "woniu4kVerify")
                                val task = challenge?.optString("taskId").orEmpty()
                                val image = challenge?.optString("image").orEmpty()
                                val bitmap = if (image.startsWith("data:image/")) spiderConfigurationImage(url, image) else null
                                if (task.isBlank() || bitmap == null) feedback = "验证码暂不可用，请使用网页入口"
                                else activity.spiderForm("蜗牛影视登录",
                                    listOf("account" to "账号", "password" to "密码", "verify" to "验证码"), bitmap) { values ->
                                    save("woniu4kLogin", "taskId" to task, *values.toTypedArray())
                                }
                            }
                        }
                        "clearThunder" -> {
                            SettingsAction("发送验证码", enabled = !busy) { form(account.name, "sendThunderSms", "mobile" to "手机号") }
                            SettingsAction("短信登录", enabled = !busy) { form(account.name, "loginThunderSms", "code" to "验证码") }
                        }
                    }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.height(20.dp))
                SettingsCard {
                    if (account.clear == "clearPan139") {
                                SettingsAction("重置登录设备", destructive = true, enabled = !busy) { confirm("重置移动网盘登录设备？", "resetPan139Device") }
                    }
                    SettingsAction("退出登录 / 清除授权", destructive = true, enabled = !busy && account.status.any { data.optBoolean(it) }) {
                        confirm("清除 ${account.name} 授权？", account.clear)
                    }
                }
            }
        }
        SettingsSection.Playback -> {
            SettingsCard {
                if (data.has("showTranscode")) SettingsAction("显示极速线路", checked = data.optBoolean("showTranscode"), enabled = !busy) {
                    save("setTranscode", "value" to (!data.optBoolean("showTranscode")).toString())
                }
                if (data.has("panOrder")) SettingsAction("网盘线路顺序", detail = data.optString("panOrderText"), enabled = !busy) {
                    val order = data.optJSONArray("panOrder")
                    val current = (0 until (order?.length() ?: 0)).mapNotNull { order?.optString(it) }.filter { it != "direct" }
                    if (current.isNotEmpty()) activity.spiderChoice("选择要移动的网盘",
                        current + "恢复默认顺序") { index ->
                        if (index == current.size) {
                            confirm("恢复默认网盘顺序？", "setPanOrder",
                                "value" to "quark,uc,baidu,pan115,pan123,pan189,pan139,guangya,thunder,direct")
                        } else {
                            activity.spiderChoice("移动 ${current[index]} 到", current.indices.map { "第 ${it + 1} 位" }) { position ->
                                val reordered = current.toMutableList()
                                val moved = reordered.removeAt(index)
                                reordered.add(position, moved)
                                save("setPanOrder", "value" to (reordered + "direct").joinToString(","))
                            }
                        }
                    }
                }
            }
        }
        SettingsSection.Advanced -> {
            SettingsGroup("播放扩展")
            SettingsCard {
                if (data.has("threadProxyMode")) SettingsAction("多线程代理", detail = data.optString("threadProxyModeText"), enabled = !busy) {
                    activity.spiderChoice("多线程代理", listOf("Java", "Go")) { index ->
                        save("setThreadProxyMode", "value" to listOf("java", "go")[index])
                    }
                }
                if (data.has("hongMengMode")) SettingsAction("鸿蒙兼容 · 重启后生效", detail = data.optString("hongMengText"), enabled = !busy) {
                    save("setHongMeng", "value" to (!data.optBoolean("hongMengMode")).toString())
                }
                if (data.has("danmuMode")) SettingsAction("自动弹幕", detail = data.optString("danmuText"), enabled = !busy) {
                    activity.spiderChoice("自动弹幕", listOf("自动弹幕 · 纯白", "自动弹幕 · 彩色", "关闭自动弹幕")) { index ->
                        save("setDanmuMode", "value" to (index + 1).toString())
                    }
                }
            }
            SettingsGroup("扩展服务")
            SettingsCard {
                listOf(
                    Triple("AList DIY", "alistUrl", "AListUrl"),
                    Triple("WebDAV DIY", "webDavUrl", "WebDavUrl"),
                    Triple("Vod DIY", "diyVodUrl", "DiyVodUrl"),
                ).filter { data.has(it.second) }.forEach { (title, field, action) ->
                    SettingsAction(title, detail = data.optString("${field}Text"), enabled = !busy) {
                        activity.spiderChoice(title, listOf("配置地址", "清除地址")) { index ->
                            if (index == 0) form(title, "set$action", "value" to "远程配置地址")
                            else confirm("清除 $title 地址？", "clear$action")
                        }
                    }
                }
                if (data.has("embyServers") || data.has("embyChoose")) {
                    val servers = data.optJSONArray("embyServers")
                    val fields = arrayOf("name" to "服务器名称", "url" to "服务器地址",
                        "username" to "用户名（可选）", "password" to "密码（可选）")
                    SettingsAction("新增 Emby 服务器", enabled = !busy) {
                        activity.spiderForm("新增 Emby 服务器", fields.toList()) { values ->
                            save("setEmbyServer", "index" to "-1", *values.toTypedArray())
                        }
                    }
                    for (index in 0 until (servers?.length() ?: 0)) {
                        val server = servers?.optJSONObject(index) ?: continue
                        val title = server.optString("servername").ifBlank { "Emby ${index + 1}" }
                        SettingsAction(title, detail = if (data.optInt("embyChoose") == index) "默认服务器" else null,
                            enabled = !busy) {
                            activity.spiderChoice(title, listOf("编辑服务器", "设为默认", "测试登录", "删除服务器")) { choice ->
                                val id = "index" to index.toString()
                                when (choice) {
                                    0 -> activity.spiderForm(title, fields.toList()) { values ->
                                        save("setEmbyServer", id, *values.toTypedArray())
                                    }
                                    1 -> save("chooseEmbyServer", id)
                                    2 -> save("testEmbyServer", id)
                                    3 -> confirm("删除 $title？", "deleteEmbyServer", id)
                                }
                            }
                        }
                    }
                }
            }
            SettingsGroup("网络配置")
            SettingsCard {
                if (data.has("goDns")) SettingsAction("Go DNS", detail = data.optString("goDnsText"), enabled = !busy) {
                    val addresses = listOf("223.5.5.5", "119.29.29.29", "114.114.114.114", "180.76.76.76")
                    activity.spiderChoice("Go DNS · 重启后生效", addresses) { save("setGoDns", "value" to addresses[it]) }
                }
            }
            SettingsGroup("诊断与维护")
            SettingsCard {
                SettingsAction("Spider 运行状态", detail = data.optJSONObject("goProxy")?.optString("statusText")) {
                    val proxy = data.optJSONObject("goProxy")
                    val summary = listOf("statusText", "modeText", "architectureText", "validationText")
                        .mapNotNull { proxy?.optString(it)?.takeIf(String::isNotBlank) }.joinToString(" · ")
                    AlertDialog.Builder(activity, dev.prologue.R.style.PrologueDialog).setTitle("Spider 运行状态")
                        .setMessage(summary.ifBlank { "当前 Spider 未报告 Go 代理状态" })
                        .setPositiveButton("返回", null).show()
                }
                SettingsAction("查看或下载 Spider 日志", enabled = !busy) {
                    scope.launch {
                        val result = spiderConfigurationJson(url, "logList")
                        val entries = result?.optJSONArray("list")
                        val names = (0 until (entries?.length() ?: 0)).mapNotNull {
                            entries?.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank)
                        }
                        if (names.isEmpty()) feedback = if (result?.optInt("code", -1) == 0) "没有日志文件" else "日志列表读取失败"
                        else activity.spiderChoice("选择要保存的日志", names) { index ->
                            logToSave = names[index]
                            logDestination.launch(names[index])
                        }
                    }
                }
                if (data.has("backupText") || data.has("backupConfig")) {
                    SettingsNote(data.optString("backupText"))
                    val fields = arrayOf("server" to "WebDAV 地址", "user" to "用户名（可选）", "pass" to "密码（可选）")
                    SettingsAction("配置 WebDAV 备份", enabled = !busy) { form("WebDAV 备份", "saveBackupConfig", *fields) }
                    SettingsAction("运行 Spider 本地备份", enabled = !busy) { confirm("运行 Spider 本地备份？", "runLocalBackup") }
                    SettingsAction("运行 WebDAV 备份", enabled = !busy) { form("运行 WebDAV 备份", "runWebDavBackup", *fields) }
                    SettingsAction("从 WebDAV 恢复", enabled = !busy) {
                        activity.spiderForm("WebDAV 恢复 · 应用可能重启", fields.toList()) { values ->
                            confirm("确定从 WebDAV 恢复配置？", "runWebDavRecover", *values.toTypedArray())
                        }
                    }
                    SettingsAction("清除 WebDAV 备份配置", destructive = true, enabled = !busy) { confirm("清除 WebDAV 备份配置？", "clearBackupConfig") }
                }
            }
        }
        else -> Unit
    }
}

private fun Activity.spiderChoice(title: String, options: List<String>, choose: (Int) -> Unit) {
    AlertDialog.Builder(this, dev.prologue.R.style.PrologueDialog).setTitle(title).setItems(options.toTypedArray()) { _, index -> choose(index) }
        .setNegativeButton("返回", null).show()
}

private fun Activity.showSpiderImage(title: String, bitmap: Bitmap) {
    val size = (240 * resources.displayMetrics.density).toInt()
    val view = ImageView(this).apply { setImageBitmap(bitmap); contentDescription = title }
    val container = LinearLayout(this).apply {
        gravity = android.view.Gravity.CENTER
        addView(view, size, size)
    }
    AlertDialog.Builder(this, dev.prologue.R.style.PrologueDialog).setTitle(title).setView(container).setNegativeButton("返回", null).show()
}

private fun Activity.spiderForm(
    title: String, fields: List<Pair<String, String>>, image: Bitmap? = null,
    save: (List<Pair<String, String>>) -> Unit,
) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = (24 * resources.displayMetrics.density).toInt()
        setPadding(inset, 0, inset, 0)
    }
    if (image != null) container.addView(ImageView(this).apply {
        setImageBitmap(image)
        adjustViewBounds = true
        contentDescription = "登录验证码"
    }, (180 * resources.displayMetrics.density).toInt(), (55 * resources.displayMetrics.density).toInt())
    val inputs = fields.map { (key, label) ->
        key to EditText(android.view.ContextThemeWrapper(this, dev.prologue.R.style.PrologueDialog)).apply {
            hint = label
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or if (key in setOf("pass", "password") ||
                label.contains("Cookie") || label.contains("Token")) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            container.addView(this)
        }
    }
    val dialog = AlertDialog.Builder(this, dev.prologue.R.style.PrologueDialog).setTitle(title).setView(container)
        .setNegativeButton("取消", null).setPositiveButton("保存", null).create()
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val values = inputs.map { (key, input) -> key to input.text.toString() }
        val invalid = values.indexOfFirst { (key, value) -> value.isBlank() &&
            fields.none { it.first == key && it.second.contains("可选") } }
        if (invalid >= 0) {
            inputs[invalid].second.error = "请输入内容"
            inputs[invalid].second.requestFocus()
        } else {
            dialog.dismiss()
            save(values)
        }
    }
}
