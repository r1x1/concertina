package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable internal fun FileHandlingPreferences(options: FileHandling,change: (FileHandling)->Unit) {
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=16.dp)) {
        item {
            FileSection("HTML")
            SettingsToggleRow("Run JavaScript","Allow embedded scripts in offline HTML previews. Only open files you trust.",
                options.javaScript) {change(options.copy(javaScript=it))}
        }
    }
}

@Composable private fun FileSection(title: String) {
    Text(title,Modifier.padding(start=24.dp,end=24.dp,top=20.dp,bottom=2.dp).semantics {heading()},
        style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
}
