package io.github.r1x1.concertina

import org.json.JSONObject
import org.json.JSONArray

data class PaneBounds(val x: Float,val y: Float,val width: Float,val height: Float) {
    companion object {
        internal fun parse(rect: JSONArray?): PaneBounds? {
            if(rect?.length()!=4) return null
            val n=(0..3).map {rect.optDouble(it,Double.NaN)}
            if(n.any {!it.isFinite()} || n[2]<=0 || n[3]<=0) return null
            val right=n[0]+n[2];val bottom=n[1]+n[3]
            if(!right.isFinite() || !bottom.isFinite()) return null
            val x=n[0].coerceIn(0.0,1.0);val y=n[1].coerceIn(0.0,1.0)
            val width=(right.coerceIn(0.0,1.0)-x).toFloat();val height=(bottom.coerceIn(0.0,1.0)-y).toFloat()
            if(width<=0 || height<=0) return null
            return PaneBounds(x.toFloat(),y.toFloat(),width,height)
        }
    }
}

/** Visible intersection of a server-reported pane with its window, in window fractions. */
data class PanePlacement(val id: String,val x: Float,val y: Float,val width: Float,val height: Float,val layer: Int=0,val floating: Boolean=false,
    val layerId: String="",val layerBounds: PaneBounds?=null,val minimized: Boolean=false) {
    companion object {
        fun parse(value: JSONObject?): PanePlacement? {
            value ?: return null
            val id=value.optString("id").takeIf {it.isNotBlank()} ?: return null
            val bounds=PaneBounds.parse(value.optJSONArray("rect")) ?: return null
            return PanePlacement(id,bounds.x,bounds.y,bounds.width,bounds.height,value.optInt("layer").coerceIn(0,255),value.optBoolean("floating"),
                value.optString("layerId"),PaneBounds.parse(value.optJSONArray("layerBounds")),
                value.optBoolean("floating") && value.optBoolean("minimized"))
        }
    }
}

/**
 * A border between tiled panes that can be dragged: [horizontal] splits are side by side (a vertical
 * border), others stacked. [ratio] is the share of the split's rect ([x], [y], [width], [height], in
 * window fractions) that the [before] side gets; [before] and [after] are one pane on each side.
 */
data class PaneSplitLine(val id: String,val horizontal: Boolean,val ratio: Float,val x: Float,val y: Float,val width: Float,val height: Float,
    val before: String,val after: String) {
    companion object {
        fun parse(value: JSONObject?): PaneSplitLine? {
            value ?: return null
            val before=value.optString("before").takeIf {it.isNotBlank()} ?: return null
            val after=value.optString("after").takeIf {it.isNotBlank() && it!=before} ?: return null
            val direction=value.optString("direction")
            if(direction!="horizontal" && direction!="vertical") return null
            val ratio=value.optDouble("ratio",Double.NaN).takeIf {it.isFinite() && it>0 && it<1} ?: return null
            val rect=value.optJSONArray("rect")?.takeIf {it.length()==4} ?: return null
            val n=(0..3).map {rect.optDouble(it,Double.NaN)}
            if(n.any {!it.isFinite()} || n[2]<=0 || n[3]<=0) return null
            return PaneSplitLine(value.optString("id"),direction=="horizontal",ratio.toFloat(),n[0].toFloat(),n[1].toFloat(),n[2].toFloat(),n[3].toFloat(),before,after)
        }
    }
}
