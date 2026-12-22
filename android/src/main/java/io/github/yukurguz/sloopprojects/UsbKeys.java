// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.AlertDialog;
import android.content.Context;
import android.media.midi.*;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import static io.github.yukurguz.sloopprojects.UsbKeysMidi.*;

/** Foreground, input-only, physical USB MIDI. A device's OUTPUT is our input.
 * No input ports, MIDI writes, USB interface claims or BLE operations. */
final class UsbKeys {
    interface Listener {
        void edge(int key,boolean down,int whenMs);
        void reset(int mask);
        void lost(String reason);
        default void notice(String message){}
    }

    private final Studio host;
    private final Listener listener;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private Session selected,draft;
    private AlertDialog picker;
    private boolean playing;
    private int held;
    private String outside="";

    UsbKeys(Studio host,Listener listener){this.host=host;this.listener=listener;}
    private boolean en(){return host.getSharedPreferences("practice",Context.MODE_PRIVATE).getBoolean("english",false);}
    private String tr(String ru,String eng){return en()?eng:ru;}
    private boolean alive(){return !host.isFinishing() && !host.isDestroyed();}
    private void toast(String message){if(alive())Toast.makeText(host,message,Toast.LENGTH_LONG).show();}
    boolean enabled(){return selected!=null;}
    int base(){return selected==null?53:selected.setup.base();}
    int held(){return held;}
    String label(){
        if(!enabled())return "USB MIDI";
        Setup k=selected.setup;
        String keys=k.mode==KEYS?UsbKeysPanel.span(k.origin,k.origin+26):k.mode==GM?"GM":"PADS";
        return "USB · "+tr("канал ","CH ")+(k.channel+1)+" · "+keys;
    }
    String hint(){return hint(0);}
    String hint(int target){
        if(!enabled() || !playing)return "";
        Setup k=selected.setup;
        int octave=k.octave(target);
        if(octave==UNREACHABLE)return tr("Для этого аккорда нужна другая зона.","Choose a different zone for this chord.");
        if(octave!=0)return tr("От калибровки ","From calibration ")+"OCT"+(octave>0?"+":"−")+" ×"+Math.abs(octave);
        if(!outside.isEmpty())return outside;
        if(k.mode==KEYS && (k.low>k.origin || k.high<k.origin+26) && target!=0)
            return tr("Исходная октава · OCT 0","Calibrated octave · OCT 0");
        return "";
    }
    String begin(Lesson lesson){
        end();
        if(selected==null)return tr("Сначала выбери вход USB MIDI.","Choose a USB MIDI input first.");
        Setup k=selected.setup;
        if(!"free".equals(lesson.kind) && "drums".equals(lesson.kind)!=(k.mode!=KEYS))
            return k.mode==KEYS?tr("Выбери для USB ударные GM или PADS.","Choose GM or PADS drums in USB settings."):
                    tr("Для урока выбери мелодический режим USB.","Choose melodic USB keys for this lesson.");
        if(!k.possible(lesson))return tr("Аккорд не помещается. Выбери другую зону USB или экран.",
                "The chord does not fit. Change the USB zone or use the screen.");
        held=selected.snapshot();
        playing=true;
        return null;
    }
    void end(){playing=false;held=0;outside="";}
    void close(){
        end();
        if(picker!=null){picker.dismiss();picker=null;}
        Session pending=draft,current=selected;
        draft=selected=null;
        if(pending!=null)pending.stop();
        if(current!=null)current.stop();
    }

