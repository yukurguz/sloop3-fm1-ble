// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

/** A tiny stage shared by the three archive screens. Only full scenes animate.
 * Inventory icons are recycled views with deterministic, still pixel art. */
final class PixelRelic extends View {
    static final int ARCHIVE=1, QUEST=2, VAULT=3;
    static final int BOOK=0, FLASK=1, DISC=2, CRYSTAL=3, CHEST=4, SYNTH=5, SCROLL=6, NOTE=7, GUIDE=8;
    private static final int NIGHT=0xff130e2c, SHADOW=0xff0b0920, RIM=0xff59417f,
            MINT=0xff64ffda, GOLD=0xffffcf67, INK=0xfffff4de, VIOLET=0xffc1a1ff,
            ROSE=0xffff79b5, TEAL=0xff27aeaa, WINE=0xffb34782, PURPLE=0xff8258db;
    private static final int[] BRIGHT={MINT,ROSE,GOLD,VIOLET,0xff93d9ff,0xffccf772};
    private static final int[] SHADE={TEAL,WINE,0xffce7a44,PURPLE,0xff427adf,0xff61aa66};
    private static final int[] FLOAT={0,0,-1,-1,-2,-2,-1,-1,0,0,1,1};
    // @ and + are the two inks of a relic. W = paper, G = gold, P = rose.
    private static final String[][] TILE={
        { "....##...##....", ".###WW###WW###.", ".#WWWWG#GWWWW#.", "@#WGGGW#WGGGW#@", "@#WWWWW#WWWWW#@",
          "@#WGGWW#WWGGW#@", "@#WWWWW#WWWWW#@", "@##WWWG#GWWW##@", "+@@###W#W###@@+", ".+++@@@G@@@+++.", "....+++#+++...." },
        { "...GGGGG...", "...GWWWG...", "....+#+....", "....W#+....", "...W###+...", "..W#####+..", ".W#@@###@+.",
          ".W@@@#@@@+.", "W@W@@@@+@@+", "W@W@@@@+@@+", "+@@@@@+++++", ".+@@++++++.", "..+++++++.." },
        { "..@@@@@@@@@@.", ".@#WWWWW#G#@+", "@@#WWWWW#G#@+", "@@#WWWWW###@+", "@@#########@+", "@@@@@@@@@@@@+",
          "@@+++++++++@+", "@+WWWWWWWWW++", "@+WGGGGGGGW++", "@+WWWWWWWWW++", "@+WGGGGGWWW++", "@+WWWWWWWWW++", ".+++++++++++." },
        { "......W......", ".....W@@.....", "....W@@@+....", "...W@@#@@+...", "..W@@@#@@++..", ".W@@@W#@@+++.",
          "W@@@WW#@@++++", ".++WW@#@++++.", "..+@@@#@+++..", "...+@@#+++...", "....+@#++....", ".....+#+.....", "......+......" },
        { "...GGGGGGG...", ".GGG@@@@@GGG.", "GG+G@@@@@G+GG", "G++G+++++G++G", "G++G+++++G++G", "GGGGWWWGGGGGG",
          "####G#G######", "@++@GGG@+++@@", "@++G+++G+++@+", "@++G+++G+++@+", "GGGGGGGGGGGGG", ".##.......##." },
        { ".@@@@@@@@@@@@@.", "@+@@@+++W++@+@@", "@+G@P+WW+W+@G+@", "@+++++@@@+++++@", "@+###########+@", "@+W#W#WW#W#WW+@",
          "@+W#W#WW#W#WW+@", "@+WWWWWWWWWWW+@", "@+WGWGWGWGWGW+@", ".+++++++++++++." },
        { ".GGGGGGGGGGG.", "GWWWGWGWWWGWG", "G+GGGGGGGGG+G", ".GWWWWWWWWWG.", ".GW+++++++WG.", ".GWWWWWWWWWG.",
          ".GW++++WWWWG.", ".GWWWWWWPWWG.", ".GW+++WPPPWG.", "GGWWWWWGPGGG.", "G+GGGGGGGGG+G", ".GGGGGGGGGGG." },
        { "......@@@@@", "..@@@@@@@W@", "..@@@++++@@", "..@+.....@+", "..@+.....@+", "..@+.....@+",
          "..@+...@@@+", "..@+..@WW@+", ".@@+..@@@++", "@W@+...+++.", "@@@+.......", ".++........" },
        { "...@@.....@@...", "..@WW@...@WW@..", "..@+@G@@@G@+@..", "..+@@@GGG@@@+..", ".+@@@+@@@+@@@+.",
          ".+@WGW###WGW@+.", "++@W#W###W#W@++", "++@@+++++++@@++", "+@+WWWWGWWWW+@+", ".+@+WWWGWWW+@+.",
          "..++@@WWW@@++..", "...+@@@G@@@+...", "...+G+++++G+...", "...GG.....GG..." }
    };
    private final int stage;
    private final Paint brush=new Paint();
    private int glyph,ink,shade,earned,max;
    private boolean trophy;
    private Canvas canvas;

