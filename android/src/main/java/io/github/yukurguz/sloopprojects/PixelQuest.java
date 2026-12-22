// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import static io.github.yukurguz.sloopprojects.Studio.*;

/** A twelve-island musical journey. The course supplies the actual
 * completed chapters and the next one to visit. No progress is stored here. */
final class PixelQuest extends View {
    private static final int W=174,H=54;
    private static final int BLACK=0xff110b28, LILAC=0xff8872de, SEA=0xff286489;
    private static final int[] ALTITUDE={37,31,31,36,32,28,31,35,34,29,32,37};
    private static final int[] ACCENTS={MINT,VIOLET,PINK,GOLD,CYAN,MINT,PINK,VIOLET,GOLD,CYAN,MINT,PINK};
    private static final String[] CAT={
        "        w       ",
        "       ggww     ",
        "      vvvg      ",
        "     vvvvvg     ",
        "    vvvwvvvg    ",
        "   ggwwgggggg   ",
        "   pwpwwwwpwp   ",
        "  mgwwwwwwwwgm  ",
        "  mgwkwwwwkwgm  ",
        "  mgwkwwwwkwgm  ",
        "   vwpwwwwpwv   ",
        "    vwwkkwwv    ",
        "   vvmggggmvv   ",
        "  vvgwwwwwggvv  ",
        "  vgwwkwkwwwgv  ",
        "   mggggggggm   ",
        "    vv    vv    "
    };
    private static final String[] STAR={
        "    yy    ","    yy    ","   ywwy   ","yyywwyyyyy"," ywyyyyyy ",
        "  yyyygg  ","  yyyggg  "," yygggggg "," yygg  gg "," yg    gg "
    };
    private static final String[] CHECK={
        "          ","        aa","       aaw","      aaw ","aa   aaw  ",
        "waa aaw   "," waaww    ","  aww     ","   w      ","          "
    };
    private static final String[] GEM={
        "          ","   aaaa   ","  awwaaa  "," amwaaaag "," ammaaagg ",
        "  amaagg  ","   aagg   ","    ag    ","          ","          "
    };
    // Each chapter has a distinct emblem. The same symbols identify the
    // chapter in the list and in the open lesson.
    private static final String[][] EMBLEMS={
        {"      aaaw","   aaawwaa","  aammmmaa","  aa    aa","  aa    aa",
         "  aa  yyya","  aa  yyy ","pppa   y  ","ppp       "," p        "},
        {" aaaaaaaa ","aawwwwwgaa","aawwwwwgaa","aaggggggaa","aaaaaaaaaa",
         "aaggggggaa","aagwwwwgaa","aagppppgaa","aagwwwwgaa"," gggggggg "},
        {"       yyy","      yy  "," yy  yy   ","  yy      "," awwwwwwa ",
         "agaaaaaaga","awggggggwa","awpgagpgwa","agpgagpgga"," aaaaaaaa "},
        {" aaaaaaaa ","avvvvvvvva","avvwwwwvva","avvvvvvvva","avvaaaavva",
         "avawwggava","avagppgava","avaggagava","avvaaaavva"," aaaaaaaa "},
        {"gggggggggg","gpgggmyggg","gaaaaaaaag","wwgwwgwwgw","wwgwwgwwgw",
         "wwgwwgwwgw","wgwwgwwgww","wgwwgwwgww","agaagaagaa","gggggggggg"},
        {"        yy","        yy","      aa  ","      aa  ","    mm  gg",
         "    mm  gg","  pp  gg  ","  pp  gg  ","ww  gg  gg","ww  gg  gg"},
        {"    aa    ","   awwa   ","   agga   ","    aa  yy","        yy",
         " mmm      ","mwwgm aaa ","mgggmawwga","mgggmaggga"," mmm  aaa "},
        {" a  a  a  "," w  a  a  ","mmm a  a  ","mmm a  a  "," g  a yyy ",
         " a  a yyy "," a ppp g  "," a ppp a  "," a  g  a  "," a  a  a  "},
        {"aaa gg ppp","aaa gg ppp","aaa gg ppp","          ","ggg ww ggg",
         "ggg ww ggg","          ","mmm gg aaa","mmm gg aaa","mmm gg aaa"},
        {"  aaaaaaa "," awgggggga"," awmm  ag "," aw    a  "," aw pp a  ",
         " aw    a  "," awyyy a  "," aw    a  ","awwwwwwa  "," aaaaaa   "},
        {"   aaa    ","  awwwa   ","  aggga   ","  agmgag a","  aggga ga",
         "  aggga ga","  agmgag a","  aggga   ","  awwwa   ","   aaa    "},
        {" aaaaaaaa ","agggggggga","agwwggwwga","agwyggywga","agwwggwwga",
         "agggggggga","aaaaaaaaaa","aaaggggaaa","aagppppgaa"," gggggggg "},
        {"   aaaa   ","  awwwaa  "," awwgggaa "," awggggga "," awggggga ",
         "  agggga  ","   agga   ","   yyyy   ","   gggg   ","    yy    "},
        {"   aa     ","   wa     ","   wa aa  ","   wa wa a","pp wawawaa",
         " wwaaaaaaa","  waaaaaga","   waaaag ","    gggg  ","    aaaa  "},
        {"  aaaaaa  "," awwwwwwa "," aaappaaaa"," aappppaaa"," aappppaaa",
         " aaappaaaa"," aaaaaaaa "," aa       "," aa       "," gg       "}
    };
    static int accent(int chapter){return ACCENTS[chapter%ACCENTS.length];}
    private final Paint brush=new Paint(0);
    private final Rect bounds=new Rect();
    private boolean scheduled;
    private final Runnable animateStep=()->{scheduled=false;invalidate();};
    private final int here;
    private final Bitmap scene;
    private final Bitmap page;
    private final Canvas layer;

