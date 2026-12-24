package dev.typemore.ime.clip

/**
 * The rules that come with the app: plain LinkRules, one for each site, and everything that is particular about a site is in its rule.
 * Which sites and parameters matter is known from Untracker (Apache-2.0) and from Tarnhelm's collection (GPL-3.0);
 * written anew for this engine, and kept away from searches and other pages that do not work without their parameters.
 */
object LinkRules {
    const val SOCIAL = "社交与社区"; const val MEDIA = "视频与音乐"; const val SHOP = "购物"; const val READ = "阅读与搜索"; val groups = listOf(SOCIAL, MEDIA, SHOP, READ)
    private val none = emptyList<String>()
    private fun rule(id: String, group: String, name: String, vararg where: String, short: List<String> = none, jump: List<String> = none, keep: List<String>? = null, drop: List<String> = none, host: String = "", swap: List<Pair<String, String>> = emptyList()) = LinkRule(id, name, where.toList(), short, jump, keep, drop, host, swap, group = group)

    val all: List<LinkRule> = listOf(
        rule("fixupx", SOCIAL, "X 帖子换成 fixupx", "x.com/*/status", "twitter.com/*/status", keep = none, host = "fixupx.com"),
        rule("x", SOCIAL, "X（推特）", "x.com", "twitter.com", drop = listOf("s", "t", "cn", "cxt", "ref_src", "ref_url")),
        rule("xhs", SOCIAL, "小红书", "xiaohongshu.com", "!xiaohongshu.com/search_result", short = listOf("xhslink.com", "xhslink.cn"), keep = listOf("xsec_token")),
        rule("instagram", SOCIAL, "Instagram", "instagram.com", short = listOf("instagram.com/share"), keep = listOf("img_index")),
        rule("threads", SOCIAL, "Threads", "threads.com", "threads.net", drop = listOf("slof", "xmt", "igsh", "igshid")),
        rule("reddit", SOCIAL, "Reddit", "reddit.com/r/*/comments", "reddit.com/user", short = listOf("reddit.com/r/*/s"), keep = listOf("context")),
        rule("pinterest", SOCIAL, "Pinterest", "pinterest.com/pin", short = listOf("pin.it", "api.pinterest.com/url_shortener"), keep = none, swap = listOf("/sent/?$" to "/")),
        rule("weibo", SOCIAL, "微博", "m.weibo.cn/status", "m.weibo.cn/detail", "m.weibo.cn/profile", "m.weibo.cn/u", short = listOf("t.cn"), keep = none),
        rule("zhihu", SOCIAL, "知乎", "zhihu.com/question", "zhihu.com/answer", "zhihu.com/people", "zhihu.com/pin", "zhihu.com/zvideo", "zhuanlan.zhihu.com", jump = listOf("link.zhihu.com?target"), keep = none),
        rule("douban", SOCIAL, "豆瓣", "douban.com/subject", "douban.com/group/topic", "douban.com/note", "douban.com/people", "douban.com/review", "douban.com/status", jump = listOf("douban.com/link2?url"), keep = none),
        rule("tieba", SOCIAL, "百度贴吧", "tieba.baidu.com/p", keep = listOf("pn", "see_lz")),
        rule("jike", SOCIAL, "即刻", "m.okjike.com", keep = none),
        rule("coolapk", SOCIAL, "酷安", "coolapk.com/feed", "coolapk.com/apk", keep = none),
        rule("qq", SOCIAL, "QQ 空间与频道", "h5.qzone.qq.com", "qun.qq.com", short = listOf("url.cn"), jump = listOf("urlshare.cn?url"), keep = listOf("sharetag", "appid", "inviteCode")),
        rule("pixiv", SOCIAL, "Pixiv", jump = listOf("pixiv.net/jump.php?url")),
        rule("fanbox", SOCIAL, "Fanbox", "fanbox.cc", keep = none),

        rule("bilibili", MEDIA, "哔哩哔哩", "bilibili.com/video", "bilibili.com/bangumi", "bilibili.com/read", "bilibili.com/opus", "bilibili.com/dynamic", "t.bilibili.com", "space.bilibili.com", "live.bilibili.com", "mall.bilibili.com",
            short = listOf("b23.tv", "bili2233.cn"), keep = listOf("p", "t", "start_progress", "business_id", "business_type", "lottery_id", "sid", "type", "tid", "keyword", "comment_*", "itemsId", "noTitleBar", "id"), drop = listOf("p=1")),
        rule("youtube", MEDIA, "YouTube", "youtube.com", "youtu.be", jump = listOf("youtube.com/redirect?q"), drop = listOf("si", "feature", "pp", "ab_channel")),
        rule("douyin", MEDIA, "抖音", "douyin.com", "iesdouyin.com", short = listOf("v.douyin.com"), keep = listOf("modal_id")),
        rule("tiktok", MEDIA, "TikTok", "tiktok.com/@*", short = listOf("vm.tiktok.com", "vt.tiktok.com"), keep = none),
        rule("kuaishou", MEDIA, "快手", "kuaishou.com", "m.chenzhongtech.com", "m.gifshow.com", short = listOf("v.kuaishou.com", "m.gifshow.com/s"), keep = listOf("searchKey")),
        rule("netease", MEDIA, "网易云音乐", "music.163.com", short = listOf("163cn.tv"), keep = listOf("id")),
        rule("spotify", MEDIA, "Spotify", "spotify.com", "!accounts.spotify.com", keep = listOf("highlight")),
        rule("apple", MEDIA, "Apple Music", "music.apple.com", keep = listOf("i")),
        rule("netflix", MEDIA, "Netflix", "netflix.com/title", "netflix.com/*/title", "netflix.com/watch", keep = none),
        rule("disney", MEDIA, "Disney+", "disneyplus.com", keep = none),
        rule("qqvideo", MEDIA, "腾讯视频", "m.v.qq.com", keep = listOf("vid", "cid")),
        rule("kg", MEDIA, "全民K歌", "kg.qq.com", keep = listOf("s")),

        rule("taobao", SHOP, "淘宝、天猫与闲鱼", "taobao.com", "tmall.com", "goofish.com", "!login.taobao.com", short = listOf("tb.cn"), keep = listOf("id", "itemId", "skuId", "shopId", "shop_id", "user_id", "q")),
        rule("jd", SHOP, "京东", "jd.com", "!passport.jd.com", short = listOf("u.jd.com"), keep = listOf("id", "shopId", "skuIds", "suitId", "wareId", "keyword", "enc")),
        rule("amazon", SHOP, "亚马逊", "amazon.*/dp", "amazon.*/*/dp", "amazon.*/gp/product", short = listOf("a.co", "amzn.asia", "amzn.eu", "amzn.to"), keep = none, swap = listOf("/ref=[^/?#]*" to "")),
        rule("smzdm", SHOP, "什么值得买", "smzdm.com/p", keep = none),
        rule("dlsite", SHOP, "DLsite", "dlsite.com", keep = none),
        rule("weidian", SHOP, "微店", "k.youshop10.com", keep = none),

        rule("wechat", READ, "微信公众号", "mp.weixin.qq.com/s", keep = listOf("__biz", "mid", "idx", "sn")),
        rule("weread", READ, "微信读书", "weread.qq.com", keep = listOf("v")),
        rule("google", READ, "Google 搜索", "google.*/search", short = listOf("share.google", "google.com/share.google", "search.app"), jump = listOf("google.*/url?url", "google.*/url?q", "search.app?link"), keep = listOf("q", "tbm", "udm", "tbs")),
        rule("dwz", READ, "百度短网址", short = listOf("dwz.cn")),
        rule("stack", READ, "Stack Exchange", "stackoverflow.com/a", "stackoverflow.com/q", "stackexchange.com/a", "stackexchange.com/q", "superuser.com/a", "superuser.com/q", "serverfault.com/a", "serverfault.com/q", "askubuntu.com/a", "askubuntu.com/q", swap = listOf("(/[aq]/\\d+)/\\d+/?(?=$|[?#])" to "$1")),
        rule("enshan", READ, "恩山无线论坛", "right.com.cn", drop = listOf("authorid", "extra")),
    )
}
