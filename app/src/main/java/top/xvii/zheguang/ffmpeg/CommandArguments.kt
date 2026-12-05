package top.xvii.zheguang.ffmpeg

/** 参数边界：手写命令沿用固定 FFmpegKit 6.0.4 分词规则，绑定数据从不经过分词。 */
object CommandArguments {
    internal data class Token(val value: String, val raw: String, val position: IntRange)

    /** 纯逻辑，任意线程调用；额外拒绝未闭合引号与空字节，返回含程序名的参数。 */
    fun parse(command: String): List<String> = tokens(command, strict = true).map { it.value }

    // 编辑阶段可含未闭合引号；只提取整个原始参数，避免把滤镜内的文字误当输入槽。
    internal fun tokens(command: String, strict: Boolean = false): List<Token> {
        if (strict) require(!command.contains('\u0000')) { "命令包含空字节" }
        var single = false
        var double = false
        var start = 0
        val result = mutableListOf<Token>()
        val current = StringBuilder()
        fun finish(end: Int) {
            if (current.isNotEmpty()) {
                result.add(Token(current.toString(), command.substring(start, end), start until end))
                current.clear()
            }
        }
        command.forEachIndexed { index, char ->
            val escaped = index > 0 && command[index - 1] == '\\'
            when {
                char == ' ' && !single && !double -> { finish(index); start = index + 1 }
                char == '\'' && !escaped && !double -> single = !single
                char == '"' && !escaped && !single -> double = !double
                else -> current.append(char)
            }
        }
        if (strict) require(!single && !double) { "引号未闭合，请检查手写路径或滤镜参数" }
        finish(command.length)
        return result
    }

    /** 仅供预览的无损可读表示；此字符串不重新解析执行，特殊路径直接传入参数数组。 */
    fun displayArgument(value: String): String {
        require(value.isNotEmpty()) { "参数不能为空" }
        require(!value.contains('\u0000')) { "参数包含空字节" }
        return if (value.any { it.isWhitespace() || it == '"' || it == '\'' || it == '\\' }) {
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        } else value
    }
}
