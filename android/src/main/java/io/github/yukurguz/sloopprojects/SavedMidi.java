// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.content.Context;
import java.io.IOException;
import java.io.InputStream;

/** Only explicit single-file imports are copied here, never a selected folder. */
final class SavedMidi {
    static String keep(Context c,byte[] data,String title)throws IOException{
        return keep(c,data,title,TrainerMidi.study(data,title,false));
    }
    static String keep(Context c,byte[] data,String title,TrainerMidi.Study study)throws IOException{
        return new SavedMidiStore(c.getFilesDir()).keep(data,title,study);
    }
    static InputStream open(Context c,String id)throws IOException{
        return new SavedMidiStore(c.getFilesDir()).open(id);
    }
}