    public PixelRelic(Context context){this(context,0);}
    PixelRelic(Context context,int stage){
        super(context);this.stage=stage;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    static PixelRelic banner(Studio owner,LinearLayout page,int stage,int height){
        PixelRelic scene=new PixelRelic(owner,stage);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,owner.dp(height));
        params.bottomMargin=owner.dp(7);
        page.addView(scene,params);
        // Leave room for results in landscape, split screen or with IME open.
        page.addOnLayoutChangeListener((v,l,t,r,b,l0,t0,r0,b0)->{
            int visibility=b-t>=owner.dp(474)?VISIBLE:GONE;
            if(scene.getVisibility()!=visibility)scene.setVisibility(visibility);
        });
        return scene;
    }
    static PixelRelic tile(Context context,int glyph,String key){
        PixelRelic v=new PixelRelic(context,0);v.bind(glyph,key,false);return v;
    }
    void bind(int type,String key,boolean complete){
        glyph=type;
        int i=Math.floorMod(key.hashCode(),BRIGHT.length);
        ink=complete?GOLD:BRIGHT[i];shade=complete?SHADE[2]:SHADE[i];
        trophy=complete;invalidate();
    }
    void progress(int value,int total){earned=value;max=total;invalidate();}
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);if(focus && stage!=0)invalidate();
    }
    @Override protected void onVisibilityChanged(View v,int state){
        super.onVisibilityChanged(v,state);if(stage!=0 && state==VISIBLE)invalidate();
    }
    @Override protected void onDraw(Canvas c){
        int h=stage==0?21:48;
        if(getWidth()<=0||getHeight()<=0)return;
        float step=Math.min(getHeight()/(float)h,getWidth()/(stage==0?21f:96f));
        int w=Math.round(getWidth()/step);
        int save=c.save();canvas=c;
        c.scale(step,step);
        boolean run=stage!=0 && hasWindowFocus() && isShown() && ValueAnimator.areAnimatorsEnabled();
        if(stage==0){
            frame(0,0,21,21,trophy?0xff664729:0xff3a2b62);
            frame(1,1,19,19,NIGHT);
            rect(2,1,6,1,ink);rect(13,19,6,1,shade);
            sprite(glyph,10,10,ink,shade);
            if(trophy)star(17,4,GOLD,2);
        }else scene(w,run?(int)(SystemClock.uptimeMillis()/145%2880L):0);
        c.restoreToCount(save);canvas=null;
        if(run)postInvalidateDelayed(145);
    }
    private void rect(int x,int y,int w,int h,int color){
        brush.setColor(color);canvas.drawRect(x,y,x+w,y+h,brush);
    }
    private void frame(int x,int y,int w,int h,int color){
        rect(x+2,y,w-4,h,color);rect(x+1,y+1,w-2,h-2,color);rect(x,y+2,w,h-4,color);
    }
    private void star(int x,int y,int color,int size){
        rect(x-size,y,size*2+1,1,color);rect(x,y-size,1,size*2+1,color);rect(x,y,1,1,INK);
    }
    private void sprite(int id,int cx,int cy,int color,int low){
        String[] image=TILE[id];
        int left=cx-image[0].length()/2,top=cy-image.length/2;
        for(int y=0;y<image.length;y++){
            String line=image[y];
            for(int x=0;x<line.length();x++){
                char ch=line.charAt(x);if(ch=='.')continue;
                int fill=ch=='@'?color:ch=='+'?low:ch=='G'?GOLD:ch=='W'?INK:ch=='P'?ROSE:SHADOW;
                rect(left+x,top+y,1,1,fill);
            }
        }
    }
    private void scene(int w,int t){
        int mid=w/2,bob=FLOAT[t%12],accent=stage==QUEST?MINT:stage==VAULT?GOLD:ROSE;
        frame(0,0,w,48,RIM);
        frame(1,1,w-2,46,0xff201848);
        rect(2,11,w-4,23,0xff382064);
        rect(2,19,w-4,13,0xff632d87);
        rect(2,26,w-4,6,0xffb94593);
        rect(2,31,w-4,14,0xff311e58);
        // Luminous stepped sun behind a mountain range.
        for(int y=-15;y<=15;y++){
            int r=(int)Math.sqrt(16*16-y*y);
            if(y<5 || (y&3)!=2)rect(mid-r,20+y,2*r,1,y<-6?0xff5849ac:y<0?PURPLE:0xffbf60ae);
        }
        for(int i=0;i<w/4;i++){
            int x=3+(i*83+13)%(w-6),y=3+(i*37+i*i)%22;
            if(Math.abs(x-mid)<8)continue;
            int s=(i+t/2)%15;
            if(s<2)star(x,y,accent,s+1);
            else rect(x,y,1,1,s<6?INK:VIOLET);
        }
        for(int x=2;x<w-2;x+=2){
            int distance=Math.abs(mid-x);
            int peak=30-Math.min(10,distance/4)+Math.abs((distance%24)-12)/2;
            rect(x,peak,Math.min(2,w-2-x),37-peak,0xff46357f);
            rect(x,peak,Math.min(2,w-2-x),1,VIOLET);
            int ridge=35-Math.min(11,distance/4)+Math.abs((distance%14)-7)/2;
            rect(x,ridge,Math.min(2,w-2-x),42-ridge,0xff211442);
        }
        // Two different doorways frame the quest shrine and the record vault.
        for(int side=0;side<2;side++){
            int saved=canvas.save();
            if(side==1){canvas.translate(w,0);canvas.scale(-1,1);}
            if(stage==ARCHIVE){
                rect(2,3,19,40,SHADOW);rect(3,3,2,41,PURPLE);
                for(int row=0;row<4;row++){
                    int y=12+row*10;
                    rect(4,y,18,1,ROSE);rect(4,y+1,18,1,RIM);
                    for(int i=0;i<5;i++){
                        int j=(i*3+row+side)%6,x=6+3*i,height=5+(i+row)%4;
                        rect(x,y-height,2,height,SHADE[j]);rect(x,y-height,1,height,BRIGHT[j]);
                        rect(x,y-3,2,1,GOLD);
                    }
                }
                // Suspended pendant with a pulsing core.
                rect(25,2,1,10,RIM);star(25,13,accent,2+(t/4)%2);
            }else{
                rect(4,5,3,38,NIGHT);rect(5,5,1,37,PURPLE);
                rect(3,4,22,3,NIGHT);rect(4,4,19,1,VIOLET);
                rect(10,7,10,13,WINE);rect(11,7,8,12,PURPLE);
                rect(10,19,4,2,ROSE);rect(16,19,4,2,ROSE);star(15,13,GOLD,2);
                for(int i=0;i<3;i++){
                    int x=3+i*7,y=28+i*3;
                    rect(x,y,7,15-i*3,NIGHT);rect(x,y,7,1,TEAL);
                    rect(x+2,y+2,1,3,MINT);
                }
            }
            rect(2,40,22,4,SHADOW);
            if(mid>=64){
                // An archivist on the parapet, opposite a crystal lantern.
                int x=mid/2+3;
                rect(x-9,39,19,3,NIGHT);rect(x-8,39,17,1,RIM);
                if(side==0){
                    sprite(GUIDE,x,31,stage==VAULT?GOLD:VIOLET,PURPLE);
                    star(x+9,24+bob,MINT,1);
                }else{
                    rect(x-2,26,5,13,SHADOW);rect(x-1,29,1,9,PURPLE);
                    rect(x-4,26,9,2,GOLD);rect(x-3,28,7,1,WINE);
                    sprite(CRYSTAL,x,18+bob,ROSE,WINE);
                }
            }
            for(int k=0;k<8;k++){
                int x=mid-11-k*3,y=24+(k*7+t/2)%16;
                rect(x,y,2,1,k%3==0?accent:VIOLET);
            }
            canvas.restoreToCount(saved);
        }
        // Floating plinth, alternating contacts, scattered motes.
        frame(mid-18,31,37,5,SHADOW);rect(mid-15,31,31,1,accent);
        rect(mid-12,35,25,2,PURPLE);rect(mid-9,37,19,1,TEAL);
        for(int i=0;i<7;i++)rect(mid-13+i*4,33,3,1,(i+t)%5<2?GOLD:RIM);
        if(stage==ARCHIVE){
            sprite(BOOK,mid,24+bob,MINT,TEAL);
            sprite(NOTE,mid,10-bob,GOLD,WINE);
            star(mid-11,12+bob,ROSE,2);star(mid+12,17-bob,MINT,2);
        }else if(stage==QUEST){
            sprite(CRYSTAL,mid,18+bob,MINT,TEAL);
            for(int k=0;k<5;k++){
                double a=(k+t/12.0)*Math.PI*2/5;
                star(mid+(int)(12*Math.cos(a)),18+(int)(10*Math.sin(a)),k%2==0?GOLD:ROSE,1);
            }
        }else{
            sprite(CHEST,mid,24,ROSE,WINE);
            for(int k=0;k<5;k++){
                int x=mid-12+k*6,y=7+(t+k*4)%12;
                rect(x-1,y,3,4,GOLD);rect(x,y,1,3,INK);
            }
        }
        rect(4,43,w-8,2,NIGHT);
        if(max>0){
            int filled=Math.min(w-8,Math.round((w-8)*(float)earned/max));
            rect(4,43,filled,2,accent);
            for(int i=0;i<=10;i++){
                int x=4+i*(w-8)/10;
                rect(x-1,42,2,4,NIGHT);
                rect(x-1,43,2,2,i*max<=earned*10?GOLD:RIM);
            }
        }else for(int i=-4;i<=4;i++)rect(mid+i*5,43,3,1,i==0?GOLD:accent);
    }
}
