package dev.typemore.ime

import dev.typemore.ime.code.CodeFinder
import org.junit.Assert.assertEquals
import org.junit.Test

/** Messages as they are really worded, with made-up numbers and names. */
class CodeFinderTest {
    private fun all(vararg m: Pair<String, String?>) = assertEquals(m.joinToString("\n") { "${it.second}: ${it.first}" }, m.joinToString("\n") { "${CodeFinder.find(it.first)}: ${it.first}" })

    @Test fun chinese() = all(
        "【某某银行】验证码：483920，您正在登录手机银行，5分钟内有效，请勿泄露给他人。如有疑问请致电95500。" to "483920",
        "【某某】您的验证码是 7301，有效期 10 分钟。" to "7301",
        "【某某网】482913（登录验证码），请于15分钟内填写。" to "482913",
        "【某某支付】您尾号1234的储蓄卡正在支付128.50元，动态密码 604417，请勿告诉他人。" to "604417",
        "【某某】您正在使用尾号为8821的手机登录，校验码为559012。" to "559012",
        "【某某出行】2026年12月26日 15:20 您申请了登录，确认码820461" to "820461",
        "【某某】验证码 2026，请在页面中输入" to "2026",
        "【某某】验证码在 2026 年有效，内容为 5518" to "5518",
        "【某某】您的登入碼為 AB12CD，請勿外洩" to "AB12CD",
        "您的簡訊驗證碼為 339 201" to "339201",
        "【某某】手机号138****1234正在注册，验证码:\n667788" to "667788")
    @Test fun english() = all(
        "G-482913 is your Google verification code." to "482913",
        "Your Example code is 7702. Don't share it." to "7702",
        "Your one-time passcode is 118-204. It expires in 10 minutes." to "118204",
        "Use 550192 to verify your account. Your security code expires in 5 minutes." to "550192",
        "Example: 903311 is your login code. Never share it with anyone, call 80012345 if this was not you" to "903311",
        "Sign in to Example\nHi, enter this code to continue:\n\n447120\n\nThis code expires in 10 minutes. Example Inc, 94103 San Francisco" to "447120",
        "[Example] Please verify your device\nVerification code: 60218843" to "60218843",
        "Your authentication code is X7K2P9" to "X7K2P9",
        "123456 is your OTP for the payment of Rs. 5000.00 on card ending 4321" to "123456")
    @Test fun japanese() = all(
        "認証コード：482913\n有効期限は10分です。" to "482913",
        "【サンプル】ワンタイムパスワードは 559201 です。" to "559201",
        "123456 が確認コードです。他人に教えないでください。" to "123456")
    /** Numbers, and words that sound like a code. */
    @Test fun nothing() = all(
        "【某某快递】您的包裹已到，取件码 5-2-3041，电话13800001234" to null,
        "【某某银行】您尾号1234的卡消费 5000 元，余额 12000 元" to null,
        "【某某】请勿将验证码告诉任何人，客服电话 95500" to null,
        "【某某】验证码已过期，请重新获取" to null,
        "Use code SAVE2026 for 20% off" to null,
        "Your promo code is 20262026, 50% off today" to null,
        "Your order 1234567 has shipped. Zip code: 94103" to null,
        "Meeting at 1500, room 2204" to null,
        "error code: 50012" to null,
        "The verification code was sent on 2026-12-26 at 15:20" to null,
        "" to null)
    /** A long mail costs no more than its beginning. */
    @Test fun long() { val t = "验证码 " + "很长的正文，没有数字。".repeat(20000); val n = System.nanoTime(); repeat(50) { CodeFinder.find("1$t") }; val ms = (System.nanoTime() - n) / 50 / 1e6; println("long mail: $ms ms"); assert(ms < 20) { "$ms ms" } }
}
