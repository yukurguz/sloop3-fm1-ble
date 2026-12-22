// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.graphics.Bitmap;

/** Miniature illustrated sleeves. Codes select both the motif and the print inks. */
final class PixelCovers {
    private PixelCovers(){}
    private static final int[][] INKS={
        // Paper, vignette, three shades of the main hue, two contrasting accents.
        {0xff411b57,0xff904790,0xffa82260,0xffff5488,0xffffbbc2,0xff24859c,0xff61ffdc},
        {0xff172449,0xff375eb6,0xff2863a7,0xff41d8d6,0xff92ffdf,0xffcf4884,0xffff88af},
        {0xff302055,0xff6446a9,0xff7047bc,0xffb383ff,0xfff4caff,0xffdc602c,0xffffdd5d},
        {0xff391837,0xff973657,0xffc74335,0xffff913b,0xffffea78,0xff693e98,0xffdcb2ff},
        {0xff112f40,0xff236e6b,0xff38a477,0xffa2ea56,0xffe6ff96,0xffd4467d,0xffff94b2},
        {0xff192150,0xff49529d,0xffc94d26,0xffffbf43,0xffffe898,0xff158b9d,0xff75ffea},
        {0xff3d1a53,0xff7443a2,0xffb8398f,0xffff6bce,0xffffabef,0xff2b77aa,0xff77e7ff},
        {0xff16264c,0xff265795,0xff3964bb,0xff659dff,0xff95eeff,0xff9a3e77,0xffffa5a6}
    };
    private static final String[][] PRINTS={
        { // Starlight crystal
            "......####......",
            ".....#*+++##....",
            "....#**++oov#...",
            "...#**++ooovv#..",
            "..#**+ooooovvv#.",
            ".#*++++ooovvvv#.",
            ".#+++o++++++ov#.",
            "..#o+o++++oov#..",
            "..#v+oo++ooov#..",
            "...#v+ooooov#...",
            "...#v+ooooov#...",
            "....#voooov#....",
            ".....#voov#.....",
            "......#vv#......",
            ".......##......."
        },
        { // Mushroom
            ".....######.....",
            "...##++++oo##...",
            "..#+***++oooo#..",
            ".#+****ooo**oo#.",
            ".#+***oooo**oo#.",
            "#+ooooo**ooooov#",
            "#o**oo****o**ov#",
            "#o**ooo**oo**vv#",
            "#voooooooooovvv#",
            ".##vvvvvvvvvv##.",
            "...##------##...",
            "....#**^^xx#....",
            "...#**#^^#xx#...",
            "...#**#^^#xx#...",
            "....#^^^^xx#....",
            ".....######....."
        },
        { // Observatory eye
            ".......#........",
            "..#....^....#...",
            "...^...^...^....",
            ".....######.....",
            "...##******##...",
            "..#***vooo***#..",
            ".#***vo**oo***#.",
            "#***vo*##+oo***#",
            "#x**voo##ooo**x#",
            ".#x**voooov**x#.",
            "..#xx*vvvv**x#..",
            "...##xxxxxx##...",
            ".....######.....",
            "...^...^...^....",
            "..#....^....#..."
        },
        { // Tape
            ".##############.",
            "#++++++++++++oo#",
            "#+ooooooooooovv#",
            "#o############v#",
            "#o#^^^^xx^^^^#v#",
            "#o#*##^^^^##*#v#",
            "#o#*##----##*#v#",
            "#o#^^^^xx^^^^#v#",
            "#o############v#",
            "#ooovvvvvvvvvvv#",
            "#oo#++++++++#vv#",
            "#v#v##oooo##v#v#",
            ".##############."
        },
        { // Little lily
            "......####......",
            ".....#*++o#.....",
            "..####++oo####..",
            ".#**+voooov++o#.",
            ".#+++o####ooov#.",
            ".#ooo#^^^^#oov#.",
            "..#vo#^^xx#ov#..",
            ".#++oo####ooov#.",
            ".#*++ovvvvooov#.",
            "..###voooov###..",
            ".....#ooov#.....",
            "..###.####.###..",
            ".#^^x#.^x.#^^x#.",
            "..#^^x#^x#^xx#..",
            "...####^x####...",
            ".......##......."
        },
        { // Frog
            "..###......###..",
            ".#+oo#....#+oo#.",
            "#+***o####+***o#",
            "#+*##oooooo*##o#",
            "#oo##oooooo##ov#",
            "#ooooooooooooov#",
            "#o^^o#oooo#o^^v#",
            ".#oooo####ooov#.",
            "..##o+++++ov##..",
            "..#v+*****+ov#..",
            ".#ov+*****+ovv#.",
            ".#ovv+++++ovvv#.",
            "#o#voo###oovv#v#",
            "###.###..###.###"
        },
        { // Cosmic cat
            ".##..........##.",
            ".#o#........#o#.",
            ".#+o########oo#.",
            ".#^o+++++oooxv#.",
            ".#o++++*ooooov#.",
            "#o+++o***ooovvv#",
            "#oooooo*ooovvvv#",
            "#o**ooooooo**vv#",
            "#o##ooooooo##vv#",
            "#oooovv##ovvvvv#",
            ".#o^^vooov^^vv#.",
            "..##vvvvvvvv##..",
            "....########....",
            ".....#^xx^#.....",
            "......####......"
        },
        { // Potion
            ".....######.....",
            ".....#^^xx#.....",
            "....#******#....",
            "....##+oov##....",
            ".....#+oov#.....",
            "....#+oooov#....",
            "...#+***ooov#...",
            "..#**+oooooov#..",
            ".#**oo^^^^ooov#.",
            ".#*o^^x^^^xxov#.",
            ".#+^xxxxx^^xov#.",
            ".#+xx^xxxxxxov#.",
            "..#vxxxxxxxov#..",
            "...#vvvvvvvv#...",
            "....########...."
        },
        { // Radio spirit
            ".......#........",
            "......#^#.......",
            ".......#........",
            "...##########...",
            "..#+++++++++o#..",
            ".#+oooooooooov#.",
            "#oo##########ov#",
            "#oo#^^####^^#ov#",
            "#ov#^^####^^#vv#",
            ".#v##########v#.",
            "..#vooooooovv#..",
            "...###vvvv###...",
            "......####......",
            "....#^#..#^#....",
            "...#xx#..#xx#...",
            "....##....##...."
        },
        { // Sleeping moon
            ".....#######....",
            "...##*+++##.....",
            "..#**+++v#......",
            ".#**++ov#.......",
            ".#*++oov#...^...",
            "#*++oov#..^^*^^.",
            "#++ooov#....^...",
            "#o*ooov#........",
            "#oooooov#.......",
            ".#o#oo#ov#......",
            ".#oo##ooov#.....",
            "..#voooooov####.",
            "...#vvooooooov#.",
            "....##vvvvvv##..",
            "......######...."
        }
    };

