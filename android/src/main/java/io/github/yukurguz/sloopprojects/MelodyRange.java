// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.*;

/** A and B are displayed as inclusive note numbers. Internally every range
 * covers attack indices [from,to), so adjacent parts share no attacks. */
final class MelodyRange {
    static final int CUSTOM=-1, WHOLE=8, BAR=48;
    TrainerMidi.Study study;
    boolean repeat;
    int from,to,slot=WHOLE;
    private final int[] edge=new int[9];
    private long bars;

    MelodyRange(TrainerMidi.Study s){attach(s);}
    int size(){return study.whole.steps.length;}
    int length(){return to-from;}
    int count(int section){return section==WHOLE?size():edge[section+1]-edge[section];}
    long firstBar(int section){return 1+bars*section;}
    long lastBar(int section){return bars*(section+1);}
    String ownId(){return slot==CUSTOM?"":"ownmelody/"+slot;}
    private int lowerBound(long unit){
        int a=0,b=size();
        while(a<b){
            int m=(a+b)>>>1;
            if(study.units(m)<unit)a=m+1;
            else b=m;
        }
        return a;
    }
    private void attach(TrainerMidi.Study s){
        study=s;
        // Four 4/4 bars from the bar of the first attack. Double until all
        // eight SMK lesson slots together cover the entire composition.
        long origin=study.units(0)/BAR*BAR;
        bars=4;
        while(study.units(size()-1)-origin>=8*bars*BAR)bars*=2;
        for(int i=0;i<=8;i++)edge[i]=lowerBound(origin+i*bars*BAR);
        choose(WHOLE);
    }
    void source(int track,boolean upper,int transpose)throws IOException{
        TrainerMidi.Study next=study.select(track,upper,transpose);
        if(study==next)return;
        boolean same=study.track==next.track && study.upper==next.upper;
        int a=from,b=to,section=slot;
        attach(next);
        if(section==CUSTOM && same)range(a,b);
        else if(section!=CUSTOM)choose(section);
    }
    boolean choose(int section){
        if(section<0 || section>WHOLE || count(section)==0)return false;
        slot=section;
        from=section==WHOLE?0:edge[section];
        to=section==WHOLE?size():edge[section+1];
        return true;
    }
    void range(int start,int end){
        if(start<0 || end>size() || start>=end)throw new IllegalArgumentException("A/B");
        slot=CUSTOM;from=start;to=end;
    }
    void barLength(int n){
        if(n<1 || n>8)throw new IllegalArgumentException("bars");
        range(from,lowerBound(study.units(from)+(long)n*BAR));
    }
    void adjacent(int direction){
        if(direction>0 && to<size())range(to,Math.min(size(),to+length()));
        else if(direction<0 && from>0)range(Math.max(0,from-length()),from);
    }
    String save(){
        return "1,"+study.track+","+(study.upper?1:0)+","+study.transpose+","+slot+","+from+","+to+","+(repeat?1:0);
    }
    boolean matchesSavedRange(String saved,int a,int b){
        String start="1,"+study.track+","+(study.upper?1:0)+","+study.transpose+",";
        return saved!=null && saved.startsWith(start) && restore(saved) && from==a && to==b;
    }
    boolean restore(String encoded){
        if(encoded==null || encoded.length()>96)return false;
        String[] tokens=encoded.split(",",-1);
        if(tokens.length!=8 || !"1".equals(tokens[0]))return false;
        try{
            int[] v=new int[8];
            for(int i=1;i<v.length;i++)v[i]=Integer.parseInt(tokens[i]);
            if((v[2]&~1)!=0 || (v[7]&~1)!=0)return false;
            MelodyRange saved=new MelodyRange(study.select(v[1],v[2]==1,v[3]));
            if(v[4]==CUSTOM)saved.range(v[5],v[6]);
            else if(!saved.choose(v[4]))return false;
            attach(saved.study);
            from=saved.from;to=saved.to;slot=saved.slot;repeat=v[7]==1;
            return true;
        }catch(IOException|IllegalArgumentException bad){return false;}
    }
    String sectionLabel(int index){
        if(index==WHOLE)return study.whole.title;
        return (study.english?"Part ":"Часть ")+(index+1)+"  ·  "+(study.english?"Bars ":"Такты ")+
                firstBar(index)+"–"+lastBar(index);
    }
    String title(){
        return slot==CUSTOM?"A–B  ·  "+(from+1)+"–"+to:sectionLabel(slot);
    }
    Lesson lesson(){
        if(slot==WHOLE)return study.whole;
        return cut(from,to,slot,title());
    }
    List<Lesson> queue(Lesson current){
        if(slot==WHOLE || slot==CUSTOM)return Collections.singletonList(current);
        ArrayList<Lesson> rows=new ArrayList<>();
        for(int i=0;i<8;i++)if(count(i)>0)
            rows.add(i==slot?current:cut(edge[i],edge[i+1],i,sectionLabel(i)));
        return rows;
    }
    private Lesson cut(int a,int b,int section,String name){
        Lesson whole=study.whole;
        int[][] steps=new int[b-a][];
        int held=0;
        for(int i=a;i<b;i++){
            int[] row=whole.steps[i].clone();
            // A tie that began before A is not a new attack. Suppress the
            // old note until it is struck again, including multi-step ties.
            int attack=row[0]&~row[2];
            row[2]&=held;
            held=row[0]=attack|row[2];
            if(i==b-1 && b<size() && row.length>3)row[1]=row[3];
            steps[i-a]=row;
        }
        String suffix=section==CUSTOM?"ab"+(a+1)+"-"+b:"bars"+(section+1);
        return new Lesson(study.prefix+suffix,whole.stage,name,whole.hint,whole.kind,study.bpm(a),steps);
    }
}
