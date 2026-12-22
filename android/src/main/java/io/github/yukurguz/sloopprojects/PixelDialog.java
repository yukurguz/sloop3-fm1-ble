// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static io.github.yukurguz.sloopprojects.Studio.*;

/** Use the native dialog for IME, scrolling, cancellation and accessibility. */
final class PixelDialog extends AlertDialog.Builder {
    private final Studio ui;
    PixelDialog(Studio host){super(host);ui=host;}
    static void license(Studio host){
        StringBuilder text=new StringBuilder("Sloop Circuit SemiBold · Pixelify Sans\n\n");
        try(BufferedReader br=new BufferedReader(new InputStreamReader(
                host.getResources().openRawResource(R.raw.pixel_license),StandardCharsets.UTF_8))){
            for(String line;(line=br.readLine())!=null;)text.append(line).append('\n');
        }catch(IOException e){text.append("SIL Open Font License 1.1");}
        new PixelDialog(host).setTitle("О шрифте").setMessage(text)
                .setPositiveButton(android.R.string.ok,null).show();
    }
    @Override public AlertDialog create(){
        AlertDialog dialog=super.create();
        Window window=dialog.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new InsetDrawable(ui.frame(PANEL,VIOLET),ui.dp(16)));
            window.setDimAmount(.68f);
        }
        dialog.setOnShowListener(ignored->{
            if(window!=null)title(window.getDecorView(),dialog.getContext().getResources());
            TextView message=dialog.findViewById(android.R.id.message);
            if(message!=null){
                message.setTextColor(INK);
                message.setTextSize(15);
                message.setLineSpacing(ui.dp(2),1);
            }
            ListView list=dialog.getListView();
            if(list!=null){
                list.setSelector(ui.ripple(0,8));
                list.setDivider(new PixelSkin.Gauge(ui.density(),true));
                list.setDividerHeight(ui.dp(1));
            }
            style(dialog,DialogInterface.BUTTON_NEGATIVE);
            style(dialog,DialogInterface.BUTTON_NEUTRAL);
            style(dialog,DialogInterface.BUTTON_POSITIVE);
            Button ok=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            if(ok!=null && ok.getParent() instanceof View){
                View bar=(View)ok.getParent();
                bar.setPadding(bar.getPaddingLeft(),bar.getPaddingTop(),bar.getPaddingRight(),
                        bar.getPaddingBottom()+ui.dp(6));
            }
        });
        return dialog;
    }
    private void style(AlertDialog dialog,int which){
        Button b=dialog.getButton(which);
        if(b==null || b.getVisibility()!=View.VISIBLE)return;
        boolean primary=which==DialogInterface.BUTTON_POSITIVE;
        boolean deletion="Удалить".contentEquals(b.getText());
        b.setTextColor(primary?DARK:deletion?PINK:VIOLET);
        ui.pixel(b);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setStateListAnimator(null);
        b.setBackground(ui.ripple(primary?(deletion?PINK:MINT):0,8));
        b.setPadding(ui.dp(12),ui.dp(6),ui.dp(12),ui.dp(6));
        b.setMinHeight(ui.dp(48));
        b.setMinimumHeight(ui.dp(48));
    }
    private void title(View v,android.content.res.Resources res){
        if(v instanceof TextView && v.getId()!=View.NO_ID){
            // The title id is private to each Android implementation. A custom
            // title in this app is already styled by its owner.
            String entry;
            try{entry=res.getResourceEntryName(v.getId());}
            catch(android.content.res.Resources.NotFoundException missing){return;}
            if("alertTitle".equals(entry)){
                TextView h=(TextView)v;
                h.setTextColor(GOLD);ui.pixel(h);h.setTextSize(20);
                h.setMaxLines(4);
            }
        }else if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)title(group.getChildAt(i),res);
        }
    }
}
