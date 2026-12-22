#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Run after export_school.cjs --check --audit. Produces the JVM fixture.
'use strict';
const fs=require('node:fs'),assert=require('node:assert/strict'),path=require('node:path');
const root=path.resolve(__dirname,'../..');
const assets=path.join(root,'build/live/lessons/course');
const dir=path.join(root,'build/studio/school');
const read=(p,name)=>JSON.parse(fs.readFileSync(path.join(p,name+'.json'),'utf8'));
const stages=read(assets,'school').stages;
const original=read(dir,'source-audit');
const drills=new Map(read(assets,'lessons').map(x=>[x.id,x]));
const missions=new Map(read(assets,'missions').missions.map(x=>[x.id,x]));
const cards=stages.flatMap(x=>x.lessons);
assert.equal(stages.length,42);
assert.equal(cards.length,1087);
assert.deepEqual(cards.map(x=>x.id),original.map(x=>x.id));
assert.equal(new Set(cards.map(x=>x.id)).size,cards.length);
assert(!cards.some(x=>x.id.startsWith('compositions/')));
for(const c of original)for(const key of ['title','hint','titleEn','hintEn'])assert(c[key].trim());
const count={play:0,mission:0,midi:0},tsv=[];
function emit(...values){
    assert(!values.some(x=>/[\t\r\n]/u.test(x)));
    tsv.push(values.join('\t'));
}
for(const g of stages){
    emit('stage',g.id,g.title,g.titleEn,g.need,g.shelf);
    for(const [i,item] of g.lessons.entries()){
        const key=item.id;
        assert.equal(key,g.id+'/'+i);
        for(const k of ['title','titleEn','hint','hintEn'])assert(item[k].trim(),key);
        for(const k of ['hint','hintEn'])assert(item[k].length<=100,key);
        assert(!/[\u0400-\u04ff]/u.test(item.titleEn+item.hintEn),key);
        assert(!/Ableton|\bLive\b|LiveAPI|\.amxd|\.mid\b|Ctrl\+|плагин|клип/i.test(JSON.stringify(item)),key);
        if(g.id==='ownmelody'){
            assert.equal(item.type,'midi');
            assert(!missions.has(key)&&!drills.has(key));
            if(i===8)assert(item.titleEn.includes('whole'));
            else assert(item.titleEn.endsWith(String(i+1)));
        }else{
            const other=item.type==='mission'?missions.get(key):drills.get(key);
            assert(other,key);
            assert.equal(item.title,other.title);assert.equal(item.titleEn,other.titleEn);
            assert(missions.has(key)!==drills.has(key));
            for(const lang of ['','En']){
                const text=item.type==='mission'?other['notice'+lang]||other['action'+lang]:other['hint'+lang];
                assert(text.trim().replace(/\s+/gu,' ').startsWith(item['hint'+lang].replace(/…$/u,'')),key);
            }
        }
        count[item.type]++;
        emit(item.type,key,item.title,item.titleEn,item.hint,item.hintEn,item.alias||'');
    }
}
assert.deepEqual(count,{play:725,mission:353,midi:9});
fs.writeFileSync(path.join(dir,'map.tsv'),tsv.join('\n')+'\n');
console.log('PASS SMK order, RU/EN names and previews, FM-1 routes, 42 stages and 1087 lessons',count);
