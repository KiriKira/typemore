package dev.typemore.ime.clip

/**
 * The rules that come with the app. Which sites and parameters matter is known from Untracker (Apache-2.0) and from Tarnhelm's collection (GPL-3.0);
 * written anew for this engine, and kept away from searches and other pages that do not work without their parameters.
 * Several may share an id: they are one switch in the settings.
 */
object LinkRules {
    const val SOCIAL = "社交与社区"; const val MEDIA = "视频与音乐"; const val SHOP = "购物"; const val READ = "阅读与搜索"; val groups = listOf(SOCIAL, MEDIA, SHOP, READ)
    private val none = emptyList<String>()
    private fun site(id: String, group: String, name: String, vararg where: String, keep: List<String>? = null, drop: List<String> = none, swap: List<Pair<String, String>> = emptyList()) = LinkRule(id, name, where.toList(), keep = keep, drop = drop, swap = swap, group = group)
    private fun wrap(where: String, name: String) = LinkRule("jump", "跳过中转页", listOf(where), unwrap = name)
    private val AMAZON = listOf("ae", "ca", "cn", "co.jp", "co.uk", "com", "com.au", "com.be", "com.br", "com.mx", "com.tr", "de", "eg", "es", "fr", "in", "it", "nl", "pl", "sa", "se", "sg").flatMap { listOf("amazon.$it/dp", "amazon.$it/*/dp", "amazon.$it/gp/product") }

