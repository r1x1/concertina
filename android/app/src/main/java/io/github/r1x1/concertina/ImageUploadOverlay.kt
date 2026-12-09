package io.github.r1x1.concertina

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal val UploadPillText=SettingsType.section

@Composable internal fun ImageUploadOverlay(status: ImageUploadStatus,onRetry: ()->Unit,onCancel: ()->Unit,modifier: Modifier=Modifier,retryable: Boolean=true) {
    val scheme=MaterialTheme.colorScheme
    val failed=status.phase==ImagePhase.FAILED
    val success=status.phase==ImagePhase.SUCCESS
    val uploading=status.phase==ImagePhase.UPLOADING && status.progress>0f
    val percent=(status.progress.coerceIn(0f,1f)*100).roundToInt()
    val ink=scheme.onSurface
    val accent by animateColorAsState(if(failed) scheme.error else scheme.primary,tween(150),label="Upload state color")
    val titleColor by animateColorAsState(if(failed) scheme.error else ink,tween(150),label="Upload text color")
    Box(modifier.widthIn(max=320.dp).semantics { paneTitle="File upload" }) {
        Column(Modifier.animateContentSize(tween(if(failed) FeedbackMillis else 0),alignment=Alignment.BottomEnd)) {
            Row(Modifier.then(if(failed) Modifier.fillMaxWidth() else Modifier)
                .padding(start=8.dp,end=if(success) 8.dp else 2.dp).heightIn(min=32.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                if(failed) ChromeSymbol(ChromeIcon.IMAGE,Modifier.size(14.dp),scheme.error)
                else UploadRing(status.progress,indeterminate=!uploading && !success,color=accent,success=success)
                AnimatedContent(when(status.phase) {
                    ImagePhase.PREPARING->"Preparing file"
                    ImagePhase.UPLOADING->"Uploading file"
                    ImagePhase.FINISHING->"Finishing upload"
                    ImagePhase.SUCCESS->"File uploaded"
                    ImagePhase.FAILED->"Upload failed"
                },Modifier.weight(1f,fill=failed),transitionSpec={uploadTextTransition()},label="Upload label") {label->
                    Text(label,style=UploadPillText,
                        color=titleColor,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(uploading) UploadPercentage(percent)
                if(!success) IconButton(onClick=onCancel,modifier=Modifier.size(32.dp).semantics {
                    contentDescription=if(failed) "Dismiss upload error" else "Cancel file upload"
                }) {ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(13.dp),scheme.onSurfaceVariant)}
            }
            Text(status.target.label,Modifier.padding(start=28.dp,end=8.dp,bottom=6.dp),
                style=SettingsType.detail,color=scheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(failed) {
                Text(status.error,Modifier.padding(start=8.dp,end=8.dp,bottom=if(retryable) 0.dp else 8.dp),
                    style=SettingsType.detail,color=scheme.onSurfaceVariant)
                if(retryable) TextButton(onClick=onRetry,modifier=Modifier.align(Alignment.End).padding(end=4.dp,bottom=2.dp),
                    colors=ButtonDefaults.textButtonColors(contentColor=scheme.primary)) {Text("Retry",style=SettingsType.section)}
            }
        }
    }
}

private fun uploadTextTransition() =
    fadeIn(tween(FeedbackMillis)) togetherWith fadeOut(tween(DismissMillis))

@Composable private fun UploadRing(progress: Float,indeterminate: Boolean,color: Color,success: Boolean) {
    val sweep by animateFloatAsState(progress.coerceIn(0f,1f)*360f,tween(240),label="Upload ring progress")
    val ringWidth by animateFloatAsState(if(success) 1.1f else 2f,tween(180),label="Upload ring weight")
    val check by animateFloatAsState(if(success) 1f else 0f,tween(180),label="Upload check")
    val rotation=if(indeterminate) rememberInfiniteTransition(label="Upload activity").animateFloat(
        0f,360f,infiniteRepeatable(tween(1100,easing=LinearEasing)),label="Upload ring rotation") else rememberUpdatedState(0f)
    Canvas(Modifier.size(14.dp).semantics {
        progressBarRangeInfo=if(indeterminate) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress.coerceIn(0f,1f),0f..1f)
    }) {
        val stroke=ringWidth.dp.toPx();val inset=stroke/2
        val origin=androidx.compose.ui.geometry.Offset(inset,inset)
        val extent=androidx.compose.ui.geometry.Size(size.width-stroke,size.height-stroke)
        drawArc(color.copy(alpha=.14f),0f,360f,false,origin,extent,style=Stroke(stroke,cap=StrokeCap.Round))
        drawArc(color,-90f+rotation.value,if(indeterminate) 260f else sweep.coerceAtLeast(2f),false,origin,extent,
            style=Stroke(stroke,cap=StrokeCap.Round))
        if(check>0f) {
            val u=size.minDimension/18f
            val mark=androidx.compose.ui.graphics.Path().apply {moveTo(5f*u,9f*u);lineTo(8f*u,12f*u);lineTo(13f*u,6.5f*u)}
            drawPath(mark,color.copy(alpha=check),style=Stroke(1.2f*u,cap=StrokeCap.Round))
        }
    }
}

@Composable private fun UploadPercentage(percent: Int) {
    // A figure space has the width of a tabular numeral, including at larger font scales.
    val digits = percent.toString().padStart(3, '\u2007')
    Text("$digits%", Modifier.clearAndSetSemantics { contentDescription = "$percent%" },
        style = UploadPillText.copy(fontFeatureSettings = "tnum"), maxLines = 1)
}
