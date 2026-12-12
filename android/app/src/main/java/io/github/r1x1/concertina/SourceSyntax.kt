package io.github.r1x1.concertina

internal enum class TextMode { PROSE, CODE, HASH_COMMENTS, JSON, LOG, DIFF, MARKDOWN, HTML, SVG, CSV, TSV }

internal data class SourceSyntax(val name: String,val mode: TextMode=TextMode.CODE)

internal fun sourceSyntax(name: String): SourceSyntax {
    val ext=name.substringAfterLast('.',"").lowercase()
    return when(ext) {
        "html","htm","xhtml" -> SourceSyntax("HTML",TextMode.HTML)
        "svg" -> SourceSyntax("SVG",TextMode.SVG)
        "md","mdown","markdown" -> SourceSyntax("Markdown",TextMode.MARKDOWN)
        "csv" -> SourceSyntax("CSV",TextMode.CSV)
        "tsv" -> SourceSyntax("TSV",TextMode.TSV)
        "json","jsonc","jsonl","ndjson","geojson","har","ipynb" -> SourceSyntax("JSON",TextMode.JSON)
        "log","out","trace" -> SourceSyntax("Log",TextMode.LOG)
        "patch","diff" -> SourceSyntax("Diff",TextMode.DIFF)
        "js","mjs","cjs","jsx" -> SourceSyntax("JavaScript")
        "ts","tsx","mts","cts" -> SourceSyntax("TypeScript")
        "kt","kts" -> SourceSyntax("Kotlin")
        "rs" -> SourceSyntax("Rust")
        "java" -> SourceSyntax("Java")
        "go" -> SourceSyntax("Go")
        "py","pyi" -> SourceSyntax("Python",TextMode.HASH_COMMENTS)
        "yaml","yml" -> SourceSyntax("YAML",TextMode.HASH_COMMENTS)
        "rb" -> SourceSyntax("Ruby",TextMode.HASH_COMMENTS)
        "sh","zsh","fish","bash","ps1" -> SourceSyntax("Shell",TextMode.HASH_COMMENTS)
        "toml","conf","cfg","ini","env","properties","gradle","lock" -> SourceSyntax("Config",TextMode.HASH_COMMENTS)
        "c","h","cpp","hpp","cc","cs","swift","dart","lua","php","vue","svelte","xml","css","scss","less","sql","r",
        "zig","hs","m","mm","scala","proto","clj","ex","exs","tf","tex","graphql" -> SourceSyntax(ext.uppercase())
        else -> when(name.lowercase()) {
            "makefile","dockerfile","gemfile",".gitignore" -> SourceSyntax(name,TextMode.HASH_COMMENTS)
            else -> SourceSyntax("Text",TextMode.PROSE)
        }
    }
}

internal enum class Ink { COMMENT, STRING, KEY, KEYWORD, NUMBER, TYPE, ERROR, WARNING }

private val keywords=setOf(
    "abstract","as","async","await","break","case","catch","class","companion","const","continue","data","def","default",
    "do","else","elif","enum","except","export","extends","false","final","finally","fn","for","from","fun","func",
    "function","if","impl","import","in","interface","internal","is","let","match","mod","mut","new","nil","null",
    "object","of","override","package","private","protected","pub","public","return","static","struct","suspend",
    "switch","this","throw","trait","true","try","type","typeof","use","val","var","void","when","where","while","yield",
    "True","False","None","SELECT","FROM","WHERE","AND","OR","ORDER","BY","LIMIT","INSERT","UPDATE","DELETE","INTO",
)

/** Small, line-local lexer. Only visible rows are scanned. Never interpret or run source. */
internal fun sourceTokens(row: String,mode: TextMode,token: (Ink,Int,Int)->Unit) {
    if(mode==TextMode.PROSE || row.isEmpty()) return
    if(mode==TextMode.DIFF) {
        val style=when(row.first()) {'+' -> Ink.STRING;'-' -> Ink.ERROR;'@' -> Ink.KEY;else -> Ink.COMMENT}
        token(style,0,row.length)
        return
    }
    val hash=mode==TextMode.HASH_COMMENTS || mode==TextMode.MARKDOWN
    var i=0
    var emitted=0
    while(i<row.length && emitted<400) {
        val start=i
        val c=row[i++]
        val style=when {
            c=='#' && hash || c=='/' && !hash && row.getOrNull(i)=='/' -> {
                token(Ink.COMMENT,start,row.length)
                return
            }
            c=='/' && row.getOrNull(i)=='*' -> {
                val end=row.indexOf("*/",i+1)
                i=if(end<0) row.length else end+2
                Ink.COMMENT
            }
            c=='"' || c=='\'' || c=='`' -> {
                while(i<row.length) {
                    val next=row[i++]
                    if(next==c) break
                    if(next=='\\' && i<row.length) i++
                }
                var after=i
                while(after<row.length && row[after].isWhitespace()) after++
                if(row.getOrNull(after)==':') Ink.KEY else Ink.STRING
            }
            c.isDigit() || c=='-' && row.getOrNull(i)?.isDigit()==true -> {
                while(i<row.length && (row[i].isDigit() || row[i]=='.' || row[i]=='_')) i++
                Ink.NUMBER
            }
            c.isLetter() || c=='_' -> {
                while(i<row.length && (row[i].isLetterOrDigit() || row[i]=='_')) i++
                val word=row.substring(start,i)
                when {
                    mode==TextMode.LOG -> when(word.uppercase()) {
                        "ERROR","FATAL","PANIC","FAILED","EXCEPTION" -> Ink.ERROR
                        "WARN","WARNING" -> Ink.WARNING
                        "INFO","DEBUG" -> Ink.KEY
                        "PASS","SUCCESS","OK" -> Ink.STRING
                        else -> continue
                    }
                    word in keywords -> Ink.KEYWORD
                    row.getOrNull(i)==':' || row.getOrNull(i)=='(' -> Ink.KEY
                    c.isUpperCase() -> Ink.TYPE
                    else -> continue
                }
            }
            else -> continue
        }
        token(style,start,i)
        emitted++
    }
}
