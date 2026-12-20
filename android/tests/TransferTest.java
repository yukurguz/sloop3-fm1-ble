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
    private TransferTest() throws Exception {
        peer=new ProcessBuilder("wsl.exe","-d","Ubuntu-22.04","--","./build/ble/sim_peer")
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
        reply=HexFormat.of().parseHex(cmd(HexFormat.of().formatHex(b)));count++;
    }
    @Override public byte[] read(){return reply;}
    public static void main(String[] files)throws Exception{
        TransferTest w=new TransferTest();
        try{
            Protocol p=new Protocol(w);
            try{p.auth("234567");throw new AssertionError();}catch(Protocol.Fault e){if(e.code!=1)throw e;}
            p.auth("123456");
            try{p.get(n->{});throw new AssertionError();}catch(Protocol.Fault e){if(e.code!=4)throw e;}
            w.cmd("!p");
            Protocol.validate(p.get(n->{}));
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
