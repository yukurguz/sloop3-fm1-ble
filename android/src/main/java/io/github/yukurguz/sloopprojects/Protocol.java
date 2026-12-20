// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32;

/** One outstanding request. Never retry a write with unknown outcome. */
final class Protocol {
    interface Wire {
        void write(byte[] q) throws Exception;
        byte[] read() throws Exception;
    }
    interface Progress { void show(int percent); }
    static final int MAX=52992;
    static final class Fault extends IOException {
        final int code;
        Fault(int code, String msg) {super(msg); this.code=code;}
    }
    private final Wire wire;
    private int serial;
    Protocol(Wire wire){this.wire=wire;}
    static void check(boolean ok,String msg) throws IOException {if(!ok) throw new IOException(msg);}
    static int u16(byte[] b,int i){return (b[i]&255)|((b[i+1]&255)<<8);}
    static int u32(byte[] b,int i){return u16(b,i)|(u16(b,i+2)<<16);}
    static void put(byte[] b,int i,int v,int n){for(int j=0;j<n;j++) b[i+j]=(byte)(v>>>(j*8));}
    static int crc(byte[] b){CRC32 c=new CRC32(); c.update(b); return (int)c.getValue();}
    static String code(byte[] b){return String.format(Locale.ROOT,"%08X",crc(b));}
    static void validate(byte[] b) throws IOException {
        check(b!=null && b.length>=16 && b.length<=MAX && u32(b,0)==0x4a504247 && b[4]>=1 && b[4]<=17,
                "Нужен файл проекта SLOOP 3.4.4 в формате .s3p.");
    }
    private byte[] call(int op,byte... body) throws Exception {
        byte[] request=new byte[2+body.length];
        request[0]=(byte)++serial; request[1]=(byte)op;
        System.arraycopy(body,0,request,2,body.length);
        check(request.length<=20,"Пакет слишком большой.");
        wire.write(request);
        for(int retry=0;retry<120;retry++){
            byte[] r=wire.read();
            if(r.length==0){Thread.sleep(25);continue;}
            check(r.length>=3 && r.length<=20 && r[0]==request[0] && r[1]==op,"Ответ не совпал. Подключись заново.");
            int error=r[2]&255;
            String[] errors={"","Неверный код или сессия истекла. Подключись заново.","Неизвестная команда.",
                "Повтори подключение.","На FM-1 нет сохранённого проекта.","Ошибка размера или порядка фрагментов.",
                "Контрольная сумма не совпала.","FM-1 отклонил формат проекта.","Ошибка флеш-памяти FM-1."};
            if(error!=0)throw new Fault(error,error<errors.length?errors[error]:"Ошибка FM-1.");
            return Arrays.copyOfRange(r,3,r.length);
        }
        throw new IOException("FM-1 не ответил. Проверь его экран.");
    }
    void auth(String pin) throws Exception {
        check(pin.matches("[1-9][0-9]{5}"),"Введи 6 цифр с FM-1.");
        byte[] p=new byte[4]; put(p,0,Integer.parseInt(pin),4);
        check(Arrays.equals(call(1,p),new byte[]{1}),"Версия протокола не поддерживается.");
    }
    byte[] get(Progress progress) throws Exception {
        byte[] h=call(2);
        check(h.length==6 && u16(h,0)>=16 && u16(h,0)<=MAX,"Неверный размер проекта.");
        byte[] out=new byte[u16(h,0)];
        for(int i=0;i<out.length;){
            byte[] part=call(3,(byte)i,(byte)(i>>8));
            check(part.length==Math.min(17,out.length-i),"Обрыв данных.");
            System.arraycopy(part,0,out,i,part.length);
            i+=part.length; progress.show(i*100/out.length);
        }
        check(crc(out)==u32(h,2),"Ошибка проверки проекта.");
        validate(out); return out;
    }
    String stage(byte[] file,Progress progress) throws Exception {
        validate(file);
        byte[] p=new byte[6]; put(p,0,file.length,2); put(p,2,crc(file),4);
        call(4,p);
        for(int i=0;i<file.length;){
            int n=Math.min(16,file.length-i);
            byte[] chunk=new byte[n+2]; put(chunk,0,i,2); System.arraycopy(file,i,chunk,2,n);
            byte[] ack=call(5,chunk);
            check(ack.length==2 && u16(ack,0)==i+n,"Фрагмент не подтверждён.");
            i+=n; progress.show(i*100/file.length);
        }
        call(6); return code(file);
    }
    void confirm() throws Exception {
        for(int i=0;i<110;i++){
            byte[] s=call(7);
            check(s.length==1,"Нет статуса записи.");
            if(s[0]==6)return;
            check(s[0]!=7,"FM-1 сообщил об ошибке записи.");
            check(s[0]==4 || s[0]==5,"Загрузка отменена или истекло время.");
            Thread.sleep(390);
        }
        throw new IOException("Нет подтверждения записи. Проверь экран FM-1.");
    }
}
