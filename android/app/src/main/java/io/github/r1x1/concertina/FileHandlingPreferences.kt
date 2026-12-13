package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class FileDialog(val title: String) {
    SOURCE("Open as source"), SIZES("Text sizes"), BACKGROUND("Image background"),
    HEADER("First row in tables"), RESET("Reset file settings?"),
}

@Composable internal fun FileHandlingPreferences(options: FileHandling,change: (FileHandling)->Unit) {
    var dialog by rememberSaveable {mutableStateOf<FileDialog?>(null)}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=16.dp)) {
        item {
            FileSection("Opening files")
            SettingsToggleRow("Run JavaScript","Allow embedded scripts in offline HTML previews. Only open files you trust.",
                options.javaScript) {change(options.copy(javaScript=it))}
            val formats=SourceFormat.entries.filter {it in options.sourceFormats}
            SettingsNavigationRow(FileDialog.SOURCE.title,formats.joinToString {it.label}.ifEmpty {"Choose file types"}) {
                dialog=FileDialog.SOURCE
            }
            SettingsDivider(indented=false)
        }
        item {
            FileSection("Text and code")
            SettingsNavigationRow(FileDialog.SIZES.title,"Code ${options.codeSize} · Reading ${options.readingSize}") {
                dialog=FileDialog.SIZES
            }
            SettingsToggleRow("Wrap long lines","Text and source code",options.wrapText) {change(options.copy(wrapText=it))}
            SettingsToggleRow("Wrap log lines",checked=options.wrapLogs) {change(options.copy(wrapLogs=it))}
            SettingsToggleRow("Show line numbers","Source code and logs",options.lineNumbers) {change(options.copy(lineNumbers=it))}
            SettingsDivider(indented=false)
        }
        item {
            FileSection("Images")
            SettingsNavigationRow(FileDialog.BACKGROUND.title,options.imageBackground.label) {dialog=FileDialog.BACKGROUND}
            SettingsToggleRow("Play animated images","Start GIFs and WebP animations on open",options.animateImages) {
                change(options.copy(animateImages=it))
            }
            SettingsDivider(indented=false)
        }
        item {
            FileSection("Video and audio")
            SettingsToggleRow("Play automatically",checked=options.autoplay) {change(options.copy(autoplay=it))}
            SettingsToggleRow("Start videos muted",checked=options.muteVideos) {change(options.copy(muteVideos=it))}
            SettingsDivider(indented=false)
        }
        item {
            FileSection("Documents and archives")
            SettingsToggleRow("Open PDFs with thumbnails","Choose a page first in multi-page files",options.pdfThumbnails) {
                change(options.copy(pdfThumbnails=it))
            }
            SettingsNavigationRow(FileDialog.HEADER.title,options.tableHeader.label) {dialog=FileDialog.HEADER}
            SettingsToggleRow("Sort ZIP entries by path","List files alphabetically within their folders",options.sortArchive) {
                change(options.copy(sortArchive=it))
            }
            SettingsDivider(indented=false)
        }
        item {
            TextButton(onClick={dialog=FileDialog.RESET},enabled=options!=FileHandling(),
                modifier=Modifier.padding(start=12.dp,top=8.dp)) {Text("Reset file settings")}
        }
    }
    val current=dialog ?: return
    val close={dialog=null}
    AlertDialog(onDismissRequest=close,title={Text(current.title,style=SettingsType.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when(current) {
                FileDialog.SOURCE -> {
                    Text("Open these formats as text first. Use Show preview to switch views.",
                        style=SettingsType.detail)
                    Spacer(Modifier.height(8.dp))
                    for(format in SourceFormat.entries) {
                        val selected=format in options.sourceFormats
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(selected,role=Role.Checkbox) {
                            change(options.copy(sourceFormats=if(it) options.sourceFormats+format else options.sourceFormats-format))
                        },verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(selected,onCheckedChange=null)
                            Text(format.label,Modifier.padding(start=12.dp),style=SettingsType.row)
                        }
                    }
                }
                FileDialog.SIZES -> {
                    SizeSample("Code and logs",options.codeSize,"val total = 42",code=true) {change(options.copy(codeSize=it))}
                    HorizontalDivider(Modifier.padding(vertical=16.dp))
                    SizeSample("Plain text, Word and PowerPoint",options.readingSize,"The quick brown fox",code=false) {
                        change(options.copy(readingSize=it))
                    }
                }
                FileDialog.BACKGROUND -> {
                    Text("Auto uses a dark background for pictures and the app theme for SVGs.",style=SettingsType.detail)
                    FileChoices(ImageBackground.entries,options.imageBackground,ImageBackground::label) {
                        change(options.copy(imageBackground=it))
                        close()
                    }
                }
                FileDialog.HEADER -> {
                    Text("Choose how to read the first row in CSV, TSV and Excel files.",style=SettingsType.detail)
                    FileChoices(TableHeader.entries,options.tableHeader,TableHeader::label) {
                        change(options.copy(tableHeader=it))
                        close()
                    }
                }
                FileDialog.RESET -> Text("Restore the defaults for all file viewers? This also turns JavaScript on for HTML previews.",
                    style=SettingsType.body)
            }
        }
    },confirmButton={
        when(current) {
            FileDialog.RESET -> TextButton(onClick={change(FileHandling());close()}) {Text("Reset")}
            FileDialog.SOURCE,FileDialog.SIZES -> TextButton(onClick=close) {Text("Done")}
            else -> Unit
        }
    },dismissButton={
        if(current!=FileDialog.SOURCE && current!=FileDialog.SIZES) TextButton(onClick=close) {Text("Cancel")}
    })
}

@Composable private fun FileSection(title: String) {
    Text(title,Modifier.padding(start=24.dp,end=24.dp,top=20.dp,bottom=2.dp).semantics {heading()},
        style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
}

@Composable private fun <T> FileChoices(options: List<T>,selected: T,label: (T)->String,choose: (T)->Unit) {
    Column(Modifier.padding(top=8.dp).selectableGroup()) {
        for(option in options) {
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(selected==option,role=Role.RadioButton,onClick={choose(option)}),
                verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected==option,onClick=null)
                Text(label(option),Modifier.padding(start=12.dp),style=SettingsType.row)
            }
        }
    }
}

@Composable private fun SizeSample(title: String,size: Int,sample: String,code: Boolean,resize: (Int)->Unit) {
    Text(title,style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
    Surface(Modifier.fillMaxWidth().padding(vertical=8.dp),shape=MaterialTheme.shapes.medium,
        color=MaterialTheme.colorScheme.surface) {
        Text(sample,Modifier.padding(12.dp),style=SettingsType.body.copy(fontSize=size.sp,lineHeight=(size*1.55f).sp,
            fontFamily=if(code) MonoUi else null))
    }
    val type=if(code) "code" else "reading"
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
        ChromeButton(ChromeIcon.MINUS,"Smaller $type text",size>ViewerTextSizes.first) {resize(size-1)}
        Text(size.toString(),style=SettingsType.paneTitle)
        ChromeButton(ChromeIcon.ADD,"Larger $type text",size<ViewerTextSizes.last) {resize(size+1)}
    }
}
