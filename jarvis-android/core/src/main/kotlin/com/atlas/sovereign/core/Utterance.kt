package com.atlas.sovereign.core

/** 16 kHz mono. Keep up to 300 ms of lead-in. Stop after 800 ms below the noise threshold. */
class Utterance {
    private val audio=ShortArray(16000*11)
    private var count=0
    private var silence=0
    private var voiced=0
    private var floor=65.0
    fun reset() {
        audio.fill(0,0,count)
        count=0; silence=0; voiced=0;floor=65.0
    }
    fun accept(chunk:ShortArray,size:Int):ShortArray? {
        require(size in 1..minOf(3200,chunk.size))
        var energy=0L
        for(i in 0 until size) energy+=chunk[i].toLong()*chunk[i]
        val rms=kotlin.math.sqrt(energy.toDouble()/size)
        val loud=rms>maxOf(175.0,floor*2.7)
        if(loud) {
            voiced+=size
            silence=0
        } else if(voiced==0) floor=0.82*floor+0.18*rms
        else silence+=size
        if(voiced==0 && count>4800) {
            audio.copyInto(audio,0,count-4800,count)
            count=4800
        }
        chunk.copyInto(audio,count,0,size)
        count+=size
        if(count>audio.size-3200 || silence>=12800) {
            val value=if(voiced>=3600) audio.copyOf(count) else null
            reset()
            return value
        }
        return null
    }
}
