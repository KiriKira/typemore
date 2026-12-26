package dev.typemore.ime.clip

import dev.typemore.ime.R.string as S

/**
 * The rules that come with the app: plain LinkRules, one for each site, and everything that is particular about a site is in its rule.
 * Which sites and parameters matter is known from Untracker (Apache-2.0) and from Tarnhelm's collection (GPL-3.0);
 * written anew for this engine, and kept away from searches and other pages that do not work without their parameters.
 */
object LinkRules {
    const val SOCIAL = "social"; const val MEDIA = "media"; const val SHOP = "shop"; const val READ = "read"; val groups = linkedMapOf(SOCIAL to S.rules_social, MEDIA to S.rules_media, SHOP to S.rules_shop, READ to S.rules_read)
    private val none = emptyList<String>()
    private fun rule(id: String, group: String, label: Int, vararg where: String, short: List<String> = none, jump: List<String> = none, keep: List<String>? = null, drop: List<String> = none, host: String = "", swap: List<Pair<String, String>> = emptyList()) = LinkRule(id, "", where.toList(), short, jump, keep, drop, host, swap, group = group, label = label)

    val all: List<LinkRule> = listOf(
        rule("fixupx", SOCIAL, S.site_fixupx, "x.com/*/status", "twitter.com/*/status", keep = none, host = "fixupx.com"),
        rule("x", SOCIAL, S.site_x, "x.com", "twitter.com", drop = listOf("s", "t", "cn", "cxt", "ref_src", "ref_url")),
        rule("xhs", SOCIAL, S.site_xhs, "xiaohongshu.com", "!xiaohongshu.com/search_result", short = listOf("xhslink.com", "xhslink.cn"), keep = listOf("xsec_token")),
        rule("instagram", SOCIAL, S.site_instagram, "instagram.com", short = listOf("instagram.com/share"), keep = listOf("img_index")),
        rule("threads", SOCIAL, S.site_threads, "threads.com", "threads.net", drop = listOf("slof", "xmt", "igsh", "igshid")),
        rule("reddit", SOCIAL, S.site_reddit, "reddit.com/r/*/comments", "reddit.com/user", short = listOf("reddit.com/r/*/s"), keep = listOf("context")),
        rule("pinterest", SOCIAL, S.site_pinterest, "pinterest.com/pin", short = listOf("pin.it", "api.pinterest.com/url_shortener"), keep = none, swap = listOf("/sent/?$" to "/")),
        rule("weibo", SOCIAL, S.site_weibo, "m.weibo.cn/status", "m.weibo.cn/detail", "m.weibo.cn/profile", "m.weibo.cn/u", short = listOf("t.cn"), keep = none),
        rule("zhihu", SOCIAL, S.site_zhihu, "zhihu.com/question", "zhihu.com/answer", "zhihu.com/people", "zhihu.com/pin", "zhihu.com/zvideo", "zhuanlan.zhihu.com", jump = listOf("link.zhihu.com?target"), keep = none),
        rule("douban", SOCIAL, S.site_douban, "douban.com/subject", "douban.com/group/topic", "douban.com/note", "douban.com/people", "douban.com/review", "douban.com/status", jump = listOf("douban.com/link2?url"), keep = none),
        rule("tieba", SOCIAL, S.site_tieba, "tieba.baidu.com/p", keep = listOf("pn", "see_lz")),
        rule("jike", SOCIAL, S.site_jike, "m.okjike.com", keep = none),
        rule("coolapk", SOCIAL, S.site_coolapk, "coolapk.com/feed", "coolapk.com/apk", keep = none),
        rule("qq", SOCIAL, S.site_qq, "h5.qzone.qq.com", "qun.qq.com", short = listOf("url.cn"), jump = listOf("urlshare.cn?url"), keep = listOf("sharetag", "appid", "inviteCode")),
        rule("pixiv", SOCIAL, S.site_pixiv, jump = listOf("pixiv.net/jump.php?url")),
        rule("fanbox", SOCIAL, S.site_fanbox, "fanbox.cc", keep = none),

        rule("bilibili", MEDIA, S.site_bilibili, "bilibili.com/video", "bilibili.com/bangumi", "bilibili.com/read", "bilibili.com/opus", "bilibili.com/dynamic", "t.bilibili.com", "space.bilibili.com", "live.bilibili.com", "mall.bilibili.com",
            short = listOf("b23.tv", "bili2233.cn"), keep = listOf("p", "t", "start_progress", "business_id", "business_type", "lottery_id", "sid", "type", "tid", "keyword", "comment_*", "itemsId", "noTitleBar", "id"), drop = listOf("p=1")),
        rule("youtube", MEDIA, S.site_youtube, "youtube.com", "youtu.be", jump = listOf("youtube.com/redirect?q"), drop = listOf("si", "feature", "pp", "ab_channel")),
        rule("douyin", MEDIA, S.site_douyin, "douyin.com", "iesdouyin.com", short = listOf("v.douyin.com"), keep = listOf("modal_id")),
        rule("tiktok", MEDIA, S.site_tiktok, "tiktok.com/@*", short = listOf("vm.tiktok.com", "vt.tiktok.com"), keep = none),
        rule("kuaishou", MEDIA, S.site_kuaishou, "kuaishou.com", "m.chenzhongtech.com", "m.gifshow.com", short = listOf("v.kuaishou.com", "m.gifshow.com/s"), keep = listOf("searchKey")),
        rule("netease", MEDIA, S.site_netease, "music.163.com", short = listOf("163cn.tv"), keep = listOf("id")),
        rule("spotify", MEDIA, S.site_spotify, "spotify.com", "!accounts.spotify.com", keep = listOf("highlight")),
        rule("apple", MEDIA, S.site_apple, "music.apple.com", keep = listOf("i")),
        rule("netflix", MEDIA, S.site_netflix, "netflix.com/title", "netflix.com/*/title", "netflix.com/watch", keep = none),
        rule("disney", MEDIA, S.site_disney, "disneyplus.com", keep = none),
        rule("qqvideo", MEDIA, S.site_qqvideo, "m.v.qq.com", keep = listOf("vid", "cid")),
        rule("kg", MEDIA, S.site_kg, "kg.qq.com", keep = listOf("s")),

        rule("taobao", SHOP, S.site_taobao, "taobao.com", "tmall.com", "goofish.com", "!login.taobao.com", short = listOf("tb.cn"), keep = listOf("id", "itemId", "skuId", "shopId", "shop_id", "user_id", "q")),
        rule("jd", SHOP, S.site_jd, "jd.com", "!passport.jd.com", short = listOf("u.jd.com"), keep = listOf("id", "shopId", "skuIds", "suitId", "wareId", "keyword", "enc")),
        rule("amazon", SHOP, S.site_amazon, "amazon.*/dp", "amazon.*/*/dp", "amazon.*/gp/product", short = listOf("a.co", "amzn.asia", "amzn.eu", "amzn.to"), keep = none, swap = listOf("/ref=[^/?#]*" to "")),
        rule("smzdm", SHOP, S.site_smzdm, "smzdm.com/p", keep = none),
        rule("dlsite", SHOP, S.site_dlsite, "dlsite.com", keep = none),
        rule("weidian", SHOP, S.site_weidian, "k.youshop10.com", keep = none),

        rule("wechat", READ, S.site_wechat, "mp.weixin.qq.com/s", keep = listOf("__biz", "mid", "idx", "sn")),
        rule("weread", READ, S.site_weread, "weread.qq.com", keep = listOf("v")),
        rule("google", READ, S.site_google, "google.*/search", short = listOf("share.google", "google.com/share.google", "search.app"), jump = listOf("google.*/url?url", "google.*/url?q", "search.app?link"), keep = listOf("q", "tbm", "udm", "tbs")),
        rule("dwz", READ, S.site_dwz, short = listOf("dwz.cn")),
        rule("stack", READ, S.site_stack, "stackoverflow.com/a", "stackoverflow.com/q", "stackexchange.com/a", "stackexchange.com/q", "superuser.com/a", "superuser.com/q", "serverfault.com/a", "serverfault.com/q", "askubuntu.com/a", "askubuntu.com/q", swap = listOf("(/[aq]/\\d+)/\\d+/?(?=$|[?#])" to "$1")),
        rule("enshan", READ, S.site_enshan, "right.com.cn", drop = listOf("authorid", "extra")),
    )
}
