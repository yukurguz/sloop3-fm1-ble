// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/**
 * One foreground session, started only by an explicit tap. Rebinding the
 * activity does not scan or reconnect. BLE commands and heartbeat share one
 * worker; UI and notification actions cannot inject a second wire request.
 */
public final class LiveService extends Service {
    static final String CONNECT="io.github.yukurguz.sloopprojects.CONNECT";
    private static final String STOP="io.github.yukurguz.sloopprojects.STOP";
    private static final String CHANNEL="fm1.bluetooth";
    private static final int ID=17;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile int epoch;
    private volatile boolean stop;
    private Radio radio;
    private Protocol link;
    private ScheduledFuture<?> heartbeat;
    private ScheduledFuture<?> mixTimer;
    private volatile Meter meter;
    private int meterEpoch;
    private PowerManager.WakeLock awake;
    private LiveTransfer active;
    private BleCapture recording;
    private BiConsumer<byte[],String> courseCallback;
    private File dir;
    private long token;
    private String notificationLabel;

    // Read by the local binder only on the main thread.
    interface Listener {void changed(boolean refresh);}
    final class Local extends Binder {LiveService service(){return LiveService.this;}}
    private final Local binder=new Local();
    private volatile Listener listener;
    volatile boolean busy; // the heartbeat skips optional queries during a job
    boolean ready,live,browsing,transferring,cancelAllowed,cancelling,warning;
    boolean quickSupported,quickEnabled;
    // Destination for future sends and the last reported RAM state are independent.
    int setLimit;
    boolean setEnabled,setActive;
    long sessionId(){return token;}
    void setMode(boolean enabled){
        if(!ready || !live || busy || setLimit==0)return;
        setEnabled=enabled;warning=false;
        message=enabled?"На FM-1 видны только подходящие файлы.":
                "Сет выключен. Следующая загрузка заменит сохранённый проект.";
        emit(true);
    }
    boolean bleAudioSupported,bleRecording;
    String currentProject="",nextProject="",currentCode="",nextCode="",liveStage="",message="";
    List<Library.Item> mirror=Collections.emptyList();
    int percent,cursor=-1;
    boolean opened(){return radio!=null;}
    boolean connected(){return link!=null;}
    void listen(Listener l){listener=l;}
    void unlisten(Listener l){if(listener==l)listener=null;}
    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public void onCreate(){
        super.onCreate();
        dir=new File(getFilesDir(),"projects");
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL,"Сеанс FM-1",NotificationManager.IMPORTANCE_LOW));
        awake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,getPackageName()+":live");
        awake.setReferenceCounted(false);
    }
    private Notification notification(String label){
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Intent stopIntent=new Intent(this,LiveService.class).setAction(STOP).putExtra("token",token);
        PendingIntent show=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE);
        PendingIntent quit=PendingIntent.getService(this,(int)token,stopIntent,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_live_status).setContentTitle(live?"SLOOP LIVE · FM-1":"SLOOP · FM-1")
                .setContentText(label).setContentIntent(show).setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,
                        android.R.drawable.ic_menu_close_clear_cancel),"Отключить",quit).build());
        if(Build.VERSION.SDK_INT>=31)n.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return n.build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?null:intent.getAction();
        if(CONNECT.equals(action) && !opened()){
            token=SystemClock.elapsedRealtimeNanos();
            notificationLabel="Поиск FM-1";
            try{
                Notification n=notification(notificationLabel);
                if(Build.VERSION.SDK_INT>=29)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
                else startForeground(ID,n);
                connect();
            }catch(RuntimeException e){close("Не удалось начать сеанс. Проверь разрешения Bluetooth.");}
        }else if(STOP.equals(action) && opened() && token==intent.getLongExtra("token",-1)){
            close("Связь закрыта. Проверь экран FM-1 перед выключением.");
        }else if(!opened())stopSelf(startId);
        return START_NOT_STICKY;
    }
    private void emit(boolean refresh){
        if(opened()){
            String label=ready?liveStage:connected()?"Ожидание кода":"Поиск FM-1";
            if(!label.equals(notificationLabel)){
                notificationLabel=label;
                try{getSystemService(NotificationManager.class).notify(ID,notification(label));}
                catch(SecurityException ignored){} // Android 13+: notifications can be disabled.
            }
        }
        if(listener!=null)listener.changed(refresh);
    }
    // Limit each lease even if the service stops making progress. The timer
    // removes the need for screen-on or a polling Activity during a LIVE set.
    private final Runnable holdCpu=new Runnable(){
        @Override public void run(){
            if(!live)return;
            awake.acquire(60000L);
            main.postDelayed(this,30000L);
        }
    };
    private void stopSession(){
        epoch++;
        pauseMixTimer();
        quickSupported=quickEnabled=false;
        setEnabled=setActive=false;setLimit=0;
        bleAudioSupported=bleRecording=false;
        if(recording!=null)recording.disconnect();
        recording=null;
        if(courseCallback!=null){
            BiConsumer<byte[],String> cb=courseCallback;
            courseCallback=null;
            main.post(()->cb.accept(null,"Связь с FM-1 прервана."));
        }
        if(lesson!=null)lesson.stopPolling();
        lesson=null;training=false;
        if(heartbeat!=null){heartbeat.cancel(false);heartbeat=null;}
        main.removeCallbacks(holdCpu);
        if(awake.isHeld())awake.release();
        if(radio!=null)radio.close();
        radio=null;link=null;active=null;stop=true;percent=0;
        mirror=Collections.emptyList();cursor=-1;
        ready=busy=live=browsing=transferring=cancelAllowed=cancelling=false;
        currentProject=nextProject=currentCode=nextCode=liveStage="";
        if(meter!=null)meter.receiver.accept(null);
    }
    void close(String why){
        TrainerLink.Listener target=lesson==null?null:lesson.callback;
        stopSession();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        message=why;warning=true;emit(true);
        if(target!=null)target.onEnd(why);
    }
    @Override public void onDestroy(){
        // Let an already submitted take deliver its single terminal callback
        // even when Android destroys the service before the worker starts it.
        listener=null;meter=null;stopSession();worker.shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    private void post(int id,Runnable r){main.post(()->{if(id==epoch)r.run();});}
    private void failure(int id,Exception e){
        String reason=e.getMessage();
        post(id,()->close(reason==null?"Ошибка передачи. Подключись снова.":reason));
    }
    private void finished(String text,boolean error){
        busy=browsing=transferring=cancelAllowed=cancelling=false;
        mirror=Collections.emptyList();cursor=-1;
        active=null;nextProject=nextCode="";percent=0;
        message=text;warning=error;liveStage=ready?"Готов":"";
        emit(true);
    }
    interface Task {String run(int id) throws Exception;}
    private void work(String first,Task task){
        busy=true;message=first;warning=false;percent=0;emit(true);
        int id=epoch;
        worker.execute(()->{
            if(id!=epoch)return;
            try{
                String result=task.run(id);
                post(id,()->finished(result,false));
            }catch(Protocol.SetRejected e){
                post(id,()->finished(e.getMessage(),true));
            }catch(LiveTransfer.Unverified e){
                post(id,()->{currentProject=currentCode="";setActive=false;finished(e.getMessage(),true);});
            }catch(Protocol.Fault e){
                // A known refusal before activation does not consume a LIVE PIN.
                post(id,()->{
                    if(live && (e.code==Protocol.DIRTY || e.code==Protocol.NEED_STOP || e.code==Protocol.BUSY ||
                            e.code==Protocol.EMPTY || e.code==Protocol.BAD_CRC || e.code==Protocol.BAD_FILE))
                        finished(e.getMessage(),true);
                    else close(e.getMessage());
                });
            }catch(Exception e){failure(id,e);}
        });
    }
    private void connect(){
        int session=++epoch;
        Radio r=new Radio(()->post(session,()->close("Связь прервана. Проверь экран FM-1 и оставь питание до окончания записи.")));
        radio=r;
        work("Ищу S3 Projects рядом…",id->{
            r.connect(getApplicationContext());
            post(id,()->link=new Protocol(r));
            return "Введи одноразовый код с экрана FM-1.";
        });
    }
    private void saved(int id,String code,boolean temporary){
        String label=temporary?"Проект в RAM":code.isEmpty()?"":"Сохранение FM-1";
        if(!code.isEmpty()){
            File[] matches=dir.listFiles((folder,name)->name.length()>13 && name.endsWith("-"+code+".s3p"));
            if(matches!=null && matches.length>0){
                Map<String,?> meta=getSharedPreferences("library",MODE_PRIVATE).getAll();
                for(File f:matches){
                    Library.Item item=new Library.Item(f,meta);
                    if(!item.copy){label=item.name;break;}
                }
            }
        }
        String name=label;
        post(id,()->{
            // An active .s3p is normalized on the instrument. Keep the original
            // filename and ID as display metadata, never use them for verification.
            if(temporary && setActive && !currentCode.isEmpty())return;
            setActive=temporary;
            if(!code.equals(currentCode) || currentProject.equals("Сохранение FM-1") || temporary){
                currentProject=name;currentCode=code;
            }
            emit(false);
        });
    }
    void auth(String pin){
        if(busy || ready || link==null)return;
        Protocol p=link;
        work("Проверяю код…",id->{
            p.auth(pin);
            boolean support=p.probeExtras();
            int capacity=p.probeSet();
            boolean audio=p.probeAudio();
            if(support)p.betweenPackets(()->{
                // No extra meter request behind a lease renewal. This hook
                // runs only between completed project/catalogue commands.
                if(busy && !training && !bleRecording)pollMix(id,p,400);
            });
            if(p.live())saved(id,p.savedCode(),p.setActive());
            post(id,()->{
                ready=true;
                if(!p.live())return;
                live=true;holdCpu.run();
                quickSupported=support;quickEnabled=false;
                setLimit=capacity;setEnabled=false;
                bleAudioSupported=audio;
                resumeMixTimer();
                resumeHeartbeat();
            });
            return p.live()?"Выбери проект. На FM-1 вернуться в LIVE можно через HOME + белую 7.":
                    "FM-1 готов. Можно сохранить трек или отправить проект из библиотеки.";
        });
    }
    private void resumeHeartbeat(){
        if(!live || bleRecording || heartbeat!=null)return;
        int id=epoch;
        Protocol p=link;
        boolean supportsSet=setLimit>0;
        Lease lease=new Lease(SystemClock.elapsedRealtime());
        heartbeat=worker.scheduleWithFixedDelay(()->{
            if(id!=epoch || busy)return;
            try{
                long now=SystemClock.elapsedRealtime();
                // Every authenticated request renews the FM-1's 45 s lease.
                // SET already reads the state needed by a visible library.
                if(supportsSet && listener!=null){
                    try{
                        if(p.probeSet()>0){
                            lease.renew(now);
                            boolean temporary=p.setActive();
                            post(id,()->{
                                if(busy || temporary==setActive)return;
                                setActive=temporary;currentCode="";
                                currentProject=temporary?"Проект в RAM":"Проект FM-1";
                                message=temporary?"На FM-1 звучит временный проект.":
                                        "FM-1 вышел из временного режима.";
                                warning=false;emit(true);
                            });
                            return;
                        }
                    }catch(Protocol.Fault e){
                        if(e.code!=Protocol.BUSY)throw e;
                    }
                }
                if(lease.due(now,meter)){
                    p.status();
                    lease.renew(now);
                }
            }catch(Exception e){failure(id,e);}
        },10,10,TimeUnit.SECONDS);
    }
    boolean startBleCapture(BleCapture take){
        if(!ready || !live || !bleAudioSupported || busy || bleRecording || link==null)return false;
        int id=epoch;
        Protocol p=link;
        pauseMixTimer();
        if(heartbeat!=null){heartbeat.cancel(false);heartbeat=null;}
        busy=bleRecording=true;warning=false;percent=0;recording=take;
        liveStage="Запись звука";message="Запись с FM-1 по Bluetooth…";
        worker.execute(()->take.run(p,()->post(id,()->{
            if(recording!=take)return;
            recording=null;bleRecording=false;
            if(take.resetLink){close(take.error);return;}
            resumeHeartbeat();
            resumeMixTimer();
            finished(take.error.isEmpty()?"Запись по Bluetooth завершена.":take.error,!take.error.isEmpty());
        })));
        emit(true);return true;
    }
    // A course query owns the wire through its last page. Changing
    // pages or disconnecting invalidates the epoch, never the callback.
    void courseRequest(byte[] args,BiConsumer<byte[],String> cb){
        if(!Protocol.courseSelector(args)){
            cb.accept(null,"Неверный запрос состояния курса.");return;
        }
        if(!ready || !live || busy || link==null){
            cb.accept(null,"Для проверки задания подключите свободный FM-1 в LIVE.");return;
        }
        int id=epoch;
        Protocol p=link;
        byte[] request=args.clone();
        busy=true;courseCallback=cb;
        emit(false);
        worker.execute(()->{
            if(id!=epoch)return;
            try{
                byte[] data=p.course(request);
                post(id,()->courseReply(data,null));
            }catch(Protocol.Fault e){
                if(e.code==1){failure(id,e);return;}
                String reason=e.code==Protocol.INVALID || e.code==5?"Прошивка FM-1 не поддерживает эту проверку курса.":
                        e.code==Protocol.BUSY?"FM-1 занят. Повторите проверку задания.":e.getMessage();
                post(id,()->courseReply(null,reason));
            }catch(Exception e){failure(id,e);}
        });
    }
    private void courseReply(byte[] data,String error){
        BiConsumer<byte[],String> cb=courseCallback;
        courseCallback=null;busy=false;
        emit(false);
        if(cb!=null)cb.accept(data,error);
    }
    // Timing belongs to the serial worker. Each visualizer gets a new
    // instance, so old samples and quiet intervals never cross a rebind.
    private static final class Meter {
        final Consumer<byte[]> receiver;
        final boolean trainingOnly;
        boolean unavailable;
        long last=-1,lastReply=-1,quietSince=-1;
        Meter(Consumer<byte[]> cb,boolean lesson){receiver=cb;trainingOnly=lesson;}
        boolean accepts(boolean lesson){return !trainingOnly || lesson;}
        boolean quiet(long now){return quietSince>=0 && now-quietSince>=800;}
        boolean due(long now,int minimum){
            return last<0 || now-last>=Math.max(minimum,unavailable?500:quiet(now)?150:0);
        }
        void sample(byte[] b,long now){
            unavailable=b==null; // unsupported or temporarily busy
            if(unavailable)return;
            lastReply=now;
            // Ignore old strip envelopes. Keep transport, actual L/R,
            // fresh note velocities and kicks at the normal refresh rate.
            int live=(b[4]&3)|b[5]|b[6];
            for(int i=12;i<17;i++)live|=b[i];
            if(live!=0)quietSince=-1;
            else if(quietSince<0)quietSince=now;
        }
        long delay(long now){
            // The firmware accumulates manual peaks for ~261 ms. Leave
            // margin for a radio round trip and resume fast on the first hit.
            if(unavailable)return 500;
            return quiet(now)?Math.max(70,165-(now-last)):70;
        }
    }
    private static final class Lease {
        private long last;
        Lease(long now){renew(now);}
        void renew(long now){last=now;}
        boolean due(long now,Meter m){
            return now-Math.max(last,m==null?-1:m.lastReply)>=20000;
        }
    }
    void mixListen(Consumer<byte[]> cb){
        listenMeter(cb,false);
    }
    // The local keyboard and lesson library never display FM-1 samples.
    void mixListenTraining(Consumer<byte[]> cb){
        listenMeter(cb,true);
    }
    private void listenMeter(Consumer<byte[]> cb,boolean trainingOnly){
        if(meter!=null && meter.receiver==cb && meter.trainingOnly==trainingOnly)return;
        meter=cb==null?null:new Meter(cb,trainingOnly);
        pauseMixTimer();
        resumeMixTimer();
    }
    void mixUnlisten(Consumer<byte[]> cb){if(meter!=null && meter.receiver==cb)mixListen(null);}
    private void pauseMixTimer(){
        meterEpoch++;
        if(mixTimer!=null){mixTimer.cancel(false);mixTimer=null;}
    }
    private void resumeMixTimer(){
        if(training || bleRecording || !quickSupported || meter==null || !meter.accepts(false) || mixTimer!=null)return;
        scheduleMix(epoch,meterEpoch,link,meter,0);
    }
    private void scheduleMix(int id,int generation,Protocol p,Meter m,long delay){
        mixTimer=worker.schedule(()->{
            try{
                if(!busy)pollMix(id,p,60);
                long next=m.delay(SystemClock.elapsedRealtime());
                post(id,()->{
                    if(meterEpoch==generation && meter==m)scheduleMix(id,generation,p,m,next);
                });
            }catch(Exception e){failure(id,e);}
        },delay,TimeUnit.MILLISECONDS);
    }
    // Run only on the radio worker, between completed requests. Throttle
    // transfer telemetry and discard samples intended for a detached view.
    private void pollMix(int id,Protocol p,int period)throws Exception{
        Meter m=meter;
        long now=SystemClock.elapsedRealtime();
        if(id!=epoch || m==null || !m.accepts(training) || !m.due(now,period))return;
        m.last=now;
        byte[] sample=p.mix();
        m.sample(sample,SystemClock.elapsedRealtime());
        if(sample!=null)post(id,()->{if(m==meter && m.accepts(training))m.receiver.accept(sample);});
    }
    // Commands, completion and listener changes enter on the main thread.
    // A new tick is scheduled only after delivery of the preceding frame.
    // Thus the ACK never runs ahead of the UI and no tick backlog accumulates.
    boolean training;
    private Lesson lesson;
    boolean trainStart(TrainerLink.Listener target){
        if(target==null || !ready || !live || busy || training || link==null)return false;
        busy=training=true;
        pauseMixTimer();
        warning=false;percent=0;liveStage="Занятие";message="Подключаю подсветку клавиш…";
        lesson=new Lesson(target);
        lesson.schedule(0);
        emit(true);return true;
    }
    void trainCue(int seq,int at,int current,int next,int oct){
        if(lesson!=null && !lesson.ending)lesson.device.cue(seq,at,current,next,oct);
    }
    void trainEnd(){if(lesson!=null)lesson.end("");}
    void trainDetach(TrainerLink.Listener target){
        if(lesson!=null && lesson.callback==target){lesson.callback=null;trainEnd();}
    }
    private final class Lesson {
        final int id=epoch;
        final Protocol p=link;
        final TrainerLink device=new TrainerLink(p,SystemClock::elapsedRealtime);
        TrainerLink.Listener callback;
        private ScheduledFuture<?> pending;
        private volatile boolean ending;
        private boolean started;
        private final Runnable watchdog=()->{
            // A stalled GATT exchange has unknown outcome. Do not transmit
            // another operation into its reply slot.
            if(lesson==this)close("FM-1 не ответил. Занятие завершено, подключитесь заново.");
        };
        Lesson(TrainerLink.Listener target){callback=target;}
        void schedule(long delay){
            main.postDelayed(watchdog,2500+delay);
            pending=worker.schedule(this::exchange,delay,TimeUnit.MILLISECONDS);
        }
        void exchange(){
            if(ending || id!=epoch)return;
            try{
                TrainerLink.Frame frame=started?device.tick():device.start();
                started=true;
                post(id,()->{
                    if(lesson!=this || ending || callback==null)return;
                    main.removeCallbacks(watchdog);
                    long age=SystemClock.elapsedRealtime()-frame.phoneMs;
                    if(age>=TrainerLink.TIMEOUT){
                        end("Слишком долгая пауза. Начните занятие снова.");return;
                    }
                    callback.onFrame(frame);
                    if(!ending && lesson==this)
                        schedule(frame.edges.length==4 ? 0 : Math.max(0,25-frame.rtt));
                });
                // Give initial LED cues and new key edges the next wire slot.
                if(!ending && !frame.snapshot && frame.edges.length<4)
                    pollMix(id,p,frame.edges.length==0?80:160);
            }catch(TrainerLink.Unavailable e){post(id,()->end(e.getMessage()));}
            catch(Exception e){failure(id,e);}
        }
        void end(String reason){
            if(ending || lesson!=this)return;
            stopPolling();
            main.postDelayed(watchdog,2500);
            worker.execute(()->{
                if(id!=epoch)return;
                try{
                    device.end();
                    post(id,()->{
                        if(lesson!=this)return;
                        main.removeCallbacks(watchdog);
                        lesson=null;training=false;
                        resumeMixTimer();
                        finished(reason.isEmpty()?"Занятие завершено. Для обмена откройте LIVE через HOME + белую 7.":reason,
                                !reason.isEmpty());
                        if(callback!=null)callback.onEnd(reason);
                    });
                }catch(Exception e){failure(id,e);}
            });
        }
        void stopPolling(){
            ending=true;
            main.removeCallbacks(watchdog);
            if(pending!=null)pending.cancel(false);
        }
    }
    private Protocol.Progress progress(int id){
        return new Protocol.Progress(){
            int last=-1;
            @Override public void show(int n){
                if(last==n)return;
                last=n;post(id,()->{percent=n;emit(false);});
            }
        };
    }
    void backup(String name){
        if(!ready || busy)return;
        Protocol p=link;
        liveStage="Копия";
        work(setActive?"Читаю проект из RAM…":"Читаю сохранённый проект…",id->{
            byte[] bytes=p.get(progress(id));
            LiveFiles.keep(dir,name.isEmpty()?"Проект":name,bytes);
            saved(id,Protocol.code(bytes),p.setActive());
            return "Сохранено и проверено · "+Protocol.code(bytes);
        });
    }
    void cancelTransfer(){
        if(!cancelAllowed || cancelling || active==null)return;
        active.cancel();cancelling=true;message="Проверяю возможность отмены…";emit(false);
    }
    void browse(List<Library.Item> items){
        if(browsing && !transferring){stop=true;return;}
        if(busy || !ready || items.isEmpty())return;
        boolean set=setEnabled;
        List<Library.Item> snapshot=Collections.unmodifiableList(
                set?Library.forSet(items,setLimit):new ArrayList<>(items));
        if(snapshot.isEmpty()){
            message="Для Сета нужны проекты до "+setLimit+" Б.";warning=true;emit(false);return;
        }
        mirror=snapshot;
        Protocol p=link;
        browsing=true;stop=false;liveStage="Выбор";
        work("Передаю список на FM-1…",id->LiveCatalog.run(p,snapshot,()->stop || epoch!=id,new LiveCatalog.Actions(){
            @Override public void highlight(int index,Library.Item item,String last){
                post(id,()->{
                    cursor=index;nextProject=item.name;nextCode=item.code;liveStage="Выбор";
                    message=(last.isEmpty()?"":last+"\n")+(index+1)+" из "+snapshot.size()+
                            (live?" · ": " · "+item.info()+"\n")+
                            "Листай SELECT или OCT±. PLAY выбирает, REC закрывает список.";
                    emit(false);
                });
            }
            @Override public String load(Library.Item item) throws Exception {return transfer(id,p,item,false,set);}
        }));
    }
    void send(Library.Item item){startSend(item,false);}
    void quickSend(Library.Item item){
        if(live && quickSupported && quickEnabled)startSend(item,true);
    }
    private void startSend(Library.Item item,boolean quick){
        if(busy || !ready)return;
        boolean set=setEnabled;
        if(set && !item.fitsSet(setLimit)){
            message=item.setSize(setLimit)+". Выбери другой проект.";warning=true;emit(false);return;
        }
        Protocol p=link;
        stop=false;liveStage="Копия";
        work("Открываю проект…",id->transfer(id,p,item,quick,set));
    }
    private String transfer(int id,Protocol p,Library.Item item,boolean quick,boolean set) throws Exception {
        byte[] bytes=LiveFiles.read(item.file);
        if(stop || epoch!=id)return "Загрузка отменена.";
        LiveTransfer job=new LiveTransfer(p);
        boolean verified=job.replace(bytes,new LiveTransfer.Ui(){
            private Protocol.Progress monitor;
            @Override public void show(int n){monitor.show(n);}
            @Override public void backup(byte[] current) throws IOException {
                LiveFiles.keep(dir,"Автокопия",current);
                if(p.live())saved(id,Protocol.code(current),p.setActive());
            }
            @Override public void phase(LiveTransfer.Phase stage){
                monitor=progress(id);
                post(id,()->{
                    boolean start=!transferring;
                    active=job;transferring=true;percent=0;warning=false;
                    nextProject=item.name;nextCode=item.code;
                    cancelAllowed=live && stage!=LiveTransfer.Phase.WRITING && stage!=LiveTransfer.Phase.VERIFY;
                    if(!cancelAllowed)cancelling=false;
                    switch(stage){
                        case BACKUP: liveStage="Копия";message="Сохраняю текущий проект в «Копии»…";break;
                        case UPLOAD: liveStage="Загрузка";message="Передаю «"+item.name+"» на FM-1…";break;
                        case CHECK_SET: liveStage="Сверка RAM";message="Проверяю файл в RAM перед запуском…";break;
                        case APPROVE:
                            liveStage="Ждём SAVE";warning=true;
                            if(set){
                                message="Сверь код на FM-1. SAVE подтверждает временный запуск, REC отменяет. Есть 30 секунд.";
                                break;
                            }
                            message=(live?"Сверь код с экраном FM-1.":item.name+" · сверь "+item.code+" на FM-1.")+
                                    " SAVE подтверждает, REC отменяет. Есть 30 секунд. Не выключай питание.";
                            break;
                        case ARMED:
                            liveStage="Ждём такт";
                            message=(quick?"":"FM-1 принял SAVE. ")+"Ждём границу такта. До переключения можно отменить выбор.";
                            break;
                        case WRITING: liveStage=set?"Запуск":"Запись";message="FM-1 меняет проект. Не выключай питание.";break;
                        case VERIFY: liveStage="Проверка";
                            message=set?"Проверяю запуск из RAM…":"Сверяю проект на FM-1 с файлом телефона…";break;
                    }
                    emit(start);
                });
            }
        },quick,set);
        String result=!verified?"Загрузка отменена.":set?"Проект запущен временно в RAM.":"Записано и проверено · "+item.code;
        post(id,()->{
            if(verified){setActive=set;currentProject=item.name;currentCode=item.code;}
            nextProject=nextCode="";active=null;transferring=cancelAllowed=cancelling=warning=false;
            liveStage=browsing && live?"Выбор":"Готов";
            message=result;percent=0;emit(true);
        });
        return verified && !p.live()?result+". Отключись и нажми HOME на FM-1.":result;
    }
}
