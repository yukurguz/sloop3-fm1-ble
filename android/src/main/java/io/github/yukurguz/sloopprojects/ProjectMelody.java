// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Read written notes from the saved pattern. The user chooses a part before
 * anything is added to My MIDI. No oscillator, project edit or radio access. */
final class ProjectMelody {
    final int track;
    final byte[] data;
    final TrainerMidi.Study study;
    private ProjectMelody(int track,byte[] data,String name,boolean en)throws IOException{
        this.track=track;this.data=data;
        study=TrainerMidi.study(data,name+" · T"+track,en);
    }
    String label(boolean en){
        return (en?"Track ":"Дорожка ")+track+(en?"  ·  Steps  ":"  ·  Шагов  ")+study.whole.steps.length+
                "  ·  "+study.bpm(0)+" BPM";
    }
    static List<ProjectMelody> read(byte[] project,String name,boolean en)throws IOException{
        List<ProjectMelody> parts=new ArrayList<>();
        for(int t=1;t<=4;t++){
            if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
            try{
                parts.add(new ProjectMelody(t,NativeRender.melody(project,t),name,en));
            }catch(NativeRender.Empty empty){/* This track has no written notes. */}
        }
        return parts;
    }
}
