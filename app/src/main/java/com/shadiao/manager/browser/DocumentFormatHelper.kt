package com.shadiao.manager.browser

object DocumentFormatHelper {

    fun parseCsvLine(line: String, sep: Char = ','): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == sep && !inQuotes -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(ch)
            }
        }
        out.add(sb.toString())
        return out
    }

    fun markdownToSimpleHtml(md: String): String {
        val sb = StringBuilder()
        sb.append("<html><head><meta name='viewport' content='width=device-width, initial-scale=1'>")
        sb.append("<style>body{font-family:sans-serif;padding:14px;line-height:1.6;color:#222;}pre,code{background:#f4f4f4;padding:2px 6px;border-radius:4px;}pre{padding:10px;overflow-x:auto;}h1,h2,h3{color:#1565C0;border-bottom:1px solid #eee;padding-bottom:4px;}blockquote{border-left:4px solid #90CAF9;padding-left:10px;color:#555;}</style></head><body>")
        var inCode = false
        for (rawLine in md.lines()) {
            val line = escapeHtmlBasic(rawLine)
            if (rawLine.trim().startsWith("```")) {
                inCode = !inCode
                sb.append(if (inCode) "<pre><code>" else "</code></pre>")
                continue
            }
            if (inCode) {
                sb.append(line).append("\n")
                continue
            }
            val formatted = when {
                rawLine.startsWith("### ") -> "<h3>${line.removePrefix("### ")}</h3>"
                rawLine.startsWith("## ") -> "<h2>${line.removePrefix("## ")}</h2>"
                rawLine.startsWith("# ") -> "<h1>${line.removePrefix("# ")}</h1>"
                rawLine.startsWith("> ") -> "<blockquote>${line.removePrefix("&gt; ")}</blockquote>"
                rawLine.startsWith("- ") || rawLine.startsWith("* ") -> "<li>${line.substring(2)}</li>"
                rawLine.isBlank() -> "<br/>"
                else -> "<p>$line</p>"
            }
            sb.append(formatted)
        }
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun escapeHtmlBasic(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
