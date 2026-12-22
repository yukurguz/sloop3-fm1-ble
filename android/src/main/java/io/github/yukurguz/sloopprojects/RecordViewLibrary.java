// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.Formatter;
import android.widget.*;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;

import static io.github.yukurguz.sloopprojects.Studio.*;

/** Read-only local library. External copies always use a user-selected SAF document. */
final class RecordViewLibrary {
    static final int CREATE=51;
    private static final int PAGE=16;
    private final Studio ui;
    private final ExecutorService io;
    private final File directory;
    private final TextView count,notice;
    private final LinearLayout rows;
    private final PixelDeck deck;
    private final SimpleDateFormat stamp=new SimpleDateFormat("d MMM · HH:mm:ss",new Locale("ru"));
    private RecordLibrary library=new RecordLibrary();
    private int limit=PAGE,generation;
    private boolean recording,exporting;
    private String pending;
    private MediaPlayer player;
    private Button selected;
    private TextView position;

    RecordViewLibrary(Studio ui,ExecutorService io,File dir,LinearLayout parent,Bundle state,PixelDeck deck){
        this.deck=deck;
        this.ui=ui;this.io=io;directory=dir;
        if(state!=null)pending=state.getString("export");
        LinearLayout title=ui.box(parent,true);
        TextView name=ui.heading(title,"Мои записи",21);ui.weight(name);
        ui.leading(name,R.drawable.ic_wave,CYAN,20);
        count=ui.text(title,"",13,SUB,true);
        notice=ui.text(parent,"",13,GOLD,false);ui.top(notice,8);ui.show(notice,false);
        rows=ui.box(parent,false);ui.top(rows,12);
    }
    void save(Bundle out){if(pending!=null)out.putString("export",pending);}
    boolean busy(){return exporting || pending!=null;}
    void lock(boolean active){
        if(active==recording)return;
        recording=active;
        if(active)stopPlayer();
        render();
    }
    private void message(String s,boolean warn){
        notice.setTextColor(warn?GOLD:MINT);
        notice.setText(s);ui.show(notice,!s.isEmpty());
    }
    void refresh(){
        int id=++generation;
        io.execute(()->{
            StringBuilder errors=new StringBuilder();
            try{WavTake.recover(directory);}
            catch(IOException | RuntimeException e){errors.append("Не удалось восстановить WAV. ");}
            try{StemTake.recover(directory);}
            catch(IOException | RuntimeException e){errors.append("Не удалось восстановить дорожки. ");}
            RecordLibrary result;
            try{result=RecordLibrary.scan(directory,StemTake::tracks);}
            catch(IOException | RuntimeException e){
                ui.runOnUiThread(()->{
                    if(id==generation && !ui.isDestroyed())message("Не удалось открыть папку записей.",true);
                });
                return;
            }
            if(result.unreadable>0)errors.append("Повреждённых записей в папке — ").append(result.unreadable);
            ui.runOnUiThread(()->{
                if(id!=generation || ui.isDestroyed())return;
                library=result;
                if(errors.length()>0)message(errors.toString().trim(),true);
                if(player==null)render();
            });
        });
    }
    private void render(){
        rows.removeAllViews();
        int total=library.items.size();
        count.setText(total==0?"":ui.getString(R.string.rec_files,total,Formatter.formatShortFileSize(ui,library.bytes)));
        if(total==0){
            rows.setBackground(PixelDeck.chassis(ui.density(),false));
            LinearLayout empty=ui.box(rows,true);
            empty.setPadding(ui.dp(16),ui.dp(18),ui.dp(16),ui.dp(18));
            ImageView symbol=new ImageView(ui);
            symbol.setImageDrawable(PixelDeck.glyph(PixelDeck.TAPE,VIOLET,ui.dp(38)));
            empty.addView(symbol,ui.dp(38),ui.dp(38));ui.gap(empty,14);
            ui.text(empty,recording?"После остановки запись появится здесь.":
                    "Здесь будут записи с FM-1. Их можно послушать и сохранить в другую папку.",14,SUB,false);
            return;
        }
        rows.setBackground(null);
        for(int i=0;i<Math.min(limit,total);i++)line(library.items.get(i),i);
        if(total>limit){
            Button more=ui.action(rows,"Показать ещё",false,()->{stopPlayer();limit+=PAGE;render();});
            ui.enable(more,!recording && !busy());ui.top(more,8);
        }
    }
    static String warnings(boolean clipped,long gaps,int rate){
        String lost=gaps>0?"Пропуски · "+RecordLibrary.gap(gaps,rate):"";
        if(!clipped)return lost;
        return lost.isEmpty()?"Перегрузка":"Перегрузка   •   "+lost;
    }
    private void line(RecordLibrary.Item item,int index){
        File f=item.file;
        boolean stems=item.stems();
        String origin=stems?"USB":WavTake.source(f);
        boolean ble="BLE".equals(origin);
        boolean fx=stems && item.tracks.length==7;
        boolean pcm=fx && StemTake.losslessMode(f);
        boolean incomplete=pcm && !StemTake.lossless(f);
        String label=stems?(fx?"5 + FX":"5 дорожек"):ble?"Bluetooth":"USB".equals(origin)?"USB":"WAV";
        String date=stamp.format(new Date(item.created));
        String format=label+"  ·  "+RecordLibrary.time(item.millis(),item.millis()<1000)+
                "  ·  "+RecordLibrary.frequency(item.rate)+(item.channels==1?"  ·  моно":"");
        String issues=warnings(stems?StemTake.clipped(f):WavTake.clipped(f),
                stems?StemTake.missing(f):WavTake.missing(f),item.rate);
        if(incomplete)
            issues=issues.isEmpty()?"Неполный дубль":"Неполный дубль  •  "+issues;
        else if(stems?StemTake.recovered(f):WavTake.recovered(f))
            issues=issues.isEmpty()?"Восстановлено":"Восстановлено  •  "+issues;
        LinearLayout row=ui.box(rows,true);row.setBackground(PixelDeck.chassis(ui.density(),false));
        if(index>0)ui.top(row,8);
        row.setPadding(ui.dp(6),ui.dp(11),ui.dp(4),ui.dp(11));
        Button play=ui.iconButton(row,"Слушать "+date,R.drawable.trainer_play,MINT,()->{});
        play.setBackground(ui.ripple(0xff342859,10));
        play.setCompoundDrawablesRelative(PixelDeck.glyph(PixelDeck.PLAY,MINT,ui.dp(22)),null,null,null);
        ui.gap(row,10);
        LinearLayout meta=ui.box(row,false);ui.weight(meta);
        ui.pixel(ui.text(meta,date,15,INK,true));
        ui.top(ui.text(meta,format,13,ble?VIOLET:SUB,false),4);
        if(pcm)ui.top(ui.text(meta,StemTake.transport(f)+(incomplete?"  ·  7 × PCM16":"  ·  PCM16 без потерь"),
                12,incomplete?SUB:MINT,false),4);
        else if(fx)ui.top(ui.text(meta,"Delay и Reverb  ·  IMA ADPCM",12,VIOLET,false),4);
        if(!issues.isEmpty())ui.top(ui.text(meta,issues,12,GOLD,true),4);
        TextView elapsed=ui.text(meta,"",13,MINT,true);ui.top(elapsed,4);ui.show(elapsed,false);
        play.setOnClickListener(v->{
            if(selected==play){stopPlayer();return;}
            if(!stems){play(f,play,elapsed,"");return;}
            String[] labels=new String[item.tracks.length];
            for(int i=0;i<labels.length;i++){
                String file=item.tracks[i].getName();
                labels[i]=file.substring(0,file.length()-4).replace('_',' ');
            }
            new PixelDialog(ui).setTitle("Слушать дорожку")
                    .setItems(labels,(d,i)->play(item.tracks[i],play,elapsed,labels[i]+"  ·  "))
                    .setNegativeButton("Отмена",null).show();
        });
        Button export=ui.iconButton(row,(stems?"Сохранить "+item.tracks.length+" WAV в ZIP за ":"Сохранить WAV за ")+date,
                R.drawable.ic_send,SUB,()->export(item));
        export.setCompoundDrawablesRelative(PixelDeck.glyph(PixelDeck.EJECT,VIOLET,ui.dp(22)),null,null,null);
        ui.enable(play,!recording && !busy());ui.enable(export,!recording && !busy());
    }
    private void play(File f,Button play,TextView progress,String prefix){
        if(recording || busy() || ui.isFinishing())return;
        stopPlayer();
        try(FileInputStream input=new FileInputStream(f)){
            MediaPlayer now=new MediaPlayer();
            player=now;selected=play;position=progress;
            play.setContentDescription("Остановить прослушивание");
            play.setCompoundDrawablesRelative(PixelDeck.glyph(PixelDeck.STOP,PixelDeck.ROSE,ui.dp(22)),null,null,null);
            ui.show(progress,true);progress.setText(R.string.rec_loading);
            now.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            now.setDataSource(input.getFD());
            now.setOnErrorListener((p,what,extra)->{if(player==p)playError();return true;});
            now.setOnCompletionListener(p->{if(player==p)stopPlayer();});
            now.setOnPreparedListener(p->{
                if(p!=player)return;
                try{p.start();deck.playback(true);updatePosition(p,prefix);}catch(IllegalStateException e){playError();}
            });
            now.prepareAsync();
        }catch(IOException | RuntimeException e){playError();}
    }
    private void updatePosition(MediaPlayer p,String prefix){
        if(player!=p)return;
        try{
            position.setText(ui.getString(R.string.rec_position,prefix,RecordLibrary.time(p.getCurrentPosition(),true)));
            position.postDelayed(()->updatePosition(p,prefix),200);
        }catch(IllegalStateException e){playError();}
    }
    private void playError(){stopPlayer();message("Не удалось воспроизвести этот WAV.",true);}
    void stopPlayer(){
        if(player==null)return;
        MediaPlayer old=player;player=null;old.release();
        deck.playback(false);
        selected.setCompoundDrawablesRelative(PixelDeck.glyph(PixelDeck.PLAY,MINT,ui.dp(22)),null,null,null);
        selected.setContentDescription("Слушать запись");
        ui.show(position,false);position=null;selected=null;
    }

