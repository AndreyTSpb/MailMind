package ru.mailmind.app.mail

object HtmlEmailDocument {
    private val scriptOrFrame = Regex(
        "(?is)<(script|iframe|object|embed|frameset)\\b[^>]*>.*?</\\1\\s*>",
    )
    private val selfClosingFrame = Regex("(?is)<(?:iframe|object|embed|frame)\\b[^>]*/?>")
    private val metaRefreshOrCsp = Regex(
        "(?is)<meta\\b[^>]*http-equiv\\s*=\\s*[\"']?(?:refresh|content-security-policy)[^>]*>",
    )
    private val baseTag = Regex("(?is)<base\\b[^>]*>")
    private val inlineEvent = Regex("(?i)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)")
    private val documentWrapper = Regex("(?is)</?(?:html|head|body)\\b[^>]*>")

    /**
     * Готовит HTML письма к безопасному показу в WebView.
     * Внешние картинки разрешаются только при allowRemoteImages=true; остальные
     * внешние ресурсы, скрипты, iframe и meta-refresh заблокированы всегда.
     */
    fun prepare(rawHtml: String, allowRemoteImages: Boolean): String {
        var html = scriptOrFrame.replace(rawHtml, "")
        html = selfClosingFrame.replace(html, "")
        html = metaRefreshOrCsp.replace(html, "")
        html = baseTag.replace(html, "")
        html = inlineEvent.replace(html, "")
        html = documentWrapper.replace(html, "")
        val imageSource = if (allowRemoteImages) "data: https: http:" else "data:"
        val csp = "default-src 'none'; img-src $imageSource; style-src 'unsafe-inline'; font-src data:;"
        val viewport = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
        val security = "<meta http-equiv=\"Content-Security-Policy\" content=\"$csp\">"
        val style = "<style>body{margin:0;padding:12px;font-family:sans-serif;font-size:15px;" +
            "line-height:1.45;overflow-wrap:anywhere;background:#ffffff;color:#1a1a1a;}" +
            "img{max-width:100%!important;height:auto!important;}table{max-width:100%!important;}" +
            "a{color:#2563eb;}</style>"
        return "<!doctype html><html><head><meta charset=\"utf-8\">$viewport$security$style" +
            "</head><body>$html</body></html>"
    }
}
