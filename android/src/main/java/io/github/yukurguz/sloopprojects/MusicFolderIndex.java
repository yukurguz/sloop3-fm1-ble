// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Read metadata from a selected document tree or a bundled asset directory.
 * A row can only label a sibling file from the corresponding file listing. */
final class MusicFolderIndex {
    static final int MAX_FILES=10000, MAX_DIRS=160, MAX_NODES=30000;
    private static final Pattern CATALOG_ID=Pattern.compile("[a-z0-9][a-z0-9_-]{0,79}");
    private static final Pattern SCORE_ID=Pattern.compile("free|[A-Za-z0-9_-]{1,80}/[A-Za-z0-9_-]{1,100}");
    private static final Pattern MARKS=Pattern.compile("\\p{M}+");
    private static final Pattern SEP=Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern CLIP_SEP=Pattern.compile("[^\\p{L}\\p{N}|]+");
    private static final Pattern LEGACY_CLIP_SEP=Pattern.compile("[^a-z0-9а-яё|]+");
    private static final Pattern CONTROL=Pattern.compile("[\\p{Cntrl}\\p{Cf}]");
    interface Source {
        List<Node> list(String dir,int limit) throws IOException;
        InputStream open(String documentId) throws IOException;
    }
    static final class Node {
        final String id,name;
        final boolean directory;
        Node(String id,String name,boolean directory){this.id=id;this.name=name;this.directory=directory;}
    }
    static final class Song {
        final String documentId,id,title,artist,category,altCategory,altArtist,key,study,studyEn;
        final int bpm,notes;
        Song(Node file,String folder,JSONObject row){
            this(file,folder,row,false);
        }
        private Song(Node file,String folder,JSONObject row,boolean english){
            documentId=file.id;
            String name=file.name.substring(0,file.name.lastIndexOf('.'));
            String label=localized(row,"name",english);
            String by=localized(row,"artist",english);
            int original=stock(row);
            // SMK's first named clip is the title shown in the original
            // menu. The CSV uses a few different spellings. Keep both in
            // search while displaying SMK's locale-specific label.
            String first=stockTitle(row),author=stockArtist(first);
            if(!author.isEmpty()){
                if(!english || clean(row,"nameEn").isEmpty())label=first.substring(author.length()+2);
                if(!english)by=author;
            }
            title=label.isEmpty()?clip(name):label;
            id=row==null?"":original>=0?"compositions/"+original:"catalog/"+clean(row,"id");
            artist=canonicalArtist(by);
            String group=localized(row,"category",english);
            category=row==null?folder:english && original>=0 && group.equals("Первые 13")?"Original 13":group;
            JSONObject alt=row==null?null:row.optJSONObject("alsoIn");
            altCategory=localized(alt,"category",english);
            altArtist=canonicalArtist(localized(alt,"artist",english));
            study=clean(row,"study");studyEn=localized(row,"study",true);
            bpm=row==null?0:(int)Math.round(row.optDouble("bpm",0));
            notes=row==null?0:row.optInt("notes",0);
            String raw=String.join(" | ",name,title,artist,category,folder,altCategory,altArtist,
                    clean(row,"aliases"),clean(row,"name"),clean(row,"artist"),clean(row,"category"),
                    clean(alt,"artist"),clean(alt,"category"),clean(row,"nameEn"),clean(row,"artistEn"),
                    clean(row,"categoryEn"),clean(alt,"artistEn"),clean(alt,"categoryEn"),
                    clean(row,"clipNames"),displayName(),study,studyEn,shorthand(artist),
                    clean(row,"artist")+" "+clean(row,"name"),clean(row,"artistEn")+" "+clean(row,"nameEn"));
            // Retain the spaces for word search. The compact form also accepts
            // SMK's clip spellings without spaces, hyphens or accents.
            // Live's compositionName() also stripped accented code points
            // entirely. Keep those historical clip keys alongside normal text.
            key=searchable(raw)+(original<0?"":" "+LEGACY_CLIP_SEP.matcher(
                    clean(row,"clipNames").toLowerCase(Locale.ROOT)).replaceAll(""));
        }
        boolean matches(String[] terms,String group){
            return matches(terms,group,"");
        }
        boolean matches(String[] terms,String group,String performer){
            if(!fits(group,performer,category,artist) && !alternate(group,performer))return false;
            for(String term:terms)if(!key.contains(term))return false;
            return true;
        }
        boolean alternate(String group,String performer){
            return !altCategory.isEmpty() && !fits(group,performer,category,artist)
                    && fits(group,performer,altCategory,altArtist);
        }
        private static boolean fits(String group,String performer,String section,String name){
            return (group.isEmpty() || group.equals(section)) && (performer.isEmpty() || performer.equals(name));
        }
        String displayName(){return artist.isEmpty()?title:artist+" · "+title;}
    }
    /** Section and artist/game form a pair in SMK. A second listing shares
     * the same document and score and is counted only once in the full list. */
    static final class Catalog {
        final Map<String,Integer> categories=new LinkedHashMap<>();
        final Map<String,Song> documents=new HashMap<>();
        private final Map<String,Map<String,Integer>> names=new HashMap<>();
        private final Map<String,String> translatedGroups=new HashMap<>(),translatedArtists=new HashMap<>();
        private final Map<String,String> nameSearch=new HashMap<>();
        private void add(Song song,JSONObject row){
            documents.put(song.documentId,song);
            listing(row,song.category,song.artist,true,true,true);
            if(!song.altCategory.isEmpty() && !song.altArtist.isEmpty()){
                boolean group=!song.altCategory.equals(song.category),artist=!song.altArtist.equals(song.artist);
                listing(row.optJSONObject("alsoIn"),song.altCategory,song.altArtist,group,artist,group||artist);
            }
        }
        private void listing(JSONObject row,String group,String artist,boolean countGroup,boolean countArtist,boolean countPair){
            if(countGroup)categories.merge(group,1,Integer::sum);
            if(countArtist)increment("",artist);
            if(countPair)increment(group,artist);
            translatedGroups.put(clean(row,"category"),group);
            translatedGroups.put(localized(row,"category",true),group);
            if(stock(row)>=0)translatedGroups.put("Original 13",group);
            translatedArtists.put(clean(row,"artist"),artist);
            translatedArtists.put(localized(row,"artist",true),artist);
            String original=stockArtist(stockTitle(row));
            if(!original.isEmpty())translatedArtists.put(original,artist);
            nameSearch.computeIfAbsent(artist,k->searchable(String.join(" | ",artist,clean(row,"artist"),
                    clean(row,"artistEn"),original,shorthand(artist))));
        }
        private void increment(String group,String artist){
            names.computeIfAbsent(group,k->new TreeMap<>(String.CASE_INSENSITIVE_ORDER))
                    .merge(artist,1,Integer::sum);
        }
        Map<String,Integer> artists(String group){return names.getOrDefault(group,Collections.emptyMap());}
        String restoreCategory(String saved){
            return categories.containsKey(saved)?saved:translatedGroups.getOrDefault(saved,"");
        }
        String restoreArtist(String group,String saved){
            Map<String,Integer> choices=artists(group);
            String translated=translatedArtists.getOrDefault(saved,"");
            return choices.containsKey(saved)?saved:choices.containsKey(translated)?translated:"";
        }
        boolean nameMatches(String artist,String[] terms){
            String key=nameSearch.get(artist);
            if(key==null)return false;
            for(String word:terms)if(!key.contains(word))return false;
            return true;
        }
    }
    final Catalog catalog=new Catalog();
    final List<Song> songs=new ArrayList<>();
    final SortedSet<String> groups=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    boolean truncated,unreadable;
    int skippedIndices;
    private static String fold(String text){
        String s=Normalizer.normalize(text.toLowerCase(Locale.ROOT).replace('ø','o'),Normalizer.Form.NFD);
        return MARKS.matcher(s).replaceAll("");
    }
    static String normalize(String text){return SEP.matcher(fold(text)).replaceAll(" ").trim();}
    private static String canonicalArtist(String artist){
        return artist.equalsIgnoreCase("JMJ")?"Jean-Michel Jarre":artist;
    }
    private static String stockTitle(JSONObject row){
        if(stock(row)<0)return "";
        String clips=clean(row,"clipNames");
        int bar=clips.indexOf('|');
        return (bar<0?clips:clips.substring(0,bar)).trim();
    }
    private static String stockArtist(String title){
        int colon=title.indexOf(": ");
        return colon>0 && colon+2<title.length()?title.substring(0,colon):"";
    }
    private static String shorthand(String artist){return artist.equalsIgnoreCase("Jean-Michel Jarre")?"JMJ":"";}
    private static String searchable(String raw){
        String s=fold(raw);
        return SEP.matcher(s).replaceAll(" ").trim()+" "+CLIP_SEP.matcher(s).replaceAll("");
    }
    private static String clip(String text){
        String s=CONTROL.matcher(text).replaceAll(" ").trim();
        return s.length()>240?s.substring(0,240):s;
    }
    private static String clean(JSONObject row,String field){
        Object v=row==null?null:row.opt(field);
        return v instanceof String?clip((String)v):"";
    }
    private static String localized(JSONObject row,String field,boolean english){
        String translated=english?clean(row,field+"En"):"";
        return translated.isEmpty()?clean(row,field):translated;
    }
    private static int stock(JSONObject row){
        Object value=row==null?null:row.opt("stock");
        if(!(value instanceof Number))return -1;
        double n=((Number)value).doubleValue();
        return n>=0 && n<13 && n==(int)n?(int)n:-1;
    }
    static boolean midiAsset(String name){
        return name!=null && name.endsWith(".mid") && CATALOG_ID.matcher(name.substring(0,name.length()-4)).matches();
    }
    private void add(Song song){
        if(!song.category.isEmpty())groups.add(song.category);
        if(!song.altCategory.isEmpty())groups.add(song.altCategory);
        songs.add(song);
    }
    private void sort(){
        songs.sort(Comparator.comparing((Song s)->s.title,String.CASE_INSENSITIVE_ORDER)
                .thenComparing(s->s.artist,String.CASE_INSENSITIVE_ORDER));
    }
    static Object readJson(InputStream source) throws IOException,JSONException {
        if(source==null)throw new IOException("Не удалось открыть файл.");
        try(InputStream in=source){
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] chunk=new byte[8192];
            for(int n;(n=in.read(chunk))>=0;){
                if(n==0 || out.size()+n>4*1024*1024)throw new IOException("Проверь размер и содержимое JSON. Лимит 4 МБ.");
                out.write(chunk,0,n);
            }
            String s=new String(out.toByteArray(),StandardCharsets.UTF_8);
            if(s.startsWith("\ufeff"))s=s.substring(1);
            JSONTokener tokens=new JSONTokener(s);
            try{
                Object json=tokens.nextValue();
                if(tokens.nextClean()!=0)throw new JSONException("Trailing data");
                return json;
            }catch(StackOverflowError nested){
                throw new JSONException("JSON nesting too deep");
            }
        }
    }
    /** The packaged index must resolve completely. Do not silently display
     * loose filenames or assign the same saved score to several pieces. */
    static MusicFolderIndex bundled(InputStream index,String[] names,boolean english) throws IOException {
        final Object json;
        try{json=readJson(index);}
        catch(JSONException bad){throw new IOException("Не удалось прочитать встроенный каталог.");}
        if(!(json instanceof JSONArray) || names==null)throw new IOException("Нет списка композиций.");
        JSONArray rows=(JSONArray)json;
        if(rows.length()==0 || rows.length()>MAX_FILES || names.length>MAX_FILES+1)
            throw new IOException("Проверь размер встроенного каталога.");
        Set<String> files=new HashSet<>(),scores=new HashSet<>();
        for(String name:names)if(midiAsset(name))files.add(name);
        if(files.size()!=rows.length())throw new IOException("Неполный встроенный каталог.");
        MusicFolderIndex result=new MusicFolderIndex();
        for(int i=0;i<rows.length();i++){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            JSONObject row=rows.optJSONObject(i);
            if(row==null || !(row.opt("id") instanceof String) || clean(row,"name").isEmpty()
                    || clean(row,"artist").isEmpty() || clean(row,"category").isEmpty()
                    || (row.has("stock") && stock(row)<0))throw new IOException("Ошибка карточки композиции.");
            String name=row.opt("id")+".mid";
            if(!files.remove(name))throw new IOException("Ошибка списка MIDI.");
            Song song=new Song(new Node(name,name,false),"",row,english);
            if(!scores.add(song.id))throw new IOException("Повтор номера композиции.");
            result.catalog.add(song,row);
            result.add(song);
        }
        // COMPOSITIONS order is the SMK lesson order, starting with the
        // original thirteen. An arbitrary SAF directory is sorted separately.
        return result;
    }
    static MusicFolderIndex scan(Source source,String root) throws IOException {
        MusicFolderIndex result=new MusicFolderIndex();
        Set<String> seen=new HashSet<>();
        ArrayDeque<Node> pending=new ArrayDeque<>();
        pending.add(new Node(root,"",true));seen.add(root);
        int budget=MAX_NODES;
        while(!pending.isEmpty()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            Node dir=pending.remove();
            List<Node> children;
            try{children=source.list(dir.id,budget+1);}
            catch(IOException | SecurityException e){
                if(dir.id.equals(root))throw e;
                result.unreadable=true;continue;
            }
            String indexId=null;
            List<Node> files=new ArrayList<>();
            for(Node child:children){
                if(--budget<0){result.truncated=true;break;}
                if(child.directory){
                    if(seen.size()>=MAX_DIRS){result.truncated=true;continue;}
                    if(seen.add(child.id))pending.add(new Node(child.id,clip(child.name),true));
                    continue;
                }
                String lower=child.name.toLowerCase(Locale.ROOT);
                if(lower.equals("index.json") && (dir.id.equals(root)||dir.name.equalsIgnoreCase("smk_catalog")))indexId=child.id;
                if(lower.endsWith(".mid")||lower.endsWith(".midi"))files.add(child);
            }
            // Resolve only rows that have a sibling MIDI file. Loose files
            // remain selectable even if the optional index is incomplete.
            Map<String,JSONObject> labels=new HashMap<>();
            if(indexId!=null && !files.isEmpty())try{
                Object json=readJson(source.open(indexId));
                if(!(json instanceof JSONArray))throw new JSONException("Invalid catalog");
                JSONArray rows=(JSONArray)json;
                for(int i=0;i<rows.length() && i<MAX_NODES;i++){
                    JSONObject row=rows.optJSONObject(i);
                    if(row==null)continue;
                    String id=clean(row,"id");
                    if(CATALOG_ID.matcher(id).matches() && !clean(row,"name").isEmpty()
                            && !clean(row,"category").isEmpty() && !clean(row,"artist").isEmpty())
                        labels.putIfAbsent(id,row);
                }
            }catch(IOException|JSONException|SecurityException e){result.skippedIndices++;}
            for(Node file:files){
                if(result.songs.size()>=MAX_FILES){result.truncated=true;break;}
                String stem=file.name.substring(0,file.name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
                result.add(new Song(file,dir.name,labels.get(stem)));
            }
            if(budget<0 || (result.songs.size()==MAX_FILES && !pending.isEmpty())){
                result.truncated=true;break;
            }
        }
        result.sort();
        return result;
    }

    /** Preserve SMK points and repetitions apart from local 0–100 scores.
     * Max's trainer recomputes points from bests, repetitions and jam/fines. */
    static final class History {
        final Map<String,Integer> done=new LinkedHashMap<>(),reps=new LinkedHashMap<>();
        final long points,calculated,jam,fines;
        final int completed;
        History(InputStream in) throws IOException,JSONException {
            Object object=readJson(in);
            if(!(object instanceof JSONObject))throw new JSONException("Expected a progress object");
            JSONObject data=(JSONObject)object;
            points=number(data.opt("points"));
            readScores(done,data.getJSONObject("done"));
            if(data.has("reps"))readScores(reps,data.getJSONObject("reps"));
            jam=data.has("jamPts")?number(data.opt("jamPts")):0;
            fines=data.has("fines")?number(data.opt("fines")):0;
            long total=jam-fines;
            int count=0;
            for(int best:done.values()){total+=best;if(best>0)count++;}
            for(int repeats:reps.values())total+=15L*repeats;
            calculated=Math.max(0,total);completed=count;
        }
        private static int number(Object value) throws JSONException {
            if(!(value instanceof Number))throw new JSONException("Expected a score");
            double n=((Number)value).doubleValue();
            if(n<0 || n>Integer.MAX_VALUE || n!=Math.floor(n))throw new JSONException("Invalid score");
            return (int)n;
        }
        private static void readScores(Map<String,Integer> out,JSONObject values) throws JSONException {
            if(values.length()>20000)throw new JSONException("Too many scores");
            for(Iterator<String> keys=values.keys();keys.hasNext();){
                String key=keys.next();
                if(!SCORE_ID.matcher(key).matches())throw new JSONException("Invalid lesson ID");
                out.put(key,number(values.opt(key)));
            }
        }
    }
}
