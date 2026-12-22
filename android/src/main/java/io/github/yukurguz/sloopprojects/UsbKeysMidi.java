// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** MIDI 1 byte stream, independent of Android, with a single physical FM-1 window.
 * Channels are zero-based internally. Nothing is transmitted back to a device. */
final class UsbKeysMidi {
    static final int KEYS=0,GM=1,PADS=2,UNREACHABLE=99;
    // Size, first MIDI pitch. Inclusive endpoints, as in the SMK 0.14 settings.
    static final int[][] PRESETS={{12,60},{13,60},{25,48},{27,53},{32,53},{37,48},
            {49,36},{61,36},{73,24},{76,28},{85,24},{88,21},{97,12}};
    // This is the exact output table in app/midi.c, not general GM aliases.
    private static final int[] DRUMS={36,35,38,39,42,46,44,37,40,41,48,49,51,70,63,56};

    static final class Setup {
        int channel,mode,low=53,high=79,origin=53;
        boolean learning,tooShort;
        int first=-1;
        static boolean valid(int lo,int hi){return lo>=0 && hi<=127 && hi-lo>=11;}
        int size(){return high-low+1;}
        private int overlap(int f){return Math.min(high,f+26)-Math.max(low,f)+1;}
        boolean zone(int f){
            return f>=5 && f<=101 && f%12==5 && overlap(f)>0;
        }
        boolean range(int lo,int hi){
            if(!valid(lo,hi))return false;
            low=lo;high=hi;cancelLearn();
            // Prefer an entire F..G window, then the largest overlap with the
            // unshifted keyboard, then the zone closest to the normal F3.
            int best=Integer.MIN_VALUE;
            for(int f=5;f<=101;f+=12){
                int score=overlap(f)*256-Math.abs(f-53);
                if(score>best){best=score;origin=f;}
            }
            return true;
        }
        void preset(int i){int[] p=PRESETS[i];range(p[1],p[1]+p[0]-1);}
        boolean shift(int semitones){return range(low+semitones,high+semitones);}
        void learn(){cancelLearn();learning=true;}
        void cancelLearn(){learning=tooShort=false;first=-1;}
        void press(int pitch){
            if(!learning || pitch<0 || pitch>127)return;
            if(first<0){first=pitch;tooShort=false;}
            else if(!range(Math.min(pitch,first),Math.max(pitch,first))){
                first=-1;tooShort=true;
            }
        }
        int base(){return mode==KEYS?origin:255;}
        int index(int ch,int pitch){
            if(ch!=channel || pitch<0 || pitch>127)return -1;
            if(mode==KEYS){
                // OCT changes the pitch emitted by the keyboard. Never fold an
                // unrelated note into this range by pitch class.
                return pitch>=origin && pitch<=origin+26?pitch-origin:-1;
            }
            if(mode==PADS)return pitch>=36 && pitch<52?TrainerLayout.WHITE[pitch-36]:-1;
            if(mode==GM)for(int i=0;i<DRUMS.length;i++)
                if(pitch==DRUMS[i])return TrainerLayout.WHITE[i];
            return -1;
        }
        /** Signed OCT setting relative to the calibrated endpoints. */
        int octave(int mask){
            if(mask==0 || mode!=KEYS)return 0;
            if((mask&~0x7ffffff)!=0)return UNREACHABLE;
            int a=origin+Integer.numberOfTrailingZeros(mask);
            int b=origin+31-Integer.numberOfLeadingZeros(mask);
            int oct=0;
            if(a<low)oct=-(low-a+11)/12;
            else if(b>high)oct=(b-high+11)/12;
            return low+12*oct<=a && high+12*oct>=b?oct:UNREACHABLE;
        }
        boolean possible(Lesson lesson){
            if(mode!=KEYS || "free".equals(lesson.kind))return true;
            for(int[] step:lesson.steps)if(octave(step[0])==UNREACHABLE)return false;
            return true;
        }
    }

    interface Input {
        // pitch -1 is a channel reset, channel -1 resets every channel
        void event(int channel,int pitch,boolean down,long when);
    }

    /** The callback can split a message anywhere, including inside a chord.
     * Keep running status across real-time bytes but not across system common
     * or SysEx. The device's MIDI clock is never a note or a scoring clock. */
    static final class Stream {
        private final Input sink;
        private final boolean[][] held=new boolean[16][128];
        private int status,first=-1;
        private long onset;
        Stream(Input sink){this.sink=sink;}
        void read(byte[] bytes,int off,int len,long when){
            if(off<0 || len<0 || off>bytes.length-len)throw new IndexOutOfBoundsException();
            for(int i=off;i<off+len;i++){
                int b=bytes[i]&255;
                if(b>=248){
                    if(b==255)flush(when);
                    continue;
                }
                if(b>=128){
                    status=b<240?b:0;
                    first=-1;
                    continue;
                }
                if(status==0)continue;
                int code=status&240;
                if(code==192 || code==208)continue;
                if(first<0){first=b;onset=when;continue;}
                int pitch=first,channel=status&15;
                first=-1;
                if(code==176 && (pitch==120 || pitch>=123)){
                    java.util.Arrays.fill(held[channel],false);
                    sink.event(channel,-1,false,onset);
                }else if(code==128 || code==144){
                    boolean down=code==144 && b>0;
                    if(held[channel][pitch]==down)continue;
                    held[channel][pitch]=down;
                    sink.event(channel,pitch,down,onset);
                }
            }
        }
        int snapshot(Setup zone){
            int mask=0;
            for(int n=0;n<128;n++)if(held[zone.channel][n]){
                int key=zone.index(zone.channel,n);
                if(key>=0)mask|=1<<key;
            }
            return mask;
        }
        void flush(long when){
            for(boolean[] notes:held)java.util.Arrays.fill(notes,false);
            first=-1;status=0;
            sink.event(-1,-1,false,when);
        }
    }

    /** A queued note may arrive on Android's main thread after a dialog
     * closes, or after starting another exercise. Fence it out by generation
     * and snapshot held keys, including those still queued for delivery.
     * Fail closed on backlog instead of losing a release and scoring a chord. */
    static final class Gate {
        private final Stream stream=new Stream(this::queue);
        private final java.util.concurrent.Executor ui;
        private final Input accept;
        private final Runnable failure;
        private int generation,pending,filter=-1;
        private long since;
        private volatile boolean closed;
        Gate(java.util.concurrent.Executor ui,Input accept,Runnable failure){
            this.ui=ui;this.accept=accept;this.failure=failure;
        }
        synchronized void read(byte[] bytes,int offset,int count,long timestamp){
            if(!closed)stream.read(bytes,offset,count,timestamp);
        }
        synchronized void flush(long now){if(!closed)stream.flush(now);}
        synchronized int fence(Setup setup,long now){
            generation++;since=now;filter=setup.channel;
            return stream.snapshot(setup);
        }
        synchronized void filter(int ch){filter=ch;}
        synchronized void close(){closed=true;generation++;}
        private void queue(int ch,int pitch,boolean down,long when){
            if(closed || (ch>=0 && filter>=0 && ch!=filter))return;
            if(pending>=128){
                closed=true;
                ui.execute(failure);
                return;
            }
            pending++;
            int ticket=generation;
            boolean stale=when<since;
            ui.execute(()->{
                synchronized(this){
                    pending--;
                    if(closed || generation!=ticket)return;
                }
                // If a message straddled a boundary, refresh the held mask,
                // without turning the old attack into a new lesson event.
                accept.event(ch,stale?-1:pitch,down,when);
            });
        }
    }
}
