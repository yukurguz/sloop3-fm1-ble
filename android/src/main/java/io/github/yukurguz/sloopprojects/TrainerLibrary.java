// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** Recycled rows keep long SMK and MIDI catalogues light. */
final class TrainerLibrary extends BaseAdapter {
    private static final String[] GROUPS={"Все","Ноты","Аккорды","Две руки","Мелодии","Ударные","MIDI"};
    private static final String[] EN_GROUPS={"All","Notes","Chords","Two hands","Melodies","Drums","MIDI"};
    private final TrainerActivity a;
    private final List<Lesson> shown=new ArrayList<>();
    private final List<String> stages=new ArrayList<>();
    private final Button[] groups=new Button[GROUPS.length];
    private List<Lesson> all;
    private ListView rows;
    private Button phone,radio,usb,pick;
    private TextView count,empty,usbInfo;
    private int group,first,offset;
    private String query="",section="";
    private boolean connected,wireless,explicitInput,wide;

    TrainerLibrary(TrainerActivity a){this.a=a;}

    static void compositions(Studio host,LinearLayout row,boolean en){
        int n=BundledMusic.count(host);
        if(n==0){
            Button add=host.action(row,en?"Google Drive":"Google Диск",false,
                    ()->host.startActivity(new Intent(host,DriveActivity.class)));
            host.weight(add);add.setTextColor(MINT);
            add.setBackground(host.ripple(0xff193d47,12));
            host.leading(add,R.drawable.ic_folder,MINT,18);
            return;
        }
        String count=String.format(en?Locale.US:Locale.forLanguageTag("ru"),"%,d",n);
        Button songs=host.action(row,(en?"Songs":"Композиции")+" · "+count,false,
                ()->host.startActivity(new Intent(host,MusicFolderActivity.class).putExtra("bundled",true)));
        host.weight(songs);songs.setTextSize(14);songs.setTextColor(MINT);
        songs.setPadding(host.dp(6),host.dp(5),host.dp(6),host.dp(5));
        songs.setBackground(host.ripple(0xff193d47,12));
        host.leading(songs,R.drawable.ic_wave,MINT,18);
    }

