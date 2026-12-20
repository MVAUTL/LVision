package fr.ivision.v3

import android.graphics.*
import android.media.Image
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.macedonga.visor.kit.*
import com.macedonga.visor.kit.protocol.LiveConfig
import com.macedonga.visor.kit.protocol.LiveQuality
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayOutputStream
import kotlin.math.abs

data class GeminiUsage(val input:Long,val output:Long,val total:Long)
internal class DotFailure(message:String):java.io.IOException(message)

internal object Frames {
    @Volatile var count=0L
    @Volatile var info=""
    data class Shot(val jpeg:ByteArray,val sharpness:Double,val time:Long)
    fun stream(visor:Visor, reading:Boolean=false, moving:()->Boolean)=flow {
        var last=-500L
        var next:Shot?=null
        LiveVideoDecoder { image, _ ->
            val now=SystemClock.elapsedRealtime()
            if(now-last>=320) {
                last=now
                next=encode(image,now,moving())
            }
        }.use { decoder ->
            val config=LiveConfig { if(reading) {quality=LiveQuality.FULL_HD;frameRate=15} }
            visor.camera.live(config).collect { sample ->
                decoder.decode(sample)
                next?.let { next=null;count++;emit(it) }
            }
        }
    }.flowOn(Dispatchers.IO.limitedParallelism(1)).conflate()

    private fun encode(image:Image,time:Long,moving:Boolean):Shot {
        val crop=image.cropRect
        val w=crop.width() and -2
        val h=crop.height() and -2
        info="$w × $h"
        val bytes=ByteArray(w*h*3/2)
        for(i in 0..2) {
            val p=image.planes[i]
            val buf=p.buffer.duplicate()
            val div=if(i==0) 1 else 2
            val offset=buf.position()+crop.top/div*p.rowStride+crop.left/div*p.pixelStride
            var dst=if(i==0) 0 else w*h+2-i
            for(y in 0 until h/div) {
                val row=offset+y*p.rowStride
                if(i==0 && p.pixelStride==1) {
                    buf.position(row);buf.get(bytes,dst,w);dst+=w
                } else for(x in 0 until w/div) {
                    bytes[dst]=buf.get(row+x*p.pixelStride);dst+=div
                }
            }
        }
        fun y(n:Int)=bytes[n].toInt() and 255
        var edges=0L
        for(r in h/8 until h*7/8 step 4) for(x in w/8 until w*7/8 step 4) {
            val n=r*w+x
            edges+=abs(4*y(n)-y(n-1)-y(n+1)-y(n-w)-y(n+w))
        }
        val out=ByteArrayOutputStream()
        check(YuvImage(bytes,ImageFormat.NV21,w,h,null).compressToJpeg(Rect(0,0,w,h),91,out))
        return Shot(out.toByteArray(),edges.toDouble()/(w*h)*(if(moving) 0.45 else 1.0),time)
    }

    suspend fun read(shots:List<Shot>):Pair<Bitmap,String> = withContext(Dispatchers.Default) {
        val reader=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val candidates=mutableListOf<Pair<Bitmap,String>>()
            for(s in shots.sortedByDescending { it.sharpness }.take(3)) {
                val bmp=BitmapFactory.decodeByteArray(s.jpeg,0,s.jpeg.size) ?: continue
                val result=reader.process(InputImage.fromBitmap(bmp,0)).await().text.trim()
                candidates+=bmp to result
            }
            val best=ReadingChoice.index(candidates.map { it.second })
            if(best<0) candidates.first().first to "" else candidates[best]
        } finally { reader.close() }
    }
}