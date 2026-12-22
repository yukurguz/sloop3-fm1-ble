// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.zip.CRC32;

/** PC-only smoke and fault tests for the same JNI source with -Xcheck:jni. */
final class NativeRenderTest {
    static int checks;
    static void check(boolean ok){
        if(!ok)throw new AssertionError("check "+(checks+1));
        checks++;
    }
    interface Action {void run() throws IOException;}
    static void reject(Action test){
        try{test.run();throw new AssertionError("accepted invalid render");}
        catch(IOException expected){checks++;}
    }

    static class Output implements NativeRender.Sink {
        int written;
        NativeRender.Info info;
        final CRC32 crc=new CRC32();
        final ByteBuffer bytes=ByteBuffer.allocate(1024*32).order(ByteOrder.LITTLE_ENDIAN);
        OutputStream out;
        int active;
        public void begin(NativeRender.Info meta)throws IOException{
            check(meta!=null && info==null && meta.engines.length==5);
            check(meta.musicFrames>0 && meta.totalFrames>=meta.musicFrames);
            info=meta;
        }
        public void write(short[] pcm,int frames)throws IOException{
            check(info!=null && frames>0 && frames<=1024 && frames%64==0);
            check(frames==1024 || written+frames==info.totalFrames);
            bytes.clear();
            for(int k=0;k<frames*16;k++){
                if(pcm[k]!=0)active|=1<<(k&15);
                bytes.putShort(pcm[k]);
            }
            crc.update(bytes.array(),0,bytes.position());
            if(out!=null)out.write(bytes.array(),0,bytes.position());
            written+=frames;
        }
    }
    static byte[] render(byte[] p,int bars,int tail)throws Exception{
        Output o=new Output();
        try(ByteArrayOutputStream stream=new ByteArrayOutputStream()){
            o.out=stream;
            NativeRender.Info i=NativeRender.render(p,bars,tail,o);
            check(i==o.info && o.written==i.totalFrames);
            check(bars==0 || i.bars==bars && !i.song);
            check(i.totalFrames-i.musicFrames==((tail+63)/64)*64);
            check(o.active!=0);
            System.out.printf("bars=%d song=%s bpm10=%d frames=%d tail=%d active=%04x CRC32=%08x%n",
                i.bars,i.song,i.bpm10,i.totalFrames,tail,o.active,o.crc.getValue());
            return stream.toByteArray();
        }
    }
    public static void main(String[] args)throws Exception{
        byte[] p=Files.readAllBytes(Paths.get(args[0]));
        if(args.length==1){
            check(!NativeRender.available());
            reject(()->NativeRender.render(p,1,0,new Output()));
            System.out.println("PASS normal APK/JVM without native library");
            return;
        }
        check(NativeRender.available());
        byte[] bank=Files.readAllBytes(Paths.get(args[1]));
        byte[] wrong=bank.clone();wrong[bank.length-1]^=1;
        reject(()->NativeRender.loadFactory(new ByteArrayInputStream(wrong)));
        reject(()->NativeRender.loadFactory(new ByteArrayInputStream(bank,0,bank.length-1)));
        reject(()->NativeRender.loadFactory(new ByteArrayInputStream(Arrays.copyOf(bank,bank.length+1))));
        NativeRender.loadFactory(new ByteArrayInputStream(bank));
        for(int n:new int[]{0,15,16,57,p.length/2,52993,1048576}){
            byte[] bad=Arrays.copyOf(p,n);
            reject(()->NativeRender.render(bad,1,0,new Output()));
        }
        for(int j=0;j<5;j++){
            byte[] bad=p.clone();bad[j]=(byte)255;
            reject(()->NativeRender.render(bad,1,0,new Output()));
        }
        for(int bars:new int[]{-1,Integer.MIN_VALUE,1025,Integer.MAX_VALUE})
            reject(()->NativeRender.render(p,bars,0,new Output()));
        for(int tail:new int[]{-1,Integer.MIN_VALUE,1323530,Integer.MAX_VALUE})
            reject(()->NativeRender.render(p,1,tail,new Output()));
        reject(()->NativeRender.render(p,0,0,true,new Output()));
        byte[] ref=render(p,1,127);
        if(args.length>2)Files.write(Paths.get(args[2]),ref);
        check(Arrays.equals(ref,render(p,1,127)));
        IOException abort=new InterruptedIOException("cancel");
        try{
            NativeRender.render(p,1,127,new Output(){
                public void begin(NativeRender.Info i)throws IOException{
                    super.begin(i);
                    reject(()->NativeRender.render(p,1,0,new Output()));
                    throw abort;
                }
            });
            throw new AssertionError("missed begin interruption");
        }catch(IOException x){check(x==abort);}
        IOException full=new IOException("disk full");
        try{
            NativeRender.render(p,1,127,new Output(){
                public void write(short[] pcm,int frames)throws IOException{
                    super.write(pcm,frames);
                    if(written>=2048)throw full;
                }
            });
            throw new AssertionError("missed write failure");
        }catch(IOException x){check(x==full);}
        try{
            NativeRender.render(p,1,127,new Output(){
                public void write(short[] pcm,int frames)throws IOException{
                    super.write(pcm,frames);
                    if(written==info.totalFrames)throw full;
                }
            });
            throw new AssertionError("missed flush error");
        }catch(IOException x){check(x==full);}
        Thread.currentThread().interrupt();
        try{reject(()->NativeRender.render(p,1,0,new Output()));}
        finally{Thread.interrupted();}
        NativeRender.loadFactory(new ByteArrayInputStream(bank));
        check(Arrays.equals(ref,render(p,1,127)));
        System.out.println("PASS "+ref.length+" bytes exact across three renders");
        System.out.println("PASS "+checks+" checks including input limits, reentry, cancellation, output failure and reset");
    }
}