    private static int color(int[] pal,char ch){
        switch(ch){
            case '#':return 0xff130c29;
            case '*':return 0xfffff2dc;
            case 'v':return pal[2];
            case 'o':return pal[3];
            case '+':return pal[4];
            case 'x':return pal[5];
            case '^':return pal[6];
            default:return 0xff3b204f;
        }
    }
    static Bitmap make(int hash){
        int code=(hash^(hash>>>16))*0x45d9f3b;
        code=(code^(code>>>16))&0x7fffffff;
        String[] art=PRINTS[code%PRINTS.length];
        int[] pal=INKS[(code>>>8)%INKS.length];
        int[] px=new int[24*24];
        for(int y=0;y<24;y++)for(int x=0;x<24;x++){
            int u=Math.min(x,23-x),v=Math.min(y,23-y);
            int margin=Math.min(Math.min(u,v),u+v-3);
            if(margin<0)continue;
            int ink=margin==0?pal[1]:margin==1?0xff1f153a:pal[0];
            if(margin>2 && (x+y+(code>>>8))%7==0)ink=pal[1];
            px[y*24+x]=ink;
        }
        for(int i=3;i<9;i++)px[i]=pal[4];
        px[5*24+4]=px[18*24+19]=0xfffef3c7;
        px[4*24+18]=px[19*24+5]=pal[6];
        for(int y=0;y<art.length;y++){
            String row=art[y];
            for(int x=0;x<row.length();x++){
                char ch=row.charAt(x);
                if(ch=='.')continue;
                int at=(y+(24-art.length)/2)*24+(24-row.length())/2+x;
                px[at+24]=0xff100b22;
                px[at]=color(pal,ch);
            }
        }
        return Bitmap.createBitmap(px,24,24,Bitmap.Config.ARGB_8888);
    }
}
