// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.content.Context;
import android.view.ViewGroup;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Shared native controls for the instrument and library. */
abstract class Studio extends Activity {
    static final int BG=0xff100b22, PANEL=0xff221941, INK=0xfffff4de, SUB=0xffc8bee6,
            MINT=0xff64ffda, DARK=0xff13112f, DIM=0xff352658, GOLD=0xffffcf67,
            LINE=0xff46346a, VIOLET=0xffc1a1ff, PINK=0xffff79b5, CYAN=0xff69daff;
    int dp(int d){return Math.round(d*density());}
    float density(){return getResources().getDisplayMetrics().density;}
    static Typeface pixel(Context context){return context.getResources().getFont(R.font.pixel);}
    void pixel(TextView view){
        view.setTypeface(pixel(this));
        view.setLetterSpacing(0);
        view.setIncludeFontPadding(true);
    }
    Drawable frame(int fill,int edge){return new PixelSkin.Tile(density(),fill,edge,false);}
    Drawable shape(int color,int r){return frame(color,0);}
    Drawable ripple(int color,int radius){return new PixelSkin.Tile(density(),color,0,true);}
    @Override public void setContentView(View root){
        if(root.getBackground()==null || root.getBackground() instanceof android.graphics.drawable.ColorDrawable)
            root.setBackground(new PixelSkin.Sky(density()));
        decorate(root);
        super.setContentView(root);
    }
    private void decorate(View v){
        if(v.getClass()==ProgressBar.class){
            ProgressBar bar=(ProgressBar)v;
            bar.setProgressTintList(null);
            bar.setIndeterminateTintList(null);
            bar.setProgressDrawable(new PixelSkin.Gauge(density(),false));
            bar.setIndeterminateDrawable(new PixelSkin.Wait(density()));
        }else if(v instanceof CheckBox){
            CheckBox check=(CheckBox)v;
            check.setButtonTintList(null);
            check.setButtonDrawable(new PixelSkin.Check(density()));
        }else if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int n=group.getChildCount(),i=0;i<n;i++)decorate(group.getChildAt(i));
        }
    }
    Drawable icon(int id,int color,int size){
        Drawable d=getDrawable(id).mutate();d.setTint(color);d.setBounds(0,0,dp(size),dp(size));return d;
    }
    void leading(TextView v,int id,int tint,int size){
        v.setCompoundDrawablePadding(dp(8));
        v.setCompoundDrawablesRelative(id==0?null:icon(id,tint,size),null,null,null);
    }
    LinearLayout box(LinearLayout parent,boolean horizontal){
        LinearLayout b=new LinearLayout(this);
        b.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        if(parent!=null)parent.addView(b,new LinearLayout.LayoutParams(-1,-2));
        return b;
    }
    void weight(View v){v.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));}
    void top(View v,int amount){((LinearLayout.LayoutParams)v.getLayoutParams()).topMargin=dp(amount);}
    void gap(LinearLayout parent,int amount){
        boolean row=parent.getOrientation()==LinearLayout.HORIZONTAL;
        parent.addView(new Space(this),row?dp(amount):1,row?1:dp(amount));
    }
    void rule(LinearLayout parent,int indent){
        View line=new View(this);line.setBackground(new PixelSkin.Gauge(density(),true));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,Math.max(1,dp(1)));
        p.setMarginStart(dp(indent));parent.addView(line,p);
    }
    TextView text(LinearLayout b,String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        v.setIncludeFontPadding(false);v.setLineSpacing(dp(2),1);
        if(bold && size>=17)pixel(v);
        else if(bold)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.addView(v,new LinearLayout.LayoutParams(-2,-2));return v;
    }
    TextView heading(LinearLayout parent,String s,int size){
        TextView h=text(parent,s,size,INK,true);
        pixel(h);return h;
    }
    void truncate(TextView v,int lines){v.setMaxLines(lines);v.setEllipsize(TextUtils.TruncateAt.END);}
    Button action(LinearLayout parent,String label,boolean primary,Runnable fn){
        Button b=new Button(this);
        b.setAllCaps(false);b.setText(label);b.setTextSize(15);b.setMinWidth(0);b.setMinimumWidth(0);
        pixel(b);b.setTextColor(primary?DARK:INK);
        b.setGravity(Gravity.CENTER);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));
        b.setStateListAnimator(null);b.setBackground(ripple(primary?MINT:PANEL,13));
        b.setPadding(dp(10),dp(7),dp(10),dp(7));b.setOnClickListener(v->fn.run());
        boolean row=parent.getOrientation()==LinearLayout.HORIZONTAL;
        parent.addView(b,new LinearLayout.LayoutParams(row?-2:-1,-2));return b;
    }
    Button iconButton(LinearLayout parent,String desc,int id,int tint,Runnable fn){
        Button b=action(parent,"",false,fn);
        b.setContentDescription(desc);b.setBackground(ripple(0,24));
        b.setPadding(dp(13),0,0,0);leading(b,id,tint,22);b.setCompoundDrawablePadding(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48),dp(48)));return b;
    }
    void enable(Button v,boolean on){v.setEnabled(on);v.setAlpha(on?1f:.45f);}
    void show(View v,boolean on){v.setVisibility(on?View.VISIBLE:View.GONE);}
    EditText input(String hint){
        EditText v=new EditText(this);
        v.setSingleLine(true);v.setHint(hint);v.setTextSize(15);v.setHintTextColor(SUB);v.setTextColor(INK);
        v.setBackground(null);v.setPadding(dp(12),dp(6),dp(6),dp(6));v.setMinHeight(dp(48));return v;
    }
}