    void savePosition(){
        if(rows==null)return;
        first=rows.getFirstVisiblePosition();
        offset=rows.getChildCount()==0?0:rows.getChildAt(0).getTop();
        rows.setAdapter(null);rows=null;
    }
    private static int category(String s){
        switch(s){
            case "notes":return 1;
            case "chords":return 2;
            case "bass":case "hold":case "walk":return 3;
            case "melody":return 4;
            case "drums":return 5;
            default:return 6;
        }
    }
    void open(List<Lesson> lessons,boolean paired,String message){
        savePosition();
        if(!lessons.isEmpty() && lessons.get(0).id.startsWith("midi/")
                && (all==null || all.isEmpty() || all.get(0)!=lessons.get(0))){
            query=section="";first=offset=0;group=6;
        }
        all=lessons;
        if(!explicitInput || !paired)wireless=paired;
        connected=paired;
        Set<String> names=new LinkedHashSet<>();
        int completed=0;
        for(Lesson item:all){
            names.add(item.stage);
            if(item.best>=0)completed++;
        }
        stages.clear();stages.add(a.english()?"All stages":"Все этапы");stages.addAll(names);
        if(!names.contains(section))section="";
        boolean split=TrainerScreen.wide(a);
        if(wide!=split && first==0)offset=0;
        wide=split;
        LinearLayout root=TrainerScreen.page(a,()->open(lessons,paired,message));
        int inset=a.dp(split?12:14);
        LinearLayout bar=a.box(root,true);
        bar.setBackgroundColor(0xda17102f);
        bar.setPadding(a.dp(2),a.dp(4),a.dp(4),a.dp(4));
        boolean song=a.song()!=null,en=a.english();
        a.iconButton(bar,song?(en?"Songs":"К композициям"):(en?"Back":"Назад"),R.drawable.trainer_back,INK,a::finish);
        TextView title=a.heading(bar,song?(en?"Practice phrases":"Разбор по фразам"):(en?"Practice":"Тренажёр"),20);a.weight(title);
        if(!song){
            Button language=a.action(bar,en?"EN":"RU",false,()->{
                section="";first=offset=0;a.language();
            });
            language.setContentDescription("Язык уроков");language.setTextColor(MINT);
            language.setMinimumWidth(a.dp(48));language.setBackground(a.ripple(PANEL,8));
            if(MissionActivity.available(a)){
                Button missions=a.iconButton(bar,"Миссии",R.drawable.trainer_trophy,GOLD,a::missions);
                missions.setTooltipText("Миссии");
            }
        }
        rows=new ListView(a);
        rows.setDivider(null);rows.setItemsCanFocus(true);
        rows.setVerticalScrollBarEnabled(false);rows.setSelector(android.R.color.transparent);
        LinearLayout columns=a.box(root,true);
        columns.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout head=a.box(null,false);
        head.setPadding(inset,0,inset,0);head.setFocusableInTouchMode(true);
        rows.addHeaderView(head,null,false);
        LinearLayout dashboard=head;
        if(split){
            ScrollView left=new ScrollView(a);
            columns.addView(left,new LinearLayout.LayoutParams(0,-1,.46f));
            dashboard=a.box(null,false);left.addView(dashboard);
            dashboard.setPadding(inset,0,a.dp(2),a.dp(12));
        }
        columns.addView(rows,new LinearLayout.LayoutParams(0,-1,split?.54f:1));
        LinearLayout card=a.box(dashboard,false);card.setBackground(SignalArt.panel(a.density(),false));
        card.setClipToOutline(true);card.setPadding(inset,a.dp(11),inset,a.dp(12));
        int n=Math.max(1,all.size()),pct=100*completed/n;
        String rank=PracticeStats.rank(a,en);
        LinearLayout hero=a.box(card,true);
        LinearLayout level=a.box(hero,false);a.weight(level);
        TextView badge=a.text(level,song?(en?"SONG":"КОМПОЗИЦИЯ"):PracticeStats.hint(a,en),14,GOLD,true);a.pixel(badge);
        TextView rankLabel=a.heading(level,song?a.song():rank,song?18:split?21:23);a.top(rankLabel,2);
        int jewel=a.dp(split?52:62);
        hero.addView(new TrainerScreen.Rune(a,pct>=60?PINK:pct>=20?VIOLET:MINT),jewel,jewel);
        LinearLayout completion=a.box(card,true);a.top(completion,2);
        String done=song?(en?"Phrases  ":"Фразы  ")+completed+" / "+all.size():en?
                "Completed  "+completed+" / "+all.size():a.getString(R.string.trainer_completed,completed,all.size());
        TextView progress=a.text(completion,done,13,MINT,true);
        a.weight(progress);
        a.pixel(a.text(completion,a.getString(R.string.trainer_percent,pct),14,GOLD,true));
        ProgressBar fill=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        // ListView attaches its header after Studio has decorated the root.
        fill.setProgressDrawable(new PixelSkin.Gauge(a.density(),false));
        fill.setMax(n);fill.setProgress(completed);
        card.addView(fill,new LinearLayout.LayoutParams(-1,a.dp(10)));a.top(fill,4);
        if(!song){
            card.setOnClickListener(v->a.stats());
            card.setContentDescription((en?"Progress · ":"Прогресс · ")+rank+" · "+done);
        }else if(!a.studyNote().isEmpty()){
            TextView study=a.text(dashboard,a.studyNote(),14,INK,false);a.top(study,8);
        }
        LinearLayout input=a.box(dashboard,true);a.top(input,10);
        input.setBackground(a.frame(PANEL,0xff5b487c));input.setPadding(a.dp(3),a.dp(3),a.dp(3),a.dp(3));
        phone=a.action(input,en?"Screen":"Экран",false,()->choose(false));a.weight(phone);
        radio=a.action(input,"FM-1",false,()->choose(true));a.weight(radio);
        usb=a.action(input,"USB",false,()->a.usbConfigure(()->{
            wireless=false;explicitInput=true;chooseSource();
        }));a.weight(usb);
        for(Button b:new Button[]{phone,radio,usb}){
            b.setTextSize(14);b.setPadding(a.dp(3),a.dp(6),a.dp(3),a.dp(6));
        }
        usbInfo=a.text(dashboard,"",13,MINT,true);a.top(usbInfo,5);
        chooseSource();
        if(message!=null && !message.isEmpty()){
            TextView note=a.text(dashboard,message,14,SUB,false);a.top(note,8);
        }
        if(song){
            shown.clear();shown.addAll(lessons);
            int next=0;
            while(next<shown.size() && shown.get(next).best>=0)next++;
            int resume=next==shown.size()?0:next;
            String action=next==shown.size()?(en?"Play again":"Повторить"):
                    completed>0?(en?"Continue":"Продолжить"):(en?"Start":"Начать");
            Button go=a.action(dashboard,action+"  ·  "+(en?"Phrase ":"Фраза ")+(resume+1),
                    true,()->a.select(shown.get(resume),wireless));
            a.leading(go,R.drawable.trainer_play,DARK,18);a.top(go,10);
            if(shown.size()>1){
                Button longer=a.action(dashboard,en?"Full melody or sections":"Целиком или по частям",
                        false,()->a.sequence(wireless));
                a.top(longer,6);longer.setTextColor(MINT);
                a.leading(longer,R.drawable.ic_wave,MINT,18);
            }
            Button edit=a.action(dashboard,en?"A–B · Voice and loop":"A–B · Партия и повтор",
                    false,()->a.editor(wireless,-1));
            a.top(edit,6);a.leading(edit,R.drawable.trainer_retry,GOLD,18);
            a.gap(dashboard,10);
            displayRows(root);
            return;
        }
        LinearLayout songs=a.box(dashboard,true);a.top(songs,10);
        compositions(a,songs,en);
        LinearLayout launch=a.box(dashboard,true);a.top(launch,10);
        boolean jam=SchoolActivity.available(a);
        Button free=a.action(launch,jam?(en?"Jam":"Джем"):(en?"Free play":"Свободная игра"),true,
                ()->{if(jam)a.jam();else a.freePlay(wireless);});a.weight(free);
        if(a.getResources().getConfiguration().screenWidthDp>=(split?790:380))a.leading(free,R.drawable.trainer_keys,DARK,19);
        a.gap(launch,8);
        Button midi=a.action(launch,NativeRender.available()?"MIDI / S3P":"MIDI",false,a::importMidi);
        a.leading(midi,R.drawable.ic_add,MINT,18);midi.setBackground(a.ripple(PANEL,12));
        midi.setContentDescription(midi.getText());
        LinearLayout modes=a.box(dashboard,true);a.top(modes,6);
        if(jam){
            Button play=a.action(modes,en?"Free play":"Свободная игра",false,()->a.freePlay(wireless));
            a.weight(play);play.setTextSize(13);a.gap(modes,6);
        }
        String mode=a.adaptive()?(en?"Any octave":"Любая октава"):(en?"Match lights":"По подсветке");
        Button adapt=a.action(modes,mode,false,a::toggleAdaptive);a.weight(adapt);adapt.setTextSize(13);
        adapt.setTextColor(a.adaptive()?MINT:INK);
        adapt.setTooltipText(en?"Octave matching for compatible exercises":"Сверка октав в подходящих упражнениях");
        LinearLayout tools=a.box(head,true);a.top(tools,split?0:12);
        LinearLayout field=a.box(tools,true);a.weight(field);field.setBackground(a.frame(PANEL,0xff5b487c));
        EditText find=a.input(en?"Find a lesson":"Найти урок");find.setText(query);find.setSelection(query.length());
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        a.leading(find,R.drawable.ic_search,SUB,19);
        field.addView(find,new LinearLayout.LayoutParams(0,-2,1));
        Button erase=a.iconButton(field,"Очистить поиск",R.drawable.ic_close,SUB,()->find.setText(""));
        a.show(erase,!query.isEmpty());
        HorizontalScrollView rail=new HorizontalScrollView(a);
        rail.setHorizontalScrollBarEnabled(false);head.addView(rail,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout filters=a.box(null,true);rail.addView(filters);a.top(rail,6);
        for(int i=0;i<GROUPS.length;i++){
            int g=i;
            groups[i]=a.action(filters,en?EN_GROUPS[i]:GROUPS[i],false,()->{group=g;filter();});
            groups[i].setTextSize(14);groups[i].setPadding(a.dp(10),0,a.dp(10),0);
            groups[i].setTextColor(SUB);groups[i].setBackgroundResource(R.drawable.tab);
        }
        if(group>0)rail.post(()->rail.scrollTo(groups[group].getLeft()-a.dp(24),0));
        a.gap(head,5);a.rule(head,0);
        LinearLayout sub=a.box(split?tools:head,true);
        if(split){
            sub.setLayoutParams(new LinearLayout.LayoutParams(0,-2,.82f));
            sub.setPadding(a.dp(12),0,0,0);
        }
        pick=a.action(sub,"Все этапы",false,this::stageDialog);a.weight(pick);
        pick.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        pick.setPadding(0,0,0,0);pick.setTextSize(14);a.truncate(pick,2);
        pick.setCompoundDrawables(null,null,a.icon(R.drawable.trainer_expand,SUB,20),null);
        count=a.text(sub,"",14,GOLD,true);a.pixel(count);count.setPadding(a.dp(8),0,0,0);
        empty=a.text(head,en?"No matches. Change your search or stage.":"Ничего не найдено. Измени запрос или выбери другой этап.",15,SUB,false);
        empty.setPadding(0,a.dp(20),0,a.dp(20));
        head.requestFocus();
        find.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable e){
                query=e.toString();a.show(erase,!query.isEmpty());filter();
            }
        });
        filter();
        displayRows(root);
    }
    private void displayRows(LinearLayout root){
        rows.setAdapter(this);
        rows.setOnItemClickListener((parent,v,position,id)->{
            int which=position-1;
            if(which>=0 && which<shown.size())a.select(shown.get(which),wireless);
        });
        a.setContentView(root);
        if(first!=0 || offset!=0)rows.setSelectionFromTop(Math.min(first,shown.size()),offset);
    }
    private void choose(boolean useRadio){
        if(useRadio && !connected){
            Toast.makeText(a,"Сначала подключи FM-1 в режиме LIVE на главном экране",Toast.LENGTH_LONG).show();
            return;
        }
        a.usbClose();wireless=useRadio;explicitInput=true;chooseSource();
    }
    private void chooseSource(){
        for(Button b:new Button[]{phone,radio,usb}){
            boolean selected=a.usbEnabled()?b==usb:(b!=usb && (b==radio)==wireless);
            int tone=selected?MINT:SUB;
            b.setSelected(selected);b.setTextColor(tone);
            b.setBackground(a.ripple(selected?0xff22414c:0,11));
            if(b!=usb)a.leading(b,b==radio?R.drawable.ic_bluetooth:R.drawable.trainer_phone,tone,16);
        }
        a.show(usbInfo,a.usbEnabled());usbInfo.setText(a.usbEnabled()?a.usbName():"");
        radio.setAlpha(connected?1f:.65f);
        radio.setContentDescription(connected?(a.english()?"Play on FM-1":"Игра на FM-1"):(a.english()?"FM-1 disconnected":"FM-1 не подключён"));
    }
    private void stageDialog(){
        int current=section.isEmpty()?0:stages.indexOf(section);
        new PixelDialog(a).setTitle(a.english()?"Stage":"Этап обучения").setSingleChoiceItems(stages.toArray(new String[0]),current,(d,i)->{
            section=i==0?"":stages.get(i);filter();d.dismiss();
        }).setNegativeButton(a.english()?"Cancel":"Отмена",null).show();
    }
    private void filter(){
        String q=query.trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for(Lesson item:all){
            if(group==6?!item.id.startsWith("midi/"):group!=0 && category(item.kind)!=group)continue;
            if(!section.isEmpty() && !item.stage.equals(section))continue;
            if(!q.isEmpty() && !(item.title+" "+item.stage+" "+item.hint).toLowerCase(Locale.ROOT).contains(q))continue;
            shown.add(item);
        }
        for(int i=0;i<groups.length;i++){
            if(groups[i].isSelected()!=(i==group)){
                groups[i].setSelected(i==group);groups[i].setTextColor(i==group?MINT:SUB);
            }
        }
        pick.setText(section.isEmpty()?stages.get(0):section);
        count.setText(a.english()?shown.size()+" lessons":a.getString(R.string.trainer_count,shown.size()));
        a.show(empty,shown.isEmpty());notifyDataSetChanged();
    }
    @Override public int getCount(){return shown.size();}
    @Override public Lesson getItem(int i){return shown.get(i);}
    @Override public long getItemId(int i){return i;}
    @Override public View getView(int i,View used,ViewGroup parent){
        Row row=used instanceof Row?(Row)used:new Row();
        row.showItem(shown.get(i),i);
        return row;
    }
    /** Six short pixel patterns identify lesson families in a scrolling list. */
    private static final int[][] RHYTHMS={
        {1,1,1,1,1},{1,2,3,4,5},{4,4,4,1,1},{1,5,1,5,1},
        {1,3,5,3,1},{5,1,2,1,4},{5,2,4,5,2}
    };
    private final class Stamp extends TextView {
        final Paint bars=new Paint();
        private int pattern=-1;
        Stamp(){
            super(a);
            a.pixel(this);setTextSize(15);setIncludeFontPadding(false);
            setGravity(Gravity.CENTER);setMaxLines(1);
            setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        }
        void bind(int category,int accent,int position){
            if(pattern!=category){
                pattern=category;
                setBackground(a.frame(PANEL,accent));
                bars.setColor(accent);setTextColor(accent);
                setPadding(a.dp(3),0,a.dp(3),a.dp(10));
            }
            setText(String.format(Locale.ROOT,"%02d",position));
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            if(pattern<0)return;
            int unit=Math.max(1,a.dp(1)),base=getHeight()-a.dp(8);
            for(int i=0;i<5;i++){
                int x=getWidth()/2+(i-2)*4*unit;
                c.drawRect(x-unit,base-RHYTHMS[pattern][i]*unit,x+unit,base,bars);
            }
        }
    }
    private final class Row extends LinearLayout {
        final TextView title,details,best;
        final Stamp number;
        Row(){
            super(a);setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
            setBackground(a.ripple(0xb9191234,10));setMinimumHeight(a.dp(72));
            setPadding(a.dp(16),a.dp(10),a.dp(14),a.dp(10));
            number=new Stamp();addView(number,a.dp(44),a.dp(44));a.gap(this,11);
            LinearLayout names=a.box(this,false);a.weight(names);
            title=a.text(names,"",17,INK,true);a.truncate(title,3);
            details=a.text(names,"",12,SUB,false);a.truncate(details,2);a.top(details,4);
            best=a.text(this,"",14,MINT,true);a.pixel(best);best.setPadding(a.dp(8),0,0,0);
            best.setCompoundDrawables(null,null,a.icon(R.drawable.trainer_arrow,SUB,18),null);
        }
        void showItem(Lesson item,int i){
            int group=item.id.startsWith("midi/")?6:category(item.kind);
            int accent=group==2?VIOLET:group==3?GOLD:group==4?CYAN:group==5?PINK:MINT;
            number.bind(group,accent,i+1);
            title.setText(item.title);
            String info=(a.song()==null?item.stage:(a.english()?"Steps  ":"Шаги  ")+item.steps.length)+
                    "   ·   "+item.bpm+" BPM";
            details.setText(info);
            String points=item.best>=0?a.getString(R.string.trainer_percent,item.best):"";
            best.setText(points);best.setTextColor(item.best==100?GOLD:MINT);
            setContentDescription(item.title+", "+info+(points.isEmpty()?"":(a.english()?", personal best ":", лучший результат ")+points));
        }
    }
}