    @SuppressWarnings("deprecation")
    private static Collection<MidiDeviceInfo> devices(MidiManager manager){
        if(Build.VERSION.SDK_INT>=33)return manager.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM);
        return Arrays.asList(manager.getDevices());
    }
    private static final class Source {
        final MidiDeviceInfo info;
        final int port;
        final String title;
        Source(MidiDeviceInfo info,int port,String title){
            this.info=info;this.port=port;this.title=title;
        }
    }
    private static void sources(MidiDeviceInfo info,ArrayList<Source> result){
        if(info.getType()!=MidiDeviceInfo.TYPE_USB)return;
        String product=info.getProperties().getString(MidiDeviceInfo.PROPERTY_PRODUCT);
        String name=info.getProperties().getString(MidiDeviceInfo.PROPERTY_NAME);
        String label=product==null || product.trim().isEmpty()?name:product;
        if(label==null || label.trim().isEmpty())label="USB MIDI";
        for(MidiDeviceInfo.PortInfo port:info.getPorts()){
            if(port.getType()!=MidiDeviceInfo.PortInfo.TYPE_OUTPUT)continue;
            String path=(label+" "+name+" "+port.getName()).toLowerCase(Locale.ROOT).replaceAll("[ _-]","");
            if(path.contains("loopback") || path.contains("loopmidi") || path.contains("sloop3update"))continue;
            int index=port.getPortNumber();
            String title=label+" · #"+info.getId()+" / "+(index+1);
            if(port.getName()!=null && !port.getName().trim().isEmpty())title+=" · "+port.getName();
            result.add(new Source(info,index,title));
        }
    }
    void configure(Runnable applied){
        if(!alive() || draft!=null || picker!=null)return;
        MidiManager manager=host.getSystemService(MidiManager.class);
        ArrayList<Source> ports=new ArrayList<>();
        try{
            if(manager!=null)for(MidiDeviceInfo info:devices(manager))sources(info,ports);
        }catch(RuntimeException e){
            toast(tr("Не удалось прочитать список MIDI.","Could not enumerate MIDI devices."));
            return;
        }
        PixelDialog dialog=new PixelDialog(host);
        dialog.setTitle(tr("Вход USB MIDI","USB MIDI input"));
        dialog.setNegativeButton(tr("Отмена","Cancel"),null);
        if(ports.isEmpty()){
            dialog.setMessage(tr("Подключи включённую клавиатуру кабелем OTG. Для FM-1 нужен музыкальный режим, MIDI OUT KEYS. Виртуальные порты и BLE исключены.",
                    "Connect a powered keyboard by USB OTG. Use music mode and MIDI OUT KEYS on FM-1. Virtual and BLE inputs are excluded."));
            if(manager!=null)dialog.setPositiveButton(tr("Обновить","Refresh"),(d,w)->{
                if(picker==d){picker=null;configure(applied);}
            });
        }else{
            String[] labels=new String[ports.size()];
            for(int i=0;i<labels.length;i++)labels[i]=ports.get(i).title;
            dialog.setItems(labels,(d,i)->{
                if(!alive() || picker!=d)return;
                Session attempt=new Session(manager,ports.get(i),applied);
                draft=attempt;
                attempt.open();
            });
        }
        picker=dialog.show();
        picker.setOnDismissListener(d->{if(picker==d)picker=null;});
    }
    private static void quietClose(Closeable port){
        if(port!=null)try{port.close();}catch(IOException | RuntimeException ignored){}
    }
    private final class Session extends MidiManager.DeviceCallback {
        final MidiManager manager;
        final Source source;
        final Runnable applied;
        final Setup setup=new Setup();
        final String gone=tr("Связь с USB MIDI прервана. Выбери вход заново.",
                "USB MIDI disconnected. Choose an input again.");
        final Runnable timeout=()->fail(gone);
        final Gate gate=new Gate(ui::post,this::event,()->fail(tr(
                "Слишком много MIDI-событий. Ввод остановлен.","MIDI backlog. Input stopped.")));
        final MidiReceiver receiver=new MidiReceiver(){
            @Override public void onSend(byte[] data,int start,int count,long timestamp){
                gate.read(data,start,count,timestamp==0?System.nanoTime():timestamp);
            }
            @Override public void onFlush(){gate.flush(System.nanoTime());}
        };
        MidiDevice device;
        MidiOutputPort input;
        UsbKeysPanel panel;
        boolean registered,stopped;
        Session(MidiManager manager,Source source,Runnable applied){
            this.manager=manager;this.source=source;this.applied=applied;
        }
        @SuppressWarnings("deprecation")
        void open(){
            try{
                if(Build.VERSION.SDK_INT>=33)manager.registerDeviceCallback(
                        MidiManager.TRANSPORT_MIDI_BYTE_STREAM,ui::post,this);
                else manager.registerDeviceCallback(this,ui);
                registered=true;
                ui.postDelayed(timeout,6000);
                manager.openDevice(source.info,this::opened,ui);
            }catch(RuntimeException e){fail(gone);}
        }
        private void opened(MidiDevice d){
            ui.removeCallbacks(timeout);
            if(stopped || draft!=this){quietClose(d);return;}
            device=d;
            if(!alive() || d==null){fail(gone);return;}
            try{
                input=d.openOutputPort(source.port);
                if(input==null){fail(gone);return;}
                input.connect(receiver);
            }catch(RuntimeException error){fail(gone);return;}
            panel=new UsbKeysPanel(host,setup,en(),source.title,source.port,this::activate,this::cancel,gate::filter);
            panel.show();
        }
        int snapshot(){return gate.fence(setup,System.nanoTime());}
        private void activate(){
            if(stopped || draft!=this || !alive()){cancel();return;}
            Session previous=selected;
            end();
            draft=null;selected=this;panel=null;
            if(previous!=null)previous.stop();
            applied.run();
        }
        void cancel(){if(draft==this){draft=null;stop();}}
        @Override public void onDeviceRemoved(MidiDeviceInfo info){
            if(source.info.getId()==info.getId())fail(gone);
        }
        private void fail(String reason){
            if(stopped)return;
            boolean current=selected==this;
            if(current){end();selected=null;}
            if(draft==this)draft=null;
            stop();
            if(!alive())return;
            if(current)listener.lost(reason);else toast(reason);
        }
        void stop(){
            if(stopped)return;
            stopped=true;gate.close();ui.removeCallbacks(timeout);
            if(panel!=null){panel.dismiss();panel=null;}
            if(registered)try{manager.unregisterDeviceCallback(this);}catch(RuntimeException ignored){}
            if(input!=null)try{input.disconnect(receiver);}catch(RuntimeException ignored){}
            quietClose(input);quietClose(device);
        }
        private void event(int channel,int pitch,boolean down,long when){
            if(stopped || (channel>=0 && channel!=setup.channel))return;
            if(panel!=null){
                if(pitch>=0 && down)panel.note(pitch);
                return;
            }
            if(!playing || selected!=this)return;
            if(pitch<0){
                outside="";
                held=snapshot();
                listener.reset(held);
                return;
            }
            int index=setup.index(channel,pitch);
            if(index<0){
                if(down && setup.mode==KEYS){
                    outside=TrainerLayout.name(pitch,0)+tr(" · вне зоны · "," · outside zone · ")+
                            (pitch<setup.origin?"OCT+":"OCT−");
                    listener.notice(outside);
                }
                return;
            }
            outside="";
            int bit=1<<index;
            if(((held&bit)!=0)==down)return;
            if(down)held|=bit;else held&=~bit;
            listener.edge(index,down,(int)(when/1000000L));
        }
    }
}
