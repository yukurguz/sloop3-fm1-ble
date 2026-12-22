// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.ArrayList;
import java.util.List;

/** The map is a projection of existing grades. It never grants points. */
final class SchoolMap {
    static final int STAGES=42, LESSONS=1087;
    static final String EXTRA="schoolLesson";
    static String normalize(String s){
        StringBuilder out=new StringBuilder(s.length());
        for(int i=0;i<s.length();i++){
            char c=Character.toLowerCase(s.charAt(i));
            if(c=='ё')c='е';
            if(Character.isLetterOrDigit(c)||c=='#'||c=='♯')out.append(c=='♯'?'#':c);
            else if(out.length()>0 && out.charAt(out.length()-1)!=' ')out.append(' ');
        }
        return out.toString().trim();
    }

    static class Row {
        final String id,ru,en,index;
        final int stage;
        Row(int stage,String id,String ru,String en,String terms){
            this.stage=stage;this.id=id;this.ru=ru;this.en=en;
            index=normalize(id+" "+ru+" "+en+" "+terms);
        }
        String title(boolean english){return english?en:ru;}
    }
    static final class Stage extends Row {
        final List<Item> items=new ArrayList<>();
        final int need;
        final boolean shelf;
        int completed;
        Stage(int n,String id,String ru,String en,int points,boolean shelf){
            super(n,id,ru,en,"");need=points;this.shelf=shelf;
        }
        boolean complete(){return completed==items.size();}
    }
    static final class Item extends Row {
        final String ruHint,enHint;
        final int position;
        final boolean mission,midi;
        int score=-1;
        boolean done,open;
        Item(Stage group,String id,String type,String ru,String en,String ruHint,String enHint,String alias){
            super(group.stage,id,ru,en,ruHint+" "+enHint+" "+alias);
            this.ruHint=ruHint;this.enHint=enHint;
            mission=type.equals("mission");midi=type.equals("midi");
            position=group.items.size();
            if(!id.equals(group.id+"/"+position) || !mission && !midi && !type.equals("play"))
                throw new IllegalArgumentException("Invalid school route");
            group.items.add(this);
        }
    }

    final List<Stage> stages=new ArrayList<>();
    final List<Row> visible=new ArrayList<>();
    int completed,finishedStages,matched;
    long points;
    boolean byLevel;
    Item next;
    static String number(int n){return n<10?"0"+n:String.valueOf(n);}

    // Same stage gates and in-stage order as SMK. All routes are open by
    // default. A completed card stays available for review after a penalty.
    void refresh(boolean byLevel,long points,String last){
        this.byLevel=byLevel;this.points=points;
        completed=finishedStages=0;
        Item resume=null,first=null,following=null,review=null;
        boolean seen=false;
        for(Stage g:stages){
            g.completed=0;
            boolean prev=true;
            for(Item l:g.items){
                l.open=!byLevel || l.done || (points>=g.need && (g.shelf || prev));
                if(l.done){g.completed++;completed++;}
                if(l.open){
                    if(review==null)review=l;
                    if(!l.done){
                        if(first==null)first=l;
                        if(seen && following==null)following=l;
                        if(l.id.equals(last))resume=l;
                    }
                }
                if(l.id.equals(last))seen=true;
                prev=l.done;
            }
            if(g.complete())finishedStages++;
        }
        next=resume!=null?resume:following!=null?following:first!=null?first:review;
    }

    // Searching expands matches without disturbing the user's open stage.
    void filter(String query,int expanded,int folded){
        String q=normalize(query);
        visible.clear();matched=0;
        for(Stage g:stages){
            boolean all=q.isEmpty() || g.index.contains(q);
            boolean added=false;
            for(Item l:g.items){
                if(!all && !l.index.contains(q))continue;
                if(!added){visible.add(g);added=true;}
                matched++;
                if(q.isEmpty()?expanded==g.stage:folded!=g.stage)visible.add(l);
            }
        }
    }
}

