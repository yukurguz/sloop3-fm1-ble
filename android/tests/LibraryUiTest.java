// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Plain JVM tests for displayed metadata and FM-1 list pagination. */
public final class LibraryUiTest {
    private static void check(Path file,byte[] header,int expected) throws Exception {
        Files.write(file,header);
        int found=Library.tempo(file.toFile());
        if(found!=expected)throw new AssertionError(found+" BPM, expected "+expected);
    }
    private static void setCatalog() throws Exception {
        Path dir=Files.createTempDirectory("sloop-catalog");
        Path first=dir.resolve("first-11111111.s3p"),large=dir.resolve("large-22222222.s3p");
        Path last=dir.resolve("last-33333333.s3p"),shortFile=dir.resolve("short-44444444.s3p");
        try{
            Files.write(first,new byte[8704]);
            Files.write(large,new byte[8705]);
            Files.write(last,new byte[16]);
            Files.write(shortFile,new byte[15]);
            Library.Item a=new Library.Item(first.toFile(),Collections.emptyMap());
            Library.Item b=new Library.Item(large.toFile(),Collections.emptyMap());
            Library.Item c=new Library.Item(last.toFile(),Collections.emptyMap());
            Library.Item d=new Library.Item(shortFile.toFile(),Collections.emptyMap());
            List<Library.Item> all=Arrays.asList(d,a,b,c);
            List<Library.Item> set=Library.forSet(all,Protocol.SET_MAX);
            if(!set.equals(Arrays.asList(a,c)))throw new AssertionError("set limit or ordering");
            if(!Library.forSet(all,0).isEmpty())throw new AssertionError("missing capability");
            if(!Library.forSet(all,8703).equals(Collections.singletonList(c)))throw new AssertionError("limit");
            if(!Arrays.equals(Library.labels(set),new String[]{"FIRST","LAST"}))throw new AssertionError("panel list");
            if(!b.setSize(8704).contains("8705") || !b.setSize(8704).contains("8704"))
                throw new AssertionError("display both sizes");
            if(all.size()!=4 || !all.contains(b))throw new AssertionError("browse modified phone library");
        }finally{
            Files.deleteIfExists(first);Files.deleteIfExists(large);
            Files.deleteIfExists(last);Files.deleteIfExists(shortFile);
            Files.deleteIfExists(dir);
        }
        System.out.println("PASS Set list: boundaries 15/16 and 8704/8705, order, panel labels, disabled capability");
    }
    public static void main(String[] args) throws Exception {
        setCatalog();
        Path temp=Files.createTempFile("sloop-headers",".s3p");
        try{
            byte[] header=new byte[16];
            Protocol.put(header,0,0x4a504247,4);
            for(int v:new int[]{1,17}){
                header[4]=(byte)v;
                for(float bpm:new float[]{30f,95f,124.5f,300f}){
                    Protocol.put(header,5,Float.floatToIntBits(bpm),4);
                    check(temp,header,Math.round(bpm));
                }
                for(float bpm:new float[]{-1f,0f,29.99f,301f,Float.NaN,Float.POSITIVE_INFINITY}){
                    Protocol.put(header,5,Float.floatToIntBits(bpm),4);
                    check(temp,header,0);
                }
            }
            Protocol.put(header,5,Float.floatToIntBits(100f),4);
            check(temp,Arrays.copyOf(header,15),0);
            header[4]=18;check(temp,header,0);
            header[4]=17;header[0]=0;check(temp,header,0);
        }finally{Files.deleteIfExists(temp);}
        if(Library.tempo(temp.toFile())!=0)throw new AssertionError("missing file");
        if(Library.pageStart(-1)!=0)throw new AssertionError("no cursor");
        for(int i=0;i<65535;i++){
            int start=Library.pageStart(i);
            if(start%30!=0 || start>i || i>=start+30)throw new AssertionError("cursor "+i);
        }
        System.out.println("PASS BPM headers (v1/v17, bounds, damaged/missing) and 65535 panel positions");
    }
}
