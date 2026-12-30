package com.smashsus.kern.data

enum class Kind { IMAGE, VIDEO, AUDIO, PDF, TEXT, OFFICE, ARCHIVE, OTHER }

object FileKinds {
    private val MIME = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
        "svg" to "image/svg+xml",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm",
        "mov" to "video/quicktime", "avi" to "video/x-msvideo", "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "ogg" to "audio/ogg", "oga" to "audio/ogg",
        "m4a" to "audio/mp4", "flac" to "audio/flac", "aac" to "audio/aac", "opus" to "audio/opus",
        "pdf" to "application/pdf",
        "txt" to "text/plain", "md" to "text/markdown", "markdown" to "text/markdown",
        "json" to "application/json", "xml" to "application/xml", "csv" to "text/csv", "tsv" to "text/tab-separated-values",
        "yaml" to "text/yaml", "yml" to "text/yaml", "html" to "text/html", "htm" to "text/html",
        "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript", "ts" to "text/typescript",
        "jsx" to "text/jsx", "tsx" to "text/tsx", "kt" to "text/x-kotlin", "kts" to "text/x-kotlin",
        "java" to "text/x-java", "py" to "text/x-python", "c" to "text/x-c", "h" to "text/x-c",
        "cpp" to "text/x-c++", "hpp" to "text/x-c++", "cs" to "text/x-csharp", "go" to "text/x-go",
        "rs" to "text/x-rust", "rb" to "text/x-ruby", "sh" to "text/x-sh", "bash" to "text/x-sh",
        "zsh" to "text/x-sh", "swift" to "text/x-swift", "php" to "text/x-php", "sql" to "text/x-sql",
        "toml" to "text/toml", "ini" to "text/plain", "cfg" to "text/plain", "conf" to "text/plain",
        "log" to "text/plain", "gradle" to "text/plain", "properties" to "text/plain",
        "lua" to "text/x-lua", "dart" to "text/x-dart", "vue" to "text/html", "svelte" to "text/html",
        "bat" to "text/plain", "ps1" to "text/plain", "srt" to "text/plain", "vtt" to "text/vtt",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "rtf" to "application/rtf",
        "zip" to "application/zip", "tar" to "application/x-tar", "gz" to "application/gzip",
        "tgz" to "application/gzip", "bz2" to "application/x-bzip2", "xz" to "application/x-xz",
        "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar",
        "apk" to "application/vnd.android.package-archive", "jar" to "application/java-archive",
        "aab" to "application/octet-stream",
    )

    private val KIND = mapOf(
        "jpg" to Kind.IMAGE, "jpeg" to Kind.IMAGE, "png" to Kind.IMAGE, "gif" to Kind.IMAGE,
        "webp" to Kind.IMAGE, "bmp" to Kind.IMAGE, "heic" to Kind.IMAGE, "heif" to Kind.IMAGE, "svg" to Kind.IMAGE,
        "mp4" to Kind.VIDEO, "m4v" to Kind.VIDEO, "mkv" to Kind.VIDEO, "webm" to Kind.VIDEO,
        "mov" to Kind.VIDEO, "avi" to Kind.VIDEO, "3gp" to Kind.VIDEO,
        "mp3" to Kind.AUDIO, "wav" to Kind.AUDIO, "ogg" to Kind.AUDIO, "oga" to Kind.AUDIO,
        "m4a" to Kind.AUDIO, "flac" to Kind.AUDIO, "aac" to Kind.AUDIO, "opus" to Kind.AUDIO,
        "pdf" to Kind.PDF,
        "txt" to Kind.TEXT, "md" to Kind.TEXT, "markdown" to Kind.TEXT, "json" to Kind.TEXT,
        "xml" to Kind.TEXT, "csv" to Kind.TEXT, "tsv" to Kind.TEXT, "yaml" to Kind.TEXT, "yml" to Kind.TEXT,
        "html" to Kind.TEXT, "htm" to Kind.TEXT, "css" to Kind.TEXT, "js" to Kind.TEXT, "mjs" to Kind.TEXT,
        "ts" to Kind.TEXT, "jsx" to Kind.TEXT, "tsx" to Kind.TEXT, "kt" to Kind.TEXT, "kts" to Kind.TEXT,
        "java" to Kind.TEXT, "py" to Kind.TEXT, "c" to Kind.TEXT, "h" to Kind.TEXT, "cpp" to Kind.TEXT,
        "hpp" to Kind.TEXT, "cs" to Kind.TEXT, "go" to Kind.TEXT, "rs" to Kind.TEXT, "rb" to Kind.TEXT,
        "sh" to Kind.TEXT, "bash" to Kind.TEXT, "zsh" to Kind.TEXT, "swift" to Kind.TEXT, "php" to Kind.TEXT,
        "sql" to Kind.TEXT, "toml" to Kind.TEXT, "ini" to Kind.TEXT, "cfg" to Kind.TEXT, "conf" to Kind.TEXT,
        "log" to Kind.TEXT, "gradle" to Kind.TEXT, "properties" to Kind.TEXT, "lua" to Kind.TEXT,
        "dart" to Kind.TEXT, "vue" to Kind.TEXT, "svelte" to Kind.TEXT, "bat" to Kind.TEXT, "ps1" to Kind.TEXT,
        "srt" to Kind.TEXT, "vtt" to Kind.TEXT,
        "doc" to Kind.OFFICE, "docx" to Kind.OFFICE, "xls" to Kind.OFFICE, "xlsx" to Kind.OFFICE,
        "ppt" to Kind.OFFICE, "pptx" to Kind.OFFICE, "odt" to Kind.OFFICE, "ods" to Kind.OFFICE,
        "odp" to Kind.OFFICE, "rtf" to Kind.OFFICE,
        "zip" to Kind.ARCHIVE, "tar" to Kind.ARCHIVE, "gz" to Kind.ARCHIVE, "tgz" to Kind.ARCHIVE,
        "bz2" to Kind.ARCHIVE, "xz" to Kind.ARCHIVE, "7z" to Kind.ARCHIVE, "rar" to Kind.ARCHIVE,
        "apk" to Kind.ARCHIVE, "jar" to Kind.ARCHIVE, "aab" to Kind.ARCHIVE,
    )

    fun extOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        val raw = name.substring(dot + 1).lowercase()
        return if (raw.length in 1..8 && raw.all { it.isLetterOrDigit() || it == '_' || it == '+' }) raw else ""
    }

    fun kindOf(ext: String): Kind = KIND[ext] ?: Kind.OTHER

    fun mimeOf(ext: String): String = MIME[ext] ?: "application/octet-stream"

    fun mimeFor(name: String): String = mimeOf(extOf(name))

    /** Stamp text: extension uppercased, or up to three initials for extensionless names. */
    fun stampOf(name: String): String {
        val ext = extOf(name)
        if (ext.isNotEmpty()) return ext.uppercase().take(4)
        val words = name.split(' ', '.', '_', '-').filter { it.isNotBlank() }
        if (words.size >= 2) return words.take(3).map { it.first().uppercaseChar() }.joinToString("")
        val base = words.firstOrNull() ?: "file"
        return base.take(3).uppercase()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "0 B"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return if (value >= 100) String.format("%.0f %s", value, units[unit])
        else if (value >= 10) String.format("%.1f %s", value, units[unit])
        else String.format("%.2f %s", value, units[unit])
    }
}
