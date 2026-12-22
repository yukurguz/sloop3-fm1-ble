// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** One take, driven entirely on the LIVE worker. Binder notifications only
 * enqueue immutable blocks. No file access or back pressure on the binder. */
final class BleCapture {
    private static final int WINDOW=210, MAX_LOST=42, TIMEOUT=3000, PING=4000;
    private static final String UNSTABLE="Слишком много пропусков звука по Bluetooth. Попробуйте запись через USB.";
    private static final String LOST="Связь с FM-1 прервалась во время записи по Bluetooth.";
    private final ArrayBlockingQueue<byte[]> packets=new ArrayBlockingQueue<>(192);
    private final CaptureSource.Sink sink;
    private final LongSupplier millis;
    private final short[] pcm=new short[BleIma.SAMPLES];
    private final boolean[] losses=new boolean[WINDOW];
    private int next,lost;
    private volatile boolean stopping,disconnected,accepting;
    volatile boolean ended;
    boolean resetLink;
    String error="";
    BleCapture(CaptureSource.Sink sink){this(sink,()->System.nanoTime()/1000000L);}
    BleCapture(CaptureSource.Sink sink,LongSupplier millis){this.sink=sink;this.millis=millis;}
    void stop(){stopping=true;}
    void disconnect(){disconnected=true;stopping=true;}
    private void mark(boolean missing){
        int index=next++%WINDOW;
        if(losses[index])lost--;
        losses[index]=missing;
        if(missing)lost++;
    }
    private void fillTo(long count)throws IOException{
        if(count<next || count>BleIma.MAX_BLOCKS)throw new IOException("Неверная длительность аудиозаписи FM-1.");
        if(count==next)return;
        long missing=count-next;
        // Never expand an arbitrary device counter into a large file.
        if(missing>WINDOW+1)throw new IOException(UNSTABLE);
        sink.gap(missing*BleIma.SAMPLES);
        while(next<count)mark(true);
        if(lost>MAX_LOST)throw new IOException(UNSTABLE);
    }
    private boolean accept(byte[] packet)throws IOException{
        int index=BleIma.decode(packet,pcm);
        if(index<next)return false; // invalid CRC, duplicate or stale notification
        if(index>=BleIma.MAX_BLOCKS)throw new IOException("Достигнут лимит записи в шесть часов.");
        fillTo(index);
        sink.pcm(pcm,0,pcm.length);
        mark(false);
        return true;
    }
    private void fail(Exception e){
        if(error.isEmpty())error=e.getMessage()!=null?e.getMessage():"Не удалось записать звук с FM-1.";
    }
    void run(Protocol p,Runnable completed){
        boolean subscribed=false,started=false,inFlight=false,drain=false;
        long lastCount=0;
        try{
            if(stopping)return;
            inFlight=true;
            accepting=true;
            p.subscribe(packet->{if(accepting)packets.offer(packet);});
            inFlight=false;subscribed=true;
            if(stopping)return;
            inFlight=true;
            p.captureStart();
            inFlight=false;started=true;
            long last=millis.getAsLong(),ping=last+PING;
            sink.format(BleIma.RATE,1,"FM-1 · Bluetooth · IMA ADPCM");
            drain=true;
            while(!stopping){
                long now=millis.getAsLong();
                if(now-last>=TIMEOUT)throw new IOException("Три секунды без звука по Bluetooth. Проверьте связь с FM-1.");
                if(now>=ping){
                    inFlight=true;
                    lastCount=p.captureCount(false);
                    inFlight=false;
                    if(lastCount<next || lastCount>BleIma.MAX_BLOCKS)
                        throw new IOException("Счётчик записи FM-1 сбился.");
                    ping=now+PING;
                }
                byte[] packet=packets.poll(40,TimeUnit.MILLISECONDS);
                if(packet==null)continue;
                drain=false;
                if(accept(packet))last=millis.getAsLong();
                drain=true;
            }
        }catch(Protocol.NoAudio rejected){
            fail(rejected); // known local failure before starting the encoder
        }catch(Protocol.Fault e){
            resetLink=started || e.code==1;
            if(e.code==Protocol.WRONG_STATE)
                error=started?"FM-1 остановил передачу звука. Проверьте соединение.":
                        "FM-1 не готов передавать звук. Для Bluetooth нужны MTU 119 и DLE 123. Попробуйте USB.";
            else if(e.code==Protocol.BUSY)
                error="На FM-1 нажмите HOME, закройте меню и завершите занятие или передачу.";
            else if(e.code==Protocol.INVALID)error="Эта прошивка не поддерживает запись по Bluetooth.";
            else fail(e);
        }catch(Exception e){
            // An unknown result on the command channel cannot be retried.
            // A local disk error, by contrast, still permits a clean STOP.
            resetLink=inFlight;
            fail(e);
        }finally{
            long total=-1;
            if(!resetLink && !disconnected){
                try{
                    if(started)total=p.captureCount(true);
                    if(subscribed)p.unsubscribe();
                }catch(Exception e){resetLink=true;fail(e);}
            }
            accepting=false;
            if(drain){
                try{
                    // If a command reply was lost, CCCD could still be on.
                    // Finalization must not chase a live producer indefinitely.
                    int left=packets.size();
                    while(left-->0)accept(packets.remove());
                    // STOP reports even blocks which never reached Android.
                    if(total>=0)fillTo(total);
                    else if(lastCount>next)fillTo(lastCount);
                }catch(Exception e){fail(e);}
            }
            packets.clear();
            if(disconnected)error=LOST;
            ended=true;
            try{completed.run();}
            finally{sink.ended(error);}
        }
    }
}
