package dev.prologue

import dev.prologue.model.Line
import dev.prologue.model.FilmDetail

internal data class CloudAccount(val provider: String, val name: String, val status: String, val loggedIn: String)

private val scanAccounts = listOf(
    Regex("夸克|quark", RegexOption.IGNORE_CASE) to CloudAccount("quark", "夸克", "quarkCookie", "quarkLogin"),
    Regex("百度|baidu", RegexOption.IGNORE_CASE) to CloudAccount("baidu", "百度网盘", "baiduCookie", "baiduLogin"),
    Regex("(?<![0-9])115(?![0-9])") to CloudAccount("pan115", "115 网盘", "pan115Cookie", "pan115Login"),
    Regex("UC(?:网盘|盘|原画|云盘)", RegexOption.IGNORE_CASE) to CloudAccount("ucCookie", "UC", "ucCookie", "ucCookieLogin"),
)

internal fun cloudAccount(flag: String, message: String): CloudAccount? {
    val text = "$flag $message"
    if (Regex("阿里|迅雷|天翼|移动云|123网盘|TV Token", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
    return scanAccounts.singleOrNull { it.first.containsMatchIn(text) }?.second
}

private val needsSignIn = Regex(
    """请(?:先|扫码|重新)?登录|未登录|需要登录|请(?:重新)?授权|(?:登录(?:状态|凭证)?|授权|cookie|token)\s*(?:已)?(?:失效|过期)""",
    RegexOption.IGNORE_CASE,
)

// Providers may append a generic sign-in hint to every error. The concrete
// failure takes precedence, even when the local account happens to be signed out.
private val unrelatedFailure = Regex(
    """(?:无需|不需要|不必|不要求|免)(?:重新|扫码)?(?:登录|授权)|未登录(?:也|仍可|可直接)|登录状态未知""" +
        """|超时|网络(?:连接)?(?:中断|错误|异常|失败|断开)|连接(?:失败|被拒绝)|请求失败|解析失败|格式错误""" +
        """|(?:线路|服务|站点)(?:故障|异常|不可用)|无权限|会员专享""" +
        """|(?:资源|分享(?:链接)?|签名|地址|链接|(?:cdn|播放|下载)\s*token)\s*(?:已)?(?:失效|过期|删除|取消|不存在)""",
    RegexOption.IGNORE_CASE,
)

internal fun playbackLoginAccount(flag: String, message: String, hasAddress: Boolean): CloudAccount? {
    if (hasAddress || !needsSignIn.containsMatchIn(message) || unrelatedFailure.containsMatchIn(message)) return null
    return cloudAccount(flag, message)
}

internal fun isCloudLine(flag: String): Boolean =
    listOf("网盘", "夸克", "百度", "阿里云", "迅雷", "天翼", "UC盘", "UC原画", "UC网盘", "阿里原画", "阿里盘", "123盘", "115", "移动原画", "移动云盘", "和彩云", "139云盘", "quark", "baidu", "aliyun", "pan115")
        .any { flag.contains(it, ignoreCase = true) }

/** Configured cloud lines take priority; reliability ranks alternatives within the same class. */
internal fun cloudFirstLineRank(source: String, flag: String, policy: dev.prologue.playback.LinePolicy): Double =
    (if (isCloudLine(flag)) 0.0 else 10000.0) + policy.rank(source to flag)

internal fun preferredPlaybackLine(lines: List<Line>, source: String, policy: dev.prologue.playback.LinePolicy): Int =
    lines.indices.filter { lines[it].episodes.isNotEmpty() }
        .minByOrNull { cloudFirstLineRank(source, lines[it].flag, policy) } ?: -1

// Current playback selection, not an automatic/manual distinction, determines
// whether to show a verified login prompt. Background searches never call this.
internal fun shouldPresentPlaybackLogin(signedOut: Boolean, hasStatus: Boolean, statusOK: Boolean, stillSelected: Boolean) =
    signedOut && hasStatus && statusOK && stillSelected

/** Match quality wins first; among equivalent works prefer verified cloud stations. */
internal fun stationPlaybackPriority(titleScore: Int, detail: FilmDetail?): Int =
    titleScore * 2 + if (detail?.lines?.any {
        it.episodes.isNotEmpty() && (isCloudLine(it.flag) || isCloudLine(it.label))
    } == true) 1 else 0

internal const val BestStationPlaybackPriority = 201
