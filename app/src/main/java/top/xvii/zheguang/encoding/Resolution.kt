package top.xvii.zheguang.encoding

/** 解析结果，包含可复用配置或需用户调整的字段。 */
sealed class Resolution {
    /** 匹配成功，plan 保存整片和试压共用的不可变执行配置。 */
    data class Ready(val plan: ResolvedEncoding) : Resolution() {
        val resolvedEncoding: ResolvedEncoding get() = plan
    }
    /** 无法执行的字段、具体原因，以及用户可以选择的修改方式。 */
    data class Conflict(val field: String, val reason: String, val suggestions: List<String>) : Resolution()
}

internal class InvalidChoice(val problem: Resolution.Conflict) : IllegalArgumentException(problem.reason)

internal fun demand(ok: Boolean, field: String, reason: String, vararg suggestions: String) {
    if (!ok) throw InvalidChoice(Resolution.Conflict(field, reason, suggestions.toList()))
}
