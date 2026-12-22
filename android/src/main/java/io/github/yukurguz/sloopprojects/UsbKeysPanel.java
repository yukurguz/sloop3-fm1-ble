// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.widget.*;
import java.util.ArrayList;
import java.util.function.IntConsumer;
import static io.github.yukurguz.sloopprojects.Studio.*;
import static io.github.yukurguz.sloopprojects.UsbKeysMidi.*;

/** A pending USB input is used for setup only. Cancel leaves the current
 * source alone. Pressing Apply persists geometry but never authorisation. */
final class UsbKeysPanel {
    private final Studio a;
    private final Setup keys;
    private final boolean en;
    private final String title,prefix;
    private final Runnable apply,cancel;
    private final IntConsumer filter;
    private final SharedPreferences prefs;
    private final int[] deltas={-12,-1,1,12};
    private final Button[] shifts=new Button[4];
    private AlertDialog dialog,menu;
    private LinearLayout board;
    private Button channel,layout,preset,learn,zone;
    private TextView status;
    private CheckBox confirm;
    private boolean applied;

    UsbKeysPanel(Studio host,Setup setup,boolean english,String name,int port,Runnable accept,Runnable dismiss,
            IntConsumer listen){
        a=host;keys=setup;en=english;title=name;apply=accept;cancel=dismiss;
        filter=listen;
        // Android assigns a new runtime ID after reconnect. Keep calibration
        // by model/port, with no serial number or automatic device selection.
        String label=name.replaceFirst(" · #[0-9]+ / "," / ");
        prefix="v1/"+Integer.toHexString(label.hashCode())+"/"+port+"/";
        prefs=a.getSharedPreferences("usb_keyboard",Context.MODE_PRIVATE);
        keys.range(prefs.getInt(prefix+"low",53),prefs.getInt(prefix+"high",79));
        int root=prefs.getInt(prefix+"zone",keys.origin);
        if(keys.zone(root))keys.origin=root;
        int ch=prefs.getInt(prefix+"channel",0);
        int mode=prefs.getInt(prefix+"mode",KEYS);
        if(ch>=0 && ch<16)keys.channel=ch;
        if(mode>=KEYS && mode<=PADS)keys.mode=mode;
        filter.accept(keys.channel);
    }
    private String tr(String ru,String english){return en?english:ru;}
    static String span(int low,int high){return TrainerLayout.name(low,0)+" – "+TrainerLayout.name(high,0);}
    private Button row(LinearLayout group,Runnable click){
        Button b=a.action(group,"",false,click);
        b.setBackground(a.ripple(DIM,8));a.top(b,5);
        return b;
    }
    private void options(String heading,String[] labels,IntConsumer select){
        menu=new PixelDialog(a).setTitle(heading).setItems(labels,(d,i)->{
            if(dialog==null || !dialog.isShowing())return;
            keys.cancelLearn();
            select.accept(i);filter.accept(keys.channel);refresh();
        }).setNegativeButton(tr("Отмена","Cancel"),null).show();
    }
    private String[] modes(){
        return new String[]{tr("Клавиши","Keys"),tr("Ударные · GM","Drums · GM"),tr("Ударные · PADS","Drums · PADS")};
    }
    private void chooseLayout(){
        options(tr("Раскладка MIDI","MIDI layout"),modes(),i->{
            if((i==KEYS)!=(keys.mode==KEYS))keys.channel=i==KEYS?0:9;
            keys.mode=i;
        });
    }
    private void chooseChannel(){
        String[] list=new String[16];
        for(int i=0;i<16;i++){
            list[i]=tr("Канал ","Channel ")+(i+1);
            if(i<4)list[i]+=" · FM-1 "+tr("дорожка ","track ")+(i+1);
            if(i==9)list[i]+=" · FM-1 "+tr("ударные","drums");
        }
        options(tr("Только один канал","One channel only"),list,i->keys.channel=i);
    }
    private void choosePreset(){
        String[] list=new String[PRESETS.length];
        for(int i=0;i<list.length;i++){
            int n=PRESETS[i][0],lo=PRESETS[i][1];
            list[i]=n+(n==27?" · FM-1":"")+" · "+span(lo,lo+n-1);
        }
        options(tr("Количество клавиш","Key count"),list,keys::preset);
    }
    private void chooseZone(){
        ArrayList<Integer> starts=new ArrayList<>();
        ArrayList<String> names=new ArrayList<>();
        for(int f=5;f<=101;f+=12)if(keys.zone(f)){
            starts.add(f);
            names.add(span(f,f+26)+(keys.low>f || keys.high<f+26?" · OCT":""));
        }
        options(tr("Зона FM-1 · 27 клавиш","FM-1 zone · 27 keys"),
                names.toArray(new String[0]),i->keys.origin=starts.get(i));
    }
    void show(){
        ScrollView view=new ScrollView(a);
        LinearLayout root=a.box(null,false);view.addView(root);
        int pad=a.dp(14);root.setPadding(pad,a.dp(4),pad,a.dp(8));
        a.text(root,title,14,GOLD,true);
        TextView tips=a.text(root,tr(
                "На FM-1 выбери MIDI OUT KEYS. Отключи ARP, CHORD, преобразование нот и эхо. OUT SEQ передаёт и секвенсор. Его ноты на том же канале неотличимы от игры руками.",
                "On FM-1 use MIDI OUT KEYS. Disable ARP, CHORD, note mapping and echo. OUT SEQ also sends the sequencer. Its notes on this channel cannot be identified separately."),14,SUB,false);
        a.top(tips,5);
        layout=row(root,this::chooseLayout);
        channel=row(root,this::chooseChannel);
        board=a.box(root,false);
        preset=row(board,this::choosePreset);
        LinearLayout adjust=a.box(board,true);
        for(int i=0;i<deltas.length;i++){
            int delta=deltas[i];
            if(i>0)a.gap(adjust,3);
            Button shift=row(adjust,()->{keys.shift(delta);refresh();});
            shifts[i]=shift;a.weight(shift);a.top(shift,5);
            shift.setText((delta>0?"+":"−")+Math.abs(delta));
            shift.setPadding(0,0,0,0);
            shift.setContentDescription(shift.getText()+tr(" полутонов"," semitones"));
        }
        learn=row(board,()->{
            if(keys.learning)keys.cancelLearn();else keys.learn();
            refresh();
        });
        learn.setTextColor(MINT);
        zone=row(board,this::chooseZone);zone.setTextColor(VIOLET);
        status=a.text(root,"",14,INK,false);a.top(status,8);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        confirm=new CheckBox(a);
        confirm.setText(tr("Только ручная игра. На FM-1 включён OUT KEYS.",
                "Manual input only. On FM-1, OUT KEYS is selected."));
        confirm.setButtonTintList(null);confirm.setButtonDrawable(new PixelSkin.Check(a.density()));
        confirm.setTextSize(14);confirm.setTextColor(GOLD);confirm.setMinHeight(a.dp(48));
        confirm.setPaddingRelative(a.dp(7),a.dp(5),0,a.dp(5));root.addView(confirm,-1,-2);
        dialog=new PixelDialog(a).setTitle("USB MIDI").setView(view)
                .setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(tr("Применить","Apply"),(d,i)->commit()).create();
        dialog.setOnDismissListener(d->{if(!applied)cancel.run();});
        dialog.show();
        confirm.setOnCheckedChangeListener((v,on)->refresh());
        refresh();
    }
    void note(int pitch){
        if(!keys.learning){
            status.setText(TrainerLayout.name(pitch,0)+" · MIDI "+pitch+
                    (keys.index(keys.channel,pitch)<0?tr(" · вне зоны"," · outside zone"):""));
            return;
        }
        keys.press(pitch);
        refresh();
        if(!keys.learning)status.setText(tr("Диапазон определён · ","Range learned · ")+span(keys.low,keys.high));
    }
    private void refresh(){
        channel.setText(tr("Канал ","Channel ")+(keys.channel+1));
        layout.setText(modes()[keys.mode]);
        a.show(board,keys.mode==KEYS);
        preset.setText(keys.size()+" · "+span(keys.low,keys.high));
        for(int i=0;i<shifts.length;i++)a.enable(shifts[i],
                !keys.learning && Setup.valid(keys.low+deltas[i],keys.high+deltas[i]));
        learn.setText(keys.learning?tr("Отменить замер","Cancel learning"):tr("По крайним клавишам","Learn end keys"));
        zone.setText(tr("Зона · ","Zone · ")+span(keys.origin,keys.origin+26));
        String message;
        if(keys.mode!=KEYS)message=tr("Проверь раскладку барабанов GM или PADS. На FM-1 ударные идут по каналу 10.",
                "Match the GM or PADS drum map. FM-1 sends drums on channel 10.");
        else if(keys.tooShort)message=tr("Нужно не меньше 12 клавиш. Повтори обе границы.",
                "At least 12 keys. Try both end keys again.");
        else if(keys.learning)message=keys.first<0?tr("Нажми крайнюю левую клавишу.","Press the lowest key."):
                TrainerLayout.name(keys.first,0)+tr(" · теперь крайнюю правую."," · now press the highest key.");
        else message=tr("На экране 27 клавиш. Для нот вне исходного диапазона следуй подсказке OCT от положения при замере.",
                "The screen shows 27 keys. OCT offsets are relative to your calibrated octave.");
        status.setText(message);
        a.enable(dialog.getButton(DialogInterface.BUTTON_POSITIVE),confirm.isChecked() && !keys.learning);
    }
    private void commit(){
        if(!confirm.isChecked() || keys.learning)return;
        prefs.edit().putInt(prefix+"channel",keys.channel).putInt(prefix+"mode",keys.mode)
                .putInt(prefix+"low",keys.low).putInt(prefix+"high",keys.high)
                .putInt(prefix+"zone",keys.origin).apply();
        applied=true;apply.run();
    }
    void dismiss(){
        if(menu!=null)menu.dismiss();
        if(dialog!=null)dialog.dismiss();
    }
}
