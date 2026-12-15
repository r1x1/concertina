package io.github.r1x1.concertina

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class WebDocumentTest {
    @Test fun onlyHtmlRunsScriptsByDefaultAndThePreferenceCanDisableIt() {
        val defaults=FileHandling()
        for(mode in TextMode.entries) {
            assertEquals(mode==TextMode.HTML,defaults.scriptsFor(mode))
            assertFalse(defaults.copy(javaScript=false).scriptsFor(mode))
        }
    }

    @Test fun webPolicyPrecedesContentAndOnlyHtmlAllowsScripts() {
        val raw="<script>window.x=42</script>\n中文 # %"
        val page=webDocument(raw,TextMode.HTML,false,false)
        assertTrue(page.indexOf("script-src 'none'") in 0 until page.indexOf("<script>"))
        assertTrue("connect-src 'none'" in page)
        assertTrue("form-action 'none'" in page)
        assertTrue("script-src 'unsafe-inline'" in webDocument(raw,TextMode.HTML,false,true))
        assertEquals(page,String(Base64.getDecoder().decode(page.webPayload()),Charsets.UTF_8))
        val svg=webDocument(raw,TextMode.SVG,true,true)
        assertFalse(raw in svg)
        assertTrue("data:image/svg+xml;base64," in svg)
        assertTrue("script-src 'none'" in svg)
    }

    @Test fun longProseRendersButPathologicalMarkupIsBounded() {
        val prose="ordinary prose ".repeat(55_000).trimEnd()
        assertTrue(prose in webDocument(prose,TextMode.MARKDOWN,false,false))
        assertThrows(IllegalArgumentException::class.java) {
            webDocument("*_".repeat(300_000),TextMode.MARKDOWN,false,false)
        }
    }

    @Test fun markdownSupportsTasksTablesAndCodeButDoesNotExecuteEmbeddedMarkup() {
        val markdown="""
            # Notes

            - [x] Done

            | Value | Time |
            | ----- | ---- |
            | 42 | 12:34 |

            `inline` ~~old~~

            <script>alert('x')</script>
        """.trimIndent()
        val document=webDocument(markdown,TextMode.MARKDOWN,true,true)
        for(tag in listOf("<h1>Notes</h1>","type=\"checkbox\"","<table>","<code>inline</code>","<del>old</del>")) {
            assertTrue(tag,tag in document)
        }
        assertFalse("<script>" in document)
        assertTrue("&lt;script&gt;" in document)
        assertTrue("script-src 'none'" in document)
    }

    @Test fun svgCanvasColorDoesNotChangeTheLoadedDocument() {
        val svg="""<svg viewBox="0 0 12 12"><circle cx="6" cy="6" r="3"/></svg>"""
        val page=webDocument(svg,TextMode.SVG,dark=false,scripts=false)
        assertTrue("background:transparent" in page)
        assertEquals(page,webDocument(svg,TextMode.SVG,dark=true,scripts=false))
    }
}
