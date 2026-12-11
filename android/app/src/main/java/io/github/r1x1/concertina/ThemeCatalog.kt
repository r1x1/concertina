package io.github.r1x1.concertina

import android.content.Context
import org.json.JSONArray

internal sealed class AppTheme(val id: String, val name: String, val dark: Boolean)

internal class PaletteTheme(id: String, name: String, val terminal: TerminalPalette,
    val ui: Map<String, Int>, val colors: Map<String, Int>) : AppTheme(id, name, terminal.dark)

internal class SystemTheme private constructor(id: String, name: String, dark: Boolean) : AppTheme(id, name, dark) {
    companion object {
        val Dim = SystemTheme("system-dim", "Device dim", true)
        val Black = SystemTheme("system-dark", "Device black", true)
        val Light = SystemTheme("system-light", "Device colors", false)
    }
}

internal object ThemeCatalog {
    val deviceThemes = listOf(SystemTheme.Dim, SystemTheme.Black, SystemTheme.Light)
    private val colorNames=setOf("night","base","mantle","raised","surface","outline","edge","comment","muted","subtle","text","bright",
        "selection","rust","red","red_bright","green","green_bright","yellow","yellow_bright","blue","blue_bright","magenta","magenta_bright",
        "cyan","cyan_bright","beam","glow","peach")
    private val ansiNames=listOf("base","red","green","yellow","blue","magenta","cyan","subtle","comment","red_bright","green_bright",
        "yellow_bright","blue_bright","magenta_bright","cyan_bright","bright")
    val defaults=listOf(
        PaletteTheme("graphite","Graphite",TerminalPalette.Dark,DefaultUiTokens.dark,DefaultUiTokens.darkColors),
        PaletteTheme("folio","Folio",TerminalPalette.Light,DefaultUiTokens.light,DefaultUiTokens.lightColors))
    @Volatile private var cached: List<AppTheme>?=null
    fun load(context: Context): List<AppTheme> = cached ?: synchronized(this) {
        cached ?: (deviceThemes +
            parse(context.assets.open("themes/palettes.json").bufferedReader().use {it.readText()})).also {cached=it}
    }
    private val hex=Regex("#[0-9a-fA-F]{6}")
    private fun color(value: String): Int {require(hex.matches(value));return (value.drop(1).toLong(16) or 0xff000000L).toInt()}
    fun parse(text: String): List<PaletteTheme> {
        val rows=JSONArray(text);require(rows.length() in 1..32)
        val themes=(0 until rows.length()).map {index->
            val row=rows.getJSONObject(index);val id=row.getString("id");val name=row.getString("name")
            require(id.matches(Regex("[a-z0-9-]{1,80}")) && name.length in 1..80)
            val values=row.getJSONObject("colors")
            val colors=values.keys().asSequence().associateWith {color(values.getString(it))}
            require(colors.keys==colorNames)
            val palette=TerminalPalette(row.getBoolean("dark"),colors.getValue("base"),colors.getValue("text"),colors.getValue("beam"),
                ansiNames.map(colors::getValue),colors.getValue("base"))
            PaletteTheme(id,name,palette,paletteUiTokens(colors),colors)
        }
        require(themes.map {it.id}.distinct().size==themes.size)
        require(themes.take(2).map {it.id} == defaults.map {it.id})
        require(themes.first().terminal==TerminalPalette.Dark && themes.first().ui==DefaultUiTokens.dark)
        require(themes[1].terminal==TerminalPalette.Light && themes[1].ui==DefaultUiTokens.light)
        return themes.map {theme->defaults.firstOrNull {it.id==theme.id} ?: theme}
    }
    fun resolve(themes: List<AppTheme>,dark: Boolean,id: String): AppTheme {
        val currentId = when (id) {
            "concertina-default-dark" -> "graphite"
            "concertina-default-light" -> "folio"
            else -> id
        }
        themes.firstOrNull {it.id==currentId && it.dark==dark}?.let {return it}
        // Older saved palette IDs included a collection prefix.
        val paletteId=currentId.substringAfter('-', "")
        return themes.firstOrNull {it is PaletteTheme && it.id==paletteId && it.dark==dark}
            ?: if(dark) SystemTheme.Dim else SystemTheme.Light
    }
}
