package io.github.r1x1.concertina

import java.util.Base64
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

internal fun String.webPayload(): String=Base64.getEncoder().encodeToString(toByteArray(Charsets.UTF_8))

/** Build the document on a worker. Put the policy before all user markup, including <base>.
 * The WebView is independently restricted to embedded data with no file or network access. */
internal fun webDocument(text: String,mode: TextMode,dark: Boolean,scripts: Boolean): String {
    val scriptPolicy=if(scripts && mode==TextMode.HTML) "'unsafe-inline' blob: data:" else "'none'"
    val head="""<!doctype html><meta charset="utf-8">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; connect-src 'none'; form-action 'none'; object-src 'none'; frame-src 'none'; worker-src 'none'; style-src 'unsafe-inline' data:; img-src data: blob:; media-src data: blob:; font-src data:; script-src $scriptPolicy">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        """.trimIndent()
    val body=when(mode) {
        TextMode.HTML -> text
        TextMode.SVG -> """
            <style>html,body{margin:0;background:transparent}
            body{display:flex;align-items:center;min-height:100vh}
            img{display:block;width:100%;max-height:100vh;object-fit:contain}</style>
            <img alt="SVG image" src="data:image/svg+xml;base64,${text.webPayload()}">
        """.trimIndent()
        TextMode.MARKDOWN -> markdown(text,dark)
        else -> error("Unsupported web document")
    }
    return head+body
}

private fun markdown(text: String,dark: Boolean): String {
    // Delimiter-rich documents can allocate many nodes even with shallow nesting.
    val budget=PreviewBudget()
    budget.charge(8L*text.length)
    var pipes=0
    var columns=0
    for(c in text) {
        when(c) {
            '\n','\r' -> {
                // GFM pads short rows to the width of their table header.
                columns=if(pipes==0) 0 else maxOf(columns,pipes)
                budget.charge(256L+columns*192L)
                pipes=0
            }
            '|' -> {pipes++;budget.charge(192)}
            '*','_','~','[',']','`','<','&','!' -> budget.charge(96)
        }
    }
    val extensions=listOf(TablesExtension.create(),TaskListItemsExtension.create(),StrikethroughExtension.create())
    val parser=Parser.builder().extensions(extensions).maxOpenBlockParsers(48).maxInlineNesting(48).build()
    val renderer=HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true).build()
    val colors=if(dark) "color-scheme:dark;--paper:#161a1e;--ink:#e4e9ef;--muted:#bcc6d0;--wash:#232a30;--line:#3b454d;--accent:#a7cff1"
        else "color-scheme:light;--paper:#fff;--ink:#20262b;--muted:#4b5c66;--wash:#f0f4f7;--line:#d8e0e6;--accent:#165a86"
    return """
        <style>
        :root{$colors}
        *{box-sizing:border-box}
        body{max-width:45rem;margin:auto;padding:1.25rem 1.35rem 3rem;background:var(--paper);color:var(--ink);
          font:1.0625rem/1.6 system-ui,sans-serif;overflow-wrap:anywhere}
        body>:first-child{margin-top:0}p,ul,ol,blockquote,pre,table{margin:0 0 1rem}
        h1,h2,h3,h4,h5,h6{margin:1.4em 0 .5em;line-height:1.23;letter-spacing:-.02em}
        h1{font-size:1.85em}h2{font-size:1.42em}h3{font-size:1.2em}
        a{color:var(--accent);text-underline-offset:.15em}
        blockquote{margin-left:0;border-left:.2em solid var(--accent);padding:.2em 0 .2em 1em;color:var(--muted)}
        blockquote p:last-child{margin-bottom:0}
        hr{border:0;border-top:1px solid var(--line);margin:1.75rem 0}
        code,pre{font: .88em/1.55 monospace;background:var(--wash);border-radius:.35em}
        code{padding:.13em .3em}pre{padding:.95em;overflow:auto;border-radius:.65em}
        pre code{padding:0;font:inherit}img{max-width:100%}
        ul,ol{padding-left:1.4em}li{margin:.25em 0}li:has(>input[type=checkbox]){list-style:none;margin-left:-1.4em}
        input[type=checkbox]{width:1.12em;height:1.12em;vertical-align:middle;accent-color:var(--accent);margin:0 .6em 0 0}
        table{display:block;width:max-content;max-width:100%;overflow:auto;border-collapse:collapse;font-size:.93em}
        th,td{padding:.5em .7em;border:1px solid var(--line);white-space:nowrap}
        th{background:var(--wash);text-align:left}
        </style>
    """.trimIndent()+buildString {
        // Repeated references can expand into much longer links in the HTML.
        val output=this
        val bounded=object: Appendable {
            override fun append(c: Char)=apply {budget.charge(2);output.append(c)}
            override fun append(s: CharSequence?)=append(s,0,s?.length ?: 4)
            override fun append(s: CharSequence?,start: Int,end: Int)=apply {
                budget.charge(2L*(end-start))
                output.append(s,start,end)
            }
        }
        renderer.render(parser.parse(text),bounded)
    }
}
