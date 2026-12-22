// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.*;
import java.util.*;
import static io.github.yukurguz.sloopprojects.SchoolMap.*;

public class SchoolTest {
    private static int checks;
    private static void check(boolean ok){
        if(!ok)throw new AssertionError("school check "+checks);
        checks++;
    }
    public static void main(String[] args)throws Exception{
        SchoolMap map=new SchoolMap();
        Stage stage=null;
        List<Item> flat=new ArrayList<>();
        for(String line:Files.readAllLines(Paths.get(args[0]))){
            String[] a=line.split("\\t",-1);
            if(a[0].equals("stage")){
                stage=new Stage(map.stages.size(),a[1],a[2],a[3],Integer.parseInt(a[4]),Boolean.parseBoolean(a[5]));
                map.stages.add(stage);
            }else flat.add(new Item(stage,a[1],a[0],a[2],a[3],a[4],a[5],a[6]));
        }
        check(map.stages.size()==42 && flat.size()==1087);
        map.refresh(false,0,"");
        check(map.next.id.equals("start/0") && map.completed==0);
        for(Item item:flat)check(item.open);
        map.filter("",-1,-1);
        check(map.visible.size()==STAGES && map.matched==LESSONS);
        for(Stage g:map.stages){
            map.filter("",g.stage,-1);
            check(map.visible.size()==STAGES+g.items.size());
            check(map.visible.get(g.stage)==g);
            for(Item l:g.items)check(map.visible.get(g.stage+l.position+1)==l);
            map.filter(g.ru,-1,-1);
            check(map.visible.contains(g) && map.visible.containsAll(g.items));
            map.filter(g.en,-1,g.stage);
            check(map.visible.contains(g) && !map.visible.contains(g.items.get(0)));
            map.filter(g.en,-1,-1);
            check(map.visible.containsAll(g.items));
        }
        for(Item item:flat){
            map.filter(item.id,-1,-1);
            check(map.visible.contains(item));
            map.filter(item.en,-1,-1);
            check(map.visible.contains(item));
            map.filter(item.ru,-1,-1);
            check(map.visible.contains(item));
        }
        check(normalize("  ЧёРНЫЕ  ·  КЛАВИШИ ").equals("черные клавиши"));
        check(normalize("C♯").equals(normalize("C#")));
        map.filter("unmatched-unit-123456789",-1,-1);
        check(map.visible.isEmpty() && map.matched==0);
        map.refresh(true,0,"");
        check(flat.stream().filter(l->l.open).count()==1);
        flat.get(0).done=true;
        map.refresh(true,100,"start/0");
        check(map.next.id.equals("novice/0") && map.completed==1);
        check(!flat.get(2).open);
        map.refresh(true,100,"ownmelody/8");
        check(map.next.id.equals("ownmelody/8") && map.next.midi);
        for(Stage g:map.stages){
            map.refresh(true,g.need,g.items.get(0).id);
            check(g.items.get(0).open);
            if(g.items.size()>1)check(g.items.get(1).open==g.shelf);
            if(g.need>0){
                map.refresh(true,g.need-1,"");
                check(!g.items.get(0).open);
            }
        }
        map.refresh(false,0,"virtuoso/8");
        check(map.next.id.equals("virtuoso/8"));
        map.next.done=true;
        map.refresh(false,0,"virtuoso/8");
        check(map.next.id.equals("novice/0"));
        for(Item item:flat)item.done=false;
        String last="";
        for(int i=0;i<flat.size();i++){
            map.refresh(true,5500,last);
            Item next=map.next;
            check(next==flat.get(i) && next.open && map.completed==i);
            next.done=true;last=next.id;
        }
        map.refresh(true,0,last);
        check(map.completed==1087 && map.finishedStages==42 && map.next==flat.get(0));
        check(flat.stream().allMatch(l->l.open));
        System.out.println("PASS "+checks+" checks: 1087 destinations, 42 stage thresholds, shelves, review, next, RU/EN search");
    }
}
