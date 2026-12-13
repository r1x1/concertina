package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.core.content.edit

internal val LocalFileHandling=compositionLocalOf {FileHandling()}
internal val LocalChangeFileHandling=compositionLocalOf<(FileHandling)->Unit> {{}}

@Composable internal fun ProvideFileHandling(model: RexModel,content: @Composable ()->Unit) {
    CompositionLocalProvider(LocalFileHandling provides model.fileHandling,
        LocalChangeFileHandling provides model::changeFileHandling,content=content)
}

internal val ViewerTextSizes=12..26
internal fun documentSizeOffset(slides: Boolean)=if(slides) 2 else 0

internal enum class SourceFormat(val label: String,vararg val modes: TextMode) {
    HTML("HTML",TextMode.HTML),
    MARKDOWN("Markdown",TextMode.MARKDOWN),
    SVG("SVG",TextMode.SVG),
    JSON("JSON",TextMode.JSON),
    DELIMITED("CSV and TSV",TextMode.CSV,TextMode.TSV),
}

internal enum class ImageBackground(val label: String) {
    AUTO("Auto"), LIGHT("Light"), DARK("Dark");

    fun dark(defaultDark: Boolean)=when(this) {
        AUTO -> defaultDark
        LIGHT -> false
        DARK -> true
    }
}

internal enum class TableHeader(val label: String) {
    AUTO("Detect automatically"), HEADER("Column names"), DATA("Data");

    fun useHeader(table: PreviewTable)=when(this) {
        AUTO -> table.hasHeader
        HEADER -> table.records.isNotEmpty()
        DATA -> false
    }
}

/** Viewer defaults. The Aa controls also update the saved text sizes. */
internal data class FileHandling(
    val javaScript: Boolean=true,
    val sourceFormats: Set<SourceFormat> = emptySet(),
    val wrapText: Boolean=true,
    val wrapLogs: Boolean=false,
    val lineNumbers: Boolean=true,
    val codeSize: Int=ViewerTextSizes.first,
    val readingSize: Int=ViewerTextSizes.first,
    val imageBackground: ImageBackground=ImageBackground.AUTO,
    val animateImages: Boolean=true,
    val autoplay: Boolean=false,
    val muteVideos: Boolean=false,
    val pdfThumbnails: Boolean=false,
    val tableHeader: TableHeader=TableHeader.AUTO,
    val sortArchive: Boolean=false,
) {
    fun scriptsFor(mode: TextMode)=mode==TextMode.HTML && javaScript

    fun openSource(mode: TextMode,line: Int?)=line!=null || sourceFormats.any {mode in it.modes}
    fun wrap(mode: TextMode)=if(mode==TextMode.LOG) wrapLogs else wrapText
    fun documentSize(slides: Boolean)=(readingSize+documentSizeOffset(slides)).coerceAtMost(ViewerTextSizes.last)

    fun save(preferences: SharedPreferences) {
        preferences.edit {
            putBoolean("file_html_javascript",javaScript)
            putStringSet("file_source_formats",sourceFormats.mapTo(mutableSetOf()) {it.name})
            putBoolean("file_wrap_text",wrapText)
            putBoolean("file_wrap_logs",wrapLogs)
            putBoolean("file_line_numbers",lineNumbers)
            putInt("file_code_size",codeSize)
            putInt("file_reading_size",readingSize)
            putString("file_background",imageBackground.name)
            putBoolean("file_animate_images",animateImages)
            putBoolean("file_autoplay",autoplay)
            putBoolean("file_mute_videos",muteVideos)
            putBoolean("file_pdf_thumbnails",pdfThumbnails)
            putString("file_table_header",tableHeader.name)
            putBoolean("file_sort_archive",sortArchive)
        }
    }

    companion object {
        fun load(preferences: SharedPreferences): FileHandling {
            val defaults=FileHandling()
            val source=preferences.getStringSet("file_source_formats",null).orEmpty()
            val background=preferences.getString("file_background",null)
            val header=preferences.getString("file_table_header",null)
            return FileHandling(
                javaScript=preferences.getBoolean("file_html_javascript",defaults.javaScript),
                sourceFormats=SourceFormat.entries.filterTo(mutableSetOf()) {it.name in source},
                wrapText=preferences.getBoolean("file_wrap_text",defaults.wrapText),
                wrapLogs=preferences.getBoolean("file_wrap_logs",defaults.wrapLogs),
                lineNumbers=preferences.getBoolean("file_line_numbers",defaults.lineNumbers),
                codeSize=preferences.getInt("file_code_size",defaults.codeSize).coerceIn(ViewerTextSizes),
                readingSize=preferences.getInt("file_reading_size",defaults.readingSize).coerceIn(ViewerTextSizes),
                imageBackground=ImageBackground.entries.find {it.name==background} ?: defaults.imageBackground,
                animateImages=preferences.getBoolean("file_animate_images",defaults.animateImages),
                autoplay=preferences.getBoolean("file_autoplay",defaults.autoplay),
                muteVideos=preferences.getBoolean("file_mute_videos",defaults.muteVideos),
                pdfThumbnails=preferences.getBoolean("file_pdf_thumbnails",defaults.pdfThumbnails),
                tableHeader=TableHeader.entries.find {it.name==header} ?: defaults.tableHeader,
                sortArchive=preferences.getBoolean("file_sort_archive",defaults.sortArchive),
            )
        }
    }
}
