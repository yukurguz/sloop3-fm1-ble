// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/** The example never goes through MIDI, BLE or the lesson's input queue. */
final class TrainerPlayer {
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile Thread active;

    void play(Lesson lesson,Runnable onEnd){play(lesson,53,onEnd);}
    void play(Lesson lesson,int baseNote,Runnable onEnd){
        play(lesson,baseNote,onEnd,onEnd);
    }
    void play(Lesson lesson,int baseNote,Runnable onEnd,Runnable onFailure){
        stop();
        active=new Thread(()->run(lesson,baseNote,onEnd,onFailure),"FM1-lesson-audio");
        active.start();
    }
    void stop(){
        Thread old=active;active=null;
        if(old!=null)old.interrupt();
    }

    private void run(Lesson lesson,int baseNote,Runnable onEnd,Runnable onFailure){
        Thread me=Thread.currentThread();
        AudioTrack track=null;
        boolean complete=false;
        try{
            final int rate=TrainerMidi.Example.RATE;
            int min=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)throw new IllegalStateException("PCM output unavailable");
            if(active!=me)return;
            track=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min,rate/10))
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            TrainerMidi.Example example=new TrainerMidi.Example(lesson,baseNote);
            short[] block=new short[rate/50];
            int total=0,n;
            if(active!=me)return;
            track.play();
            long lastWrite=SystemClock.elapsedRealtime();
            while(active==me && (n=example.render(block))>0){
                for(int offset=0;offset<n && active==me;){
                    int count=track.write(block,offset,n-offset,AudioTrack.WRITE_NON_BLOCKING);
                    if(count<0)throw new IllegalStateException("PCM write error "+count);
                    if(count==0){
                        if(SystemClock.elapsedRealtime()-lastWrite>2000)throw new IllegalStateException("PCM stalled");
                        Thread.sleep(4);
                    }else{
                        offset+=count;total+=count;
                        lastWrite=SystemClock.elapsedRealtime();
                    }
                }
            }
            // finish the final gate, without waiting on the main thread
            while(active==me && track.getPlaybackHeadPosition()<total
                    && SystemClock.elapsedRealtime()-lastWrite<2000)Thread.sleep(5);
            complete=active==me && track.getPlaybackHeadPosition()>=total;
        }catch(InterruptedException stopped){
            me.interrupt();
        }catch(RuntimeException e){
            if(active==me)Log.w("TrainerPlayer","Не удалось воспроизвести пример",e);
        }finally{
            if(track!=null){
                try{track.pause();track.flush();}catch(IllegalStateException ignored){}
                track.release();
            }
            Runnable callback=complete?onEnd:onFailure;
            main.post(()->{
                if(active!=me)return;
                active=null;
                if(callback!=null)callback.run();
            });
        }
    }
}
