// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.util.List;
import java.util.function.BooleanSupplier;

/** A snapshot of the exact order shown on the phone. New automatic backups
 * must not move the panel cursor or change the file selected with PLAY. */
final class LiveCatalog {
    interface Actions {
        void highlight(int index,Library.Item item,String lastResult);
        String load(Library.Item item) throws Exception;
    }
    static String run(Protocol p,List<Library.Item> snapshot,BooleanSupplier stop,Actions actions) throws Exception {
        String[] labels=Library.labels(snapshot);
        int cursor=0;
        String last="";
        while(!stop.getAsBoolean()){
            String result=last;
            int next=p.browse(labels,cursor,stop,i->actions.highlight(i,snapshot.get(i),result));
            if(next==-2)return "Для выбора на FM-1 нужна прошивка BLE test.2 или LIVE. Выбор с телефона доступен.";
            if(next<0 || stop.getAsBoolean())break;
            last=actions.load(snapshot.get(next));
            if(!p.live())return last;
            cursor=next;
        }
        return last.isEmpty()?"Список закрыт.":last;
    }
}