    private void export(RecordLibrary.Item item){
        if(recording || busy())return;
        stopPlayer();
        pending=item.file.getName();
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(item.stems()?"application/zip":"audio/wav")
                .putExtra(Intent.EXTRA_TITLE,item.exportName());
        try{ui.startActivityForResult(intent,CREATE);}
        catch(RuntimeException e){pending=null;message("Не удалось открыть выбор папки.",true);}
    }
    void result(Uri destination,Runnable changed){
        String file=pending;pending=null;
        if(file==null || destination==null){render();return;}
        exporting=true;render();
        message("Создаём копию…",false);
        io.execute(()->{
            boolean ok=false;
            try{
                RecordLibrary.Item item=RecordLibrary.open(directory,file,StemTake::tracks);
                try(OutputStream out=ui.getContentResolver().openOutputStream(destination,"wt")){
                    if(out==null)throw new IOException();
                    if(item.stems())StemTake.export(item.file,out);
                    else RecordLibrary.copy(item,out);
                }
                ok=true;
            }catch(IOException | RuntimeException ignored){/* Local files stay untouched. */}
            boolean success=ok;
            ui.runOnUiThread(()->{
                if(ui.isDestroyed())return;
                exporting=false;render();changed.run();
                message(success?"Копия сохранена.":"Копия не завершена. Оригинал остался в «Моих записях».",!success);
            });
        });
    }
}
