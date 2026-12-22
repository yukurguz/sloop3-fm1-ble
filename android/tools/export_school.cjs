#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Generate the opt-in local school from a trusted SMK source checkout and
// the already-adapted FM-1 lessons and missions. No folders of user data.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '../..');
const assets = path.join(root,'build/live/lessons/course');
const source = process.argv[2];
if (!source || source.startsWith('--')) throw Error('Usage: node android/tools/export_school.cjs SMK_ROOT [--check]');
const folder = fs.existsSync(path.join(source,'smk_trainer.js')) ? source : path.join(source,'trainer');
const c = vm.createContext({}, {codeGeneration: {strings:false, wasm:false}});
vm.runInContext('const mgraphics={init(){},redraw(){}};'+
    'const SPRITES={frog:{pal:[],frames:[]},slime:{pal:[],frames:[]}};'+
    'Date=class extends Date { constructor(){super(20261116)} };',c);
for(const filename of ['smk_trainer.js','lang_en.js','lang_en_rules.js']){
    vm.runInContext(fs.readFileSync(path.join(folder,filename),'utf8'),c,{filename,timeout:10000});
}
c.useKeyboard({low:53,high:79});
c.drillSeed=20261117;
for(const l of c.LESSONS) if(l.gen) c.renew(l);
c.lang='en';
const index = rows => {
    const result = new Map(rows.map(r=>[r.id,r]));
    assert.equal(rows.length,result.size,'duplicate route');
    return result;
};
const exercises=index(JSON.parse(fs.readFileSync(path.join(assets,'lessons.json'),'utf8')));
const missions=index(JSON.parse(fs.readFileSync(path.join(assets,'missions.json'),'utf8')).missions);
const offline=/Ableton|LiveAPI|VST|\.amxd|плагин|клип|\bclip\b|Ctrl\+|Drum Rack|Wavetable|Operator(?! routing\b)|Analog Lab|кликни мыш|компьютерн|MIDI Track/iu;
const titles = new Map([
    ['studio',['Приёмы SLOOP','SLOOP techniques']],
    ['c-synths',['Движки SLOOP','SLOOP engines']]
]);
function label(raw) {
    return raw.toLowerCase().replace(/^./u,x=>x.toUpperCase()).replace(/:\s+/gu,' · ');
}
// Fit a short standalone preview on the card. For missions with an explicit
// safety notice, surface that first instead of a fragment of the procedure.
function preview(text){
    text=text.trim().replace(/\s+/gu,' ');
    if(text.length<=100) return text;
    const sentence = /^.{18,99}?[.!?](?=\s)/u.exec(text);
    if(sentence) return sentence[0];
    return text.slice(0,99).replace(/\s+\S*$/u,'').replace(/[.;,:–—\s]+$/u,'')+'…';
}
const raw=[];
let count=0, missionCount=0, drillCount=0, ownCount=0;
const series=c.GROUPS.map((g,stage)=>{
    const [title,titleEn]=titles.get(g.id)||[label(g.title),label(c.english(g.title))];
    const lessons = g.lessons.map((l,i)=>{
        assert.equal(l.id,g.id+'/'+i);
        assert.equal(c.LESSONS[count++].id,l.id);
        const sourceRow={id:l.id,title:l.title,titleEn:c.english(l.title),hint:l.hint,hintEn:c.english(l.hint)};
        for(const field of Object.values(sourceRow)) assert(typeof field==='string' && field.trim(),l.id);
        raw.push(sourceRow);
        const mission=missions.get(l.id), exercise=exercises.get(l.id);
        let row;
        if(g.id==='ownmelody'){
            assert.equal(l.clipPart,i===8?-1:i);
            assert(!mission && !exercise);
            ownCount++;
            row={type:'midi',title:i===8?'Моя мелодия целиком':'Моя мелодия · часть '+(i+1),
                titleEn:i===8?'My whole melody':'My melody · part '+(i+1),
                hint:i===8?'Выбери MIDI и сыграй всю мелодию от начала до конца.':
                    'Выбери MIDI и разучи часть '+(i+1)+' по подсвеченным клавишам.',
                hintEn:i===8?'Pick a MIDI file and play the entire melody.':
                    'Pick a MIDI file and follow the lit keys for part '+(i+1)+'.'};
        }else if(mission){
            assert(!exercise && l.kind==='tour',l.id);
            missionCount++;
            row={type:'mission',title:mission.title,titleEn:mission.titleEn,
                hint:preview(mission.notice||mission.action),hintEn:preview(mission.noticeEn||mission.actionEn)};
        }else{
            assert(exercise && l.kind!=='tour',l.id);
            drillCount++;
            row={type:'play',title:exercise.title,titleEn:exercise.titleEn,
                hint:preview(exercise.hint),hintEn:preview(exercise.hintEn)};
        }
        // Original safe names stay searchable even if the FM-1 adaptation
        // changed the displayed title or the subdivision of the exercise.
        const aliases=[sourceRow.title,sourceRow.titleEn].filter((name,j)=>
            !offline.test(name) && !/\bLIVE\b/i.test(name) &&
            name.replace(/:\s*/g,' · ')!==(j?row.titleEn:row.title)?.toUpperCase());
        if(aliases.length) row.alias=aliases.join(' ');
        for(const k of ['title','titleEn','hint','hintEn']){
            assert(typeof row[k]==='string' && row[k].trim() && !offline.test(row[k]),l.id+' '+k+' '+row[k]);
            if(k.endsWith('En')) assert(!/[а-яё]/iu.test(row[k]),l.id+' '+row[k]);
        }
        return {id:l.id,...row};
    });
    assert(Number.isInteger(g.need)&&g.need>=0&&lessons.length>0);
    return {id:g.id,title,titleEn,need:g.need,shelf:!!g.shelf,lessons};
});
assert.equal(series.length,42);
assert.equal(count,c.LESSONS.length);
assert.equal(index(raw).size,1087);
assert.equal(drillCount,725);
assert.equal(missionCount,353);
assert.equal(ownCount,9);
assert.equal(missions.size,missionCount);
assert.equal(exercises.size,drillCount+1);
assert(exercises.has('compositions/0'));
const file=path.join(assets,'school.json');
const encoded=JSON.stringify({version:1,source:c.VERSION,stages:series})+'\n';
assert(!offline.test(encoded));
const check=process.argv.includes('--check');
if(check)assert(fs.readFileSync(file,'utf8')===encoded,'Refresh school.json');
else fs.writeFileSync(file,encoded);
// The unadapted desktop text stays outside of all APK input folders.
if(process.argv.includes('--audit')){
    const audit=path.join(root,'build/studio/school');
    fs.mkdirSync(audit,{recursive:true});
    fs.writeFileSync(path.join(audit,'source-audit.json'),JSON.stringify(raw,null,1)+'\n');
}
console.log(JSON.stringify({source:c.VERSION,stages:series.length,count,drillCount,missionCount,ownCount,
    sourceTitlesAndHints:raw.length*4,bytes:Buffer.byteLength(encoded),check}));

