// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.zip.CRC32;

/** S3M1 through S3M4 vendor endpoint. The counter is a sample frame index, shared by all
 * ten or fourteen channels. Neither USB completion times nor the Android clock set pitch. */
final class StemProtocol {
    static final int INTERFACE=3, ENDPOINT=0x82, REQUEST=0x53, STATUS_BYTES=20;
    static final int STATUS=0, START=1, STOP=2;
    static final int IDLE=0, PENDING=1, ACTIVE=2, BUSY=3, DRAINING=4;
    static final int RATE=44118, TRACKS=5, CHANNELS=TRACKS*2, PACKET=64, BLOCK=4096;
    static final int WET_REQUEST=0x54, WET_PACKET=768, WET_FRAMES=34;
    static final int WET_BLOCK=5*WET_PACKET, WET_CHANNELS=14;
    static final int LOSSLESS_REQUEST=0x55, SIDE_REQUEST=0x56, LOSSLESS_FRAMES=64, LOSSLESS_MAX=29*PACKET;
    private static final int RATE_MILLIHZ=44117647; // 24 MHz / 544, rounded only for WAV.
    // engine/engine.h ENG_* order, front-panel names from app/engdesc.c.
    private static final String[] ENGINES={"ANALOG","DRUMS","DIGITAL","LOFI","PHASE",
            "WHEEL","NOISE","VOICE","TRIO","PHYS","FM6","SAMPLE","GRAIN","SLICE"};

    interface Link {
        void prepare() throws IOException;
        byte[] control(int command) throws IOException;
        /** Buffer is valid until the next read. null = timeout; zero bytes = ZLP. */
        ByteBuffer read(int timeoutMs) throws IOException;
    }

    static final class Status {
        final int state,bpm;
        final boolean side;
        final long frames;
        final String[] labels=new String[TRACKS];
        Status(byte[] b) throws IOException {this(b,false);}
        Status(byte[] b,boolean wet) throws IOException {this(b,wet,false);}
        Status(byte[] b,boolean wet,boolean exact) throws IOException {
            side=exact && b!=null && b.length==STATUS_BYTES && b[3]=='4';
            if(b==null || b.length!=STATUS_BYTES || b[0]!='S' || b[1]!='3' || b[2]!='M' ||
                    b[3]!=(side?'4':exact?'3':wet?'2':'1')){
                if(exact)throw noLossless();
                if(wet)throw noReturns();
                throw invalid();
            }
            ByteBuffer data=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            state=b[4]&255;
            bpm=data.getShort(10)&65535;
            frames=data.getInt(12)&0xffffffffL;
            if(state>DRAINING || data.getInt(16)!=RATE_MILLIHZ ||
                    (state==ACTIVE && bpm==0))throw invalid();
            if(exact && (state==ACTIVE || state==DRAINING) && frames%LOSSLESS_FRAMES!=0)
                throw brokenLossless();
            for(int i=0;i<TRACKS;i++){
                int id=b[5+i]&255;
                labels[i]=id<ENGINES.length?ENGINES[id]:"ENGINE-"+id;
            }
        }
    }

    interface Transfer {int read(int request,int command,byte[] status);}

    /** Probe the new request only with STATUS. Older firmware stalls it.
     * Pin the request before START, including all cleanup and drain traffic. */
    static final class Controls {
        private final Transfer transfer;
        private int request;
        Controls(Transfer transfer,boolean wet,boolean exact){
            this.transfer=transfer;
            request=exact?0:wet?WET_REQUEST:REQUEST;
        }
        byte[] control(int command)throws IOException{
            byte[] status=new byte[STATUS_BYTES];
            int selected=request;
            if(selected==0){
                if(command!=STATUS)throw invalid();
                selected=SIDE_REQUEST;
            }
            int n=transfer.read(selected,command,status);
            if(request==0 && n<0){
                selected=LOSSLESS_REQUEST;
                n=transfer.read(selected,STATUS,status);
            }
            if(n!=STATUS_BYTES){
                if(request==0)throw noLossless();
                if(request==WET_REQUEST && command==STATUS)throw noReturns();
                throw new IOException("Прервалась связь с FM-1 по USB.");
            }
            if(request==0){
                if(new Status(status,true,true).side!=(selected==SIDE_REQUEST))throw invalid();
                request=selected;
            }
            return status;
        }
    }

