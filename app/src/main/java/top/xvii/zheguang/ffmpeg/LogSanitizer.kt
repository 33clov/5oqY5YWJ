package top.xvii.zheguang.ffmpeg

/**
 * 日志脱敏工具类
 * 统一处理敏感路径和用户信息的脱敏逻辑
 */
object LogSanitizer {
    
    // 敏感路径关键词
    private val sensitivePatterns = listOf(
        "/storage/emulated/0/",
        "/sdcard/",
        "/data/data/",
        "content://",
        "file://",
        "saf:"
    )
    
    /**
     * 脱敏处理：替换敏感路径为占位符
     * @param message 原始日志消息
     * @return 脱敏后的消息
     */
    fun sanitize(message: String): String {
        var sanitized = message
        
        // 替换完整路径为脱敏版本
        for (pattern in sensitivePatterns) {
            if (sanitized.contains(pattern)) {
                // 保留文件名，隐藏路径
                sanitized = sanitized.replace(Regex("""${Regex.escape(pattern)}[^\s'"]+"""), "[REDACTED_PATH]")
            }
        }
        
        // 替换可能的用户目录
        sanitized = sanitized.replace(Regex("""/Users/[^/\s]+/"""), "/Users/[REDACTED]/")
        sanitized = sanitized.replace(Regex("""/home/[^/\s]+/"""), "/home/[REDACTED]/")
        
        return sanitized
    }
}
