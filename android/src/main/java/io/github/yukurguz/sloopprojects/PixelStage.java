// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

/** Low resolution scenery. The forest and the console are baked on resize.
 * The drifting sky never participates in the response to the audio. */
final class PixelStage {
    private static final int NIGHT=0xff100b22, PLUM=0xff221941, TEAL=0xff64ffda,
            LILAC=0xffc1a1ff, GOLD=0xffffcf67, PINK=0xffff79b5, WARM=0xfffff4de;
    private static final int[] TRACK={0xff62b5ff,0xff64ffb0,GOLD,0xfffa8bdf,0xffff8652};
    private static final int[] SKY={0xff100b22,0xff171331,0xff21194a,0xff2c205c,0xff402774,0xff54378c,0xff7250a8};
    private final Paint p=new Paint();
    private final Rect tile=new Rect(), bounds=new Rect();
    private final Bitmap forest,night;
    final int width,height,floor,space;
    final float unit;
    private final int mid,cy,r,horizon,woofer;
    private final boolean tall;
    private int seed=64851;
    PixelStage(int w,int h,float density){
        int zoom=Math.max(1,Math.round(Math.min(1.45f*density,h/80f)));
        zoom=Math.max(zoom,Math.max((w+539)/540,(h+419)/420));
        width=Math.max(1,Math.round((float)w/zoom));
        height=Math.max(1,Math.round((float)h/zoom));
        mid=width/2;
        tall=height>width*.58f;
        unit=Math.min(width/(tall?108f:146f),height/(tall?75f:66f));
        floor=Math.round(height*(tall?.77f:.835f));
        horizon=floor-Math.round(height*.14f);
        space=Math.round(Math.min(width*.254f,unit*46));
        cy=Math.round(height*(tall?.28f:.425f));
        r=Math.max(8,Math.round(Math.min(height*(tall?.186f:.296f),width*(tall?.18f:.116f))));
        woofer=Math.max(3,Math.min((mid-space-Math.round(16*unit))/3,height/10));
        p.setAntiAlias(false);p.setFilterBitmap(false);
        night=Bitmap.createBitmap(width+10,height,Bitmap.Config.ARGB_8888);
        forest=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        sky(new Canvas(night));
        Canvas c=new Canvas(forest);
        danceFloor(c);
        for(int side=0;side<2;side++){
            int save=c.save();
            if(side==1){c.translate(width,0);c.scale(-1,1);}
            canopy(c,side);
            int size=Math.max(6,Math.min((mid-space)*2/3,(horizon-3)*2/5));
            // Keep luminous caps well outside the actors' heads on tall stages.
            int wing=mid-space, margin=wing-Math.round(9*unit);
            int bigX=Math.min(size/2,wing-size-Math.round(6*unit));
            int small=Math.max(3,Math.min(size/2,margin*2/5));
            mushroom(c,bigX,horizon+1,size,side==0?PINK:LILAC,side==0?0xffb83187:0xff7040be);
            mushroom(c,Math.min(size+3,margin-small),horizon+3,small,
                    side==0?TEAL:PINK,side==0?0xff21788a:0xffb83187);
            speaker(c,woofer+4,floor-woofer,woofer);
            int edge=Math.max(5,Math.min(size,mid-space-(int)(14*unit)));
            for(int j=0;j<edge;++j){
                int top=height-1-(edge-j)*2/5-rand(4);
                rect(c,j,top,1,height-top,NIGHT);
                rect(c,j,top,1,1,j%4==0?0xff6e61af:0xff384874);
            }
            mushroom(c,edge/3,height-2,Math.max(5,edge/3),side==0?LILAC:TEAL,side==0?0xff7743bf:0xff227a85);
            mushroom(c,edge*3/4,height-2,Math.max(3,edge/6),GOLD,0xffa54b65);
            c.restoreToCount(save);
        }
        arch(c);
    }
    private int rand(int bound){
        seed=1664525*seed+1013904223;
        return (seed>>>1)%Math.max(1,bound);
    }
    private void rect(Canvas c,int x,int y,int w,int h,int color){
        p.setColor(color);
        c.drawRect(x,y,x+w,y+h,p);
    }
    private void line(Canvas c,int x,int y,int x1,int y1,int color){
        p.setColor(color);c.drawLine(x,y,x1,y1,p);
    }
    private void disc(Canvas c,int x,int y,int radius,int color){
        p.setColor(color);c.drawCircle(x,y,radius,p);
    }
    private void gleam(Canvas c,int x,int y,int size,int col){
        rect(c,x-size,y,2*size+1,1,col);rect(c,x,y-size,1,2*size+1,col);
        rect(c,x,y,1,1,WARM);
    }
    private void sky(Canvas c){
        for(int n=0;n<SKY.length;n++){
            int from=n*horizon/SKY.length, to=(n+1)*horizon/SKY.length;
            rect(c,0,from,width+10,to-from,SKY[n]);
            for(int j=0;j<width/6;j++)rect(c,rand(width+9),to+rand(3),rand(4)+1,1,SKY[n]);
        }
        for(int i=0;i<width*horizon/74;i++){
            int x=rand(width+10),y=rand(horizon);
            if(i%29==0)gleam(c,x,y,1,i%2==0?TEAL:LILAC);
            else rect(c,x,y,1,1,i%4==0?0xffbb98ee:0xff62629a);
        }
        // Layered forest of arching lichen trees, lit by luminous spores.
        for(int pass=0;pass<3;pass++){
            int bark=pass==0?0xff3c2866:pass==1?0xff291952:0xff1b173c;
            for(int x=0;x<width+15;x+=5+rand(10)){
                int y=horizon-(horizon*(rand(34)+12))/100;
                int cap=4+rand(8), bend=rand(12)-6;
                line(c,x,horizon,x+bend,y,bark);
                line(c,x+1,horizon,x+1+bend,y,bark);
                rect(c,x+bend-cap,y,cap*2,3,bark);
                rect(c,x+bend-cap/2,y-2,cap,2,bark);
                rect(c,x+bend-cap+1,y+3,2+rand(3),1,pass==2?0xff617bc4:0xff8650ad);
                if(rand(4)==0)rect(c,x+bend,y+5,1,1,TEAL);
            }
        }
        rect(c,0,horizon-height/16,width+10,height/16+2,0xff171332);
    }
    private void canopy(Canvas c,int side){
        for(int x=0;x<mid;x+=3){
            int at=Math.max(0,mid-x),depth=height*at*at/Math.max(1,5*mid*mid);
            depth=depth*2/3+rand(4);
            rect(c,x,0,4,depth+2,0xff3a2366);
            rect(c,x,0,4,depth,NIGHT);
            if(x>mid*.58f)continue;
            if(rand(4)==0){
                int end=depth+5+rand(Math.max(3,height/4));
                rect(c,x,depth,1,end-depth,0xff325471);
                for(int y=depth+2;y<end-2;y+=4)
                    rect(c,x+(y%8<4?-2:1),y,2,2,0xff277478);
                rect(c,x-1,end,3,2,side==0?0xff8748ae:0xff238484);
                rect(c,x,end,1,1,side==0?PINK:TEAL);
            }
        }
        int x=width/14;
        for(int y=0;y<horizon;y++){
            int inset=(int)(x*(.45+.30*Math.cos(4.9*y/horizon)));
            rect(c,0,y,inset+2,1,0xff422664);
            rect(c,0,y,inset,1,NIGHT);
        }
    }
    private void mushroom(Canvas c,int cx,int base,int size,int light,int shade){
        int y=base-(size*9/5), stem=Math.max(2,size/4);
        // A bent stalk with a split rim and a softly lit underside.
        for(int j=0;j<base-y;j++){
            int x=cx+(int)(Math.sin(j*3.5/size)*size*.13f);
            int thick=stem+j/15;
            rect(c,x-thick,y+j,thick*2,1,PLUM);
            rect(c,x-thick,y+j,1,1,shade);
            rect(c,x+thick-2,y+j,2,1,0xff765994);
            if(j<size/2)rect(c,x-stem+1,y+j,Math.max(1,stem),1,shade);
        }
        for(int i=0;i<size/3+1;i++){
            int dx=(int)Math.sqrt(Math.max(0,size*size-9*i*i));
            rect(c,cx-dx,y+i,dx*2+1,1,0xff45315e);
        }
        for(int i=-size;i<=size;i+=3)line(c,cx+i,y,cx+i/3,y+size/4,light);
        int rise=Math.max(2,size*7/10);
        for(int dy=0;dy<rise;dy++){
            int dx=Math.max(1,(int)(size*Math.sqrt(1.-Math.pow((rise-dy)/(double)rise,2))));
            rect(c,cx-dx,y-rise+dy,2*dx+1,1,dy<rise/3?light:shade);
            rect(c,cx-dx,y-rise+dy,Math.max(1,dx/5),1,light);
            if(dy>rise*3/4)rect(c,cx,y-rise+dy,dx+1,1,0x750f0932);
        }
        rect(c,cx-size,y,2*size+1,1,light);
        if(size>5){
            for(int i=-2;i<=2;i++){
                int x=cx+i*size*3/8, t=y-size*(i%2==0?16:34)/100;
                int dot=Math.max(1,size/(i==0?8:11));
                disc(c,x,t,dot+1,0x55361961);
                disc(c,x,t,dot,i%2==0?WARM:light);
            }
        }
    }
    private void danceFloor(Canvas c){
        rect(c,0,horizon,width,height-horizon,NIGHT);
        int d=height-horizon;
        for(int i=-12;i<=12;i++){
            int a=mid+i*width/23, b=mid+i*width/8;
            line(c,a,horizon,b,height,i%2==0?0xff68459a:0xff413067);
        }
        for(int j=0;j<8;j++){
            int y=horizon+j*j*d/52;
            rect(c,0,y,width,1,j==0?0xff9171ce:0xff402e65);
            for(int k=-4;k<=4;k++){
                int at=mid+(k*width*(18+j))/230;
                if((j+k)%4==0)rect(c,at,y,2+j,1,k%2==0?0xff48689a:0xff8557ae);
            }
        }
    }
    private void speaker(Canvas c,int x,int y,int s){
        int w=s+2, top=y-s*3-4;
        rect(c,x-w-1,top,2*w+2,4*s+6,NIGHT);
        rect(c,x-w,top+1,2*w,4*s+4,0xff44336d);
        rect(c,x-w+1,top+2,2*w-2,4*s+2,0xff15102a);
        for(int i=0;i<2;i++){
            int yc=i==0?y:y-2*s-1, size=i==0?s:s-1;
            disc(c,x,yc,size,0xff7151a8);
            disc(c,x,yc,size-1,0xff281e4a);
            disc(c,x,yc,Math.max(1,size/2),0xff51357d);
            rect(c,x-1,yc-1,2,2,LILAC);
        }
        rect(c,x-s,top,2*s,1,GOLD);
    }
    private void arch(Canvas c){
        // A dark opening for the real five-band readout. The two banks
        // of small modules curve around it like a rack of modular synths.
        disc(c,mid,cy,r+3,NIGHT);
        disc(c,mid,cy,r+2,0xff684790);
        disc(c,mid,cy,r+1,0xff332359);
        disc(c,mid,cy,r-1,NIGHT);
        int n=r<21?12:20;
        for(int i=0;i<n;i++){
            double rad=2*Math.PI*i/n;
            int x=mid+(int)Math.round(r*Math.cos(rad)),y=cy+(int)Math.round(r*Math.sin(rad));
            rect(c,x-1,y-1,3,3,0xff5b3f83);
            rect(c,x,y,1,1,i%5==0?GOLD:LILAC);
        }
        int x=mid-r-3;
        for(int i=0;i<2;i++,x=mid+r+2){
            rect(c,x-1,cy-r/3,3,2*r/3,0xff956ed3);
            rect(c,x,cy-r/3,1,2*r/3,NIGHT);
            for(int k=-1;k<=1;k++)rect(c,x-1,cy+k*r/5,3,1,i==0?TEAL:PINK);
        }
        gleam(c,mid,cy-r,Math.max(1,r/9),GOLD);
    }
    // The trainer's 124 x 159 scenes were painted for a portrait panel.
    // Keep one central stage at a bounded aspect. Mirrored wings extend
    // that same scene across wider landscape views without stretching it.
    private void theatre(Canvas c,Bitmap art,int index){
        int x=(index%4)*StageBook.SW, y=(index/4)*StageBook.SH;
        tile.set(x,y,x+StageBook.SW,y+StageBook.SH);
        int span=Math.min(width,Math.max(2,2*(space+Math.round(21*unit))));
        if(width-span<4)span=width;
        int start=(width-span)/2;
        rect(c,0,0,width,height,NIGHT);
        int wings=(width-start-1)/span;
        for(int slot=-wings;slot<=wings;slot++){
            int x0=start+slot*span;
            bounds.set(x0,0,x0+span,height);
            int save=c.save();
            if((slot&1)!=0){
                c.translate(x0*2+span,0);c.scale(-1,1);
            }
            p.setAlpha(slot==0 ? (index>=8?142:192):100);
            c.drawBitmap(art,tile,bounds,p);
            c.restoreToCount(save);
        }
        p.setAlpha(255);
        if(start>0){
            rect(c,start-1,0,1,height,0x7064ffda);
            rect(c,start+span,0,1,height,0x70ff79b5);
        }
    }
    void draw(Canvas c,MascotMotion music,long time,boolean animate,Bitmap art,int panel){
        double a=animate?(time%44000)*Math.PI/22000:0;
        p.setAlpha(255);
        int step,cell,bottom;
        if(art==null){
            c.drawBitmap(night,-5+(int)Math.round(4*Math.sin(a)),0,p);
            c.drawBitmap(forest,0,0,p);
            step=Math.max(2,r*3/20);cell=Math.max(3,r*3/10);
            bottom=cy+step*4;
        }else{
            theatre(c,art,panel);
            step=Math.max(2,Math.min(height/47,width/68));cell=step*2+1;
            bottom=floor-2*step;
            int half=cell*3;
            rect(c,mid-half,bottom-9*step-1,2*half,11*step+2,0xd8100b22);
            rect(c,mid-half,bottom+2*step,2*half,1,0xff735ca9);
        }
        float fade=music.fade(time),attack=animate?music.attack(time):0;
        for(int i=0;i<5;i++){
            float level=music.meter[i]*fade;
            int bars=level>0?Math.min(9,1+(int)(level*9)):0;
            int x=mid+(i-2)*cell;
            for(int k=0;k<9;k++){
                rect(c,x-cell/3,bottom-k*step,cell*2/3,step-1,k<bars?TRACK[i]:0xff302349);
                if(k==bars-1 && k>0)rect(c,x-cell/3,bottom-k*step,cell*2/3,1,WARM);
            }
            if(music.hit[i]*attack>.09f)rect(c,x-1,bottom+step,2,1,TRACK[i]);
        }
        for(int side=0;side<2;side++){
            int x=side==0?woofer+4:width-woofer-4, color=side==0?TEAL:LILAC;
            int amp=(int)((side==0?music.left:music.right)*fade*woofer);
            if(art==null){
                if(amp>0)disc(c,x,floor-woofer,amp,color);
            }else{
                int edge=side==0?2:width-4;
                rect(c,edge,floor-3*woofer,2,3*woofer,0xaa100b22);
                if(amp>0)rect(c,edge,floor-3*amp,2,3*amp,color);
            }
            int place=mid+(side==0?-space:space),half=Math.round(unit*12);
            rect(c,place-half+2,floor-1,2*half-4,5,0xff362752);
            rect(c,place-half,floor,half*2,3,0xff594875);
            rect(c,place-half+2,floor+2,2*half-4,1,color);
            if(amp>0)rect(c,place-half+2,floor+3,(2*half-4)*amp/woofer,1,WARM);
        }
        if(music.kick*attack>.12f)gleam(c,mid,art==null?cy-r:bottom-9*step,Math.max(2,r/6),TEAL);
        if(art!=null)return;
        // Fireflies follow slow independent paths away from the readout.
        for(int i=0;i<16;i++){
            double t=a*(3+(i%4))+i*2.42;
            int x=(int)(width*((i*179%643)/643.0)+Math.sin(t)*3);
            int y=(int)(horizon*(.06+.85*(i*283%701)/701.)+Math.cos(t)*3);
            if(Math.abs(x-mid)<r+5 || Math.abs(Math.abs(x-mid)-space)<unit*10)continue;
            double light=Math.sin(t+i*.7);
            if(light>.65)gleam(c,x,y,1,i%2==0?TEAL:GOLD);
            else rect(c,x,y,1,1,light>-.2?GOLD:0xff9875a9);
        }
    }
    /** Edges only. Preserve the five real meters, even when a silent
     * exercise reaches the highest grade. Never flash the entire panel. */
    void weather(Canvas c,int mood,long now,boolean animate){
        if(mood>-2 && mood<2)return;
        int span=Math.max(1,Math.min(width/6,mid-r-4));
        int limit=Math.max(1,horizon);
        for(int i=0;i<(mood<0?24:8+3*mood);i++){
            int at=(i*179+5)%span;
            int x=(i&1)==0?at:width-1-at;
            int t=animate?(int)((now/(mood<0?32:70))%limit):0;
            int y=(i*79+limit+(mood<0?t:-t))%limit;
            if(mood<0){
                line(c,x,y,x-1,y+3,i%3==0?PINK:LILAC);
            }else{
                int ink=(i%3==0?TEAL:i%3==1?GOLD:PINK);
                if(i%4==1)gleam(c,x,y,Math.max(1,(int)unit),ink);
                else rect(c,x,y,2,2,ink);
            }
        }
    }
    /** One brief cue for a scored note. Shapes distinguish success from
     * an error even when colour or motion is unavailable. */
    void cue(Canvas c,int rating,float elapsed,boolean animate){
        int color=rating<0?PINK:rating>1?GOLD:TEAL;
        int k=Math.max(1,Math.round(unit*.85f));
        int y=Math.min(height-8-3*k,floor+2*k);
        rect(c,mid-5*k,y-4*k,10*k,8*k,NIGHT);
        if(rating<0){
            for(int j=-2;j<=2;j++){
                rect(c,mid+j*k,y+j*k,k,k,PINK);rect(c,mid-j*k,y+j*k,k,k,PINK);
            }
        }else{
            for(int j=0;j<3;j++)rect(c,mid+(-3+j)*k,y+j*k,k,k,color);
            for(int j=1;j<=4;j++)rect(c,mid+(j-1)*k,y+(2-j)*k,k,k,color);
        }
        if(!animate || rating<1)return;
        for(int side=-1;side<=1;side+=2){
            int dancer=mid+side*space;
            for(int i=0;i<rating*2;i++){
                int wind=i%2==0?1:-1;
                int x=dancer+wind*Math.round((15+i+elapsed*7)*unit);
                int z=floor-Math.round((14+elapsed*(26+i*2)+i*4)*unit);
                if(elapsed<.65f)gleam(c,x,z,k,i%2==0?color:LILAC);
                else rect(c,x,z,1,1,color);
            }
        }
    }
}
