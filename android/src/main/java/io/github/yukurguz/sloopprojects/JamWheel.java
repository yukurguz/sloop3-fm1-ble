// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import java.util.Arrays;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** One complete circle of fifths. Only the host can issue a hint or play a preview. */
final class JamWheel extends View {
    interface Listener {void picked(int slot);}
    // The geometry and hit test share ring boundaries and degree numbering.
    static final class Map {
        static final int SIDE=152, CENTER=24;
        static int pc(int index){return index*7%12;}
        static int hit(float x,float y,float width,float height){
            double unit=Math.min(width,height)/SIDE;
            if(unit<=0)return -1;
            return segment((x-width/2)/unit,(y-height/2)/unit);
        }
        static int segment(double x,double y){
            double r=x*x+y*y;
            if(r>76*76)return -1;
            if(r<29*29)return CENTER;
            int index=(int)Math.floor(Math.atan2(x,-y)*6/Math.PI+12.5)%12;
            return pc(index)+(r<52*52?12:0);
        }
        static final byte[] CELLS=new byte[SIDE*SIDE];
        static {
            for(int i=0;i<CELLS.length;i++){
                double x=i%SIDE-75.5,y=i/SIDE-75.5,r=Math.sqrt(x*x+y*y);
                int s=segment(x,y);
                if(s>=0 && s<CENTER){
                    int step=(s%12)*7%12;
                    double a=step*Math.PI/6;
                    double edge=(x*Math.sin(a)-y*Math.cos(a))*Math.tan(Math.PI/12)
                            -Math.abs(x*Math.cos(a)+y*Math.sin(a));
                    if(edge<.75 || Math.abs(r-52)<1 || r<30 || r>=75)s=-1;
                    else if(edge<=1.8 || Math.abs(r-52)<2.6 || r<31.5 || r>=73.5)s+=y<=0?25:50;
                }
                CELLS[i]=(byte)s;
            }
        }
    }

