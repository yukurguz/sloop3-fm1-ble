// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Read only the generated index. Assets are selected by numeric slot,
 * never by concatenating a project name or arbitrary user input. */
final class StageBook {
    static final int COUNT=67, STRIDE=100, SW=124, SH=159;
    final String[] ids=new String[COUNT];
    final int[] beats=new int[COUNT];

    StageBook(InputStream input) throws IOException {
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(int i=0;i<COUNT;i++){
                String row=reader.readLine();
                if(row==null || !row.matches("[a-z0-9]{1,24}\\t(4|8|16|24)"))
                    throw new IOException("Bad stage row "+i);
                int separator=row.indexOf('\t');
                String id=row.substring(0,separator);
                if(find(id)>=0)throw new IOException("Duplicate stage "+id);
                ids[i]=id;
                beats[i]=Integer.parseInt(row.substring(separator+1));
            }
            if(reader.readLine()!=null)throw new IOException("Unexpected stages");
        }
    }
    int find(String style){
        if(style!=null)for(int i=0;i<COUNT;i++)if(style.equals(ids[i]))return i;
        return -1;
    }
}
