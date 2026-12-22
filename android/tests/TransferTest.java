// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class TransferTest implements Protocol.Wire {
    final Process peer;
    final BufferedReader in;
    final PrintStream out;
    byte[] reply;
    int count;
    String[] moves;
    int step;
    private TransferTest() throws Exception {
        String exe=System.getProperty("sloop.legacyPeer","./build/ble/sim_peer");
        String[] command=File.separatorChar=='\\'?new String[]{"wsl.exe","-d","Ubuntu-22.04","--",exe}:new String[]{exe};
        peer=new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in=peer.inputReader();out=new PrintStream(peer.getOutputStream(),true);
    }
    private String cmd(String line) throws Exception {
        out.println(line);
        String result=in.readLine();
        if(result==null)throw new EOFException("sim_peer stopped");
        return result;
    }
    @Override public void write(byte[] b) throws Exception {
        if(b[1]==11 && moves!=null && step<moves.length)cmd(moves[step++]);
        reply=HexFormat.of().parseHex(cmd(HexFormat.of().formatHex(b)));count++;
    }
    @Override public byte[] read(){return reply;}
    private void navigate(Protocol p,byte[] original)throws Exception{
        File a=new File("Север · 2026-12-20 20.11.20-ABCD3456.s3p");
        File b=new File("Автокопия · 2026-12-20 21.11.20-FFFF3456.s3p");
        var meta=Map.of("star/"+a.getName(),true,"folder/"+a.getName(),"Live");
        var x=new Library.Item(a,meta);
        var y=new Library.Item(b,meta);
        var all=List.of(x,y);
        if(!Library.filter(all,0,"","",true).equals(List.of(x)) ||
           !Library.filter(all,1,"","сЕВ",false).equals(List.of(x)) ||
           !Library.filter(all,2,"Live","abcd",false).equals(List.of(x)) ||
           !Library.filter(all,3,"","",false).equals(List.of(y)) ||
           !Library.label(x.name).equals("SEVER") || Library.label("щ".repeat(44)).length()>16)
            throw new AssertionError("metadata or transliteration");
        var renamed=new Library.Item(b,Map.of("name/"+b.getName(),"Север"));
        if(!Arrays.equals(Library.labels(List.of(x,renamed)),new String[]{"SEVER ABCD","SEVER FFFF"}))
            throw new AssertionError("duplicate title");
        String[] names=new String[65535];
        for(int i=0;i<names.length;i++)names[i]="SLOT "+i;
        String ops=cmd("!m0");
        moves=new String[]{"!l","!m-1","!m31","!l"};step=0;
        List<Integer> shown=new ArrayList<>();
        int picked=p.browse(names,()->step==moves.length && shown.size()>4,shown::add);
        if(picked!=30 || !shown.equals(List.of(0,65534,30)) || !cmd("!t").equals("SLOT 30"))
            throw new AssertionError("cursor "+picked+" "+shown);
        moves=new String[]{"!m0","!c"};step=0;
        if(p.browse(new String[]{"1234567890123456"},()->false,i->{})!=-1)throw new AssertionError("cancel");
        if(p.browse(new String[]{"TEST"},()->true,i->{})!=-1)throw new AssertionError("phone cancel");
        if(!ops.equals(cmd("!m0")) || !Arrays.equals(original,p.get(n->{})))throw new AssertionError("flash changed");
        if(!cmd("01090000").equals("010905") || !cmd("02090100").equals("020900")
              || !cmd("030a010041").equals("030a05") || !cmd("040a000001").equals("040a02")
              || !cmd("0502").equals("050203") || !cmd("0604010100000000").equals("060403"))
            throw new AssertionError("browse validation");
        cmd("!d");
        if(!cmd("070b").equals("070b01") || !cmd("!t").equals("-"))throw new AssertionError("stale session");
        p.auth("123456");
        Protocol legacy=new Protocol(new Protocol.Wire(){
            byte[] r;
            public void write(byte[] q){r=new byte[]{q[0],q[1],2};}
            public byte[] read(){return r;}
        });
        if(legacy.browse(new String[]{"TRACK"},()->false,i->{})!=-2)throw new AssertionError("old firmware");
        System.out.println("PASS filters, names, 65535 entries, cursor wrap, PLAY, REC, stop, disconnect, range, zero writes and legacy fallback");
    }
    public static void main(String[] files)throws Exception{
        TransferTest w=new TransferTest();
        try{
            Protocol p=new Protocol(w);
            try{p.auth("234567");throw new AssertionError();}catch(Protocol.Fault e){if(e.code!=1)throw e;}
            p.auth("123456");
            if(p.live())throw new AssertionError("wrong capability negotiation on PHONE");
            try{p.get(n->{});throw new AssertionError();}catch(Protocol.Fault e){if(e.code!=4)throw e;}
            w.cmd("!p");
            byte[] demo=p.get(n->{});
            Protocol.validate(demo);
            Files.write(Path.of(System.getProperty("sloop.output","build/android/test"),"Orbit.s3p"),demo);
            w.navigate(p,demo);
            for(String path:files){
                byte[] data=Files.readAllBytes(Paths.get(path));
                String code=p.stage(data,n->{});
                if(!code.equals(Protocol.code(data)))throw new AssertionError();
                w.cmd("!s");p.confirm();
                if(!Arrays.equals(p.get(n->{}),data)) throw new AssertionError();
                w.cmd("!d");p.auth("123456");
                if(Integer.parseInt(w.cmd("!r"))!=data.length || !Arrays.equals(p.get(n->{}),data))throw new AssertionError();
                System.out.println("PASS approval, reload, exact download. "+data.length+" bytes / "+code);
            }
            if(files.length==0)throw new AssertionError();
            System.out.println("PASS "+w.count+" requests through APK protocol and firmware C simulator");
        }finally{w.out.close();if(w.peer.waitFor()!=0)throw new AssertionError("simulator failed");}
    }
}
