// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.*;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.*;
import java.util.concurrent.*;

/** The phone owns the scorebook. Visiting this screen never opens the radio,
 * changes a lesson or converts archived scores to mobile percentages. */
public final class ProgressActivity extends Studio {
    private final ExecutorService read=Executors.newSingleThreadExecutor();
    private PracticeReport report;
    private ScrollView scroll;
    private LinearLayout page;
    private int generation,pageNumber,position,limit=12;
    private boolean english,eligible,linked;
    private SortedMap<Integer,String> thresholds=Collections.emptySortedMap();
    private String tr(String ru,String en){return english?en:ru;}
    private long n(String key){return report.n(key);}
    private String points(long value){return value+tr(" очк."," pts");}
    private String penalty(long value){return (value>0?"−":"")+points(value);}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null){
            position=state.getInt("offset");
            pageNumber=state.getInt("page");
            limit=state.getInt("count",12);
        }
        english=getSharedPreferences("practice",MODE_PRIVATE).getBoolean("english",false);
        render();
    }
    @Override protected void onResume(){
        super.onResume();reload();
    }
    private void reload(){
        int token=++generation;
        read.execute(()->{
            PracticeReport data=new PracticeReport(PracticeStats.prefs(this).getAll(),
                    getSharedPreferences("practice",MODE_PRIVATE).getAll(),
                    getSharedPreferences("smk_history",MODE_PRIVATE).getAll(),
                    getSharedPreferences("sloop-course",MODE_PRIVATE).getAll(),
                    getSharedPreferences("fm1-missions",MODE_PRIVATE).getAll(),LocalDate.now());
            boolean canLink=PracticeReport.canLink(data.smk);
            boolean active=PracticeStats.schoolLinked(this);
            SortedMap<Integer,String> criteria=thresholds(data);
            runOnUiThread(()->{
                if(token!=generation || isFinishing() || isDestroyed())return;
                if(report!=null)position=scroll.getScrollY();
                report=data;eligible=canLink;linked=active;thresholds=criteria;render();
            });
        });
    }
    @Override protected void onDestroy(){generation++;read.shutdownNow();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);out.putInt("offset",report==null?position:scroll.getScrollY());
        out.putInt("page",pageNumber);out.putInt("count",limit);
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        if(report!=null)position=scroll.getScrollY();
        render();
    }
    private void render(){
        Configuration config=getResources().getConfiguration();
        boolean split=config.screenWidthDp>=680 && config.screenHeightDp>=308;
        LinearLayout root=box(null,split);
        root.setGravity(Gravity.TOP);
        int x=dp(Math.max(12,(config.screenWidthDp-950)/2));
        root.setPadding(x,dp(4),x,0);
        LinearLayout top=box(root,false);
        if(split)top.setLayoutParams(new LinearLayout.LayoutParams(0,-2,.88f));
        LinearLayout head=box(top,true);
        iconButton(head,tr("Назад","Back"),R.drawable.trainer_back,MINT,this::finish);
        weight(heading(head,tr("Мой прогресс","My progress"),23));
        iconButton(head,tr("Правила","Scoring"),R.drawable.ic_info,VIOLET,this::rules);
        scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        if(split)gap(root,14);
        root.addView(scroll,new LinearLayout.LayoutParams(split?0:-1,split?-1:0,1));
        page=box(null,false);page.setGravity(Gravity.TOP);
        page.setPadding(dp(2),dp(8),dp(2),dp(24));scroll.addView(page);
        if(report==null)text(page,tr("Загружаю…","Loading…"),16,SUB,false);
        else{
            LinearLayout tabs=box(top,true);
            String[] names={tr("Занятия","Practice"),tr("Коллекция","Collection"),"SMK"};
            for(int i=0;i<names.length;i++){
                int k=i;
                if(i!=0)gap(tabs,4);
                Button t=action(tabs,names[i],i==pageNumber,()->{
                    if(pageNumber!=k){pageNumber=k;limit=12;position=0;render();}
                });
                t.setSelected(pageNumber==i);t.setTextSize(14);
                t.setPadding(dp(3),dp(5),dp(3),dp(5));
                t.setLayoutParams(new LinearLayout.LayoutParams(0,-2,i==2?.62f:1));
            }
            if(split){
                ScrollView side=new ScrollView(this);top.addView(side,-1,-2);
                LinearLayout overview=box(null,false);side.addView(overview);hero(overview);
            }else hero(page);
            if(pageNumber==0)practice();
            else if(pageNumber==1)collection();
            else archive();
        }
        setContentView(root);
        if(report!=null && position>0){
            ScrollView current=scroll;
            int offset=position;
            current.post(()->current.scrollTo(0,offset));
        }
    }
    private LinearLayout card(LinearLayout owner){
        LinearLayout card=box(owner,false);
        card.setBackground(frame(PANEL,0xff564081));
        card.setPadding(dp(14),dp(12),dp(14),dp(13));top(card,8);
        return card;
    }
    private void hero(LinearLayout owner){
        LinearLayout hero=card(owner);
        hero.setBackground(frame(0xff281d45,0xff8059a5));
        LinearLayout row=box(hero,true);
        row.addView(PixelRelic.tile(this,PixelRelic.CRYSTAL,"level"),dp(48),dp(48));gap(row,12);
        LinearLayout label=box(row,false);weight(label);
        text(label,tr("Телефон","Phone")+"   ·   "+PracticeStats.rank(report.local,english),14,VIOLET,true);
        heading(label,points(report.local),27).setTextColor(GOLD);
        int next=PracticeRules.next(report.local),floor=PracticeRules.floor(report.local);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(next==0?1:next-floor);bar.setProgress(next==0?1:(int)report.local-floor);
        hero.addView(bar,-1,dp(12));top(bar,9);
        TextView tip=text(hero,next==0?tr("Все ступени открыты","All stages reached"):
                tr("До следующей ступени  ","Next stage  ")+points(next-report.local),13,MINT,true);
        top(tip,7);
    }
    private void section(int glyph,String title,int tone){
        LinearLayout row=box(page,true);top(row,14);
        row.addView(PixelRelic.tile(this,glyph,"stats/"+glyph),dp(30),dp(30));gap(row,8);
        TextView label=heading(row,title,19);weight(label);label.setTextColor(tone);
    }
    private void line(LinearLayout group,String name,String value,int color){
        LinearLayout row=box(group,true);top(row,5);
        TextView title=text(row,name,14,SUB,false);weight(title);gap(row,8);
        text(row,value,15,color,true);
    }
    private void note(LinearLayout group,String value){
        TextView note=text(group,value,14,SUB,false);top(note,8);
    }
    private String elapsed(long ms){
        long t=ms/1000;
        return (t/60)+tr(" мин "," min ")+(t%60)+tr(" с"," s");
    }
    private void practice(){
        LinearLayout period=card(page);
        LinearLayout week=box(period,true);
        int max=1;
        for(int count:report.week)max=Math.max(max,count);
        LocalDate today=LocalDate.now();
        Locale lang=english?Locale.ENGLISH:new Locale("ru");
        for(int i=0;i<7;i++){
            int count=report.week[i],tone=i==6?GOLD:count==0?SUB:MINT;
            LinearLayout col=box(week,false);weight(col);col.setGravity(Gravity.CENTER_HORIZONTAL);
            text(col,Integer.toString(count),12,tone,true);
            int h=dp(3+29*count/max);
            gap(col,32-(3+29*count/max));
            View bar=new View(this);bar.setBackgroundColor(count==0?LINE:tone);
            col.addView(bar,dp(16),h);
            String label=today.minusDays(6-i).getDayOfWeek().getDisplayName(TextStyle.SHORT,lang);
            top(text(col,label,12,tone,false),4);
        }
        line(period,tr("Дней занятий","Active days"),Long.toString(report.days),GOLD);
        line(period,tr("Время игры","Playing time"),elapsed(n("ms")+n("jamMs")),INK);
        line(period,tr("Завершено","Finished runs"),Long.toString(n("attempts")),INK);
        if(n("attempts")>0){
            line(period,tr("Без ошибок","Clean runs"),Long.toString(n("clean")),MINT);
            line(period,tr("Серия точных шагов","Longest streak"),Long.toString(n("streak")),MINT);
            line(period,tr("Средняя оценка","Mean accuracy"),n("grades")/n("attempts")+"%",INK);
            if(n("timed")>0)line(period,tr("Отклонение","Timing error"),n("timing")/n("timed")+tr(" мс"," ms"),INK);
            line(period,tr("На FM-1","On FM-1"),Long.toString(n("wireless")),CYAN);
        }
        section(PixelRelic.CHEST,tr("Счёт","Score"),GOLD);
        LinearLayout scores=card(page);
        line(scores,tr("Рекорды","Bests"),points(n("sum")),MINT);
        line(scores,tr("Бонус за повтор","Bonus repeats")+"  ×"+n("reps"),points(15*n("reps")),MINT);
        line(scores,tr("Импровизация","Improvisation"),points(n("jamPts")),CYAN);
        line(scores,tr("Шум","Noise"),penalty(n("fines")),PINK);
        section(PixelRelic.SYNTH,tr("Свободная игра","Jam"),VIOLET);
        LinearLayout jam=card(page);
        int rank=(int)n("rank");
        if(rank>0)heading(jam,rank==2?tr("Легенда","Legend"):tr("Виртуоз","Virtuoso"),20).setTextColor(GOLD);
        line(jam,tr("Сессии","Sessions"),Long.toString(n("jams")),INK);
        line(jam,tr("Нот сыграно","Notes played"),Long.toString(n("jamKeys")),INK);
        line(jam,tr("Лучшее комбо","Best combo"),Long.toString(n("combo")),MINT);
        line(jam,tr("Заданий выполнено","Tasks won"),Long.toString(n("coach")),MINT);
        if(n("jams")==0)note(jam,tr("Сыграй 16 нот подряд в ладу и в ритме, чтобы запустить комбо.",
                "Play 16 steady notes in key to start a combo."));
        if(!report.recent.isEmpty()){
            section(PixelRelic.SCROLL,tr("Недавние результаты","Recent results"),CYAN);
            records(report.recent);
        }
    }

    private void records(List<String> rows){
        int last=Math.min(rows.size(),limit);
        for(int i=0;i<last;i++){
            String id=rows.get(i);
            Object title=report.game.get("name/"+id);
            LinearLayout box=card(page);
            text(box,title instanceof String?(String)title:id,15,INK,true);
            long best=n("best/"+id),reps=n("reps/"+id);
            String summary=best>0?points(best):"";
            if(reps>0)summary+="   ·   +"+(15*reps)+tr(" за повторы"," repeats");
            if(report.phone.containsKey("best/"+id))summary+=(summary.isEmpty()?"":"   ·   ")
                    +PracticeReport.number(report.phone,"best/"+id)+"%";
            top(text(box,summary,14,MINT,true),4);
        }
        if(rows.size()>limit)top(action(page,tr("Ещё","More"),false,()->{
            limit+=12;position=scroll.getScrollY();render();
        }),12);
    }
    private void collection(){
        section(PixelRelic.BOOK,tr("Курсы и миссии","Courses & missions"),MINT);
        LinearLayout group=card(page);
        line(group,tr("SLOOP  ·  пройдено","SLOOP  ·  done"),Integer.toString(report.self+report.verified),MINT);
        line(group,tr("Проверено","Verified"),Integer.toString(report.verified),GOLD);
        line(group,tr("Самооценка","Self-assessed"),Integer.toString(report.self),INK);
        line(group,tr("Миссии","Missions"),Integer.toString(report.missions),MINT);
        if(report.partial>0)line(group,tr("Миссии в работе","In progress"),Integer.toString(report.partial),INK);
        line(group,tr("Упражнения","Exercises"),Integer.toString(report.exercises),CYAN);
        line(group,tr("Прохождения за всё время","All-time plays"),Long.toString(report.plays),CYAN);
        note(group,tr("Здесь учтены и прежние оценки телефона. Проценты не переводятся в очки.",
                "Includes earlier mobile grades. Percentages are kept separate from points."));
        section(PixelRelic.DISC,tr("Мои композиции","My compositions"),VIOLET);
        LinearLayout songs=card(page);
        line(songs,tr("Композиции","Compositions"),Integer.toString(report.tracks.size()),MINT);
        line(songs,tr("Целиком","Full takes"),Integer.toString(report.full),GOLD);
        line(songs,tr("Фразы и части","Phrases and parts"),Integer.toString(report.music.size()-report.full),CYAN);
        if(report.fragments>0)line(songs,tr("Фрагменты A/B","A/B loops"),Integer.toString(report.fragments),INK);
        if(report.music.isEmpty())note(songs,tr("Открой MIDI в тренажёре и сыграй фразу.",
                "Open a MIDI file in the trainer and play a phrase."));
        else records(report.music);
    }
    private void archive(){
        section(PixelRelic.CHEST,tr("Архив SMK","SMK archive"),GOLD);
        LinearLayout archive=card(page);
        if(report.imported){
            heading(archive,points(report.old("points")),23).setTextColor(GOLD);
            line(archive,tr("Пройдено","Completed"),Long.toString(report.old("count")),MINT);
            line(archive,tr("Импровизация","Improvisation"),points(report.old("jam")),CYAN);
            line(archive,tr("Шум","Noise"),penalty(report.old("fines")),PINK);
            if(report.mismatch)note(archive,tr("Сумма в файле расходится с записями. Сравнение отключено.",
                    "Saved total and records differ. Comparison is unavailable."));
        }else note(archive,tr("В каталоге MIDI выбери перенос из файла smk_trainer_progress.json.",
                "In the MIDI catalogue, import smk_trainer_progress.json."));
        note(archive,tr("История SMK хранится отдельно. Баллы телефона остаются прежними.",
                "SMK keeps a separate score. The phone total stays unchanged."));
        if(report.imported)school();
        if(report.imported && !report.mismatch)top(action(page,tr("Сравнить результаты","Compare scores"),
                false,this::compare),14);
        top(action(page,tr("Каталог MIDI и импорт","MIDI catalogue and import"),false,
                ()->startActivity(new Intent(this,MusicFolderActivity.class))),10);
    }
    /** Read the packaged gate values instead of translating an SMK lesson
     * ID, completion count or percent into a local lesson completion. */
    private SortedMap<Integer,String> thresholds(PracticeReport data){
        SortedMap<Integer,String> names=new TreeMap<>();
        if(!data.imported)return names;
        try{
            byte[] bytes=LessonIO.read(getAssets().open("school.json"),2<<20);
            JSONObject school=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            if(school.getInt("version")!=1)return names;
            JSONArray groups=school.getJSONArray("stages");
            for(int i=0;i<groups.length();i++){
                JSONObject group=groups.getJSONObject(i);
                int need=group.getInt("need");
                String title=group.getString(english?"titleEn":"title");
                if(need>0)names.merge(need,title,(a,b)->a+", "+b);
            }
        }catch(IOException|JSONException unavailable){names.clear();}
        return names;
    }
    private void school(){
        LinearLayout panel=card(page);
        LinearLayout top=box(panel,true);
        top.addView(PixelRelic.tile(this,PixelRelic.BOOK,"school"),dp(32),dp(32));gap(top,9);
        TextView name=heading(top,tr("Школа  ·  По уровню","School  ·  By level"),18);weight(name);
        line(panel,tr("Доступ","Access"),linked?tr("С учётом SMK","Includes SMK"):
                tr("Только телефон","Phone only"),linked?MINT:SUB);
        if(linked){
            line(panel,tr("Для открытия","For unlocking"),points(Math.max(report.local,report.old("points"))),MINT);
            top(action(panel,tr("Отключить SMK","Disconnect SMK"),false,()->confirmSchool(false)),10);
        }else if(thresholds.isEmpty()){
            note(panel,tr("В этой сборке нет карты Школы.","This build has no school map."));
        }else if(!eligible){
            note(panel,tr("Для подключения нужны очки SMK, подтверждённые записями архива.",
                    "To link SMK, its score must be positive and match its records."));
        }else{
            note(panel,tr("Можно открыть ступени по счёту SMK. Уроки и оценки останутся без изменений.",
                    "Use the SMK score to open stages. Lessons and grades stay unchanged."));
            top(action(panel,tr("Предпросмотр уровней","Preview stages"),true,()->confirmSchool(true)),10);
        }
    }
    private void confirmSchool(boolean enable){
        PracticeReport shown=report;
        long smk=shown.old("points"),gate=Math.max(shown.local,smk);
        StringBuilder body=new StringBuilder(tr("Телефон  ","Phone  ")).append(points(shown.local))
                .append("\nSMK  ").append(points(smk)).append("\n\n")
                .append(tr("Доступ в Школе  ","School access  "))
                .append(points(enable?shown.local:gate)).append(" → ").append(points(enable?gate:shown.local));
        boolean change=false;
        for(Map.Entry<Integer,String> entry:thresholds.entrySet()){
            int need=entry.getKey();
            if(need<=shown.local || need>gate)continue;
            if(!change)body.append(enable?tr("\n\nДополнительные разделы","\n\nThresholds met"):
                    tr("\n\nСнова потребуют очки","\n\nScore needed again"));
            body.append("\n").append(need).append("  ·  ").append(entry.getValue());
            change=true;
        }
        if(!change)body.append(tr("\n\nНабор доступных ступеней сейчас совпадает.",
                "\n\nThe same stage thresholds are met right now."));
        body.append(enable?tr("\n\nВ режиме «По уровню» действует больший из двух счетов. Порядок уроков сохраняется. Отключить можно здесь. Замена или удаление архива отключит SMK.",
                "\n\nBy level uses the higher score. Lesson order still applies. Disconnect here at any time. Replacing or deleting the archive also disconnects it."):
                tr("\n\nПройденные уроки останутся открыты. Архив SMK сохранится.",
                "\n\nCompleted lessons stay open. This keeps the SMK archive."));
        body.append(tr(" Баллы и оценки телефона не изменятся."," Phone points and grades stay unchanged."));
        new PixelDialog(this).setTitle(enable?tr("Подключить к Школе?","Link to School?"):
                tr("Отключить от Школы?","Disconnect from School?"))
                .setMessage(body).setNegativeButton(tr("Отмена","Cancel"),null)
                .setPositiveButton(enable?tr("Подключить SMK","Link SMK"):tr("Отключить","Disconnect"),(d,w)->{
                    boolean ok=PracticeStats.schoolLink(this,shown.smk,enable);
                    if(!ok)Toast.makeText(this,tr("Архив изменился. Проверь уровни ещё раз.",
                            "Archive changed. Preview stages again."),Toast.LENGTH_LONG).show();
                    reload();
                }).show();
    }
    private void compare(){
        new PixelDialog(this).setTitle(tr("Сводка двух профилей","Combined view"))
                .setMessage(tr("Телефон  ","Phone  ")+points(report.local)+"\nSMK  "+points(report.old("points"))
                        +"\n\n"+tr("По лучшим результатам  ","Best of both  ")+points(report.combined())+"\n\n"
                        +tr("По каждому ID берём лучший результат и большее число повторов. Для импровизации и штрафов тоже берём максимум. Это только сравнение. Счета обоих профилей сохраняются.",
                        "Each ID uses the higher best and repeat count. Jam points and fines also use the higher value. Both profiles remain unchanged."))
                .setPositiveButton(tr("Понятно","OK"),null).show();
    }
    private void rules(){
        String ru="За полное исполнение идёт лучший результат урока. База задаётся уроком или равна 10 очкам за шаг, минимум 50. Без ошибок +50%. Ровность от 85% в ритмическом задании +30%.\n\n"
                +"Новый проход генератора или части MIDI приносит ещё 15. Фрагменты A/B и примеры не приносят очков.\n\n"
                +"В импровизации каждые 16 точных ударов повышают множитель до ×5. За плотный шум снимается 5 очков и по одному за продолжение. Открытая ступень остаётся с тобой.\n\n"
                +"Виртуоз и Легенда требуют ровной, разнообразной игры в высоком настроении. Меняй аккорды, играй обеими руками и расширяй диапазон.";
        String en="A full lesson keeps its best score. The base comes from the lesson or 10 points per step, minimum 50. No mistakes +50%. Evenness of at least 85% in a rhythm exercise +30%.\n\n"
                +"Repeating a generated drill or MIDI part adds 15. A/B loops and examples earn no points.\n\n"
                +"In a jam, every 16 clean onsets raise the multiplier up to ×5. Noise costs 5 points and 1 per additional stroke. Open stages stay open.\n\n"
                +"Virtuoso and Legend reward steady, varied playing at peak mood. Change chords, play with both hands and cover a wide range.";
        new PixelDialog(this).setTitle(tr("Как растёт счёт","Scoring")).setMessage(tr(ru,en))
                .setPositiveButton(tr("Понятно","OK"),null).show();
    }
}
