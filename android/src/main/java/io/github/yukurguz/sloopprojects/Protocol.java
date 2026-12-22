// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32;

/** One outstanding request. Never retry a write with unknown outcome. */
final class Protocol {
    interface Wire {
        void write(byte[] q) throws Exception;
        byte[] read() throws Exception;
    }
    /** Optional notify characteristic, independent of the command FIFO. */
    interface Audio {
        boolean audioPresent();
        void subscribe(Consumer<byte[]> packets) throws Exception;
        void unsubscribe() throws Exception;
    }
    static final class NoAudio extends IOException {
        private static final long serialVersionUID=1L;
        NoAudio(String detail){super(detail);}
    }
    interface Progress { void show(int percent); }
    interface BetweenPackets {void poll() throws Exception;}
    static final int MAX=52992, SET_MAX=8704;
    static final int INVALID=2, WRONG_STATE=3, EMPTY=4, BAD_CRC=6, BAD_FILE=7, BUSY=9, DIRTY=10, NEED_STOP=11;
    static final int READY=1, READING=2, RECEIVING=3, APPROVE=4, WRITING=5,
            DONE=6, FAILED=7, BROWSING=9, ARMED=10;
    private static final String[] ERRORS={"","Неверный код или сессия истекла. Подключись заново.","Неизвестная команда.",
        "Повтори подключение.","На FM-1 нет сохранённого проекта.","Ошибка размера или порядка фрагментов.",
        "Контрольная сумма не совпала.","FM-1 отклонил формат проекта.","Ошибка флеш-памяти FM-1.",
        "Открой LIVE через HOME + белую 7 на FM-1. Дождись завершения других операций и повтори выбор.",
        "На FM-1 есть изменения. Сохрани проект на синтезаторе и повтори выбор.",
        "Для подготовки памяти останови воспроизведение на FM-1 и повтори выбор."};
    static final class Fault extends IOException {
        private static final long serialVersionUID=1L;
        final int code;
        Fault(int code) {super(code>0 && code<ERRORS.length?ERRORS[code]:"Ошибка FM-1."); this.code=code;}
    }
    static final class Cancelled extends IOException {
        private static final long serialVersionUID=1L;
    }
    static final class SetRejected extends IOException {
        private static final long serialVersionUID=1L;
        SetRejected(String reason){super(reason);}
    }
    static final class State {
        final int phase,error;
        State(byte[] status) throws IOException {
            check(status.length==3 && status[0]==1,"Версия LIVE не поддерживается.");
            phase=status[1]&255;
            error=status[2]&255;
            check(phase>=READY && phase<=ARMED && phase!=8,"Неизвестное состояние LIVE.");
            check((phase==FAILED)==(error!=0),"Некорректный статус LIVE.");
        }
    }
    private static final BooleanSupplier NEVER=()->false;
    private final Wire wire;
    private int serial;
    private boolean live,lesson,audioSupported,recording;
    private boolean extras,meterSupported;
    private int setLimit;
    private boolean setActive;
    private BetweenPackets betweenPackets;
    boolean live(){return live;}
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
    private byte[] once(int op,byte... body) throws Exception {
        check(!recording || op==16,"Сначала завершите запись по Bluetooth.");
        check(!lesson || op==13 || op==12 || op==7 || op==15,"Сначала завершите занятие.");
        byte[] request=new byte[2+body.length];
        request[0]=(byte)++serial; request[1]=(byte)op;
        System.arraycopy(body,0,request,2,body.length);
        check(request.length<=20,"Пакет слишком большой.");
        wire.write(request);
        for(int retry=0;retry<120;retry++){
            byte[] r=wire.read();
            if(r.length==0){Thread.sleep(op==13 || op==15?5:25);continue;}
            check(r.length>=3 && r.length<=20 && r[0]==request[0] && r[1]==op,"Ответ не совпал. Подключись заново.");
            int error=r[2]&255;
            if(error!=0)throw new Fault(error);
            return Arrays.copyOfRange(r,3,r.length);
        }
        throw new IOException("FM-1 не ответил. Проверь его экран.");
    }
    private byte[] call(int op,byte... body) throws Exception {return request(NEVER,op,body);}
    private byte[] request(BooleanSupplier stop,int op,byte... body) throws Exception {
        long start=System.nanoTime();
        for(;;){
            if(stop.getAsBoolean())throw new Cancelled();
            byte[] reply;
            try{reply=once(op,body);}
            catch(Fault e){
                // Only an explicit LIVE BUSY guarantees that no bytes were accepted.
                long deadline=op==2?2_000_000_000L:15_000_000_000L;
                if(!live || e.code!=BUSY || System.nanoTime()-start>=deadline)throw e;
                Thread.sleep(50);
                continue;
            }
            // Outside the retry block. A meter failure must never replay
            // an already acknowledged project chunk.
            if(betweenPackets!=null && (op==3 || op==5 || op==11 || op==12))betweenPackets.poll();
            return reply;
        }
    }
    void auth(String pin) throws Exception {
        check(!recording,"Сначала завершите запись по Bluetooth.");
        check(!lesson,"Сначала завершите занятие.");
        check(pin.matches("[1-9][0-9]{5}"),"Введи 6 цифр с FM-1.");
        byte[] p=new byte[4]; put(p,0,Integer.parseInt(pin),4);
        live=extras=meterSupported=audioSupported=false;
        setActive=false;setLimit=0;
        betweenPackets=null;
        check(Arrays.equals(call(1,p),new byte[]{1}),"Версия протокола не поддерживается.");
        try{
            State s=new State(once(12));
            check(s.phase==READY,"FM-1 не готов к новой сессии.");
            live=true;
        }catch(Fault e){if(e.code!=INVALID)throw e;} // test.1 and test.2
    }
    State status() throws Exception {return new State(call(12));}
    boolean setActive(){return setActive;}
    void flashVerified(){setActive=false;}
    int probeSet()throws Exception{
        if(lesson || recording)return setLimit;
        byte[] caps=null;
        if(live && extras){
            try{caps=once(18);}
            catch(Fault e){if(e.code!=INVALID)throw e;}
        }
        if(caps==null || caps.length!=4 || caps[0]!=1 || u16(caps,1)!=SET_MAX || (caps[3]&255)>1){
            setActive=false;setLimit=0;
        }else{
            setActive=caps[3]==1;setLimit=SET_MAX;
        }
        return setLimit;
    }
    void requireSet(int size)throws Exception{
        // Fail before INFO or the one-tap opt-in. A refusal must never
        // silently turn a volatile load into a persistent replacement.
        if(size>SET_MAX)throw new SetRejected("Проект занимает "+size+" байт. Для режима «Сет» доступно "+SET_MAX+" байт.");
        if(probeSet()==0)throw new SetRejected("Эта прошивка FM-1 не поддерживает режим «Сет».");
    }
    boolean probeAudio()throws Exception{
        audioSupported=false;
        if(!live || !(wire instanceof Audio) || !((Audio)wire).audioPresent())return false;
        try{audioSupported=Arrays.equals(once(16),new byte[]{1,116,(byte)209,0});}
        catch(Fault e){if(e.code!=INVALID)throw e;}
        return audioSupported;
    }
    void subscribe(Consumer<byte[]> packets)throws Exception{
        if(!audioSupported)throw new NoAudio("FM-1 не поддерживает запись по Bluetooth.");
        check(!recording && !lesson,"Сеанс LIVE занят.");
        ((Audio)wire).subscribe(packets);
    }
    void unsubscribe()throws Exception{((Audio)wire).unsubscribe();}
    void captureStart()throws Exception{
        check(audioSupported && !recording,"Запись по Bluetooth недоступна.");
        check(Arrays.equals(once(16,(byte)1),new byte[]{1}),"FM-1 не подтвердил начало записи.");
        recording=true;
    }
    long captureCount(boolean finish)throws Exception{
        check(recording,"Запись по Bluetooth ещё не началась.");
        byte[] reply;
        long until=System.nanoTime()+2_000_000_000L;
        for(;;){
            try{reply=once(16,(byte)(finish?0:2));break;}
            catch(Fault e){
                // STOP freezes the encoder. The firmware may still be
                // delivering a bounded tail, hence the explicit BUSY.
                if(!finish || e.code!=BUSY || System.nanoTime()>=until)throw e;
                Thread.sleep(35);
            }
        }
        check(reply.length==4,"FM-1 не подтвердил длительность записи.");
        if(finish)recording=false;
        return u32(reply,0)&0xffffffffL;
    }
    static boolean courseSelector(byte[] args){
        return args!=null && args.length==1 && (args[0]==-1 || (args[0]&127)<5);
    }
    private byte[] coursePage(int selector)throws Exception{
        byte[] page=once(17,(byte)selector);
        // The grid header also carries a drum flag and pattern number.
        int mask=selector>=128 && selector!=255?0x87:0xff;
        if(page.length!=17 || (page[0]&mask)!=selector)throw new Fault(INVALID);
        return page;
    }
    byte[] course(byte[] args)throws Exception{
        check(live && courseSelector(args),"Неверный запрос состояния курса.");
        int selector=args[0]&255;
        if(selector<128 || selector==255)return coursePage(selector);
        // Both pages are read in one worker task. SloopCheck compares the
        // pattern numbers before evaluating the grid against track metadata.
        byte[] track=coursePage(selector&127);
        byte[] grid=coursePage(selector);
        byte[] result=Arrays.copyOf(track,34);
        System.arraycopy(grid,0,result,17,17);
        return result;
    }
    boolean probeExtras()throws Exception{
        if(!live)return false;
        try{extras=Arrays.equals(once(14,(byte)0),new byte[]{1});}
        catch(Fault e){if(e.code!=INVALID)throw e;extras=false;}
        meterSupported=extras;
        return extras;
    }
    void betweenPackets(BetweenPackets hook){betweenPackets=hook;}
    byte[] mix()throws Exception{
        if(!meterSupported)return null;
        try{
            byte[] reply=once(15);
            check(reply.length==17,"Неверная длина данных микшера.");
            return reply;
        }catch(Fault e){
            if(e.code==INVALID)meterSupported=false;
            else if(e.code!=BUSY && e.code!=WRONG_STATE)throw e;
            return null;
        }
    }
    // TRAIN never uses the file backpressure/retry path. BUSY means the
    // player must change context before a fresh, explicit start.
    byte[] train(byte... body) throws Exception {
        check(live && body.length>0,"Для занятия нужна прошивка LIVE с поддержкой уроков.");
        byte[] result=once(13,body);
        if(body[0]==1)lesson=true;
        else if(body[0]==3)lesson=false;
        return result;
    }
    void cancel() throws Exception {check(call(8).length==0,"Нет подтверждения отмены.");}
    // Pin a filtered list for the duration of the gesture. Only names and
    // ordinal numbers cross the wire until PLAY, never an Android path.
    int browse(String[] labels,BooleanSupplier stop,IntConsumer selected) throws Exception {
        return browse(labels,0,stop,selected);
    }
    int browse(String[] labels,int cursor,BooleanSupplier stop,IntConsumer selected) throws Exception {
        int n=labels.length;
        check(n>0 && n<=65535 && cursor>=0 && cursor<n,"Выбери от 1 до 65535 проектов.");
        for(String name:labels){
            check(!name.isEmpty() && name.length()<=16,"Проверь названия проектов.");
            for(int i=0;i<name.length();i++)check(name.charAt(i)>=32 && name.charAt(i)<=126,"Проверь названия проектов.");
        }
        byte[] open=new byte[live?4:2];
        put(open,0,n,2);if(live)put(open,2,cursor,2);
        try{call(9,open);}
        catch(Fault e){if(e.code==2)return -2;throw e;}
        int[] cache={-1,-1,-1,-1,-1};
        int[] previous=cache.clone();
        int last=-1,result=-1;
        while(!stop.getAsBoolean()){
            byte[] state=call(11);
            check(state.length==4 && u16(state,0)<n && (state[2]&255)<=2,"Ошибка списка FM-1.");
            int i=u16(state,0);
            if(state[2]==2)break;
            if(state[2]==1){
                // PLAY freezes the panel cache immediately. A concurrent title
                // can be acknowledged but ignored after that physical edge.
                check(state[3]==1 && (cache[i%5]==i || previous[i%5]==i),"Название проекта не подтверждено.");
                if(i!=last)selected.accept(i); // PLAY can select a prefetched neighbour.
                result=i;break;
            }
            if(i!=last){selected.accept(i);last=i;}
            System.arraycopy(cache,0,previous,0,cache.length);
            if(state[3]==0)cache[i%5]=-1;
            // Fill the cursor first, then the four neighbouring slots.
            for(int at:new int[]{i,i+1,i-1,i+2,i-2}){
                if(at<0 || at>=n || cache[at%5]==at || stop.getAsBoolean())continue;
                byte[] title=labels[at].getBytes(StandardCharsets.US_ASCII);
                byte[] body=new byte[2+title.length];put(body,0,at,2);
                System.arraycopy(title,0,body,2,title.length);
                call(10,body);cache[at%5]=at;
            }
            Thread.sleep(140);
        }
        cancel();
        return stop.getAsBoolean()?-1:result;
    }
    String savedCode() throws Exception {
        try{
            byte[] h=once(2);
            check(h.length==6 && u16(h,0)>=16 && u16(h,0)<=MAX,"Неверный размер проекта.");
            cancel();
            return String.format(Locale.ROOT,"%08X",u32(h,2));
        }catch(Fault e){
            if(e.code==EMPTY){cancel();return "";}
            if(e.code==BUSY || e.code==DIRTY || e.code==NEED_STOP)return "";
            throw e;
        }
    }
    byte[] get(Progress progress) throws Exception {
        byte[] bytes=readProject(progress,NEVER,false);
        if(live)cancel(); // release the saved bank, no follow-up BEGIN
        if(bytes==null)throw new Fault(EMPTY);
        return bytes;
    }
    // Only an explicit EMPTY at INFO permits a replacement with no backup.
    // An error after the header must never masquerade as an empty instrument.
    byte[] readForReplacement(Progress progress,BooleanSupplier stop,boolean quick) throws Exception {
        if(stop.getAsBoolean())throw new Cancelled();
        if(quick){
            check(live && extras,"Быстрая смена не поддерживается.");
            check(once(14,(byte)1).length==0,"Нет подтверждения быстрой смены.");
            if(stop.getAsBoolean()){
                clearQuick();
                throw new Cancelled();
            }
        }else if(extras)clearQuick(); // Never inherit a pending one-tap for a panel-approved transfer.
        return readProject(progress,stop,quick);
    }
    private void clearQuick()throws Exception{
        check(once(14,(byte)2).length==0,"Отмена быстрой смены не подтверждена.");
    }
    private byte[] readProject(Progress progress,BooleanSupplier stop,boolean quick) throws Exception {
        byte[] h;
        // INFO and BEGIN consume a one-shot quick flag even when refused.
        // Retrying them could silently fall back to manual confirmation.
        try{h=quick?once(2):request(stop,2);}
        catch(Fault e){if(e.code==EMPTY && !quick)return null;throw e;}
        check(h.length==6 && u16(h,0)>=16 && u16(h,0)<=MAX,"Неверный размер проекта.");
        byte[] out=new byte[u16(h,0)];
        for(int i=0;i<out.length;){
            byte[] part=request(stop,3,(byte)i,(byte)(i>>8));
            check(part.length==Math.min(17,out.length-i),"Обрыв данных.");
            System.arraycopy(part,0,out,i,part.length);
            i+=part.length; progress.show(i*100/out.length);
        }
        check(crc(out)==u32(h,2),"Ошибка проверки проекта.");
        validate(out); return out;
    }
    String stage(byte[] file,Progress progress) throws Exception {
        return stage(file,progress,NEVER,false);
    }
    String stage(byte[] file,Progress progress,BooleanSupplier stop,boolean quick) throws Exception {
        return stage(file,progress,stop,quick,false,null);
    }
    String stage(byte[] file,Progress progress,BooleanSupplier stop,boolean quick,boolean set,Runnable checking)throws Exception {
        validate(file);
        if(set && file.length>setLimit)throw new SetRejected("Невозможно загрузить проект в режиме «Сет».");
        byte[] p=new byte[set?7:6]; put(p,0,file.length,2); put(p,2,crc(file),4);
        if(set)p[6]=1;
        if(quick){
            if(stop.getAsBoolean())throw new Cancelled();
            once(4,p);
        }else request(stop,4,p);
        for(int i=0;i<file.length;){
            int n=Math.min(16,file.length-i);
            byte[] chunk=new byte[n+2]; put(chunk,0,i,2); System.arraycopy(file,i,chunk,2,n);
            byte[] ack=request(stop,5,chunk);
            check(ack.length==2 && u16(ack,0)==i+n,"Фрагмент не подтверждён.");
            i+=n; progress.show(i*100/file.length);
        }
        if(set){
            checking.run();
            for(int offset=0;offset<file.length;){
                byte[] block=request(stop,18,(byte)offset,(byte)(offset>>8));
                if(block.length!=Math.min(17,file.length-offset))
                    throw new SetRejected("Временный проект получен не полностью. Загрузка отменена.");
                for(int i=0;i<block.length;i++)
                    if(block[i]!=file[offset+i])
                        throw new SetRejected("Данные в памяти FM-1 отличаются. Загрузка отменена.");
                offset+=block.length;
                progress.show(offset*100/file.length);
            }
        }
        request(stop,6); return code(file);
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
