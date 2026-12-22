// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import java.io.IOException;
import java.io.InputStream;

/** FM-1 stereo + five tracks. The optional SMK artwork is local to the dev build.
 * Tap the stage to switch pairs. All three input methods run on the UI thread. */
final class MascotStage extends View {
    private static final String[] CAST={"psy","lofi","synthwave","trance","house","dubstep","futurebass"};
    private static final int[] BEATS={4,8,8,8,8,4,8};
    private static final int AQUA=0xff64ffda, LILAC=0xffc1a1ff;
    private final MascotMotion music=new MascotMotion();
    private final Paint pixels=new Paint();
    private final Rect visible=new Rect();
    private final Rect source=new Rect();
    private final RectF dest=new RectF();
    private final float dp;
    private Bitmap dancers,backdrop;
    private final StageReaction reaction=new StageReaction();
    private final StageFeel feel=new StageFeel();
    private final StagePair pair=new StagePair();
    private final StageReadout readout;
    private int rail;
    private String description;
    private final StageBook book;
    private String locked;
    private int stride,cycle,project=-1;
    private int cast;
    private PixelStage scene;
    private boolean queued;
    private final Runnable redraw=()->{queued=false;invalidate();};

    MascotStage(Context context){
        super(context);
        dp=getResources().getDisplayMetrics().density;
        readout=new StageReadout(context);
        pixels.setFilterBitmap(false);
        cast=context.getSharedPreferences("stage",Context.MODE_PRIVATE).getInt("pair",0);
        if(cast<0 || cast>=CAST.length)cast=0;
        StageBook index;
        try{index=new StageBook(getResources().getAssets().open("mascots/stages.txt"));}
        catch(IOException absent){index=null;}
        book=index;
        setOnClickListener(v->{
            if(locked!=null)return;
            int next=(cast+1)%CAST.length;
            if(load(CAST[next],false)){
                cast=next;
                getContext().getSharedPreferences("stage",Context.MODE_PRIVATE).edit()
                        .putInt("pair",cast).apply();
                invalidate();
            }
        });
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        resize(getWidth(),getHeight());
        if(dancers==null)setStyle(locked);
    }
    private Bitmap decode(String name,int width,int height) throws IOException {
        try(InputStream input=getResources().getAssets().open("mascots/"+name+".png")){
            Bitmap sheet=BitmapFactory.decodeStream(input);
            if(sheet==null || sheet.getWidth()!=width || sheet.getHeight()!=height)
                throw new IOException("Invalid stage sheet "+name);
            return sheet;
        }
    }
    private boolean load(String id,boolean scenery){
        int slot=book==null ? -1:book.find(id);
        if(slot>=0)try{
            Bitmap sheet=decode("pair"+slot,512,1600);
            Bitmap art=scenery ? decode("scene"+slot,4*StageBook.SW,4*StageBook.SH):null;
            dancers=sheet;backdrop=art;
            stride=StageBook.STRIDE;cycle=book.beats[slot];
            return true;
        }catch(IOException ignored){/* Try an older local export below. */}
        for(int i=0;i<CAST.length;i++)if(CAST[i].equals(id))try{
            dancers=decode(CAST[i],512,1600);backdrop=null;
            stride=98;cycle=BEATS[i];
            return true;
        }catch(IOException ignored){break;}
        return false;
    }
    /** JAM owns the selection. Leaving JAM restores the user's regular pair. */
    void setStyle(String id){
        if(id!=null && id.isEmpty())id=null;
        if(dancers!=null && java.util.Objects.equals(id,locked))return;
        locked=id;
        if(!load(id==null?CAST[cast]:id,id!=null)){
            dancers=backdrop=null;stride=98;cycle=4;
        }
        setClickable(id==null && dancers!=null);
        description=dancers==null?"Движение и уровни пяти дорожек FM-1":
                id==null?"Коснись, чтобы сменить танцоров":"Сцена "+id;
        if(!feel.visible)setContentDescription(description);
        reaction.clear();invalidate();
    }
    /** The trainer is the sole source of judgements. A MIDI preview, metronome
     * or loud track can animate the other layer but cannot move this gauge. */
    void quality(int notes,int rhythm,int streak,int cue,boolean english){
        long now=SystemClock.elapsedRealtime();
        feel.judge(notes,rhythm,streak,cue,english,now);
        if(!feel.visible || cue==StageFeel.END)reaction.clear();
        else if(cue!=StageFeel.NONE)reaction.feedback(cue==StageFeel.HIT || cue==StageFeel.BACK ||
                cue==StageFeel.WIN,cue==StageFeel.WIN?8:streak,now);
        setContentDescription(feel.visible?feel.description(now):description);
        resize(getWidth(),getHeight());
        invalidate();
    }
    void jamMood(int mood,int rank){
        if(feel.jam(mood,rank)){
            setContentDescription(feel.description(SystemClock.elapsedRealtime()));
            invalidate();
        }
    }
    void feedback(boolean correct,int combo){
        reaction.feedback(correct,combo,SystemClock.elapsedRealtime());invalidate();
    }
    void accept(byte[] packet){
        if(music.accept(packet,SystemClock.elapsedRealtime())){
            int generation=packet[4]&4;
            if(project>=0 && project!=generation)clearQuality();
            project=generation;invalidate();
        }
    }
    void touch(int key,boolean down){
        if(music.touch(key,down,SystemClock.elapsedRealtime()))invalidate();
    }
    void clear(){
        clearMix();clearQuality();
    }
    void clearMix(){
        music.clear();project=-1;invalidate();
    }
    void clearQuality(){
        feel.clear();reaction.clear();setContentDescription(description);
        resize(getWidth(),getHeight());invalidate();
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(redraw);queued=false;
        music.clear();reaction.clear();feel.clear();scene=null;project=-1;super.onDetachedFromWindow();
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        scene=null;resize(w,h);
    }
    private void resize(int w,int h){
        int next=feel.visible?readout.height(h):0;
        if(scene!=null && rail==next)return;
        rail=next;
        scene=w<=0 || h<=rail ? null:new PixelStage(w,h-rail,dp);
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(scene==null)return;
        long time=SystemClock.elapsedRealtime();
        boolean animate=ValueAnimator.areAnimatorsEnabled();
        int state=canvas.save();
        canvas.scale(getWidth()/(float)scene.width,(getHeight()-rail)/(float)scene.height);
        canvas.clipRect(0,0,scene.width,scene.height);
        int cue=reaction.cue(time);
        scene.draw(canvas,music,time,animate,backdrop,backdrop==null?0:reaction.panel(music,time,animate));
        if(feel.visible)scene.weather(canvas,feel.mood,time,animate);
        for(int i=0;i<2;i++){
            float x=scene.width/2+(i==0?-scene.space:scene.space);
            dancer(canvas,i,x,time,animate?music.fade(time):0,animate?music.attack(time):0,animate);
        }
        if(cue!=0)scene.cue(canvas,cue,reaction.elapsed(time),animate);
        if(locked==null && dancers!=null){
            int center=scene.width/2, row=scene.height-4;
            pixels.setColor(0xff100b22);
            canvas.drawRect(center-25,row-2,center+25,row+3,pixels);
            for(int side=-1;side<=1;side+=2){
                pixels.setColor(LILAC);
                for(int j=-1;j<=1;j++){
                    int x=center+side*(22-Math.abs(j));
                    canvas.drawRect(x-1,row+j,x+1,row+j+1,pixels);
                }
            }
            for(int i=0;i<CAST.length;i++){
                int x=center+(i-3)*5;
                pixels.setColor(i==cast?AQUA:0xff9583ba);
                canvas.drawRect(x-1,row,x+1,row+1,pixels);
                if(i==cast)canvas.drawRect(x-1,row-1,x+1,row+2,pixels);
            }
        }
        canvas.restoreToCount(state);
        if(feel.visible)readout.draw(canvas,getWidth(),getHeight(),rail,feel,time);
        if(!queued && isShown() && hasWindowFocus() && getLocalVisibleRect(visible)
                && (cue!=0 || feel.event(time)!=0 || music.animating(time) || (animate && backdrop==null))){
            // One outstanding draw at most, even during a burst of BLE frames.
            queued=postDelayed(redraw,animate && (cue!=0 || music.animating(time))?33L:120L);
        }
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)invalidate();
    }
    private void dancer(Canvas canvas,int i,float x,long time,float fade,float strike,boolean animate){
        float unit=scene.unit, floor=scene.floor;
        float energy=music.drive[i]*fade, impulse=music.accent[i]*strike;
        float shift=(float)Math.sin(music.danceBeat(time)*Math.PI)*energy*unit*2;
        float cx=Math.round(x+(i==0?shift:-shift));
        float feet=Math.round(floor-unit*(impulse*4f+music.kick*strike*1.7f));
        int pose=animate?reaction.pose(music.pose(i,cycle,time),time,stride==StageBook.STRIDE):0;
        if(dancers!=null){
            if(pose!=0 && (reaction.cue(time)==3 || feel.mood>=3)){
                // A short trail sampled from this pair's actual choreography.
                for(int echo=2;echo>0;echo--){
                    int prior=(int)Math.floor((music.danceBeat(time)-echo*.2f)*64/cycle)&63;
                    pixels.setAlpha(echo==1?75:38);
                    figure(canvas,i*stride+1+prior,cx,feet,unit);
                }
                pixels.setAlpha(255);
            }
            figure(canvas,i*stride+pose,cx,feet,unit);
        }else pair.draw(canvas,i,cx,feet,unit,pose,feel.expression(i,time),time,animate);
    }
    private void figure(Canvas canvas,int frame,float cx,float feet,float unit){
        int sx=(frame%8)*64, sy=frame/8*64;
        source.set(sx,sy,sx+64,sy+64);
        dest.set(cx-32*unit,feet-56*unit,cx+32*unit,feet+8*unit);
        canvas.drawBitmap(dancers,source,dest,pixels);
    }
}
