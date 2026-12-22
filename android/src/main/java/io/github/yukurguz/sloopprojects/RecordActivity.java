// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.*;
import android.os.Bundle;
import android.os.IBinder;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

import java.io.File;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static io.github.yukurguz.sloopprojects.RecordLibrarySink.*;

/** Foreground-only recording. One explicit source per take. A route failure
 * never falls through to a different source or to the phone microphone. */
public final class RecordActivity extends Studio {
    private static final int AUDIO=50;
    private static final int CORAL=RecordViewMeter.CORAL;
    private static final String[] MODES={USB,BLE,STEMS};
    private static final int[] LABELS={R.string.rec_usb,R.string.rec_ble,R.string.rec_stems};
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Button[] tabs=new Button[MODES.length];
    private LinearLayout desk,page,catalog,card,selector,nav;
    private LinearLayout fxPanel,qualityTabs;
    private ScrollView side;
    private Button record,offline;
    private Button ima,pcm;
    private CheckBox effects;
    private TextView qualityHint;
    private boolean lossless;
    private TextView timer,format,badge,advice,warnings,route,notice,title,type;
    private RecordViewMeter meter;
    private PixelDeck deck;
    private RecordViewLibrary library;
    private MascotStage stage;
    private File directory;
    private String mode=USB;
    private String availability;
    private CaptureSource capture;
    private Status status;
    private boolean visible,resumed,checking,grantPending,afterGrant,stopping,split,bound;
    private int revision;
    private LiveService service;
    private AudioManager audio;
    private final LiveService.Listener listener=refresh->update();
    private final Consumer<byte[]> mix=sample->stage.accept(sample);
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(!bound)return;
            service=((LiveService.Local)binder).service();
            service.listen(listener);update();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;
            if(BLE.equals(mode))stopTake();
            update();
        }
    };
    private final AudioDeviceCallback devices=new AudioDeviceCallback(){
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] list){refreshInput();}
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] list){refreshInput();}
    };

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        directory=new File(getFilesDir(),"recordings");
        String source=state==null?getIntent().getStringExtra("source"):state.getString("source");
        if(STEMS.equals(source) || BLE.equals(source))mode=source;
        lossless=state==null?STEMS_LL.equals(source):state.getBoolean("lossless");
        boolean withFx=state==null?STEMS_FX.equals(source) || lossless:state.getBoolean("fx");
        if(withFx && state==null)mode=STEMS;
        desk=box(null,true);
        ScrollView primary=column(1);side=column(1.06f);
        page=box(null,false);page.setGravity(Gravity.TOP);primary.addView(page);
        nav=box(page,true);
        iconButton(nav,"Назад",R.drawable.trainer_back,INK,this::finish);
        title=heading(nav,"Рекордер",23);weight(title);
        type=text(nav,"FM-1",13,MINT,true);
        type.setLetterSpacing(.06f);type.setPadding(0,0,dp(4),0);
        iconButton(nav,"Как записать звук",R.drawable.ic_info,SUB,this::help);
        selector=box(page,true);selector.setBackground(PixelDeck.chassis(density(),false));
        selector.setPadding(dp(3),dp(3),dp(3),dp(3));
        selector.setGravity(Gravity.CENTER);
        for(int i=0;i<tabs.length;i++){
            String value=MODES[i];
            Button b=action(selector,getString(LABELS[i]),false,()->select(value));
            b.setPadding(dp(2),dp(4),dp(2),dp(4));
            b.setSingleLine();b.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_SP);
            b.setLayoutParams(new LinearLayout.LayoutParams(0,dp(48),i==0?.7f:1.15f));
            tabs[i]=b;
        }
        fxPanel=box(page,false);
        effects=new CheckBox(this);
        effects.setText(R.string.rec_fx_label);effects.setTextColor(INK);effects.setTextSize(15);
        effects.setPadding(dp(8),dp(6),dp(6),dp(6));effects.setMinHeight(dp(48));
        effects.setBackground(ripple(0,12));fxPanel.addView(effects,-1,-2);
        effects.setChecked(withFx);
        effects.setOnCheckedChangeListener((button,checked)->{
            status=null;availability=null;show(notice,false);refreshInput();
        });
        qualityTabs=box(fxPanel,true);qualityTabs.setBackground(PixelDeck.chassis(density(),false));
        qualityTabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        ima=action(qualityTabs,getString(R.string.rec_ima),false,()->selectQuality(false));
        pcm=action(qualityTabs,getString(R.string.rec_lossless),false,()->selectQuality(true));
        weight(ima);weight(pcm);
        qualityHint=text(fxPanel,"",13,VIOLET,true);top(qualityHint,6);
        card=box(page,false);
        LinearLayout transport=box(card,true);
        LinearLayout digits=box(transport,false);weight(digits);
        badge=text(digits,"",12,MINT,true);pixel(badge);
        badge.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(18)));
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setMaxLines(1);badge.setAutoSizeTextTypeUniformWithConfiguration(8,14,1,TypedValue.COMPLEX_UNIT_SP);
        timer=text(digits,RecordLibrary.time(0,true),38,INK,true);
        pixel(timer);timer.setLetterSpacing(-.025f);timer.setMaxLines(1);
        timer.setGravity(Gravity.CENTER_VERTICAL);
        timer.setAutoSizeTextTypeUniformWithConfiguration(10,40,1,TypedValue.COMPLEX_UNIT_SP);
        timer.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(47)));
        deck=new PixelDeck(this);
        transport.addView(deck,new LinearLayout.LayoutParams(0,dp(83),1.02f));
        primary.setOnScrollChangeListener((v,x,y,oldX,oldY)->deck.scrolled());
        format=text(card,"",13,SUB,false);
        meter=new RecordViewMeter(this);card.addView(meter,-1,dp(70));top(meter,11);
        record=action(card,getString(R.string.rec_start),true,this::toggle);
        warnings=text(card,"",13,GOLD,true);top(warnings,5);
        warnings.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        catalog=box(page,false);catalog.setGravity(Gravity.TOP);
        route=text(catalog,"",14,SUB,true);
        route.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice=text(catalog,"",14,GOLD,true);top(notice,8);show(notice,false);
        advice=text(catalog,"",14,SUB,false);top(advice,6);
        if(NativeRender.available()){
            offline=action(catalog,"Из проекта .s3p",false,()->{
                if(capture==null && !checking && !grantPending && !library.busy())
                    startActivity(new Intent(this,RenderActivity.class));
            });
            leading(offline,R.drawable.ic_wave,MINT,20);top(offline,12);
        }
        stage=new MascotStage(this);catalog.addView(stage,-1,dp(136));top(stage,14);show(stage,false);
        LinearLayout files=box(catalog,false);top(files,24);
        library=new RecordViewLibrary(this,io,directory,files,state,deck);
        setContentView(desk);
        layoutDesk();update();
    }
    private ScrollView column(float width){
        ScrollView view=new ScrollView(this);
        view.setVerticalScrollBarEnabled(false);
        desk.addView(view,new LinearLayout.LayoutParams(0,-1,width));
        return view;
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);layoutDesk();
    }
    private void layoutDesk(){
        Configuration config=getResources().getConfiguration();
        int width=config.screenWidthDp;
        boolean wide=width>=620,compact=wide && config.screenHeightDp<480;
        int inset=dp(width<370 || wide && width<750?12:18);
        int edge=dp(Math.max(0,(width-1120)/2));
        desk.setPadding(edge,0,edge,0);
        if(split!=wide){
            ((ViewGroup)catalog.getParent()).removeView(catalog);
            if(wide)side.addView(catalog);else page.addView(catalog);
            split=wide;
        }
        show(side,wide);
        catalog.setPadding(wide?dp(9):0,dp(wide?18:13),wide?inset:0,dp(22));
        page.setPadding(inset,dp(compact?0:6),wide?dp(9):inset,wide?dp(12):0);
        // Keep Stop visible above the fold even for seven pairs in landscape.
        if((selector.getParent()==nav)!=compact){
            ((ViewGroup)selector.getParent()).removeView(selector);
            if(compact)nav.addView(selector,1,new LinearLayout.LayoutParams(0,-2,1));
            else page.addView(selector,1,new LinearLayout.LayoutParams(-1,-2));
        }
        if((fxPanel.getParent()==catalog)!=wide){
            ((ViewGroup)fxPanel.getParent()).removeView(fxPanel);
            if(wide)catalog.addView(fxPanel,0,new LinearLayout.LayoutParams(-1,-2));
            else page.addView(fxPanel,2,new LinearLayout.LayoutParams(-1,-2));
        }
        top(fxPanel,wide?0:8);top(route,wide && STEMS.equals(mode)?8:0);
        show(title,!compact);show(type,!compact);meter.compact(compact);
        int x=dp(compact?13:18),y=dp(compact?10:16);
        card.setBackground(PixelDeck.chassis(density(),true));card.setPadding(x,y,x,y);
        deck.getLayoutParams().height=dp(compact?58:83);deck.requestLayout();
        timer.getLayoutParams().height=dp(compact?39:47);timer.requestLayout();
        top(meter,compact?6:11);
        top(selector,compact?0:10);top(card,compact?8:14);
        top(record,compact?6:10);top(timer,compact?2:6);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putString("source",mode);state.putBoolean("fx",effects.isChecked());
        state.putBoolean("lossless",lossless);library.save(state);
    }
    private boolean withEffects(){return STEMS.equals(mode) && effects.isChecked();}
    private void help(){
        int res=USB.equals(mode)?R.string.rec_help_usb:BLE.equals(mode)?R.string.rec_help_ble:
                !withEffects()?R.string.rec_help_stems:lossless?R.string.rec_ll_help:R.string.rec_fx_help;
        new PixelDialog(this).setTitle("Запись с FM-1")
                .setMessage(getString(res)+getString(R.string.rec_help_common))
                .setPositiveButton("Понятно",null).show();
    }
    @Override protected void onStart(){
        super.onStart();visible=true;
        bound=bindService(new Intent(this,LiveService.class),connection,BIND_AUTO_CREATE);
        audio=getSystemService(AudioManager.class);
        if(audio!=null)audio.registerAudioDeviceCallback(devices,null);
        library.refresh();refreshInput();
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;
        if(afterGrant){afterGrant=false;check(true);}
    }
    @Override protected void onPause(){
        resumed=false;
        library.stopPlayer();
        // The USB access dialog for the stem endpoint temporarily pauses
        // the activity. A live take still stops as soon as it leaves view.
        if(status!=null || !STEMS.equals(mode))stopTake();
        super.onPause();
    }
    @Override protected void onStop(){
        visible=false;revision++;checking=grantPending=afterGrant=false;
        stopTake();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(audio!=null)audio.unregisterAudioDeviceCallback(devices);
        audio=null;
        if(service!=null){service.unlisten(listener);service.mixUnlisten(mix);service=null;}
        if(bound){unbindService(connection);bound=false;}
        stage.clear();super.onStop();
    }
    @Override protected void onDestroy(){
        io.shutdown();super.onDestroy();
    }
    private void select(String requested){
        if(mode.equals(requested) || capture!=null || grantPending || checking)return;
        mode=requested;status=null;availability=null;
        show(notice,false);refreshInput();
    }
    private void selectQuality(boolean pcm16){
        if(!withEffects() || lossless==pcm16 || capture!=null || grantPending || checking)return;
        lossless=pcm16;status=null;availability=null;
        show(notice,false);refreshInput();
    }
    private void refreshInput(){
        if(!visible || capture!=null || checking || grantPending || afterGrant)return;
        if(BLE.equals(mode))update();else check(false);
    }
    private void check(boolean start){
        if(!visible || capture!=null || grantPending || (start && !resumed))return;
        if(BLE.equals(mode)){
            if(start && bluetoothReason().isEmpty())begin();
            else update();
            return;
        }
        int id=++revision;
        checking=start;
        String requested=mode;
        boolean wet=withEffects(),ll=wet && lossless;
        if(start)show(notice,false);
        update();
        io.execute(()->{
            String result;
            try{result=USB.equals(requested)?UsbRecorder.availability(this):StemRecorder.availability(this,wet,ll);}
            catch(RuntimeException error){result="Не удалось проверить USB-вход FM-1.";}
            String reason=result;
            runOnUiThread(()->{
                if(!visible || revision!=id || !mode.equals(requested))return;
                checking=false;availability=reason;
                if(!start || !resumed || !reason.isEmpty() || library.busy()){update();return;}
                if(USB.equals(mode) && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                    grantPending=true;update();
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},AUDIO);
                }else begin();
            });
        });
    }
    @Override public void onRequestPermissionsResult(int id,String[] permissions,int[] results){
        super.onRequestPermissionsResult(id,permissions,results);
        if(id!=AUDIO || !grantPending)return;
        grantPending=false;
        if(results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED && visible && USB.equals(mode)){
            if(resumed)check(true);else afterGrant=true;
        }else{
            message("Для USB-входа нужен доступ к записи звука. Разреши его в настройках приложения.",true);
            update();
        }
    }
    @Override protected void onActivityResult(int id,int code,Intent data){
        super.onActivityResult(id,code,data);
        if(id!=RecordViewLibrary.CREATE)return;
        library.result(code==RESULT_OK && data!=null?data.getData():null,this::update);
        update();
    }
    private String bluetoothReason(){
        if(service==null || !service.ready || !service.live)
            return "Подключи FM-1 в режиме LIVE на главном экране.";
        if(!service.bleAudioSupported)return "Этот сеанс LIVE не поддерживает передачу звука.";
        if(service.busy || service.bleRecording)return "Сначала заверши текущую операцию LIVE.";
        return "";
    }
    private void toggle(){
        if(capture!=null){stopTake();return;}
        if(checking || grantPending || library.busy())return;
        if(!BLE.equals(mode) && !"".equals(availability)){
            // A USB device may have arrived since the last check. The
            // "check input" action can make Record available, never start it.
            availability=null;
            show(notice,false);
            check(false);
            return;
        }
        check(true);
    }
    private void begin(){
        if(!resumed || !visible || capture!=null || library.busy())return;
        if(BLE.equals(mode) && !bluetoothReason().isEmpty()){update();return;}
        show(notice,false);
        status=null;stopping=false;
        boolean wet=withEffects(),ll=wet && lossless;
        StemRecorder stems=STEMS.equals(mode)?new StemRecorder(this,wet,ll):null;
        CaptureSource input=stems!=null?stems:USB.equals(mode)?new UsbRecorder(this):new BleRecorder(service);
        capture=input;
        library.lock(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        update();
        RecordLibrarySink sink=new RecordLibrarySink(directory,ll?STEMS_LL:wet?STEMS_FX:mode,
                stems==null?null:stems::bpm,stems==null?null:stems::instruments,
                snapshot->runOnUiThread(()->received(input,snapshot)));
        try{input.start(sink);}
        catch(RuntimeException e){
            io.execute(()->sink.ended("Не удалось запустить вход FM-1."));
        }
    }
    private void stopTake(){
        if(capture==null || stopping)return;
        stopping=true;
        capture.stop();
        update();
    }
    private void received(CaptureSource input,Status snapshot){
        if(isDestroyed() || capture!=input)return;
        boolean first=status==null;
        status=snapshot;
        if(!snapshot.done){
            // The USB permission broadcast can precede onResume. onStop
            // cancels pending USB permission and every active source.
            if(!visible)stopTake();
            if(first)update();else levels();
            return;
        }
        capture=null;stopping=false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        library.lock(false);
        String error=snapshot.error;
        boolean saved=snapshot.result!=null;
        boolean incomplete=saved && withEffects() && lossless && !StemTake.lossless(snapshot.result);
        String note=incomplete?"Неполный дубль. Сохранена только проверенная часть.":
                saved?(error.isEmpty()?"Сохранено в «Моих записях».":"Доступная часть сохранена."):"";
        if(!error.isEmpty())note=error+(note.isEmpty()?"":" "+note);
        else if(!saved)note="Нет звуковых данных для сохранения.";
        message(note,incomplete || !error.isEmpty() || !saved);
        library.refresh();update();refreshInput();
    }
    private void message(String s,boolean warn){
        notice.setTextColor(warn?GOLD:MINT);notice.setText(s);show(notice,true);
    }
    private void levels(){
        int channels=withEffects()?14:STEMS.equals(mode)?10:USB.equals(mode)?2:1;
        boolean hasData=status!=null && status.rate>0;
        long ms=hasData?status.frames*1000L/status.rate:0;
        deck.recording(visible && capture!=null && !stopping && ms>0?ms:-1);
        String clock=RecordLibrary.time(ms,true);
        if(!clock.contentEquals(timer.getText()))timer.setText(clock);
        meter.levels(channels,hasData?status.peaks:null);
        String issue=hasData?RecordViewLibrary.warnings(status.clipped,status.missing,status.rate):"";
        if(!issue.contentEquals(warnings.getText()))warnings.setText(issue);
        show(warnings,!issue.isEmpty());
    }
    private void styleTab(Button b,boolean selected,boolean locked){
        b.setSelected(selected);b.setEnabled(!locked);
        b.setAlpha(!selected && locked?.5f:1f);
        b.setTextColor(selected?MINT:SUB);
        b.setBackground(ripple(selected?0xff3d346c:0,13));
    }
    private void update(){
        boolean ble=BLE.equals(mode),usb=USB.equals(mode),active=capture!=null;
        boolean locked=active || checking || grantPending;
        if(offline!=null)enable(offline,!locked && !library.busy());
        boolean wet=withEffects(),ll=wet && lossless;
        show(fxPanel,STEMS.equals(mode));effects.setEnabled(!locked);
        show(qualityTabs,wet);show(qualityHint,wet);
        qualityHint.setText(ll?R.string.rec_ll_hint:R.string.rec_fx_hint);
        qualityHint.setTextColor(ll?GOLD:VIOLET);
        styleTab(ima,!lossless,locked);styleTab(pcm,lossless,locked);
        top(route,split && STEMS.equals(mode)?8:0);
        boolean scene=!ble && visible && service!=null && service.ready && service.live &&
                service.quickSupported && !service.bleRecording;
        if(service!=null){
            if(scene)service.mixListen(mix);else service.mixUnlisten(mix);
        }
        if(!scene && stage.getVisibility()==View.VISIBLE)stage.clear();
        show(stage,scene);
        for(int i=0;i<tabs.length;i++)styleTab(tabs[i],MODES[i].equals(mode),locked);
        String reason=ble?bluetoothReason():availability;
        boolean available=reason!=null && reason.isEmpty();
        boolean formatted=status!=null && status.rate>0;
        String state=stopping?"СОХРАНЕНИЕ":active?(formatted?"ЗАПИСЬ":"ПОДКЛЮЧЕНИЕ"):
                ble?"ЧЕРНОВИК":usb?"СТЕРЕОМИКС":ll?"PCM16 USB":wet?"5 + FX USB":"ДОРОЖКИ USB";
        badge.setText(state);badge.setTextColor(active?CORAL:ble?VIOLET:MINT);
        if(usb && formatted)format.setText(getString(R.string.rec_usb_active,RecordLibrary.frequency(status.rate)));
        else if(ble)format.setText(getString(R.string.rec_ble_idle,RecordLibrary.frequency(BleIma.RATE)));
        else format.setText(usb?R.string.rec_usb_idle:ll?R.string.rec_stems_ll:wet?R.string.rec_stems_fx:R.string.rec_stems_idle);
        int action=stopping?R.string.rec_stopping:active?R.string.rec_stop:
                checking || grantPending || reason==null?R.string.rec_wait:
                !ble && !available?R.string.rec_check:R.string.rec_start;
        record.setText(action);
        int bg=active?CORAL:available?MINT:0xff44356d;
        record.setBackground(ripple(bg,13));record.setTextColor(active || available?BG:INK);
        if(active || available){
            record.setCompoundDrawablesRelative(PixelDeck.glyph(active?PixelDeck.STOP:PixelDeck.REC,
                    active?0xff551632:0xffcd1962,dp(21)),null,null,null);
            record.setCompoundDrawablePadding(dp(7));
        }else leading(record,ble?R.drawable.ic_bluetooth:R.drawable.trainer_retry,SUB,18);
        enable(record,active?!stopping:!locked && !library.busy() && reason!=null && (!ble || available));
        String text=active?(formatted?status.details:"Проверяем сигнал FM-1…"):
                reason==null?getString(R.string.rec_wait):!available?reason:
                ble?"LIVE подключён. На FM-1 нажми HOME.":"FM-1 подключён по USB.";
        route.setText(text);route.setTextColor(active || available?MINT:INK);
        String hint=active?(wet?"Оставь экран открытым. После STOP на FM-1 дождись затухания эффектов и останови запись здесь.":
                "Оставь этот экран открытым. При выходе запись остановится."):
                usb?"HOME → AUDIO → USB AUDIO. Выбери MASTER для готового микса или FULL до мастера.":
                ble?"Звук с потерями. Нужна прошивка LIVE с поддержкой записи и MTU от 119 байт.":
                ll?getString(R.string.rec_ll_warning):
                wet?"Нужна прошивка S3M2. К пяти дорожкам добавятся два файла с общими эффектами без прямого сигнала.":
                "Нужна экспериментальная прошивка. Запись без общих эффектов и мастера.";
        if(!active && usb && available && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            hint="Android запросит доступ к микрофону для USB. Записывается только вход FM-1.";
        if(!active && formatted && !status.details.isEmpty())hint=status.details;
        advice.setText(hint);
        levels();
    }
}
