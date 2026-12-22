// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.function.LongSupplier;

/**
 * TRAIN v1. The same serial worker as project transfer drives this client.
 * A hint contains only physical LED masks. The FM-1 supplies the input clock.
 */
final class TrainerLink {
    static final int TIMEOUT=1500;
    private static final int KEYS=27, MASK=(1<<KEYS)-1, SNAP=128;
    private static final String UNSUPPORTED="Для занятий нужна прошивка LIVE с поддержкой уроков.";
    private static final String CONTEXT="Нажмите HOME на FM-1. Выберите обычную мелодическую дорожку без ARP и CHORD или дорожку барабанов. Выключите запись.";
    private static final String EXPIRED="Сеанс занятия прерван. Проверьте режим FM-1 и начните занятие снова.";

    interface Listener {
        void onFrame(Frame frame);
        void onEnd(String reason);
    }
    static final class Unavailable extends IOException {
        Unavailable(String reason){super(reason);}
    }
    static final class Edge {
        final int seq,key,when;
        final boolean down;
        Edge(int seq,int key,boolean down,int when){
            this.seq=seq;this.key=key;this.down=down;this.when=when;
        }
    }
    static final class Frame {
        final boolean snapshot;
        final int now,held,baseNote,track,ack,cue,rtt;
        final long phoneMs;
        final Edge[] edges;
        private final int clockOffset;
        private Frame(TrainerLink t,int now,int cue,Edge[] edges){
            snapshot=edges==null;
            this.edges=snapshot?new Edge[0]:edges;
            this.now=now;this.cue=cue;
            held=t.held;baseNote=t.baseNote;track=t.track;ack=t.ack;
            phoneMs=t.midpoint;rtt=t.rtt;clockOffset=t.offset;
        }
        // Parameter and phoneMs are Android elapsedRealtime, never wall time.
        int deviceNow(long elapsedRealtimeMs){return (int)(elapsedRealtimeMs+clockOffset)&65535;}
    }
    private static final class Cue {
        final int seq,at,current,next,oct;
        Cue(int seq,int at,int current,int next,int oct){
            this.seq=seq&255;this.at=at&65535;this.current=current&MASK;this.next=next&MASK;
            this.oct=oct==1 || oct==2?oct:0;
        }
    }
    private static final Cue BLANK=new Cue(255,0,0,0,0);
    private final Protocol p;
    private final LongSupplier millis;
    private volatile Cue wanted=BLANK;
    private int ack,held,baseNote,track,rtt,offset,bestRtt;
    private long midpoint,anchor,lastTick;
    private boolean active;
    TrainerLink(Protocol p,LongSupplier millis){this.p=p;this.millis=millis;}
    void cue(int seq,int at,int current,int next,int oct){
        wanted=new Cue(seq,at,current,next,oct);
    }
    private byte[] exchange(byte... body)throws Exception{
        long before=millis.getAsLong();
        byte[] response;
        try{response=p.train(body);}
        catch(Protocol.Fault e){
            if(e.code==Protocol.INVALID)throw new Unavailable(UNSUPPORTED);
            if(e.code==Protocol.BUSY)throw new Unavailable(CONTEXT);
            if(e.code==Protocol.WRONG_STATE)throw new Unavailable(EXPIRED+" "+CONTEXT);
            if(e.code==5)throw new Unavailable("Подсказка вне окна в одну секунду. Начните занятие снова.");
            throw e;
        }
        if(body[0]==1)active=true;
        long after=millis.getAsLong();
        if(after-before>=TIMEOUT)throw new Unavailable(EXPIRED);
        rtt=(int)(after-before);
        midpoint=before+rtt/2;
        lastTick=after;
        return response;
    }
    private void sync(int now,boolean reset){
        // The least-delayed sample in a short interval is a better LED clock
        // anchor than a delayed packet. Grading always uses the raw edge time.
        int skew=(short)(now-(midpoint+offset));
        if(reset || midpoint-anchor>=2000 || rtt<bestRtt || Math.abs(skew)>Math.max(80,rtt)){
            anchor=midpoint;bestRtt=rtt;
            offset=(int)(now-midpoint)&65535;
        }
    }
    Frame start()throws Exception{
        if(!p.live())throw new Unavailable(UNSUPPORTED);
        byte[] version=exchange((byte)0);
        if(version.length!=3 || version[0]!=1 || version[1]!=KEYS || version[2]!=4)
            throw new Unavailable(UNSUPPORTED);
        return snapshot(exchange((byte)1));
    }
    private Frame snapshot(byte[] data)throws IOException{
        Protocol.check(data.length==11 && (data[0]&255)==SNAP,"Некорректный снимок клавиатуры.");
        int now=Protocol.u16(data,3);
        ack=Protocol.u16(data,1);held=Protocol.u32(data,5);
        baseNote=data[9]&255;track=data[10]&255;
        Protocol.check((held&~MASK)==0 && (baseNote<=127 || baseNote==255) && track<5,
                "FM-1 вернул неверные параметры клавиатуры.");
        wanted=BLANK;sync(now,true);
        return new Frame(this,now,-1,null);
    }
    Frame tick()throws Exception{
        if(!active || millis.getAsLong()-lastTick>=TIMEOUT)throw new Unavailable(EXPIRED);
        Cue cue=wanted;
        byte[] tick=new byte[15];tick[0]=2;
        Protocol.put(tick,1,ack,2);tick[3]=(byte)cue.seq;
        Protocol.put(tick,4,cue.at,2);Protocol.put(tick,6,cue.current,4);
        Protocol.put(tick,10,cue.next,4);tick[14]=(byte)cue.oct;
        byte[] data=exchange(tick);
        Protocol.check(data.length>=5,"Неполный ответ клавиатуры.");
        int count=data[0]&255;
        if(count==SNAP)return snapshot(data);
        Protocol.check(count<=4 && data.length==5+3*count,"Неверная длина списка нажатий.");
        int first=Protocol.u16(data,1),now=Protocol.u16(data,3);
        // A gap is never a miss. Re-establish the held keys, baseline sequence
        // and clock instead of delivering unconfirmed or duplicate events.
        if(first!=ack)return snapshot(exchange((byte)1));
        Edge[] edges=new Edge[count];
        for(int i=0;i<count;i++){
            int k=data[5+3*i]&127;
            Protocol.check(k<KEYS,"Неверный номер клавиши FM-1.");
            boolean down=data[5+3*i]<0;
            edges[i]=new Edge((ack+i)&65535,k,down,Protocol.u16(data,6+3*i));
            if(down)held|=1<<k;else held&=~(1<<k);
        }
        ack=(ack+count)&65535;sync(now,false);
        return new Frame(this,now,cue.seq,edges);
    }
    void end()throws Exception{
        wanted=BLANK;
        if(!active)return;
        Protocol.check(p.train((byte)3).length==0,"FM-1 не подтвердил завершение занятия.");
        active=false;
    }
}
