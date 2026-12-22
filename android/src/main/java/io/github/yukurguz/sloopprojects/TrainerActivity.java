// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.WindowManager;
import android.widget.Toast;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** A single foreground lesson. Stop the overlay when leaving this activity
 * without closing the authenticated LIVE service or modifying the project. */
public final class TrainerActivity extends Studio implements TrainerLink.Listener {
    private static final int FILE=20, FOLDER=21, PROJECT=22;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final List<Lesson> course=new ArrayList<>(), imported=new ArrayList<>();
    private final TrainerPlayer player=new TrainerPlayer();
    private final Handler timeline=new Handler(Looper.getMainLooper());
    private final TrainerKeysAudio local=new TrainerKeysAudio();
    private TrainerLink.Frame lastFrame;
    private int demoStep;
    private long demoStart;
    private SharedPreferences prefs;
    private TrainerScreen screen;
    private TrainerPractice run;
    private PracticeStats.Run record;
    private PracticeStats.Reward reward;
    private UsbKeys usb;
    private boolean usingUsb,loop,queuedRepeat,enteredSchool,pausedForEditor,readingPattern;
    private List<ProjectMelody> pendingParts;
    private long seed;
    private MascotGrade grade;
    private int demoOffset;
    private Lesson demoLesson;
    private MelodyDialog.Choice range;
    private String schoolId;
    private int ownSlot=-1;
    private Lesson chosen;
    private String songFile,songName;
    private TrainerMidi.Study study;
    private LiveService service;
    private boolean bound,active,wireless,example,waiting,mission,missionStarted,loading;
    private int cue,base,lastTempo,loadId;
    private String notice="";
    private final Consumer<byte[]> mix=data->{
        if(wireless || data==null)screen.mix(data);
    };
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder token){
            service=((LiveService.Local)token).service();
            service.mixListenTraining(mix);
            if(mission && !missionStarted)startExercise();
            else if(chosen==null && !loading)showLibrary();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;screen.mix(null);
            if(wireless)onEnd(tr("Связь с FM-1 прервана.","FM-1 connection lost."));
        }
    };

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("practice",MODE_PRIVATE);
        usb=new UsbKeys(this,new UsbKeys.Listener(){
            @Override public void edge(int key,boolean down,int when){
                if(!usingUsb || !active || run==null || run.done() || pausedForEditor)return;
                if(example){if(down)stopPreview();return;}
                hit(key,down,when);
                if(run.done())complete();else update("");
            }
            @Override public void reset(int mask){
                if(usingUsb && run!=null && !run.done()){snapshot(mask);update("");}
            }
            @Override public void lost(String reason){
                if(!active)return;
                if(usingUsb)library();
                notice=reason;showLibrary();
            }
            @Override public void notice(String reason){if(usingUsb)update(reason);}
        });
        lastTempo=prefs.getInt("speed",100);
        screen=new TrainerScreen(this);
        mission=getIntent().hasExtra("exercise");
        Intent intent=getIntent();
        schoolId=intent.getStringExtra("schoolLesson");
        ownSlot=intent.getIntExtra("ownSlot",-1);
        songFile=intent.getStringExtra("bundledSong");
        if(songFile==null)songFile=intent.getStringExtra("savedMidi");
        if(!mission){
            if(songFile==null)load();
            else loadSong();
        }
        if(intent.getBooleanExtra("pickMidi",false) && b==null)pickMidi();
    }
    @Override protected void onStart(){
        super.onStart();
        active=true;
        if(pendingParts!=null)choosePart();
        bound=bindService(new Intent(this,LiveService.class),connection,BIND_AUTO_CREATE);
        if(!bound && mission && !missionStarted)startExercise();
        if(!mission && chosen==null && !loading)showLibrary();
        else if(chosen!=null && queuedRepeat)resumeRepeat();
    }
    @Override protected void onStop(){
        active=false;
        timeline.removeCallbacksAndMessages(null);
        player.stop();local.stop();example=false;screen.example(false);
        if(!wireless && run!=null && !run.done()){
            snapshot(0);
            update("");
        }
        if(service!=null){service.trainDetach(this);service.mixUnlisten(mix);}
        screen.mix(null);
        if(bound)unbindService(connection);
        bound=false;service=null;
        usb.close();
        if(wireless || usingUsb)queuedRepeat=false;
        if((wireless || usingUsb) && run!=null && !run.done()){
            closeAttempt();
            wireless=waiting=usingUsb=false;
            chosen=null;run=null;missionStarted=false;
            notice=tr("Внешний ввод отключён. Открой урок заново.","Input disconnected. Reopen the lesson.");
        }
        super.onStop();
    }
    @Override protected void onDestroy(){
        closeAttempt();usb.close();io.shutdownNow();screen.dispose();
        super.onDestroy();
    }
    @Override public void onBackPressed(){
        if(chosen!=null && !mission && !enteredSchool)library();
        else finish();
    }
    private void startExercise(){
        missionStarted=true;
        try{
            Lesson l=LessonIO.from(new JSONObject(getIntent().getStringExtra("exercise")),english());
            select(l,getIntent().getBooleanExtra("jamWireless",canTrain()));
        }catch(Exception bad){toast(tr("Не удалось открыть задание.","Could not open this exercise."));finish();}
    }
    private boolean canTrain(){return service!=null && service.ready && service.live && service.quickSupported && !service.busy;}
    boolean english(){return prefs.getBoolean("english",false);}
    private String tr(String ru,String en){return english()?en:ru;}
    String rewardLabel(){
        String label=reward==null?"":reward.label(english());
        int bpm=run==null?-1:run.playedBpm();
        return bpm<=0?label:label+(label.isEmpty()?"":"\n")+tr("Твой темп  ","Your tempo  ")+bpm+" BPM";
    }
    boolean usbMode(){return usingUsb;}
    boolean usbEnabled(){return usb.enabled();}
    void usbConfigure(Runnable ready){usb.configure(ready);}
    void usbClose(){usb.close();}
    String usbName(){return usb.label();}
    boolean adaptive(){return prefs.getBoolean("adaptive",true);}
    void toggleAdaptive(){prefs.edit().putBoolean("adaptive",!adaptive()).apply();showLibrary();}
    int combo(){return grade==null?0:grade.streak;}
    TrainerPractice practice(){return run;}
    boolean looping(){return loop;}
    void loopToggle(){
        loop=!loop;
        if(!loop && queuedRepeat){
            queuedRepeat=false;timeline.removeCallbacksAndMessages(null);
            if(wireless && service!=null)service.trainEnd();
        }
    }
    boolean variant(){return chosen!=null && LessonVariants.supports(chosen);}
    void nextVariant(){
        if(!variant())return;
        int[][] previous=LessonVariants.generate(chosen,english(),seed).steps;
        seed=System.nanoTime();
        for(int i=0;i<5 && Arrays.deepEquals(previous,LessonVariants.generate(chosen,english(),seed).steps);i++)seed++;
        start(chosen,wireless);
    }
    boolean canEditFragment(){return study!=null && chosen!=null && chosen.id.startsWith("midi/");}
    TrainerMidi.Study study(){return range!=null?range.study:study;}
    int fragmentStart(){
        if(!canEditFragment())return -1;
        if(range!=null){
            if(chosen==range.lesson)return range.from;
            if(range.rows.contains(chosen)){
                int n=0;
                for(Lesson row:range.rows){if(row==chosen)return n;n+=row.steps.length;}
            }
        }
        if(chosen==study.whole)return 0;
        int n=0;
        for(Lesson row:sequenceRows()){if(row==chosen)return n;n+=row.steps.length;}
        return -1;
    }
    void editFragment(){
        if(!canEditFragment())return;
        stopPreview();
        editor(wireless,-1);
    }
    void editor(boolean radio,int own){
        if(study==null || isFinishing())return;
        TrainerPractice before=run;
        pausedForEditor=true;
        if(wireless && service!=null)service.trainCue(++cue%255,0,0,0,0);
        int from=fragmentStart(),to=from<0?-1:from+chosen.steps.length;
        MelodyDialog.show(this,study(),english(),own,from,to,choice->{
            if(!active || isDestroyed() || isFinishing())return;
            range=choice;loop=choice.repeat;
            start(choice.lesson,radio);
        },()->{
            pausedForEditor=false;
            if(active && run==before && run!=null && !run.done()){
                snapshot(currentHeld());hint(0);update("");
            }
        });
    }
    String studyNote(){
        String text=getIntent().getStringExtra(english()?"studyEn":"study");
        return text==null?"":text;
    }
    private void closeAttempt(){
        if(record!=null){record.close();record=null;}
    }
    String song(){return songName;}
    private String scored(Lesson part){
        part.best=prefs.getInt("best/"+part.id,-1);
        return part.title+(part.best<0?"":"  ·  "+part.best+"%");
    }
    void sequence(boolean radio){
        if(study==null)return;
        List<Lesson> versions=new ArrayList<>();
        versions.add(study.whole);versions.addAll(study.parts);
        String[] options=new String[versions.size()];
        for(int i=0;i<options.length;i++)options[i]=scored(versions.get(i));
        new PixelDialog(this).setTitle(english()?"Practice the melody":"Сыграть мелодию")
                .setItems(options,(d,i)->select(versions.get(i),radio))
                .setNegativeButton(english()?"Cancel":"Отмена",null).show();
    }
    private List<Lesson> sequenceRows(){
        if(range!=null && range.rows.contains(chosen))return range.rows;
        if(study!=null){
            if(chosen==study.whole)return Collections.singletonList(chosen);
            if(study.parts.contains(chosen))return study.parts;
        }
        return imported.contains(chosen)?imported:course;
    }
    String songNext(){
        List<Lesson> rows=sequenceRows();
        if(rows.isEmpty() || chosen==rows.get(rows.size()-1))
            return english()?"All phrases":"Все фразы";
        return rows==imported?(english()?"Next phrase":"Следующая фраза"):
                (english()?"Next part":"Следующая часть");
    }
    private void loadSong(){
        loading=true;
        songName=getIntent().getStringExtra("name");
        if(songName==null || songName.isEmpty())songName="MIDI";
        boolean en=english();
        io.execute(()->{
            try{
                byte[] data=LessonIO.read(getIntent().hasExtra("savedMidi")?
                        SavedMidi.open(this,songFile):BundledMusic.open(this,songFile),TrainerMidi.MAX_BYTES);
                TrainerMidi.Study dataSet=TrainerMidi.study(data,songName,en);
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing())return;
                    study=dataSet;imported.addAll(study.phrases);loading=false;showLibrary();
                });
            }catch(Exception ex){
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing())return;
                    toast(en?"Could not open this song.":"Не удалось открыть композицию.");finish();
                });
            }
        });
    }
    void language(){prefs.edit().putBoolean("english",!english()).apply();load();}
    int speedPercent(){return lastTempo;}
    void speed(int percent){
        if(chosen==null || percent<25 || percent>125 || percent%25!=0 || lastTempo==percent)return;
        lastTempo=percent;prefs.edit().putInt("speed",percent).apply();start(chosen,wireless);
    }
    private void load(){
        int id=++loadId;loading=true;
        boolean en=english();
        io.execute(()->{
            try{
                PracticeStats.preload(this);
                List<Lesson> data=LessonIO.course(getAssets(),en);
                runOnUiThread(()->{
                    if(isDestroyed() || id!=loadId)return;
                    course.clear();course.addAll(data);loading=false;
                    showLibrary();
                });
            }catch(Exception ex){runOnUiThread(()->{
                if(isDestroyed() || id!=loadId)return;
                notice=tr("Пакет уроков не прочитан. Доступны MIDI и свободная игра.","Lessons unavailable. MIDI and free play are still available.");
                loading=false;showLibrary();
            });}
        });
    }
    private void showLibrary(){
        if(!active || mission || chosen!=null || loading || isFinishing() || (songFile!=null && study==null))return;
        List<Lesson> all=new ArrayList<>(imported);
        if(songName==null)all.addAll(course);
        for(Lesson l:all)l.best=prefs.getInt("best/"+l.id,-1);
        if(schoolId!=null){
            String id=schoolId;schoolId=null;
            if(id.matches("ownmelody/[0-8]")){
                ownSlot=id.charAt(id.length()-1)-'0';
                importMidi();
            }else for(Lesson lesson:course)if(id.equals(lesson.id)){
                enteredSchool=true;
                select(lesson,canTrain());
                return;
            }
        }
        String info=notice;
        if(info.isEmpty() && canTrain())info=tr("Нажми HOME на FM-1 и выбери дорожку без ARP и CHORD.",
                "Press HOME on the FM-1 and choose a track without ARP or CHORD.");
        if(info.isEmpty() && service!=null && service.ready && !service.quickSupported)
            info=tr("Связь с проектами доступна. Для подсветки требуется версия LIVE с уроками.","Projects connected. The key lights require LIVE with lessons.");
        screen.library(all,canTrain(),info);
        if(study!=null && ownSlot>=0 && ownSlot<=8){
            int slot=ownSlot;ownSlot=-1;
            editor(canTrain(),slot);
        }
    }
    void library(){
        if(mission || enteredSchool){finish();return;}
        timeline.removeCallbacksAndMessages(null);
        closeAttempt();stopPreview();local.stop();usb.end();chosen=null;run=null;
        if(wireless && service!=null)service.trainEnd();
        wireless=waiting=usingUsb=loop=queuedRepeat=false;range=null;notice="";
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showLibrary();
    }
    void missions(){startActivity(new Intent(this,MissionActivity.class));}
    void stats(){startActivity(new Intent(this,ProgressActivity.class));}
    void jam(){startActivity(new Intent(this,JamActivity.class));}
    void freePlay(boolean radio){
        select(new Lesson("free","FM-1",tr("Свободная игра","Free play"),tr("Играй ноты и аккорды.","Play notes and chords."),"free",100,
                new int[][]{{0,1000,0}}),radio);
    }
    void retry(){if(chosen!=null)start(chosen,wireless);}
    void nextLesson(){
        if(mission || enteredSchool){finish();return;}
        List<Lesson> rows=sequenceRows();
        int i=rows.indexOf(chosen)+1;
        if(i<=0 || i>=rows.size()){library();return;}
        seed=System.nanoTime();
        start(rows.get(i),wireless);
    }
    void select(Lesson item,boolean radio){
        range=null;loop=false;seed=System.nanoTime();
        start(item,radio);
    }
    private void start(Lesson item,boolean radio){
        if(!radio && usingUsb && !usb.enabled()){
            toast(tr("Заново выбери вход USB MIDI.","Select the USB MIDI input again."));
            library();return;
        }
        boolean continuing=wireless && radio && service!=null && service.training && run!=null && (!run.done() || queuedRepeat);
        int down=continuing?(lastFrame==null?run.held:lastFrame.held):0;
        if(radio && !continuing && !canTrain()){
            toast(tr("Дождись готовности LIVE или выбери экран.","Wait for LIVE or select the screen."));
            if(mission)finish();
            return;
        }
        Lesson content=LessonVariants.supports(item)?LessonVariants.generate(item,english(),seed):item;
        boolean midi=!radio && usb.enabled();
        if(midi){
            String problem=usb.begin(content);
            if(problem!=null){toast(problem);return;}
            down=usb.held();
        }
        timeline.removeCallbacksAndMessages(null);
        closeAttempt();stopPreview();local.stop();notice="";
        screen.dispose();
        queuedRepeat=false;reward=null;grade=new MascotGrade();
        chosen=item;wireless=radio;usingUsb=midi;
        run=new TrainerPractice(content.atSpeed(lastTempo),!mission && adaptive() && TrainerPractice.canAdapt(content));
        record=new PracticeStats.Run(this,run.lesson,wireless);
        waiting=radio && !continuing;
        if(!continuing)base=midi?usb.base():"drums".equals(item.kind)?255:53;
        screen.lesson(run.lesson,wireless);
        if(!wireless && !usingUsb)local.prepare();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(waiting){
            update(tr("Жду клавиатуру FM-1…","Waiting for the FM-1 keys…"));
            if(!service.trainStart(this))onEnd(tr("Сейчас LIVE занят. Закончи передачу и повтори.","LIVE is busy. Retry after the transfer."));
        }else{
            snapshot(down);
            if(radio)hint(0);
            update("");
        }
    }
    private void hint(int at){
        if(service!=null && wireless && run!=null && !waiting)
            service.trainCue(++cue%255,at,example?0:run.current(),example?0:run.next(),0);
    }
    @Override public void onFrame(TrainerLink.Frame f){
        if(!active || run==null || !wireless)return;
        lastFrame=f;
        if(run.done() || pausedForEditor)return;
        if(f.snapshot){
            boolean first=waiting;waiting=false;
            if(example)stopPreview();
            base=f.baseNote;
            if(!run.free && (base==255)!="drums".equals(chosen.kind)){
                String error=base==255?tr("Для урока выбери мелодическую дорожку на FM-1.","Select a melodic track on the FM-1."):
                        tr("Выбери дорожку барабанов на FM-1.","Select the drum track on the FM-1.");
                toast(error);notice=error;closeAttempt();chosen=null;run=null;wireless=false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                service.trainEnd();
                if(mission || enteredSchool)finish();else showLibrary();
                return;
            }
            snapshot(f.held);
            hint(0);
            update(first?"":tr("Ввод восстановлен. Повтори этот шаг без штрафа.","Input restored. Repeat this step without a penalty."));
            return;
        }
        if(example){
            snapshot(f.held);
            for(TrainerLink.Edge e:f.edges)if(e.down){stopPreview();break;}
            return;
        }
        int before=run.step;boolean blocked=run.waiting();
        for(TrainerLink.Edge e:f.edges){
            hit(e.key,e.down,e.when);
            if(run.done()){complete();return;}
        }
        if(before!=run.step || blocked!=run.waiting()){
            // The previous hint already shows this step dimly. Make the
            // next attack bright 160 ms before its beat, on the FM-1 clock.
            int wait=(short)(run.expected-f.deviceNow(SystemClock.elapsedRealtime()));
            int when=run.expected>=0 && wait>220 && wait<=1100 ? (run.expected-160)&65535 : 0;
            hint(when==0 && wait>220 && wait<=1100 && run.expected>=0?1:when);
        }
        if(f.edges.length>0)update("");
    }
    @Override public void onEnd(String reason){
        if(!active)return;
        if(reason.isEmpty()){
            if(chosen==null && !mission)showLibrary();
            return;
        }
        toast(reason);
        if(mission){finish();return;}
        library();notice=reason;showLibrary();
    }
    void key(int key,boolean down){
        if(wireless || usingUsb || pausedForEditor || run==null || run.done())return;
        if(example){if(down)stopPreview();return;}
        local.key(key,down,base);
        hit(key,down,(int)SystemClock.elapsedRealtime());
        if(run.done())complete();else update("");
    }
    private void snapshot(int held){
        run.snapshot(held);
        if(run.free && record!=null)record.freeJam().reanchor();
        screen.clearQuality();
    }
    private void hit(int key,boolean down,int when){
        if(key<0 || key>=27)return;
        boolean strike=down && !run.waiting() && (run.held & (1<<key))==0;
        int before=run.step;
        boolean judged=grade.edge(run,key,down,when);
        if(record==null)return;
        if(strike){
            boolean error=(run.wrong & (1<<key))!=0;
            String chord=run.free && base!=255?RibbonModel.chord(base,run.held):"";
            record.key(key,run.held,error,when,chord);
            if(run.free){
                PracticeStats.Jam jam=record.freeJam();
                grade.jam(-1,jam.rhythmHit(),jam.combo());
                screen.quality(grade,jam);
            }
        }
        if(run.step>before)record.step(before,when&65535);
        if(judged)screen.quality(grade,null);
    }
    private void update(String reason){
        if(run==null || run.done())return;
        if(run.waiting())reason=tr("Отпусти клавиши","Release the keys");
        else if(run.wrong!=0)reason=tr("Отпусти лишние клавиши","Release extra keys");
        else if(reason.isEmpty() && usingUsb)reason=usb.hint(run.current());
        screen.update(run.step,run.held,run.wrong,run.score(),run.timing(),base,reason);
    }
    private void complete(){
        queuedRepeat=loop && !mission;
        if(wireless && service!=null){
            if(queuedRepeat)service.trainCue(++cue%255,0,0,0,0);
            else service.trainEnd();
        }else if(usingUsb)usb.end();
        else timeline.postDelayed(local::stop,185);
        int score=run.score();
        reward=record.finish(score,run.errors,run.timing());closeAttempt();
        chosen.best=Math.max(score,prefs.getInt("best/"+chosen.id,-1));
        String key="plays/"+chosen.id;
        SharedPreferences.Editor scores=prefs.edit().putInt("best/"+chosen.id,chosen.best)
                .putInt(key,1+prefs.getInt(key,0));
        if(songFile!=null && imported.contains(chosen)){
            int done=0;
            for(Lesson phrase:imported)if(phrase.best>=0)done++;
            scores.putString("song/"+songFile,done+" / "+imported.size());
        }else if(study!=null && chosen==study.whole){
            scores.putInt("melody/"+songFile,chosen.best);
        }
        String own=ownId();
        if(!own.isEmpty()){
            String target="best/"+own;
            scores.putInt(target,Math.max(score,prefs.getInt(target,-1)));
        }
        scores.apply();
        if(mission)setResult(RESULT_OK,new Intent().putExtra("score",score).putExtra("best",chosen.best)
                .putExtra("errors",run.errors).putExtra("mistakes",run.errors).putExtra("timing",run.timing())
                .putExtra("evenness",reward.evenness).putExtra("points",reward.points));
        screen.result(run.lesson,score,run.step,run.errors,run.timing(),grade);
        if(queuedRepeat)resumeRepeat();
    }
    private String ownId(){
        return range==null?"":range.ownId(chosen);
    }
    private void resumeRepeat(){
        timeline.postDelayed(()->{
            if(active && queuedRepeat && chosen!=null && run.done()){
                if(wireless && (service==null || !service.training)){library();return;}
                start(chosen,wireless);
            }
        },850);
    }
    private int currentHeld(){
        if(usingUsb)return usb.held();
        return wireless && lastFrame!=null?lastFrame.held:0;
    }
    void playExample(){preview(false);}
    void listenHere(){preview(true);}
    private void preview(boolean here){
        if(example){stopPreview();return;}
        if(run==null || waiting || run.free || run.done())return;
        local.stop();example=true;
        screen.clearQuality();
        screen.example(true);
        demoOffset=here?run.step:0;
        demoLesson=run.lesson;
        if(here){
            int start=fragmentStart();
            int end=demoOffset;
            long span=0,limit=480000L/run.lesson.bpm;
            while(end<run.lesson.steps.length){
                if(start>=0?study().units(start+end)-study().units(start+demoOffset)>=96:span>=limit)break;
                span+=run.lesson.steps[end++][1];
            }
            int[][] fragment=Arrays.copyOfRange(run.lesson.steps,demoOffset,end);
            fragment[0]=fragment[0].clone();fragment[0][2]=0;
            demoLesson=new Lesson(chosen.id,chosen.stage,chosen.title,chosen.hint,chosen.kind,run.lesson.bpm,fragment);
        }
        beginDemo();
    }
    private void beginDemo(){
        demoStep=0;demoStart=SystemClock.elapsedRealtime();
        player.play(demoLesson,base,()->{
            if(active && example && loop){
                timeline.removeCallbacksAndMessages(null);beginDemo();
            }else stopPreview();
        },this::stopPreview);
        previewBeat();
    }
    // The example is generated only by Android. LED cues have no musical
    // side effects and the demo never feeds the student's score.
    private void previewBeat(){
        if(!example || run==null || demoStep>=demoLesson.steps.length)return;
        int[][] notes=demoLesson.steps;
        final int index=demoStep++;
        long until=demoStart-SystemClock.elapsedRealtime();
        if(wireless && service!=null && lastFrame!=null){
            int at=until<=0?0:Math.max(1,lastFrame.deviceNow(demoStart));
            service.trainCue(++cue%255,at,notes[index][0],demoStep<notes.length?notes[demoStep][0]:0,0);
        }
        timeline.postDelayed(()->{
            if(example && run!=null)screen.update(index+demoOffset,0,0,run.score(),run.timing(),base,
                    tr("Слушай пример","Listen"));
        },Math.max(0,until));
        demoStart+=notes[index][1];
        long lead=Math.min(110,notes[index][1]/2);
        timeline.postDelayed(this::previewBeat,Math.max(1,demoStart-SystemClock.elapsedRealtime()-lead));
    }
    private void stopPreview(){
        if(!example)return;
        timeline.removeCallbacksAndMessages(null);
        player.stop();example=false;screen.example(false);
        if(run!=null && !run.done()){
            snapshot(currentHeld());
            if(!wireless && !usingUsb)local.prepare();
            hint(0);update("");
        }
    }
    void importMidi(){
        if(readingPattern)return;
        List<String> options=new ArrayList<>(Arrays.asList(tr("Загрузить MIDI","Import MIDI"),
                tr("Мои MIDI","My MIDI"),tr("Папка и история SMK","Folder and SMK history")));
        int projectIndex=options.size();
        if(NativeRender.available())options.add(tr("Партия из SLOOP · .s3p","Part from SLOOP · .s3p"));
        boolean catalog=BundledMusic.available(this);
        options.add(catalog?tr("Композиции","Songs"):tr("Google Диск","Google Drive"));
        new PixelDialog(this).setTitle(ownSlot<0?tr("Материал для занятий","Practice material"):
                tr("Своя мелодия","Your melody"))
            .setItems(options.toArray(new String[0]),(d,i)->{
                if(i==0){pickMidi();return;}
                if(i==2){folder();return;}
                if(i==projectIndex && NativeRender.available()){pickPattern();return;}
                Intent pick=new Intent(this,i==1?SavedMidiActivity.class:catalog?MusicFolderActivity.class:DriveActivity.class)
                    .putExtra("ownSlot",ownSlot).putExtra("bundled",i!=1);
                startActivity(pick);
                if(ownSlot>=0)finish();
            }).setOnCancelListener(d->{if(ownSlot>=0)finish();}).show();
    }
    private boolean visible(){return active && !isDestroyed() && !isFinishing() && chosen==null;}
    private void pickPattern(){
        readingPattern=true;
        io.execute(()->{
            List<Library.Item> rows=Library.scan(new java.io.File(getFilesDir(),"projects"),
                    getSharedPreferences("library",MODE_PRIVATE).getAll());
            rows.sort((a,b)->Long.compare(b.modified,a.modified));
            runOnUiThread(()->{
                readingPattern=false;
                if(!visible())return;
                String[] items=new String[rows.size()+1];
                items[0]=tr("Открыть файл .s3p…","Open a .s3p file…");
                for(int i=0;i<rows.size();i++){
                    Library.Item row=rows.get(i);
                    items[i+1]=(row.star?"★ ":"")+(row.folder.isEmpty()?"":row.folder+" / ")+
                            row.name+"\n"+row.stamp+" · "+row.code;
                }
                new PixelDialog(this).setTitle(tr("Проекты и автокопии","Projects and backups"))
                    .setItems(items,(d,i)->{
                        if(i==0){
                            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),PROJECT);}
                            catch(ActivityNotFoundException noPicker){toast(tr("Нет выбора файлов.","No file picker."));}
                        }else{
                            Library.Item item=rows.get(i-1);
                            readPattern(()->new RenderBundle.Source(item.name,LiveFiles.read(item.file)));
                        }
                    }).setNegativeButton(tr("Отмена","Cancel"),null).show();
            });
        });
    }
    private void readPattern(Callable<RenderBundle.Source> get){
        readingPattern=true;
        boolean en=english();
        io.execute(()->{
            try{
                RenderBundle.Source source=get.call();
                List<ProjectMelody> parts=ProjectMelody.read(source.project,source.name,en);
                runOnUiThread(()->{
                    readingPattern=false;
                    if(isDestroyed() || isFinishing() || chosen!=null)return;
                    pendingParts=parts;
                    if(active)choosePart();
                });
            }catch(Exception error){
                runOnUiThread(()->{
                    readingPattern=false;
                    if(visible())toast(tr("Не удалось прочитать паттерн. Проверь .s3p и дождись завершения рендера.",
                            "Could not read the pattern. Check the .s3p file and wait for any render to finish."));
                });
            }
        });
    }
    private void choosePart(){
        List<ProjectMelody> parts=pendingParts;pendingParts=null;
        if(parts.isEmpty()){
            toast(tr("В сохранённом паттерне на дорожках 1–4 нет нот.","No notes on tracks 1–4 in the saved pattern."));return;
        }
        String[] labels=new String[parts.size()];
        for(int i=0;i<labels.length;i++)labels[i]=parts.get(i).label(english());
        new PixelDialog(this).setTitle(tr("Сохранить ноты паттерна в «Мои MIDI»","Copy pattern notes to My MIDI"))
            .setItems(labels,(d,i)->{
                ProjectMelody part=parts.get(i);
                readingPattern=true;
                io.execute(()->{
                    try{
                        String id=SavedMidi.keep(this,part.data,part.study.name,part.study);
                        runOnUiThread(()->{
                            readingPattern=false;
                            if(!visible())return;
                            startActivity(new Intent(this,TrainerActivity.class).putExtra("savedMidi",id)
                                    .putExtra("name",part.study.name).putExtra("ownSlot",ownSlot)
                                    .putExtra("study","Ноты сохранённого паттерна до обработки SLOOP. Проект не менялся.")
                                    .putExtra("studyEn","Written notes before SLOOP playback processing. Project unchanged."));
                            if(ownSlot>=0)finish();
                        });
                    }catch(Exception error){
                        runOnUiThread(()->{readingPattern=false;if(visible())toast(tr("Не удалось сохранить партию.","Could not save this part."));});
                    }
                });
            }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private void pickMidi(){
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        startActivityForResult(pick,FILE);
    }
    void folder(){startActivityForResult(new Intent(this,MusicFolderActivity.class),FOLDER);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=FILE && request!=FOLDER && request!=PROJECT)return;
        if(result!=RESULT_OK || data==null || data.getData()==null){
            if(ownSlot>=0 || getIntent().getBooleanExtra("pickMidi",false))finish();
            return;
        }
        Uri uri=data.getData();
        if(request==PROJECT){
            readPattern(()->{
                String name=null;
                try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null && c.moveToFirst())name=c.getString(0);
                }catch(RuntimeException ignored){/* Some providers have no display name. */}
                try(java.io.InputStream in=getContentResolver().openInputStream(uri)){
                    return RenderBundle.Source.read(name,in);
                }
            });
            return;
        }
        String label=data.getStringExtra("name");
        io.execute(()->{
            try{
                String name=label;
                if(name==null)try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null && c.moveToFirst())name=c.getString(0);
                }
                byte[] bytes=LessonIO.read(getContentResolver().openInputStream(uri),TrainerMidi.MAX_BYTES);
                String title=name==null?"MIDI":name;
                TrainerMidi.Study parsed=TrainerMidi.study(bytes,title,english());
                String id=request==FILE?SavedMidi.keep(this,bytes,title,parsed):null;
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing())return;
                    study=parsed;songFile=id==null?parsed.storageKey():id;songName=title;
                    imported.clear();imported.addAll(parsed.phrases);
                    notice=id==null?"":tr("Копия сохранена в «Мои MIDI»","Saved in My MIDI");
                    showLibrary();
                });
            }catch(Exception ex){
                runOnUiThread(()->{if(!isDestroyed())toast(tr("Не удалось открыть MIDI. ","Could not open MIDI. ")+ex.getMessage());});
            }
        });
    }
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
}
