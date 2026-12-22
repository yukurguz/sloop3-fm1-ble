// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Numerical SMK rules. Percent accuracy is deliberately a separate unit. */
final class PracticeRules {
    static final int REPEAT=15;
    // Unique group thresholds from the SMK learning path (including courses).
    private static final int[] LEVELS={0,100,200,300,500,600,800,900,1000,1200,1500,2000,3000,4200,5500};

    static int level(long points){
        int level=0;
        while(level+1<LEVELS.length && LEVELS[level+1]<=points)level++;
        return level;
    }
    static int floor(long points){return LEVELS[level(points)];}
    static int next(long points){
        int i=level(points)+1;
        return i<LEVELS.length?LEVELS[i]:0;
    }
    static int fine(long previous,int requested){
        return (int)Math.max(0,Math.min(previous-floor(previous),requested));
    }
    static int bonus(int base,int errors,int evenness){
        return (errors==0?(base+1)/2:0)+(evenness>=85?(int)Math.round(base*.3):0);
    }
    static long net(long best,long repeats,long jam,long fines){
        return Math.max(0,best+REPEAT*repeats+jam-fines);
    }
    static boolean missionRepeat(String id){
        return "drill/11".equals(id)||"drill/12".equals(id)||"drill/13".equals(id);
    }

    /** Device timestamps wrap every 65536 ms. Work on adjacent deltas, then
     * divide each by the preceding expected span so tempo itself is neutral. */
    static final class Rhythm {
        private int previous,n;
        private double sum,squares;
        void add(long time,int duration){
            int now=(int)time&65535;
            if(n++>0){
                double gap=((now-previous)&65535)/(double)Math.max(1,duration);
                sum+=gap;
                squares+=gap*gap;
            }
            previous=now;
        }
        int score(){
            if(n<4 || sum<=0)return -1;
            double mean=sum/(n-1);
            double variance=Math.max(0,squares/(n-1)-mean*mean);
            return Math.max(0,(int)Math.round(100-250*Math.sqrt(variance)/mean));
        }
    }
    private PracticeRules(){}
}