    private final Paint pen=new Paint(0);
    private final Rect plate=new Rect();
    private final int[] palette=new int[75], pixels=new int[Map.CELLS.length];
    private final Bitmap ring=Bitmap.createBitmap(Map.SIDE,Map.SIDE,Bitmap.Config.ARGB_8888);
    private final float[] dx=new float[12],dy=new float[12];
    private final String[] chords=new String[12];
    private final Listener listener;
    private final Runnable shine=()->{pending=false;invalidate();};
    private String title="",caption="";
    private boolean pending;
    private int pressed=-1,tonic=-1,chosen=-1,targets,held,scale,colours,chord;
    private final float slop;
    private float startX,startY;
    JamWheel(Studio owner,Listener listener){
        super(owner);
        this.listener=listener;
        pen.setTypeface(Studio.pixel(owner));
        pen.setTextAlign(Paint.Align.CENTER);pen.setFilterBitmap(false);
        setClickable(true);setFocusable(true);
        slop=android.view.ViewConfiguration.get(owner).getScaledTouchSlop();
        Arrays.fill(chords,"");
        for(int i=0;i<12;i++){
            double a=i*Math.PI/6;
            dx[Map.pc(i)]=(float)Math.sin(a);
            dy[Map.pc(i)]=(float)-Math.cos(a);
        }
    }
    private static int pcs(int keys,int base){
        int result=0;
        while(keys!=0){
            int key=Integer.numberOfTrailingZeros(keys);
            result|=1<<((base+key)%12);
            keys&=keys-1;
        }
        return result;
    }
    void display(Jam.Session s,int pc,int selected,int down,int hints,String name,String label){
        int notes=pcs(down,s.base),target=pcs(hints,s.base),mode=pcs(s.scaleMask,s.base);
        int colour=pcs(s.colourMask,s.base),harmony=pcs(s.harmonyMask,s.base);
        if(pc==tonic && selected==chosen && notes==held && target==targets && mode==scale &&
                colour==colours && harmony==chord && title.equals(name) && caption.equals(label)
                && Arrays.equals(chords,s.chords))return;
        tonic=pc;chosen=selected;held=notes;targets=target;scale=mode;colours=colour;chord=harmony;
        title=name;caption=label;
        System.arraycopy(s.chords,0,chords,0,12);
        for(int i=0;i<12;i++){
            int bit=1<<i;
            int outer=(scale&bit)==0?0xff352954:(chord&bit)!=0?0xff245361:
                    (colours&bit)!=0?0xff774766:0xff37457d;
            int inner=chords[i].isEmpty()?0xff1a1337:0xff543579;
            if((targets&bit)!=0)outer=0xff246579;
            if(i==pc)outer=GOLD;
            if((notes&bit)!=0)outer=(scale&bit)!=0?MINT:PINK;
            if(i==selected)inner=VIOLET;
            else if(!s.chord.isEmpty() && s.chord.equals(chords[i]))inner=MINT;
            setColour(i,outer);setColour(i+12,inner);
        }
        palette[Map.CENTER]=0xff18102e;
        for(int i=0;i<pixels.length;i++){
            int slot=Map.CELLS[i];
            pixels[i]=slot<0?0:palette[slot];
        }
        seal();
        ring.setPixels(pixels,0,Map.SIDE,0,0,Map.SIDE,Map.SIDE);
        invalidate();
    }
    // A little winged crystal and its reflection, cut into the centre
    // plaque. It lights up on a real attack, independently of the cue.
    private static final String[] SEAL={
            "...........+...........",
            "v.........+*+.........v",
            ".vvv.....+*oo+.....vvv.",
            "..ppvvv..+oox+..vvvpp..",
            "....pppv..+x+..vppp....",
            "......vvv..+..vvv......",
            "........p.....p........"
    };
    private void seal(){
        int centre=held!=0?MINT:chosen>=0?GOLD:VIOLET;
        for(int y=0;y<SEAL.length;y++)for(int x=0;x<SEAL[y].length();x++){
            int c;
            switch(SEAL[y].charAt(x)){
                case '+':c=GOLD;break;
                case '*':c=INK;break;
                case 'o':c=centre;break;
                case 'x':c=held!=0?0xff299eaa:0xff9a4ea0;break;
                case 'v':c=0xff8355cc;break;
                case 'p':c=0xffe174b3;break;
                default:continue;
            }
            pixels[(53+y)*Map.SIDE+65+x]=c;
            pixels[(97-y/2)*Map.SIDE+65+x]=c==centre?centre:0xff543579;
        }
    }
    private void setColour(int index,int c){
        palette[index]=c;
        palette[index+25]=Color.rgb(57+Color.red(c)*3/4,53+Color.green(c)*3/4,62+Color.blue(c)*3/4);
        palette[index+50]=Color.rgb(Color.red(c)*2/3,Color.green(c)*2/3,Color.blue(c)*2/3);
    }
    private void name(Canvas c,float x,float y,String s,int color,float size,float maxWidth){
        pen.setColor(color);pen.setTextSize(size);
        if(pen.measureText(s)>maxWidth)pen.setTextSize(size*maxWidth/pen.measureText(s));
        c.drawText(s,Math.round(x),Math.round(y-(pen.ascent()+pen.descent())*.5f),pen);
    }
    private void gem(Canvas c,float x,float y,float u,int color){
        pen.setColor(color);
        c.drawRect(x-u*2,y-u,x+u*2,y+u,pen);
        c.drawRect(x-u,y-u*2,x+u,y+u*2,pen);
    }
    @Override protected void onDraw(Canvas c){
        if(tonic<0)return;
        float x=getWidth()*.5f,y=getHeight()*.5f;
        int radius=Math.min(getWidth(),getHeight())/2;
        float unit=radius/76f;
        plate.set((int)x-radius,(int)y-radius,(int)x+radius,(int)y+radius);
        c.drawBitmap(ring,null,plate,pen);
        boolean moving=isShown() && hasWindowFocus() && ValueAnimator.areAnimatorsEnabled();
        int frame=moving?(int)(SystemClock.uptimeMillis()/165):0;
        for(int i=0;i<12;i++){
            float xx=dx[i]*unit,yy=dy[i]*unit;
            int b=1<<i;
            boolean lit=(held&b)!=0 || tonic==i;
            int hue=lit?DARK:(scale&b)==0?SUB:(colours&b)!=0?GOLD:(chord&b)!=0?MINT:INK;
            name(c,x+xx*63,y+yy*63,Jam.NOTES[i],hue,unit*9,unit*21);
            if((targets&b)!=0)gem(c,x+xx*71,y+yy*71,unit*.78f,lit?DARK:MINT);
            int tile=palette[i+12];
            name(c,x+xx*41,y+yy*41,chords[i].isEmpty()?"·":chords[i],
                    tile==MINT || tile==VIOLET?DARK:chords[i].isEmpty()?LINE:INK,unit*8,unit*17.5f);
        }
        for(int i=0;i<12;i++){
            int phase=(i+frame)%12;
            gem(c,x+dx[i]*unit*27,y+dy[i]*unit*27,unit*(phase==0?1.06f:.54f),
                    phase==0?GOLD:phase==1?VIOLET:0xff634c90);
        }
        name(c,x,y-5*unit,title,MINT,unit*15,unit*42);
        name(c,x,y+9*unit,caption,SUB,unit*7,unit*39);
        if(moving && !pending){pending=true;postDelayed(shine,165);}
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(shine);pending=false;super.onDetachedFromWindow();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)invalidate();
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            startX=e.getX();startY=e.getY();
            pressed=Map.hit(startX,startY,getWidth(),getHeight());
            return pressed>=0;
        }
        if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_POINTER_DOWN ||
                Math.hypot(e.getX()-startX,e.getY()-startY)>slop)pressed=-1;
        if(action==MotionEvent.ACTION_UP && pressed>=0)performClick();
        return true;
    }
    @Override public boolean performClick(){
        super.performClick();
        int hit=pressed;pressed=-1;
        listener.picked(hit<0?Map.CENTER:hit);
        return true;
    }
}
