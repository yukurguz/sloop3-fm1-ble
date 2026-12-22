// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.*;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.IBinder;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import io.github.yukurguz.sloopprojects.SloopCourse.Unit;

/** The built-in guide needs no radio. Only an explicit check reads one
 * snapshot from an existing LIVE session. It never writes a project. */
public final class SloopCourseActivity extends Studio {
    private static final int PRACTICE=86;
    private SharedPreferences progress,settings;
    private SloopCourse course;
    private Unit selected;
    private boolean en,split,checking,bound;
    private int chapter=-1,first,offset,scrollY,toolsY,requestId,journeyIndex,libraryCount=-1;
    private String query="",pending="",openId="",answer="";
    private int answerColor=SUB;
    private LiveService service;
    private ListView rows;
    private ScrollView instructions,tools;
    private TextView report;
    private Button primary;
    private final ServiceConnection link=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            service=((LiveService.Local)binder).service();
            updateReport();
        }
        @Override public void onServiceDisconnected(ComponentName name){
            service=null;requestId++;checking=false;updateReport();
        }
    };
    private String tr(String ru,String english){return en?english:ru;}
    private String num(int i){return String.format(Locale.ROOT,"%02d",i);}
    private String title(Unit item){return item.title(en);}
    private String chapterName(Unit item){return item.chapter(en);}
    private boolean manual(Unit item){return progress.getBoolean("manual/"+item.id,false);}
    private boolean checked(Unit item){return progress.getBoolean("checked/"+item.id,false);}
    private int score(Unit item){return progress.getInt("score/"+item.id,-1);}
    private boolean starred(Unit item){return checked(item) || score(item)>=0;}
    private boolean done(Unit item){return manual(item) || starred(item);}
    private Unit resume(){
        Unit last=course.find(progress.getString("last",""));
        int n=course.units.size(),first=last==null?0:last.index;
        for(int i=0;i<n;i++){
            Unit x=course.units.get((first+i)%n);
            if(!done(x))return x;
        }
        return course.units.get(first);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        progress=getSharedPreferences("sloop-course",MODE_PRIVATE);
        settings=getSharedPreferences("practice",MODE_PRIVATE);
        en=settings.getBoolean("english",false);
        if(getIntent().hasExtra("courseId"))openId=getIntent().getStringExtra("courseId");
        split=TrainerScreen.wide(this);
        if(state!=null){
            openId=state.getString("page","");
            pending=state.getString("pending","");
            query=state.getString("search","");
            chapter=state.getInt("chapter",-1);
            first=state.getInt("first");offset=state.getInt("offset");
            scrollY=state.getInt("scrollY");toolsY=state.getInt("toolsY");
        }
        LinearLayout loading=box(null,false);
        loading.setBackgroundColor(BG);loading.setGravity(Gravity.CENTER);
        text(loading,tr("Открываю курс…","Loading course…"),16,SUB,false);
        setContentView(loading);
        new Thread(()->{
            try{
                SloopCourse loaded=new SloopCourse(getAssets().open("sloop-course.json"));
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    course=loaded;
                    if(chapter>=course.chapters.size())chapter=-1;
                    selected=course.find(openId);
                    redraw();
                });
            }catch(Exception ex){
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    LinearLayout root=shell();
                    text(root,tr("Не удалось открыть курс.","Could not open the course."),16,SUB,false);
                    shortcuts(root);setContentView(root);
                });
            }
        },"SloopCourse").start();
    }
    @Override protected void onStart(){
        super.onStart();
        bound=bindService(new Intent(this,LiveService.class),link,BIND_AUTO_CREATE);
        boolean language=settings.getBoolean("english",false);
        if(language!=en || (selected==null && course!=null && libraryCount!=BundledMusic.count(this))){
            remember();en=language;answer="";redraw();
        }
        updateReport();
    }
    @Override protected void onStop(){
        requestId++;checking=false;service=null;
        if(bound){unbindService(link);bound=false;}
        super.onStop();
    }
    private void remember(){
        if(rows!=null){
            first=rows.getFirstVisiblePosition();
            offset=rows.getChildCount()==0?0:rows.getChildAt(0).getTop();
        }
        if(instructions!=null)scrollY=instructions.getScrollY();
        if(tools!=null)toolsY=tools.getScrollY();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        remember();
        out.putString("page",openId);out.putString("pending",pending);
        out.putString("search",query);out.putInt("chapter",chapter);
        out.putInt("first",first);out.putInt("offset",offset);
        out.putInt("scrollY",scrollY);out.putInt("toolsY",toolsY);
        super.onSaveInstanceState(out);
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(split!=TrainerScreen.wide(this)){
            remember();split=!split;
            if(first==0)offset=0;
            toolsY=0;
            redraw();
        }
    }
    @Override public void onBackPressed(){back();}
    private void back(){if(selected==null)finish();else open(null);}
    private void open(Unit item){
        if(rows!=null){
            remember();
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(rows.getWindowToken(),0);
        }
        requestId++;checking=false;answer="";scrollY=toolsY=0;
        selected=item;openId=item==null?"":item.id;
        if(item!=null)progress.edit().putString("last",item.id).apply();
        redraw();
    }
    private void redraw(){
        if(course==null)return;
        rows=null;instructions=null;tools=null;report=null;primary=null;
        if(selected==null)catalog();else lesson();
    }
    private LinearLayout shell(){
        LinearLayout root=box(null,false);root.setBackgroundColor(BG);
        LinearLayout bar=box(root,true);bar.setPadding(dp(2),dp(4),dp(5),dp(4));
        iconButton(bar,selected==null?tr("К проектам","Projects"):tr("К курсу","Course"),
                R.drawable.trainer_back,INK,this::back);
        String label=selected==null?tr("Курс SLOOP","SLOOP course"):
            tr("Урок ","Lesson ")+(selected.index+1)+" / "+course.units.size();
        TextView name=heading(bar,label,compact()?17:20);weight(name);
        Button language=action(bar,en?"EN":"RU",false,()->{
            remember();en=!en;answer="";
            settings.edit().putBoolean("english",en).apply();
            redraw();
        });
        language.setContentDescription(tr("Язык курса","Course language"));
        language.setTextColor(MINT);language.setMinimumWidth(dp(48));
        if(selected==null && BundledMusic.available(this)){
            Button drive=action(bar,tr("Диск","Drive"),false,()->startActivity(new Intent(this,DriveActivity.class)));
            drive.setTextColor(MINT);drive.setTooltipText(tr("Google Диск","Google Drive"));
        }
        return root;
    }
    private void record(String source){
        Intent intent=new Intent(this,RecordActivity.class);
        if(!source.isEmpty())intent.putExtra("source",source);
        startActivity(intent);
    }
    private void shortcuts(LinearLayout box){
        if(SchoolActivity.available(this)){
            LinearLayout path=box(box,true);top(path,10);
            Button map=action(path,tr("Школа · 42 ступени","School · 42 stages"),false,
                    ()->startActivity(new Intent(this,SchoolActivity.class)));
            leading(map,R.drawable.ic_star_on,GOLD,17);map.setTextSize(compact()?13:14);weight(map);
            gap(path,8);
            Button jam=action(path,tr("Джем","Jam"),false,()->startActivity(new Intent(this,JamActivity.class)));
            jam.setTextColor(MINT);leading(jam,R.drawable.ic_launch_beat,MINT,18);
        }
        libraryCount=BundledMusic.count(this);
        {
            LinearLayout songs=box(box,true);top(songs,10);
            TrainerLibrary.compositions(this,songs,en);
            if(MissionActivity.available(this)){
                gap(songs,8);
                Button missions=action(songs,tr("Миссии","Missions"),false,
                        ()->startActivity(new Intent(this,MissionActivity.class)));
                missions.setTextSize(14);missions.setTextColor(GOLD);
                leading(missions,R.drawable.trainer_trophy,GOLD,18);
            }
        }
        LinearLayout row=box(box,true);top(row,10);
        Button keyboard=action(row,tr("Упражнения и MIDI","Practice & MIDI"),false,
                ()->startActivity(new Intent(this,TrainerActivity.class)));
        keyboard.setBackground(ripple(PANEL,12));keyboard.setTextSize(compact()?12:14);
        keyboard.setPadding(dp(7),dp(5),dp(7),dp(5));
        leading(keyboard,R.drawable.trainer_keys,VIOLET,19);weight(keyboard);
        gap(row,8);
        Button record=action(row,tr("Запись","Record"),false,()->record(""));
        record.setBackground(ripple(PANEL,12));record.setTextSize(14);
        record.setTextColor(PINK);leading(record,R.drawable.ic_record_take,PINK,19);
        LinearLayout more=box(box,true);top(more,8);
        Button help=action(more,tr("Что добавить","Track coach"),false,
                ()->startActivity(new Intent(this,ProjectCoachActivity.class)));
        weight(help);help.setTextSize(14);leading(help,R.drawable.ic_info,CYAN,17);
        gap(more,8);
        Button stats=action(more,tr("Прогресс","Progress"),false,
                ()->startActivity(new Intent(this,ProgressActivity.class)));
        weight(stats);stats.setTextSize(14);leading(stats,R.drawable.trainer_trophy,GOLD,17);
    }
    private boolean compact(){
        Configuration cfg=getResources().getConfiguration();
        return (split?cfg.screenWidthDp*.46f:cfg.screenWidthDp)<352 || cfg.fontScale>1.12f;
    }
    private void crest(LinearLayout row,int chapter,int size){
        row.addView(new PixelQuest.Badge(this,chapter),dp(size),dp(size));
        gap(row,10);
    }
    private void cover(LinearLayout parent){
        Unit active=resume();
        journeyIndex=active.index;
        int complete=0,verified=0,total=course.units.size();
        boolean[] cleared=new boolean[course.chapters.size()];
        Arrays.fill(cleared,true);
        for(Unit item:course.units){
            if(done(item))complete++;else cleared[item.chapter]=false;
            if(starred(item))verified++;
        }
        LinearLayout hero=box(parent,false);
        hero.setBackground(frame(PANEL,0xff7457ad));
        int p=dp(compact()?10:13);hero.setPadding(p,p,p,p);
        hero.addView(new PixelQuest(this,active.chapter,cleared),-1,-2);
        LinearLayout top=box(hero,true);top.setGravity(Gravity.CENTER_VERTICAL);top(top,6);
        LinearLayout info=box(top,false);weight(info);
        TextView meta=text(info,tr("ГЛАВА ","CHAPTER ")+num(active.chapter+1),12,
                PixelQuest.accent(active.chapter),true);
        pixel(meta);
        TextView name=heading(info,title(active),compact()?17:20);top(name,5);
        top.addView(new SloopConsole(this),new LinearLayout.LayoutParams(0,dp(compact()?70:84),.72f));
        LinearLayout details=box(hero,true);top(details,3);
        TextView summary=text(details,tr("Пройдено ","Completed ")+complete+" / "+total,14,INK,true);
        weight(summary);
        TextView stars=text(details,Integer.toString(verified),14,GOLD,true);
        leading(stars,R.drawable.ic_star_on,GOLD,16);
        String desc=tr("Подтверждено ","Verified ")+verified;
        stars.setContentDescription(desc);
        stars.setTooltipText(desc);
        ProgressBar line=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        // A ListView header can attach after Studio decorates the root.
        line.setProgressTintList(null);
        line.setProgressDrawable(new PixelSkin.Gauge(density(),false));
        line.setMax(total);line.setProgress(complete);
        hero.addView(line,-1,dp(12));top(line,4);
        String start=complete==total?tr("Повторить урок","Review lesson"):
                progress.contains("last")?tr("Продолжить","Continue"):tr("Начать урок","Start lesson");
        Button go=action(hero,start,true,()->open(active));top(go,9);
        go.setCompoundDrawables(null,null,icon(R.drawable.trainer_arrow,DARK,20),null);
    }
    private void catalog(){
        LinearLayout root=shell(),columns=box(root,true);
        columns.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        int edge=dp(compact()?10:14);
        rows=new ListView(this);rows.setDivider(null);
        rows.setItemsCanFocus(true);rows.setVerticalScrollBarEnabled(false);
        rows.setSelector(android.R.color.transparent);
        LinearLayout head=box(null,false);
        head.setPadding(edge,0,edge,0);head.setFocusableInTouchMode(true);
        rows.addHeaderView(head,null,false);
        LinearLayout left=head;
        if(split){
            ScrollView side=new ScrollView(this);
            columns.addView(side,new LinearLayout.LayoutParams(0,-1,.46f));
            left=box(null,false);side.addView(left);
            left.setPadding(edge,0,dp(2),dp(12));
        }
        columns.addView(rows,new LinearLayout.LayoutParams(0,-1,split?.54f:1));
        cover(left);shortcuts(left);
        LinearLayout tabs=box(head,true);top(tabs,split?0:16);
        LinearLayout search=box(tabs,true);weight(search);search.setBackground(shape(PANEL,12));
        EditText find=input(tr("Найти урок","Find a lesson"));
        leading(find,R.drawable.ic_search,SUB,19);find.setText(query);find.setSelection(query.length());
        if(compact())find.setTextSize(13);
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.addView(find,new LinearLayout.LayoutParams(0,-2,1));
        Button clear=iconButton(search,tr("Очистить поиск","Clear search"),R.drawable.ic_close,SUB,()->find.setText(""));
        show(clear,!query.isEmpty());gap(tabs,4);
        Button pick=action(tabs,"",false,()->{});
        pick.setTextSize(compact()?12:14);pick.setPadding(dp(8),0,dp(5),0);
        pick.setCompoundDrawablePadding(dp(3));
        pick.setCompoundDrawables(null,null,icon(R.drawable.trainer_expand,SUB,19),null);
        TextView none=text(head,tr("Нет совпадений. Попробуй другую главу или запрос.",
                "No matches. Try a different chapter or search."),15,SUB,false);top(none,16);
        final class Contents extends BaseAdapter {
            final List<Integer> entries=new ArrayList<>();
            void apply(){
                String q=SloopCourse.normalized(query);entries.clear();
                int last=-1;
                for(Unit u:course.units){
                    if(chapter>=0 && chapter!=u.chapter || !q.isEmpty() && !u.search(en).contains(q))continue;
                    if(last!=u.chapter){last=u.chapter;entries.add(~u.chapter);}
                    entries.add(u.index);
                }
                String choice=chapter<0?tr("Все главы","All chapters"):tr("Глава ","Chapter ")+(chapter+1);
                pick.setText(choice);pick.setTextColor(chapter<0?SUB:MINT);
                show(none,entries.isEmpty());notifyDataSetChanged();
            }
            @Override public Object getItem(int i){return entries.get(i);}
            @Override public long getItemId(int i){return entries.get(i);}
            @Override public int getCount(){return entries.size();}
            @Override public boolean isEnabled(int i){return entries.get(i)>=0;}
            @Override public boolean areAllItemsEnabled(){return false;}
            @Override public int getViewTypeCount(){return 2;}
            @Override public int getItemViewType(int i){return isEnabled(i)?1:0;}
            @Override public View getView(int i,View old,ViewGroup parent){
                int id=entries.get(i);
                if(id<0){
                    LinearLayout title=box(null,true);title.setPadding(edge,dp(19),edge,dp(4));
                    int n=~id, accent=PixelQuest.accent(n);
                    crest(title,n,40);
                    int finished=0,total=0;
                    for(Unit x:course.units)if(x.chapter==~id){total++;if(done(x))finished++;}
                    LinearLayout words=box(title,false);weight(words);
                    pixel(text(words,tr("ГЛАВА ","CHAPTER ")+num(n+1),11,accent,true));
                    TextView label=text(words,chapterName(course.chapters.get(n)),15,INK,true);
                    top(label,3);gap(title,8);
                    TextView tally=text(title,finished+" / "+total,12,finished==total?GOLD:accent,true);
                    tally.setBackground(frame(PANEL,0xff523772));
                    tally.setPadding(dp(8),dp(6),dp(8),dp(6));
                    return title;
                }
                LessonRow row=old instanceof LessonRow?(LessonRow)old:new LessonRow();
                row.bind(course.units.get(id));return row;
            }
        }
        Contents adapter=new Contents();
        pick.setOnClickListener(v->{
            String[] labels=new String[course.chapters.size()+1];labels[0]=tr("Все главы","All chapters");
            for(Unit x:course.chapters)labels[x.chapter+1]=num(x.chapter+1)+"   "+chapterName(x);
            new PixelDialog(this).setTitle(tr("Главы","Chapters"))
                .setSingleChoiceItems(labels,chapter+1,(d,i)->{chapter=i-1;adapter.apply();d.dismiss();})
                .setNegativeButton(tr("Отмена","Cancel"),null).show();
        });
        find.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable e){
                query=e.toString();show(clear,!query.isEmpty());adapter.apply();
            }
        });
        head.requestFocus();adapter.apply();
        rows.setAdapter(adapter);
        rows.setOnItemClickListener((parent,v,i,id)->{
            if(i>0 && id>=0 && id<course.units.size())open(course.units.get((int)id));
        });
        setContentView(root);
        if(first>0 || offset!=0)rows.setSelectionFromTop(Math.min(first,adapter.getCount()),offset);
    }
    private String method(Unit x){
        if(x.verify!=null)return tr("Проверка FM-1","FM-1 check");
        if(x.playable())return tr("Практика","Practice");
        if(!x.source.isEmpty())return tr("Запись","Recording")+" · "+x.source;
        return tr("Самопроверка","Self-check");
    }
    private final class LessonRow extends LinearLayout {
        private final TextView id,name,subtitle;
        private final PixelQuest.Badge step;
        private boolean active;
        LessonRow(){
            super(SloopCourseActivity.this);
            setVerticalGravity(Gravity.CENTER_VERTICAL);
            int edge=dp(compact()?10:14);setPadding(edge,0,edge,0);
            setBackground(ripple(0,10));setMinimumHeight(dp(65));
            step=new PixelQuest.Badge(SloopCourseActivity.this,-1);
            addView(step,dp(40),-1);gap(this,10);
            LinearLayout desc=box(this,false);weight(desc);
            desc.setPadding(0,dp(9),dp(4),dp(9));
            name=text(desc,"",16,INK,true);
            LinearLayout sub=box(desc,true);top(sub,4);
            id=text(sub,"",12,VIOLET,true);pixel(id);gap(sub,7);
            subtitle=text(sub,"",12,SUB,false);weight(subtitle);
            ImageView arrow=new ImageView(SloopCourseActivity.this);
            arrow.setImageDrawable(icon(R.drawable.trainer_arrow,SUB,18));addView(arrow,dp(20),dp(20));
        }
        void bind(Unit item){
            boolean star=starred(item),self=manual(item);
            boolean here=item.index==journeyIndex && !star && !self;
            if(active!=here){
                active=here;
                setBackground(ripple(active?0xff25214b:0,10));
            }
            boolean last=item.index+1>=course.units.size() || course.units.get(item.index+1).chapter!=item.chapter;
            step.state(star?3:self?2:here?1:0,last);
            name.setTextColor(here?MINT:INK);
            id.setText(num(item.index+1));
            id.setTextColor(star?GOLD:self || here?MINT:VIOLET);
            String status=method(item);
            if(checked(item))status=tr("Подтверждено FM-1","Verified by FM-1");
            if(score(item)>=0)status=(checked(item)?"FM-1 ✓   ·   ":"")+tr("Практика ","Practice ")+score(item)+"%";
            if(self)status+="   ·   "+tr("Вручную","Manual");
            name.setText(title(item));subtitle.setText(status);
            subtitle.setTextColor(star?GOLD:self?MINT:SUB);
            setContentDescription(title(item)+", "+status);
        }
    }
    private void section(LinearLayout body,String label,String content,int color,int icon){
        LinearLayout title=box(body,true);top(title,16);
        crest(title,icon,24);
        TextView subtitle=text(title,label,15,color,true);pixel(subtitle);
        TextView message=text(body,content,16,INK,false);top(message,7);
        message.setLineSpacing(dp(4),1);
    }
    private void lesson(){
        Unit item=selected;
        LinearLayout root=shell();
        ProgressBar meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        meter.setMax(course.units.size());meter.setProgress(item.index+1);
        root.addView(meter,-1,dp(6));
        LinearLayout columns=box(root,true);
        columns.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        instructions=new ScrollView(this);
        columns.addView(instructions,new LinearLayout.LayoutParams(0,-1,split?.55f:1));
        LinearLayout body=box(null,false);instructions.addView(body);
        int pad=dp(compact()?13:17);body.setPadding(pad,pad,pad,pad);
        LinearLayout title=box(body,true);
        crest(title,item.chapter,44);
        LinearLayout heads=box(title,false);weight(heads);
        text(heads,chapterName(item),13,PixelQuest.accent(item.chapter),true);
        TextView headline=heading(heads,title(item),compact()?19:22);top(headline,5);
        section(body,tr("Подготовка","Setup"),item.text("setup",en),GOLD,12);
        section(body,tr("Действие","Play"),item.text("action",en),MINT,13);
        if(!split)section(body,tr("Результат","What to check"),item.text("check",en),VIOLET,14);
        String notice=item.text("notice",en);
        if(!notice.isEmpty()){
            TextView note=text(body,notice,14,GOLD,false);top(note,16);
            note.setBackground(frame(0xff342337,0xff94654e));int p=dp(12);note.setPadding(p,p,p,p);
        }
        LinearLayout panel=body;
        if(split){
            tools=new ScrollView(this);columns.addView(tools,new LinearLayout.LayoutParams(0,-1,.45f));
            panel=box(null,false);tools.addView(panel);
            panel.setPadding(dp(4),0,dp(16),dp(10));
            section(panel,tr("Результат","What to check"),item.text("check",en),VIOLET,14);
        }
        LinearLayout review=box(panel,false);top(review,16);
        review.setBackground(frame(PANEL,starred(item)?GOLD:0xff65478b));
        int edge=dp(14);review.setPadding(edge,edge,edge,edge);
        if(starred(item)){
            String done=checked(item)?tr("Подтверждено FM-1","Verified by FM-1"):tr("Практика пройдена","Practice complete");
            if(score(item)>=0)done+="   ·   "+(checked(item)?tr("Практика ","Practice "):"")+score(item)+"%";
            TextView mark=text(review,done,15,GOLD,true);
            leading(mark,R.drawable.ic_star_on,GOLD,18);gap(review,8);
        }
        report=text(review,"",14,SUB,false);
        boolean device=item.verify!=null;
        boolean option=device || item.playable() || !item.source.isEmpty();
        if(device && item.playable()){
            Button exercise=action(review,tr("Практика","Practice"),false,this::practice);
            exercise.setBackground(ripple(DIM,12));top(exercise,10);
        }
        if(!item.source.isEmpty() && (device || item.playable())){
            Button recording=action(review,tr("Запись","Record"),false,()->record(item.source));
            recording.setBackground(ripple(DIM,12));top(recording,10);
        }
        String self=manual(item)?tr("✓ Отмечено вручную","✓ Marked manually"):tr("Отметить вручную","Mark manually");
        if(option){
            Button manual=action(review,self,false,this::mark);
            top(manual,10);manual.setBackground(ripple(DIM,12));manual.setTextColor(manual(item)?MINT:INK);
        }
        rule(root,0);
        LinearLayout actions=box(root,true);actions.setPadding(0,dp(9),dp(6),dp(10));
        Button prev=iconButton(actions,tr("Предыдущий урок","Previous lesson"),R.drawable.trainer_back,SUB,
                ()->open(course.units.get(item.index-1)));
        enable(prev,item.index>0);
        String label=device?tr("Проверить FM-1","Check FM-1"):item.playable()?tr("Практика","Practice"):
                option?tr("Запись","Record"):self;
        primary=action(actions,label,true,()->{
            if(device)verify();
            else if(item.playable())practice();
            else if(option)record(item.source);
            else mark();
        });
        primary.setTextSize(14);weight(primary);gap(actions,6);
        boolean last=item.index+1>=course.units.size();
        Button next=action(actions,last?tr("К курсу","Course"):tr("Далее","Next"),false,
                ()->open(last?null:course.units.get(item.index+1)));
        next.setCompoundDrawables(null,null,icon(R.drawable.trainer_arrow,MINT,20),null);
        updateReport();setContentView(root);
        restore(instructions,scrollY);restore(tools,toolsY);
    }
    private void restore(ScrollView view,int y){
        if(view!=null && y>0)view.post(()->view.scrollTo(0,y));
    }
    private void mark(){
        remember();
        progress.edit().putBoolean("manual/"+selected.id,!manual(selected)).apply();
        redraw();
    }
    private void practice(){
        if(!pending.isEmpty() || checking || selected==null || !selected.playable())return;
        try{
            String exercise=selected.practice();
            pending=selected.id;
            startActivityForResult(new Intent(this,TrainerActivity.class).putExtra("exercise",exercise),PRACTICE);
        }catch(Exception e){
            pending="";
            Toast.makeText(this,tr("Не удалось открыть практику.","Cannot open practice."),Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PRACTICE || pending.isEmpty())return;
        String id=pending;pending="";
        if(result!=RESULT_OK || data==null)return;
        int points=data.getIntExtra("best",data.getIntExtra("score",-1));
        if(points<0 || points>100)return;
        String key="score/"+id;
        progress.edit().putInt(key,Math.max(points,progress.getInt(key,-1))).apply();
        if(selected!=null && selected.id.equals(id)){
            remember();redraw();showReport();
        }
    }
    private void showReport(){
        if(!split && instructions!=null){
            ScrollView view=instructions;
            view.post(()->view.fullScroll(View.FOCUS_DOWN));
        }else if(tools!=null)tools.scrollTo(0,0);
    }
    private boolean ready(){
        return service!=null && service.ready && service.live && !service.busy;
    }
    private void updateReport(){
        if(report==null || selected==null)return;
        int color=SUB;String message;
        if(checking)message=tr("Считываю состояние FM-1…","Reading the FM-1…");
        else if(!answer.isEmpty()){message=answer;color=answerColor;}
        else if(selected.verify!=null && !checked(selected) && score(selected)>=0)
            message=tr("Клавиши зачтены. Параметры FM-1 можно проверить отдельно.",
                    "Keyboard exercise complete. You can also check the FM-1 settings.");
        else if(checked(selected) && selected.playable() && score(selected)<0)
            message=tr("Настройки совпадают. Теперь можно сыграть упражнение.",
                    "Settings match. You can now play the exercise.");
        else if(starred(selected))message=tr("Урок уже пройден. Можешь повторить его или перейти дальше.",
                "Lesson complete. You can repeat it or continue.");
        else if(selected.verify!=null)message=ready()?tr("LIVE подключён. Проверка читает параметры проекта.",
                "LIVE connected. Check reads the project settings."):
                tr("Для проверки подключи FM-1 в LIVE. Вручную можно отметить и без связи.",
                        "Connect your FM-1 in LIVE to verify. You can also mark this lesson manually offline.");
        else if(selected.playable())message=tr("Звезда за завершённую практику на экране или FM-1.",
                "Finish the exercise on screen or on the FM-1 to earn a star.");
        else message=tr("Проверь результат самостоятельно и отметь урок вручную.",
                "Check the result yourself and mark the lesson manually.");
        report.setText(message);report.setTextColor(color);
        enable(primary,!checking);
    }
    private void verify(){
        Unit item=selected;
        if(checking || item==null || item.verify==null)return;
        if(!ready()){
            boolean busy=service!=null && service.busy;
            feedback(busy?tr("Сеанс занят. Повтори проверку позже.","Session busy. Try again later."):
                    tr("Вернись к проектам и подключи FM-1 в LIVE.",
                            "Return to Projects and connect your FM-1 in LIVE."),GOLD);
            return;
        }
        int ticket=++requestId;
        try{
            int track=SloopCheck.track(item.verify);
            checking=true;answer="";updateReport();showReport();
            service.courseRequest(new byte[]{(byte)track},(bytes,error)->{
                if(requestId!=ticket || selected!=item || isDestroyed() || isFinishing())return;
                checking=false;
                if(error!=null || bytes==null){
                    feedback(!en && error!=null?error:tr("Нет ответа от FM-1.","FM-1 check unavailable. Check LIVE and firmware."),GOLD);
                    return;
                }
                try{
                    boolean ok=SloopCheck.test(item.verify,bytes);
                    String detail=SloopCheck.detail(item.verify,bytes,!en);
                    if(ok){
                        if(!checked(item))PracticeStats.course(this,item.id,title(item),50);
                        progress.edit().putBoolean("checked/"+item.id,true).apply();
                    }
                    feedback((ok?tr("Готово","Verified"):tr("Пока не совпадает","Not matched yet"))+"\n"+detail,ok?MINT:GOLD);
                }catch(Exception problem){invalid();}
            });
        }catch(Exception problem){invalid();}
    }
    private void invalid(){
        feedback(tr("Не удалось подтвердить данные FM-1.","Could not validate the FM-1 data."),GOLD);
    }
    private void feedback(String text,int color){
        checking=false;answer=text;answerColor=color;
        remember();redraw();showReport();
    }
}
