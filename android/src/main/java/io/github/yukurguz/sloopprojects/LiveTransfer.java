// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.Arrays;

/**
 * A single replacement on an already authenticated connection. The radio
 * worker is the only caller of Protocol. UI cancellation only sets a flag.
 * Panel approval is the default. Only an explicit one-tap request made
 * before the backup can arm a verified transfer without physical SAVE.
 */
final class LiveTransfer {
    enum Phase { BACKUP, UPLOAD, CHECK_SET, APPROVE, ARMED, WRITING, VERIFY }
    interface Ui extends Protocol.Progress {
        void phase(Phase phase);
        void backup(byte[] bytes) throws IOException;
    }
    private final Protocol link;
    static final class Unverified extends IOException {
        Unverified(Exception e){
            super("FM-1 сообщил о переходе. Открой LIVE, затем сохрани копию на телефон для проверки.",e);
        }
        Unverified(String message){super(message);}
    }
    private volatile boolean cancel;
    LiveTransfer(Protocol link){this.link=link;}
    void cancel(){cancel=true;}

    boolean replace(byte[] file,Ui ui) throws Exception {
        return replace(file,ui,false);
    }
    boolean replace(byte[] file,Ui ui,boolean quick) throws Exception {
        return replace(file,ui,quick,false);
    }
    boolean replace(byte[] file,Ui ui,boolean quick,boolean set) throws Exception {
        Protocol.validate(file);
        if(set)link.requireSet(file.length);
        ui.phase(Phase.BACKUP);
        try{
            // Keep the old bank pinned until BEGIN. A failed local save
            // must not let a replacement proceed.
            byte[] current=link.readForReplacement(ui,()->cancel,quick);
            if(set && current==null)
                throw new Protocol.SetRejected("Для режима «Сет» нужна автокопия текущего проекта FM-1.");
            if(current!=null){
                if(cancel)throw new Protocol.Cancelled();
                try{ui.backup(current);}
                catch(IOException local){
                    if(link.live())link.cancel();
                    throw local;
                }
            }
            ui.phase(Phase.UPLOAD);
            link.stage(file,ui,()->cancel,quick,set,()->ui.phase(Phase.CHECK_SET));
        }catch(Protocol.SetRejected rejected){
            // A fully framed but incorrect RAM echo cannot authorize FINISH.
            link.cancel();
            throw rejected;
        }catch(Protocol.Cancelled stopped){
            // No FINISH sent, so approval was impossible.
            int phase=link.live()?link.status().phase:Protocol.RECEIVING;
            if(phase==Protocol.READING || phase==Protocol.RECEIVING)link.cancel();
            return false;
        }catch(Protocol.Fault e){
            if(link.live()){
                Protocol.State s=link.status();
                if(s.phase==Protocol.FAILED && e.code==Protocol.WRONG_STATE)throw new Protocol.Fault(s.error);
                if(s.phase==Protocol.READY && e.code==Protocol.WRONG_STATE)return false; // REC
                if(s.phase==Protocol.READING || s.phase==Protocol.RECEIVING)link.cancel();
                if(set && (e.code==Protocol.INVALID || e.code==5))
                    throw new Protocol.SetRejected("FM-1 отказал в загрузке временного проекта.");
            }
            throw e;
        }
        if(!quick)ui.phase(Phase.APPROVE);
        if(link.live()){
            if(!awaitPanel(ui,quick))return false;
        }else link.confirm();

        // A late cancel may lose the race with a bar boundary. Never claim
        // cancellation after WRITING, even if the subsequent read fails.
        ui.phase(Phase.VERIFY);
        if(set){
            // The sound engine may canonicalize the project at activation.
            // Its byte-exact check belongs before FINISH, while still staged.
            try{
                if(link.probeSet()>0 && link.setActive()){ui.show(100);return true;}
            }catch(Protocol.Fault e){
                if(e.code!=Protocol.BUSY && e.code!=Protocol.WRONG_STATE)throw e;
            }
            throw new Unverified("FM-1 не подтвердил временный проект. Проверьте текущий проект на инструменте.");
        }
        try{
            Protocol.check(Arrays.equals(file,link.get(ui)),"Проект отличается после записи.");
            link.flashVerified();
        }catch(Protocol.Fault refused){
            // The player may have returned to the music page in the gap
            // between DONE and INFO. Preserve the PIN without claiming success.
            if(link.live() && (refused.code==Protocol.BUSY || refused.code==Protocol.DIRTY ||
                    refused.code==Protocol.WRONG_STATE))throw new Unverified(refused);
            throw new IOException("Проект записан, но проверка на FM-1 не прошла. Сохрани автокопию.",refused);
        }catch(Exception e){
            throw new IOException("FM-1 завершил запись, но проверка не удалась. Сохрани автокопию и прочитай проект заново.",e);
        }
        return true;
    }

    private boolean awaitPanel(Ui ui,boolean quick) throws Exception {
        int previous=Protocol.APPROVE;
        long since=System.nanoTime();
        while(true){
            Protocol.State s=link.status();
            if(quick && s.phase==Protocol.APPROVE)cancel=true;
            switch(s.phase){
                case Protocol.READY: return false; // Physical REC or panel timeout.
                case Protocol.FAILED: throw new Protocol.Fault(s.error);
                case Protocol.DONE: return true;
                case Protocol.APPROVE: case Protocol.ARMED: case Protocol.WRITING: break;
                default: throw new IOException("Неожиданный ответ. Проверь экран FM-1.");
            }
            if(previous!=s.phase){
                ui.phase(s.phase==Protocol.ARMED?Phase.ARMED:Phase.WRITING);
                previous=s.phase;
                since=System.nanoTime();
            }
            // The FM-1 has its own independent 30s / 60s deadlines. Leave room
            // for BLE latency and fail closed on an unresponsive device.
            Protocol.check(System.nanoTime()-since < (s.phase==Protocol.ARMED?75L:45L)*1_000_000_000L,
                    "Нет итогового статуса. Проверь экран FM-1.");
            if(cancel && s.phase!=Protocol.WRITING){
                try{link.cancel();return false;}
                catch(Protocol.Fault e){
                    if(e.code!=Protocol.WRONG_STATE)throw e;
                    // The local commit won. The next poll resolves its outcome.
                    cancel=false;
                }
            }
            Thread.sleep(200);
        }
    }
}
