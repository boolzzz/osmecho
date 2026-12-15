package com.boolzzz.osmecho.network.ai

data class AiModel(val id: String, val displayName: String = id)
data class WordRequest(val id: String, val lemma: String, val context: String = "")
data class WordExplanation(
    val phonetic: String,
    val partOfSpeech: String,
    val shortDefEn: String,
    val vocabStyleBlurbEn: String,
    val usageNotesEn: String,
    val meaningZh: String,
    val aiSampleSentence: String
)
data class SubtitleRequest(val lineId: Long, val text: String)
data class BatchExplainProgress(
    val completed: Int, val total: Int, val skipped: Int = 0,
    val stage: String = "词解", val error: AiError? = null
)
data class ConnectionTestResult(
    val success: Boolean, val message: String, val details: String = "", val error: AiError? = null
)

class AiError(
    val kind: Kind, val details: String = "", val status: Int? = null,
    val retryAfterMs: Long? = null
) : Exception(kind.description) {
    enum class Kind(val description: String) {
        BAD_REQUEST("请求参数无效，请检查模型与接口格式"),
        UNAUTHORIZED("API Key 为空或无效，请检查密钥"),
        FORBIDDEN("访问被拒绝，请检查地区和模型权限"),
        NOT_FOUND("模型或接口不存在，请刷新模型列表并检查地址"),
        TOO_LARGE("请求过大，请缩短内容或音频"),
        RATE_LIMIT("请求频率过高，请稍后重试"),
        NO_QUOTA("当前模型额度为零或已用尽，请检查余额或更换模型"),
        SERVER("服务暂时不可用，请稍后再试"),
        NETWORK("网络连接失败，请检查网络或代理"),
        PARSE("服务返回的数据不完整或格式错误"),
        OTHER("请求失败，请检查服务配置")
    }

    companion object {
        private val exhausted = Regex(
            """insufficient_quota|billing_hard_limit|insufficient balance|quota[_ ]?value["'\s:=]+0\b|limit["'\s:=]+0\b|zero quota|quota exhausted|余额不足|额度为零""",
            RegexOption.IGNORE_CASE
        )

        internal fun http(status: Int, body: String, retryAfterMs: Long?, redacted: String): AiError {
            val kind = when (status) {
                400 -> Kind.BAD_REQUEST
                401 -> Kind.UNAUTHORIZED
                403 -> Kind.FORBIDDEN
                404 -> Kind.NOT_FOUND
                413 -> Kind.TOO_LARGE
                402 -> Kind.NO_QUOTA
                429 -> { if (exhausted.containsMatchIn(body)) Kind.NO_QUOTA else Kind.RATE_LIMIT }
                in 500..599 -> Kind.SERVER
                else -> Kind.OTHER
            }
            return AiError(kind, "HTTP $status\n$redacted", status, retryAfterMs)
        }
    }
}