    val all: List<LinkRule> = listOf(
        wrap("douban.com/link2", "url"), wrap("link.zhihu.com", "target"), wrap("search.app", "link"), wrap("pixiv.net/jump.php", "url"), wrap("urlshare.cn", "url"), wrap("google.com/url", "url"), wrap("google.com/url", "q"), wrap("youtube.com/redirect", "q"),
        LinkRule("xhs", "小红书", listOf("xhslink.com", "xhslink.cn"), expand = true),
        LinkRule("xhs", "小红书", listOf("xiaohongshu.com", "!xiaohongshu.com/search_result"), keep = listOf("xsec_token")),
        LinkRule("short", "展开短链接", listOf("163cn.tv", "a.co", "amzn.asia", "amzn.eu", "amzn.to", "b23.tv", "bili2233.cn", "v.douyin.com", "dwz.cn", "u.jd.com", "v.kuaishou.com", "pin.it", "share.google", "t.cn", "tb.cn", "vm.tiktok.com", "vt.tiktok.com", "url.cn",
            "m.gifshow.com/s", "google.com/share.google", "instagram.com/share", "api.pinterest.com/url_shortener", "reddit.com/r/*/s", "search.app"), expand = true),
        LinkRule("common", "通用跟踪参数", none, drop = listOf("utm_*", "itm_*", "stm_*", "fbclid", "gclid", "gclsrc", "gbraid", "wbraid", "ttclid", "yclid", "wickedid", "msclkid", "mc_eid", "igsh", "igshid", "spm", "scm")),
        LinkRule("x", "X 换成 fixupx", listOf("x.com/*/status", "twitter.com/*/status"), keep = none, host = "fixupx.com"),

        site("twitter", SOCIAL, "X（推特）", "x.com", "twitter.com", drop = listOf("s", "t", "cn", "cxt", "ref_src", "ref_url")),
        site("instagram", SOCIAL, "Instagram", "instagram.com", keep = listOf("img_index")),
        site("threads", SOCIAL, "Threads", "threads.com", "threads.net", drop = listOf("slof", "xmt")),
        site("reddit", SOCIAL, "Reddit", "reddit.com/r/*/comments", "reddit.com/user", keep = listOf("context")),
        site("pinterest", SOCIAL, "Pinterest", "pinterest.com/pin", keep = none, swap = listOf("/sent/?$" to "/")),
        site("weibo", SOCIAL, "微博", "m.weibo.cn/status", "m.weibo.cn/detail", "m.weibo.cn/profile", "m.weibo.cn/u", keep = none),
        site("zhihu", SOCIAL, "知乎", "zhihu.com/question", "zhihu.com/answer", "zhihu.com/people", "zhihu.com/pin", "zhihu.com/zvideo", "zhuanlan.zhihu.com", keep = none),
        site("douban", SOCIAL, "豆瓣", "douban.com/subject", "douban.com/group/topic", "douban.com/note", "douban.com/people", "douban.com/review", "douban.com/status", keep = none),
        site("tieba", SOCIAL, "百度贴吧", "tieba.baidu.com/p", keep = listOf("pn", "see_lz")),
        site("jike", SOCIAL, "即刻", "m.okjike.com", keep = none),
        site("coolapk", SOCIAL, "酷安", "coolapk.com/feed", "coolapk.com/apk", keep = none),
        site("qq", SOCIAL, "QQ 空间与频道", "h5.qzone.qq.com", "qun.qq.com", keep = listOf("sharetag", "appid", "inviteCode")),
        site("fanbox", SOCIAL, "Fanbox", "fanbox.cc", keep = none),

        site("bilibili", MEDIA, "哔哩哔哩", "bilibili.com/video", "bilibili.com/bangumi", "bilibili.com/read", "bilibili.com/opus", "bilibili.com/dynamic", "t.bilibili.com", "space.bilibili.com", "live.bilibili.com",
            keep = listOf("p", "t", "start_progress", "business_id", "business_type", "lottery_id", "sid", "type", "tid", "keyword", "comment_*"), drop = listOf("p=1")),
        site("bilibili", MEDIA, "哔哩哔哩", "mall.bilibili.com", keep = listOf("itemsId", "noTitleBar", "id")),
        site("youtube", MEDIA, "YouTube", "youtube.com", "youtu.be", drop = listOf("si", "feature", "pp", "ab_channel")),
        site("douyin", MEDIA, "抖音", "douyin.com", "iesdouyin.com", "!v.douyin.com", keep = listOf("modal_id")),
        site("tiktok", MEDIA, "TikTok", "tiktok.com/@*", keep = none),
        site("kuaishou", MEDIA, "快手", "kuaishou.com", "m.chenzhongtech.com", "m.gifshow.com", keep = listOf("searchKey")),
        site("netease", MEDIA, "网易云音乐", "music.163.com", keep = listOf("id")),
        site("spotify", MEDIA, "Spotify", "spotify.com", "!accounts.spotify.com", keep = listOf("highlight")),
        site("apple", MEDIA, "Apple Music", "music.apple.com", keep = listOf("i")),
        site("netflix", MEDIA, "Netflix", "netflix.com/title", "netflix.com/*/title", "netflix.com/watch", keep = none),
        site("disney", MEDIA, "Disney+", "disneyplus.com", keep = none),
        site("qqvideo", MEDIA, "腾讯视频", "m.v.qq.com", keep = listOf("vid", "cid")),
        site("kg", MEDIA, "全民K歌", "kg.qq.com", keep = listOf("s")),

        site("taobao", SHOP, "淘宝、天猫与闲鱼", "taobao.com", "tmall.com", "goofish.com", "!login.taobao.com", keep = listOf("id", "itemId", "skuId", "shopId", "shop_id", "user_id", "q")),
        site("jd", SHOP, "京东", "jd.com", "!passport.jd.com", keep = listOf("id", "shopId", "skuIds", "suitId", "wareId", "keyword", "enc")),
        LinkRule("amazon", "亚马逊", AMAZON, keep = none, swap = listOf("/ref=[^/?#]*" to ""), group = SHOP),
        site("smzdm", SHOP, "什么值得买", "smzdm.com/p", keep = none),
        site("dlsite", SHOP, "DLsite", "dlsite.com", keep = none),
        site("weidian", SHOP, "微店", "k.youshop10.com", keep = none),

        site("wechat", READ, "微信公众号", "mp.weixin.qq.com/s", keep = listOf("__biz", "mid", "idx", "sn")),
        site("weread", READ, "微信读书", "weread.qq.com", keep = listOf("v")),
        site("google", READ, "Google 搜索", "google.com/search", keep = listOf("q", "tbm", "udm", "tbs")),
        site("stack", READ, "Stack Exchange", "stackoverflow.com/a", "stackoverflow.com/q", "stackexchange.com/a", "stackexchange.com/q", "superuser.com/a", "superuser.com/q", "serverfault.com/a", "serverfault.com/q", "askubuntu.com/a", "askubuntu.com/q", swap = listOf("(/[aq]/\\d+)/\\d+/?(?=$|[?#])" to "$1")),
        site("enshan", READ, "恩山无线论坛", "right.com.cn", drop = listOf("authorid", "extra")),
    )
}