    static IOException noLossless(){
        return new IOException("Нет ответа S3M4 или S3M3. Нужна прошивка FM-1 с поддержкой семи дорожек PCM16.");
    }
    private static IOException brokenLossless(){
        return new IOException("Запись PCM16 прервана. Данные неполны или повреждены.");
    }
    static IOException noReturns(){
        return new IOException("Нет ответа S3M2. Проверьте USB или отключите возвраты Delay и Reverb.");
    }
    private static IOException invalid(){
        return new IOException("Неожиданные данные дорожек. Проверьте версию прошивки FM-1.");
    }
    private static IOException busy(){
        return new IOException("FM-1 занят. Остановите запись USB-стерео или другой сеанс пяти дорожек.");
    }

    private final LongSupplier clock;
    private final boolean wet;
    private final int channels,packetBytes,packetFrames;
    private final int[] ima=new int[4];
    private final short[] samples;
    private final ByteBuffer partial;
    private final Lossless exact;
    private volatile Status active;
    private long next;
    private int buffered;

    StemProtocol(LongSupplier clock){this(clock,false);}
    StemProtocol(LongSupplier clock,boolean wet){this(clock,wet,false);}
    StemProtocol(LongSupplier clock,boolean wet,boolean lossless){
        if(lossless && !wet)throw new IllegalArgumentException("Lossless capture requires both returns.");
        this.clock=clock;this.wet=wet;
        exact=lossless?new Lossless():null;
        channels=wet?WET_CHANNELS:CHANNELS;
        packetBytes=wet?WET_PACKET:PACKET;
        packetFrames=lossless?LOSSLESS_FRAMES:wet?WET_FRAMES:3;
        samples=new short[(lossless?8:BLOCK/packetBytes+1)*packetFrames*channels];
        partial=lossless?null:ByteBuffer.allocate(packetBytes).order(ByteOrder.LITTLE_ENDIAN);
    }
    int bpm(){return active==null?0:active.bpm;}
    String[] instruments(){return active==null?new String[0]:active.labels.clone();}

    private void flush(CaptureSource.Sink out) throws IOException {
        if(buffered>0){out.pcm(samples,0,buffered);buffered=0;}
    }

    private void packet(ByteBuffer b,long limit,CaptureSource.Sink out) throws IOException {
        long first=b.getInt()&0xffffffffL;
        // Do not insert unbounded silence on a reset, a reversed counter,
        // or a corrupted stream. Keep the last complete valid packet.
        if(first%packetFrames!=0 || first<next || first-next>RATE || first+packetFrames>limit){
            flush(out);
            throw new IOException("Сбилась нумерация кадров FM-1. Запись остановлена.");
        }
        if(wet){
            if(b.getInt(b.position()+WET_PACKET-8)!=0){flush(out);throw invalid();}
            for(int c=0;c<4;c++){
                int predictor=b.getShort()&65535,index=b.get()&255;
                if(index>88){flush(out);throw invalid();}
                ima[c]=predictor|(index<<16);
            }
        }
        if(first>next){flush(out);out.gap(first-next);}
        for(int f=0;f<packetFrames;f++){
            for(int c=0;c<CHANNELS;c++)samples[buffered++]=b.getShort();
            if(wet){
                // The four IMA states describe the sample BEFORE the packet.
                // Do not output those predictors as extra frames.
                int bits=b.getShort()&65535;
                for(int c=0;c<4;c++){
                    int state=ima[c];
                    state=BleIma.next((short)state,state>>>16,bits&15);
                    samples[buffered++]=(short)state;
                    ima[c]=state;bits>>>=4;
                }
            }
        }
        if(wet)b.getInt(); // reserved, checked above
        next=first+packetFrames;
    }