    public PixelQuest(Context context){this(context,0,new boolean[0]);}
    PixelQuest(Context context,int chapter,boolean[] completed){
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        brush.setFilterBitmap(false);
        here=chapter%ALTITUDE.length;
        scene=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
        page=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
        layer=new Canvas(page);
        scenery(new Canvas(scene),completed);
    }
    private static void rect(Canvas c,Paint p,int x,int y,int w,int h,int color){
        p.setColor(color);c.drawRect(x,y,x+w,y+h,p);
    }
    private static int dye(char key,int accent){
        switch(key){
            case 'a':return accent;
            case 'w':return INK;
            case 'y':return GOLD;
            case 'g':return 0xff914872;
            case 'v':return 0xff9955e9;
            case 'm':return MINT;
            case 'p':return PINK;
            case 'k':return BLACK;
            default:return 0;
        }
    }
    private static void sprite(Canvas c,Paint p,int x,int y,String[] rows,int accent){
        for(int j=0;j<rows.length;j++){
            String s=rows[j];
            for(int i=0;i<s.length();i++){
                int color=dye(s.charAt(i),accent);
                if(color!=0)rect(c,p,x+i,y+j,1,1,color);
            }
        }
    }
    private void block(Canvas c,int x,int y,int w,int h,int color){rect(c,brush,x,y,w,h,color);}
    private void sparkle(Canvas c,int x,int y,int color){
        block(c,x-1,y,3,1,color);block(c,x,y-1,1,3,color);block(c,x,y,1,1,INK);
    }
    private int x(int i){return 10+i*14;}
    private void scenery(Canvas c,boolean[] completed){
        c.drawColor(0xff1d1643);
        int[] sky={0xff261953,0xff321e69,0xff482782,0xff633496,0xffa14db2,0xffe179ae};
        for(int i=0;i<sky.length;i++)block(c,0,3+4*i,W,4,sky[i]);
        block(c,0,27,W,H-27,0xff493386);
        // A ringed moon mirrored in the water.
        for(int d=-9;d<=9;d++){
            int span=(int)Math.sqrt(90-d*d);
            block(c,136-span,15+d,1+span*2,1,d<-4?INK:d<0?GOLD:d<4?0xffff907b:PINK);
        }
        for(int i=0;i<17;i++)block(c,119+i*2,20-i/2,3,1,i%3==0?INK:VIOLET);
        for(int i=0;i<49;i++){
            int x=(7+i*47)%W,y=(31*i+7*i*i+3)%21;
            block(c,x,y,1,1,i%3==0?INK:LILAC);
        }
        // Mountain ridges, distant towers and two-color circuit traces.
        for(int i=0;i<W;i++){
            int ridge=22+Math.abs(i%35-17)/2+(i/3)%3;
            block(c,i,ridge,1,32-ridge,0xff473277);
        }
        for(int i=0;i<38;i++){
            int x=i*5,h=3+((i*9+i*i)%13);
            block(c,x,34-h,4,h,0xff281951);block(c,x+1,32-h,1,2,0xff281951);
            block(c,x+1,35-h,1,1,i%2==0?MINT:PINK);
            if(h>6)block(c,x+1,38-h,2,1,LILAC);
        }
        block(c,0,34,W,20,0xff161d49);
        for(int i=0;i<68;i++)block(c,(37*i)%W,34+(i*11)%19,2+i%6,1,i%4==0?0xff63438f:SEA);
        for(int i=0;i<ALTITUDE.length;i++){
            int x=x(i),y=ALTITUDE[i];
            // Floating rock with crystalline facets tapering below the bridge.
            for(int k=0;k<9+i%4;k++){
                int half=Math.max(1,7-k/2);
                block(c,x-half,y+3+k,2*half,1,0xff191231);
                block(c,x-half,y+3+k,half,1,k%3==1?0xff553a8a:0xff362568);
                if(k%3==0)block(c,x+half-2,y+3+k,1,1,SEA);
            }
            block(c,x-7,y+2,14,2,BLACK);
            block(c,x-6,y+2,12,1,i==here?MINT:VIOLET);
            if(i%3==1)block(c,x-3,y+4,1,H-y,SEA);
        }
        for(int i=0;i<ALTITUDE.length;i++){
            int x=x(i),y=ALTITUDE[i];
            boolean done=i<completed.length && completed[i];
            if(i>0){
                int prev=ALTITUDE[i-1];
                for(int j=3;j<13;j+=2){
                    int v=prev+(y-prev)*j/14;
                    block(c,x-15+j,v-1,3,3,BLACK);
                    block(c,x-14+j,v,1,1,done?GOLD:VIOLET);
                }
            }
            if(done) sprite(c,brush,x-5,y-7,STAR,GOLD);
            else {
                block(c,x-2,y-2,5,5,BLACK);
                block(c,x-1,y-3,3,7,BLACK);
                block(c,x-1,y-1,3,3,i==here?MINT:LILAC);
                block(c,x,y,1,1,INK);
            }
        }
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        int width=MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width,resolveSize((width*H+W/2)/W,heightSpec));
    }
    @Override protected void onDraw(Canvas canvas){
        boolean animate=ValueAnimator.areAnimatorsEnabled() && isShown() && hasWindowFocus();
        int phase=animate?(int)(SystemClock.uptimeMillis()/240)%12:0;
        brush.setColor(INK);layer.drawBitmap(scene,0,0,brush);
        for(int i=0;i<4;i++)
            sparkle(layer,20+40*i,4+(i*7)%12,(phase+i)%3==0?INK:VIOLET);
        int x=x(here),y=ALTITUDE[here];
        sprite(layer,brush,x-8,y-21-(phase%6<3?1:0),CAT,MINT);
        int nx=x+(here==11?-10:9),ny=y-17-phase%4;
        block(layer,nx,ny,2,2,GOLD);block(layer,nx+1,ny-3,1,4,GOLD);block(layer,nx+2,ny-3,2,1,INK);
        bounds.set(0,0,getWidth(),getHeight());
        canvas.drawBitmap(page,null,bounds,brush);
        if(animate && !scheduled)scheduled=postDelayed(animateStep,240);
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(animateStep);scheduled=false;
        super.onDetachedFromWindow();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);if(focused)invalidate();
    }

    /** Two rendering modes: chapter crest or a connected lesson node. */
    static final class Badge extends View {
        final Paint ink=new Paint();
        private final int crest;
        private int status;
        private boolean last;
        public Badge(Context context){this(context,0);}
        Badge(Context context,int crest){
            super(context);
            this.crest=crest;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void state(int state,boolean end){status=state;last=end;invalidate();}
        @Override protected void onDraw(Canvas c){
            float unit=Math.max(1,Math.min(getWidth(),getHeight())/16);
            int size=Math.round(unit*16);
            int cx=(getWidth()-size)/2,cy=(getHeight()-size)/2;
            int hue=crest==12?GOLD:crest==13?MINT:crest==14?VIOLET:
                    crest>=0?accent(crest):status==3?GOLD:status!=0?MINT:LILAC;
            if(crest<0){
                int y=last?getHeight()/2:getHeight(),u=(int)unit;
                for(int v=0;v<y;v+=u*3)rect(c,ink,getWidth()/2-u,v,2*u,u*2,0xff584475);
            }
            c.save();c.translate(cx,cy);c.scale(unit,unit);
            rect(c,ink,3,0,10,16,hue);rect(c,ink,1,2,14,12,hue);
            rect(c,ink,0,4,16,8,hue);
            rect(c,ink,3,1,10,14,BLACK);rect(c,ink,2,2,12,12,BLACK);
            rect(c,ink,1,4,14,8,BLACK);
            rect(c,ink,3,3,10,10,PANEL);
            if(crest>=0)sprite(c,ink,3,3,EMBLEMS[crest%EMBLEMS.length],hue);
            else if(status==3)sprite(c,ink,3,3,STAR,GOLD);
            else if(status==2)sprite(c,ink,3,3,CHECK,MINT);
            else if(status==1)sprite(c,ink,3,3,GEM,MINT);
            else{
                rect(c,ink,7,6,2,4,hue);rect(c,ink,6,7,4,2,hue);
                rect(c,ink,7,7,2,2,INK);
            }
            c.restore();
        }
    }
}
