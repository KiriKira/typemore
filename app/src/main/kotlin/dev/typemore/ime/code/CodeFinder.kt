package dev.typemore.ime.code

/**
 * Finds the code to type in a message such as "【某某】验证码 123456，5 分钟内有效". A number alone is never one: the message has to speak
 * of a code, and among its numbers the nearest to that word is taken that is no amount, date, phone number or part of a card number.
 *
 * On a phone \w, \d and \b go by Unicode and take Chinese characters for letters, so none of them is used here.
 */
object CodeFinder {
    private val I = RegexOption.IGNORE_CASE
    /** Words that only ever mean such a code. */
    private val NAMED = Regex("验证码|校验码|验证代码|动态密?码|动态口令|确认码|安全码|认证码|随机码|激活码|登[录陆]码|一次性密?码|短信口令|" +
        "驗證碼|校驗碼|驗證代碼|動態密?碼|確認碼|安全碼|認證碼|啟用碼|登入碼|一次性密?碼|簡訊密碼|" +
        "認証コード|認証番号|確認コード|検証コード|ログインコード|セキュリティ ?コード|ワンタイム ?(?:パスワード|コード|パス)|パスコード|" +
        "(?<![a-z])(?:(?:verification|security|confirmation|authentication|authorization|activation|access|log-?in|sign-?in|one-?time|single-?use|temporary|two-factor|2-step)[ -](?:verification[ -]|security[ -])?(?:pass)?(?:code|word|pin)|passcode|otp|2fa code)(?![a-z])", I)
    /** "Code" is also what shops and countries have, so it counts only in phrases like these, for digits, and not where something is on offer. */
    private val PLAIN = Regex("(?<!(?:zip|area|post|stal|country|promo|coupon|discount|gift|error|status|source|order|qr) ?)(?<![a-z])code(?: is|: ?|\\n)|is your [^\\n]{0,40}(?<![a-z])code(?![a-z])|(?:enter|use|with|type) (?:this |the |your )?(?:following )?code(?![a-z])", I)
    private val SHOP = Regex("优惠|折扣|優惠|クーポン|割引|coupon|promo|discount|voucher|% ?off", I)

    /** Digits, digits in two halves, or capitals and digits mixed; with a prefix as in G-123456, which is not typed. */
    private val TOKEN = Regex("(?<![A-Za-z0-9])(?:[A-Z]{1,3}-)?([0-9]{3}[ -][0-9]{3}|[0-9]{4,8}|(?=[0-9]*[A-Z])(?=[A-Z]*[0-9])[A-Z0-9]{5,8})(?![A-Za-z0-9])")
    private val BEFORE = Regex("(?:[0-9][.,:/ -]|[/+*#=@_¥￥$€£&?%]|[¥￥$€£] ?|(?:尾号|尾號|末四位|後四碼|下4桁|末尾|卡号|卡號|账号|帳號|账户|订单号?|訂單(?:編號)?|单号|單號|编号|編號|注文番号|致电|致電|拨打|撥打|电话|電話|热线|熱線|客服|详询|洽|ending (?:in|with)|order|ref|reference|account|call|tel|phone)[为為是:：.# ]{0,3})$", I)
    private val AFTER = Regex("^(?:[.,:/-][0-9]| [0-9]{3}|[_@%*/=&]| ?(?:元|円|块|塊|年|月|日|天|分|秒|小时|小時|時|号|號|usd|rmb|cny|jpy|minutes?|mins?|hours?|hrs?|days?|seconds?|am|pm)(?![a-z]))", I)
    private const val MAX = 3000; private const val FAR = 240

    fun find(message: CharSequence): String? {
        val t = if (message.length > MAX) message.substring(0, MAX) else message.toString(); if (t.none { it in '0'..'9' }) return null
        var said = NAMED.findAll(t).map { it.range }.toList(); val named = said.isNotEmpty()
        if (!named) { said = PLAIN.findAll(t).map { it.range }.toList(); if (said.isEmpty() || SHOP.containsMatchIn(t)) return null }
        var best: String? = null; var least = FAR
        for (m in TOKEN.findAll(t)) {
            val c = m.groupValues[1]; val a = m.range.first; val e = m.range.last + 1; if (!named && c.any { it in 'A'..'Z' }) continue
            if (BEFORE.containsMatchIn(t.substring(maxOf(0, a - 20), a)) || AFTER.containsMatchIn(t.substring(e, minOf(t.length, e + 10)))) continue
            // Most of the time it follows the word. "123456 is your code" is as common in English, but there nothing else follows.
            val gap = said.minOf { if (a > it.last) a - it.last - 1 else if (e <= it.first) it.first - e + 12 else 0 } + if (YEAR.matches(c)) 40 else 0
            if (gap < least) { least = gap; best = c }
        }
        return best?.filter { it != ' ' && it != '-' }
    }
    private val YEAR = Regex("(?:19|20)[0-9]{2}")
}