    /** S3M3 and S3M4 have one independently verifiable group per 64 frames. Keep
     * at most one partial group, regardless of Android read boundaries. */
    private static final class Lossless {
        private static final int HEADER=32;
        private static final byte[] ZERO_CRC=new byte[4];
        private final byte[] group=new byte[LOSSLESS_MAX];
        private final ByteBuffer le=ByteBuffer.wrap(group).order(ByteOrder.LITTLE_ENDIAN);
        private final CRC32 crc=new CRC32();
        private boolean side;
        private int used,needed=HEADER;

        private void header(long next,long limit) throws IOException {
            if(le.getInt(4)!=(side?0x344d3353:0x334d3353) ||
                    !side && (group[9]!=0 || le.getInt(24)!=0))throw brokenLossless();
            if((le.getInt(0)&0xffffffffL)!=next || next+LOSSLESS_FRAMES>limit)
                throw new IOException("Нарушен порядок кадров PCM16. Запись остановлена без вставки тишины.");
            int bytes=HEADER;
            for(int c=0;c<WET_CHANNELS;c++){
                int width=group[10+c]&255;
                if(width>16)throw brokenLossless();
                bytes+=width==16?128:2+(width*63+7)/8;
            }
            int packets=(bytes+PACKET-1)/PACKET;
            if((group[8]&255)!=packets || packets>29)throw brokenLossless();
            needed=packets*PACKET;
        }

        private void decode(short[] dst,int offset) throws IOException {
            crc.reset();
            crc.update(group,0,28);
            crc.update(ZERO_CRC,0,4);
            crc.update(group,HEADER,needed-HEADER);
            if((int)crc.getValue()!=le.getInt(28))
                throw new IOException("Ошибка контрольной суммы PCM16. Запись остановлена.");
            int p=HEADER;
            for(int c=0;c<WET_CHANNELS;c++){
                int width=group[10+c]&255,at=offset+c;
                if(width==16){
                    for(int f=0;f<LOSSLESS_FRAMES;f++,p+=2,at+=WET_CHANNELS)
                        dst[at]=le.getShort(p);
                    continue;
                }
                short value=le.getShort(p);p+=2;
                dst[at]=value;
                int packed=0,bits=0,mask=(1<<width)-1;
                for(int f=1;f<LOSSLESS_FRAMES;f++){
                    while(bits<width){
                        packed|=(group[p++]&255)<<bits;
                        bits+=8;
                    }
                    int z=packed&mask;
                    packed>>>=width;bits-=width;
                    // Restore modular signed-16 deltas, including +32767 -> -32768.
                    value=(short)(value+((z>>>1)^-(z&1)));
                    dst[at+=WET_CHANNELS]=value;
                }
                if(packed!=0)throw brokenLossless();
            }
            while(p<needed)if(group[p++]!=0)throw brokenLossless();
            if(side){
                // Invert each dry pair's Q7 predictor in Z/65536Z. The
                // shift is arithmetic, including for negative odd products.
                for(int t=0;t<TRACKS;t++){
                    int gain=group[t==0?9:23+t]&255;
                    if(gain==0)continue;
                    int r=offset+2*t+1;
                    for(int f=0;f<LOSSLESS_FRAMES;f++,r+=WET_CHANNELS)
                        dst[r]=(short)(dst[r]+((dst[r-1]*gain)>>7));
                }
            }
        }

        boolean accept(ByteBuffer src,long next,long limit,short[] dst,int offset) throws IOException {
            int n=Math.min(src.remaining(),needed-used);
            src.get(group,used,n);used+=n;
            if(used<needed)return false;
            if(needed==HEADER){
                header(next,limit);
                return false;
            }
            decode(dst,offset);
            needed=HEADER;used=0;
            return true;
        }
    }

