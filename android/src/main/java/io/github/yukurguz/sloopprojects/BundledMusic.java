// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import android.content.res.AssetManager;
import java.io.IOException;
import java.io.InputStream;

/** A private downloaded library takes precedence over optional APK assets.
 * Both sources use the same document names, lesson IDs and progress. */
final class BundledMusic {
    private static final String DIR="private_smk";
    private static final String INDEX=DIR+"/index.json";
    private BundledMusic(){}

    static boolean available(Context c){
        if(DriveCatalog.available(c))return true;
        try(InputStream ignored=c.getAssets().open(INDEX)){return true;}
        catch(IOException missing){return false;}
    }

    static int count(Context c){
        int cached=DriveCatalog.count(c);
        return cached>0?cached:c.getResources().getInteger(R.integer.bundled_songs);
    }

    /** Run on the I/O worker. Only the index and filenames are read here. */
    static MusicFolderIndex load(Context c) throws IOException {
        boolean english=c.getSharedPreferences("practice",Context.MODE_PRIVATE).getBoolean("english",false);
        MusicFolderIndex saved=DriveCatalog.load(c,english);
        if(saved!=null)return saved;
        AssetManager assets=c.getAssets();
        String[] names=assets.list(DIR);
        return MusicFolderIndex.bundled(assets.open(INDEX),names,english);
    }

    static InputStream open(Context c,String documentId) throws IOException {
        if(!MusicFolderIndex.midiAsset(documentId))throw new IOException("Некорректное имя MIDI.");
        InputStream saved=DriveCatalog.open(c,documentId);
        if(saved!=null)return saved;
        return c.getAssets().open(DIR+"/"+documentId);
    }
}
