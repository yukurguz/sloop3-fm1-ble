// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.*;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** Atomic local backups shared by the service and the document picker. */
final class LiveFiles {
    private LiveFiles() {}
    static byte[] read(File f) throws IOException {
        Protocol.check(f.length()<=Protocol.MAX,"Слишком большой файл.");
        byte[] bytes=Files.readAllBytes(f.toPath());
        Protocol.validate(bytes);
        Protocol.check(f.getName().endsWith("-"+Protocol.code(bytes)+".s3p"),"Ошибка проверки локальной копии.");
        return bytes;
    }
    static synchronized void keep(File dir,String name,byte[] bytes) throws IOException {
        Protocol.validate(bytes);
        Protocol.check(dir.isDirectory()||dir.mkdirs(),"Не удалось открыть библиотеку.");
        name=name.replaceAll("[^\\p{L}\\p{N}_ .-]","_").trim();
        if(name.isEmpty())name="Проект";
        String stamp=new SimpleDateFormat("yyyy-MM-dd HH.mm.ss",Locale.ROOT).format(new Date());
        String base=name.substring(0,Math.min(44,name.length()))+" · "+stamp;
        String suffix="-"+Protocol.code(bytes)+".s3p";
        File f=new File(dir,base+suffix);
        for(int i=2;f.exists();i++)f=new File(dir,base+" ("+i+")"+suffix);
        File temp=File.createTempFile("s3p",".tmp",dir);
        try{
            try(FileOutputStream stream=new FileOutputStream(temp)){stream.write(bytes);stream.getFD().sync();}
            Protocol.check(Arrays.equals(bytes,Files.readAllBytes(temp.toPath())) && temp.renameTo(f),"Проверь свободную память телефона.");
        }finally{temp.delete();}
    }
}
