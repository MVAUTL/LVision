package fr.ivision.v3

import kotlin.math.*

/** A deliberate reversal about the vertical axis (shake), or across it (nod). */
internal class HeadGesture {
    enum class Action { STOP, REPLAY }
    private var start=-1L
    private var until=0L
    private var axis=0
    private var sign=0
    private var peak=0f
    fun sample(ms:Long,ax:Float,ay:Float,az:Float,x:Float,y:Float,z:Float):Action? {
        val norm=sqrt(ax*ax+ay*ay+az*az)
        if(ms<until || norm !in 7f..13f) return null
        val yaw=(ax*x+ay*y+az*z)/norm
        val pitch=if(abs(y)>abs(z)) y else z
        val kind=if(abs(yaw)>abs(pitch)) 1 else 2
        val rate=if(kind==1) yaw else pitch
        if(abs(rate)<0.85f) return null
        val direction=if(rate>0) 1 else -1
        if(start<0 || ms-start>850 || axis!=kind) {
            start=ms;sign=direction;axis=kind;peak=abs(rate)
        } else if(direction==sign) peak=max(peak,abs(rate))
        else if(ms-start>=140 && peak>1.1f) {
            start=-1;until=ms+1800
            return if(kind==1) Action.STOP else Action.REPLAY
        }
        return null
    }
}