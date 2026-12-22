// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import static io.github.yukurguz.sloopprojects.TrainerLayout.*;

/** Exercise the same model used by the Canvas and by Android pointer events. */
public final class TrainerLayoutTest {
    static int checks;
    static void equal(Object want,Object got){
        checks++;
        if(!want.equals(got))throw new AssertionError("Expected "+want+" but got "+got);
    }
    static void keyboard(int width,int height){
        int all=0,black=0;
        float unit=width/16f;
        for(int w=0;w<16;w++){
            int key=WHITE[w];
            all|=1<<key;
            for(float x:new float[]{.01f,.25f,.5f,.75f,.99f})
                for(float y:new float[]{height*.5f,height*.68f,height*.88f,height-1})
                    equal(key,hit((w+x)*unit,y,width,height));
            if(w==15)break;
            float seam=(w+1)*unit;
            boolean sharp=WHITE[w+1]==key+2;
            for(float x:new float[]{-.49f,-.33f,0,.33f,.49f})
                for(float y:new float[]{0,height*.15f,height*.39f,height*.499f})
                    equal(sharp?key+1:-1,hit(seam+unit*x,y,width,height));
            equal(key,hit(seam-unit*.2f,height*.7f,width,height));
            equal(WHITE[w+1],hit(seam+unit*.2f,height*.7f,width,height));
            if(sharp){all|=1<<(key+1);black++;}
        }
        equal(11,black);
        equal((1<<27)-1,all);
        equal(-1,hit(-.01f,0,width,height));equal(-1,hit(0,-.01f,width,height));
        equal(-1,hit(width,0,width,height));equal(-1,hit(0,height,width,height));
        equal(-1,hit(0,0,width,height));equal(-1,hit(width-1,0,width,height));
        equal(0,hit(0,height-1,width,height));
        equal(26,hit(width-1,height-1,width,height));
    }
    static void legends(){
        String[] keys="F3 F♯ G G♯ A A♯ B C4 C♯ D D♯ E F F♯ G G♯ A A♯ B C5 C♯ D D♯ E F F♯ G5".split(" ");
        String[] pads="1 1 2 2 3 3 4 5 5 6 6 7 8 8 9 9 10 10 11 12 12 13 13 14 15 15 16".split(" ");
        for(int k=0;k<27;k++){
            equal(keys[k],legend(53,k));
            equal(pads[k],legend(255,k));
            equal(PADS[Integer.parseInt(pads[k])-1],name(255,k));
            for(int base=0;base+26<=127;base++){
                String label=legend(base,k);
                String pitch=NOTES[(base+k)%12];
                equal(true,label.startsWith(pitch));
                equal(true,name(base,k).startsWith(label));
                if(k==0 || k==26 || pitch.equals("C"))equal(name(base,k),label);
                else equal(pitch,label);
            }
        }
        equal("F4",legend(65,0));equal("C5",legend(65,7));equal("G6",legend(65,26));
        equal("F♯3",legend(54,0));equal("G",legend(54,1));equal("G♯5",legend(54,26));
    }
    public static void main(String[] args){
        keyboard(320,114);keyboard(1080,450);keyboard(1280,216);keyboard(997,371);
        keyboard(320,88);keyboard(412,193);keyboard(2400,376);legends();
        equal("F3",name(53,0));equal("G5",name(53,26));
        equal("C4  E4  G4",names(53,1<<7|1<<11|1<<14));
        equal("F♯4",name(65,1));
        equal("KICK",name(255,0));equal("KICK",name(255,1));equal("SNARE",name(255,4));
        equal("TOM L  TOM H",names(255,(1<<16)|(1<<18)));
        equal("BELL",name(255,26));equal("",names(53,0));
        System.out.println("PASS 27 FM-1 pads / two staggered rows / empty slots / notes / drum mapping / "+checks+" checks");
    }
}
