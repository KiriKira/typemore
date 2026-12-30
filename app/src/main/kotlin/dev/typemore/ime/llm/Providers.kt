package dev.typemore.ime.llm

import org.json.JSONObject
import java.net.URL
import dev.typemore.ime.R.string as S
import dev.typemore.ime.str

/** A provider the settings page knows. [model] is the quick one its documentation named in December 2026: only a first suggestion. */
class Preset(private val label: Int, val anthropic: Boolean, val url: String, val model: String, val console: String) { val name get() = str(label); val local get() = url.startsWith("http://"); val custom get() = url == "https://" }

object Providers {
    val all = listOf(
        Preset(S.preset_deepseek, false, "https://api.deepseek.com", "deepseek-flash", "https://platform.deepseek.com"),
        Preset(S.preset_qwen, false, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3.8-flash", "https://bailian.console.aliyun.com"),
        Preset(S.preset_glm, false, "https://open.bigmodel.cn/api/paas/v4", "glm-4.7-flash", "https://open.bigmodel.cn"),
        Preset(S.preset_kimi, false, "https://api.moonshot.cn/v1", "kimi-k3.1-pro-highspeed", "https://platform.kimi.com"),
        Preset(S.preset_doubao, false, "https://ark.cn-beijing.volces.com/api/v3", "doubao-seed-2-1-lite-260915", "https://console.volcengine.com/ark"),
        Preset(S.preset_silicon, false, "https://api.siliconflow.cn/v1", "", "https://cloud.siliconflow.cn"),
        Preset(S.preset_claude, true, "https://api.anthropic.com", "claude-opus-5-6", "https://platform.claude.com"),
        Preset(S.preset_gpt, false, "https://api.openai.com/v1", "gpt-6-luna", "https://platform.openai.com/api-keys"),
        Preset(S.preset_gemini, false, "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.5-flash-lite", "https://aistudio.google.com/apikey"),
        Preset(S.preset_openrouter, false, "https://openrouter.ai/api/v1", "deepseek/deepseek-v4.1-flash", "https://openrouter.ai/keys"),
        Preset(S.preset_local, false, "http://192.168.1.2:11434/v1", "", ""),
        Preset(S.preset_openai, false, "https://", "", ""), Preset(S.preset_anthropic, true, "https://", "", ""))

    private fun host(u: String) = runCatching { URL(u.trim()).host.lowercase() }.getOrDefault("")
    fun of(url: String): Preset? { val h = host(url); return if (h.isEmpty()) null else all.firstOrNull { !it.local && host(it.url) == h } }

    // Lists mix in everything the provider sells, and variants that only work in overnight batches.
    private val OTHER = Regex("(?i)embed|tts|whisper|audio|realtime|image|dall-e|sora|veo-|imagen|moderation|rerank|transcri|ocr|asr|speech|video|cogv|lyria|-live|robotics|:batch$")
    fun chat(ids: List<String>): List<String> { val v = ids.map { it.removePrefix("models/") }.distinct(); return v.filter { !OTHER.containsMatchIn(it) }.ifEmpty { v } }

    /** How [p] is told to think little, some or a lot; null where nobody here knows how. As documented in December 2026. */
    internal fun depth(p: Profile, level: Int): JSONObject? { val h = host(p.url); val m = p.model.trim().lowercase(); fun at(d: String) = h == d || h.endsWith(".$d")
        val e = listOf("low", "medium", "high")[level.coerceIn(0, 2)]
        return when {
            p.anthropic -> if (Llm.official(p) && Llm.EFFORT.containsMatchIn(p.model)) JSONObject().put("output_config", JSONObject().put("effort", e)) else null
            at("deepseek.com") -> JSONObject().put("reasoning_effort", listOf("low", "high", "max")[level.coerceIn(0, 2)])
            at("openai.com") -> if (THINKS.containsMatchIn(m)) JSONObject().put("reasoning_effort", e) else null
            at("googleapis.com") -> JSONObject().put("reasoning_effort", e); at("openrouter.ai") -> JSONObject().put("reasoning", JSONObject().put("effort", e))
            else -> null } }
    /** The models of OpenAI that think. */ private val THINKS = Regex("^(gpt-[5-9]|o\\d)")
    /** Whether [p] has to be talked to in the Responses format to think and use tools: OpenAI refuses the two together in the other one, by December 2026 some of its models take no tools there at all. */
    internal fun responses(p: Profile): Boolean { val h = host(p.url); return !p.anthropic && (h == "openai.com" || h.endsWith(".openai.com")) && THINKS.containsMatchIn(p.model.trim().lowercase()) }
    private const val OFF = """{"thinking":{"type":"disabled"}}"""; private const val LOW = """{"reasoning_effort":"low"}"""
    private val THINKING = listOf("thinking", "enable_thinking", "reasoning", "reasoning_effort")
    /**
     * Most models now think before they answer, which makes translating as you type unbearably slow. Every provider turns
     * that off differently and some models refuse, so these are tried in order until one is accepted; the last resort is
     * to ask for nothing. The user's own parameters always win.
     */
    internal fun quick(p: Profile): List<JSONObject> {
        if (p.anthropic || p.extra.isNotBlank() && runCatching { val x = JSONObject(p.extra); THINKING.any(x::has) }.getOrDefault(false)) return emptyList()
        val h = host(p.url); val m = p.model.trim().lowercase(); fun at(d: String) = h == d || h.endsWith(".$d")
        return when {
            at("deepseek.com") || at("volces.com") -> listOf(OFF, LOW)
            at("bigmodel.cn") || at("z.ai") -> if (Regex("^glm-5\\.[3-9]").containsMatchIn(m)) listOf(LOW) else listOf(OFF, LOW)
            at("moonshot.cn") || at("moonshot.ai") -> if (m.startsWith("kimi-k2")) listOf(OFF) else listOf(LOW)
            at("aliyuncs.com") || at("siliconflow.cn") || at("siliconflow.com") -> listOf("""{"enable_thinking":false}""", LOW)
            at("openrouter.ai") -> listOf("""{"reasoning":{"effort":"none"}}""", """{"reasoning":{"effort":"low"}}""")
            at("openai.com") -> if (THINKS.containsMatchIn(m)) listOf("""{"reasoning_effort":"none"}""", """{"reasoning_effort":"minimal"}""", LOW) else emptyList()
            at("googleapis.com") -> listOf("""{"reasoning_effort":"minimal"}""", LOW)
            else -> emptyList()
        }.map(::JSONObject)
    }
}
