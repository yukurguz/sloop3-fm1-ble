// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

/** Short PCM buffers for local touchscreen practice only. The UI changes
 * masks, never waits for a write and never accesses a live AudioTrack. */
final class TrainerKeysAudio {
    private final Object output=new Object();
    private Session current;

    synchronized void prepare(){
        if(current==null || current.finished){
            current=new Session();
            new Thread(current,"FM1-keys-audio").start();
        }
    }
    synchronized void key(int key,boolean down,int baseNote){
        if(key<0 || key>=27)return;
        if(down)prepare();
        if(current==null)return;
        int bit=1<<key;
        if(down){
            if((current.held&bit)==0)current.attacks|=bit;
            current.held|=bit;
            current.base=baseNote;
        }else current.held&=~bit;
    }
    synchronized void stop(){
        if(current==null)return;
        current.closing=true;
        current.held=current.attacks=0;
        current=null;
    }

    private final class Session implements Runnable {
        int attacks,held,base=53;
        volatile boolean closing,finished;
        @Override public void run(){
            // A rapid back/return must never leave two streams playing.
            synchronized(output){
                try{
                    if(!closing)stream();
                }catch(InterruptedException stopped){
                    Thread.currentThread().interrupt();
                }catch(RuntimeException e){
                    if(!closing)Log.w("TrainerKeysAudio","Не удалось открыть звук клавиш",e);
                }finally{
                    finished=true;
                }
            }
        }

        private void stream() throws InterruptedException {
            try{Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);}
            catch(SecurityException ignored){}
            int rate=AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
            if(rate<24000 || rate>192000)rate=48000;
            int min=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)throw new IllegalStateException("PCM output unavailable");
            short[] block=new short[rate/250]; // 4 ms, directly at the device rate
            TrainerMidi.Keyboard keys=new TrainerMidi.Keyboard(rate);
            AudioTrack track=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setBufferSizeInBytes(Math.max(min,block.length*6))
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            try{
                if(closing)return;
                // The mixer may enforce a higher minimum on some routes.
                track.setBufferSizeInFrames(block.length*2);
                track.play();
                long lastWrite=SystemClock.elapsedRealtime();
                int total=0;
                while(true){
                    int start,pressed,octave;
                    synchronized(TrainerKeysAudio.this){
                        start=attacks;attacks=0;pressed=held;octave=base;
                    }
                    if(closing && keys.silent())break;
                    keys.render(block,start,pressed,octave);
                    for(int offset=0;offset<block.length;){
                        int n=track.write(block,offset,block.length-offset,AudioTrack.WRITE_NON_BLOCKING);
                        if(n<0)throw new IllegalStateException("PCM write error "+n);
                        if(n==0){
                            if(SystemClock.elapsedRealtime()-lastWrite>(closing?35:2000))return;
                            Thread.sleep(2);
                        }else{
                            offset+=n;total+=n;
                            lastWrite=SystemClock.elapsedRealtime();
                        }
                    }
                }
                // Let the short release reach the mixer before discarding queued audio.
                while(total-track.getPlaybackHeadPosition()>0 &&
                        SystemClock.elapsedRealtime()-lastWrite<35)Thread.sleep(2);
            }finally{
                try{track.pause();track.flush();}catch(IllegalStateException ignored){}
                track.release();
            }
        }
    }
}