    private void receive(ByteBuffer data,long limit,CaptureSource.Sink out) throws IOException {
        if(data.remaining()>BLOCK || (!wet && data.remaining()%PACKET!=0))throw invalid();
        if(exact!=null){
            while(data.hasRemaining()){
                try{
                    if(!exact.accept(data,next,limit,samples,buffered))continue;
                }catch(IOException e){
                    // Even if one URB contains a corrupt group, retain its
                    // previously validated prefix. Never synthesize a gap.
                    flush(out);
                    throw e;
                }
                next+=LOSSLESS_FRAMES;
                buffered+=LOSSLESS_FRAMES*WET_CHANNELS;
                if(buffered==samples.length)flush(out);
            }
            flush(out);
            return;
        }
        data.order(ByteOrder.LITTLE_ENDIAN);
        while(data.hasRemaining()){
            // S3M2 aggregates twelve 64-byte transactions. A completion may
            // end anywhere in a block. Never infer a frame from a short read.
            if(partial.position()==0 && data.remaining()>=packetBytes){
                packet(data,limit,out);
            }else{
                int n=Math.min(partial.remaining(),data.remaining());
                data.get(partial.array(),partial.position(),n);
                partial.position(partial.position()+n);
                if(!partial.hasRemaining()){
                    partial.flip();
                    packet(partial,limit,out);
                    partial.clear();
                }
            }
        }
        flush(out);
    }

    private Status request(Link usb,int command) throws IOException {
        Status status=new Status(usb.control(command),wet,exact!=null);
        if(exact!=null && status.side!=exact.side)throw brokenLossless();
        return status;
    }

    void capture(Link usb, CaptureSource.Sink out, BooleanSupplier stop)
            throws IOException,InterruptedException {
        if(stop.getAsBoolean())return;
        Status probe=new Status(usb.control(STATUS),wet,exact!=null);
        if(exact!=null)exact.side=probe.side;
        int initial=probe.state;
        // BUSY records a previously refused request, not an active capture.
        if(initial!=IDLE && initial!=BUSY)throw busy();
        usb.prepare();
        if(stop.getAsBoolean())return;
        boolean owned=true;
        try{
            Status start=request(usb,START);
            long deadline=clock.getAsLong()+1000;
            while(start.state==PENDING){
                if(stop.getAsBoolean())return;
                if(clock.getAsLong()>=deadline)throw new IOException("FM-1 не начал передачу дорожек.");
                Thread.sleep(10);
                start=request(usb,STATUS);
            }
            if(start.state!=ACTIVE){
                owned=start.state==BUSY;
                if(start.state==BUSY || start.state==DRAINING)throw busy();
                throw invalid();
            }
            active=start;
            out.format(RATE,channels,(exact!=null?(exact.side?"S3M4":"S3M3")+" · USB FM-1 · 7 × стерео PCM16":
                    wet?"USB FM-1 · 5 × PCM16 + 2 × IMA ADPCM":"USB FM-1 · 5 × стерео PCM16")+
                    " · 44 118 Гц · "+
                    (start.bpm/10)+","+(start.bpm%10)+" BPM");
            long last=clock.getAsLong();
            while(!stop.getAsBoolean()){
                ByteBuffer b=usb.read(40);
                if(b!=null && b.hasRemaining()){
                    receive(b,Long.MAX_VALUE,out);
                    last=clock.getAsLong();
                }else if(b!=null || clock.getAsLong()-last>=600){
                    throw new IOException("Поток дорожек прервался. Проверьте USB.");
                }
            }

            Status end=request(usb,STOP);
            if(end.state!=DRAINING && end.state!=IDLE)throw invalid();
            owned=end.state==DRAINING;
            // Audio can already be in several Android URBs when STOP returns.
            // The last partial URB is terminated by a zero-length USB packet.
            if(end.frames<next || end.frames-next>RATE*2L || end.frames%packetFrames!=0)
                throw invalid();
            deadline=clock.getAsLong()+450;
            while(next<end.frames && clock.getAsLong()<deadline){
                ByteBuffer tail=usb.read(40);
                if(tail==null)continue;
                if(!tail.hasRemaining())break;
                receive(tail,end.frames,out);
            }
            if(exact!=null){
                if(next!=end.frames || exact.used!=0 || end.state!=DRAINING)throw brokenLossless();
            }else if(next<end.frames)out.gap(end.frames-next);
            else if(partial.position()!=0)throw invalid();
        }finally{
            // Abort a pending START, a failed disk write, or an unfinished drain.
            // No STOP is sent for a busy device belonging to another session.
            if(owned){
                try{
                    if(request(usb,STOP).state==DRAINING)usb.control(STOP);
                }catch(IOException ignored){/* disconnected or already idle */}
            }
        }
    }
}
