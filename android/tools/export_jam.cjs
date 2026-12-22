#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Local debug data. node android/tools/export_jam.cjs <SMK checkout> [--check]
// Extract only the public trainer tables. Never load a user's MIDI or progress.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const [root, option, ...rest] = process.argv.slice(2);
if (!root || (option && option !== '--check') || rest.length)
    throw new Error('Usage: node android/tools/export_jam.cjs <SMK checkout> [--check]');
const base = fs.existsSync(path.join(root,'smk_trainer.js')) ? root : path.join(root,'trainer');
const source = fs.readFileSync(path.join(base,'smk_trainer.js'),'utf8');
const translation = fs.readFileSync(path.join(base,'lang_en.js'),'utf8');
const output = path.resolve(__dirname,'../../build/live/lessons/course/jam.json');
function table(name, file=source) {
    const match = new RegExp('^\\s*var '+name+'\\s*=\\s*([\\s\\S]*?);\\s*$','m').exec(file);
    assert(match, 'No table '+name);
    return vm.runInNewContext('('+match[1]+')', {}, {timeout:500,
        contextCodeGeneration:{strings:false, wasm:false}});
}
const version = table('VERSION');
assert.equal(version,'0.14.0');
const en = table('TEXT',translation);
const bilingual = s => {
    const english = en[s] || (!/[а-яё]/iu.test(s) && s);
    assert(english, 'Missing English text for '+s);
    return [s,english];
};
const clean = s => s.trim().replace(/:\s+/g,' — ').replace(/;\s+/g,', ');
const keySlots = {drums:5, bass:1, chords:2, melody:3};

// These instructions in the original assume an expression wheel, encoders
// on another device, a piano action, or a fixed key. Use musical gestures.
const gestures = {
    'swing.0':['Играй восьмые парами. Первую тяни дольше, вторую отпускай быстро. Выдели вторую и четвёртую доли паузой.',
        'Play eighths in pairs. Hold the first and release the second quickly. Accent beats two and four with a gap.'],
    'classic.1':['Наращивай плотность к середине фразы. К концу играй реже и дай последней ноте прозвучать.',
        'Build towards the middle of the phrase. Leave more space at the end and let the last note ring.'],
    'synthwave.1':['Тяни лид, чередуя длинные и короткие ноты. Удерживай конец каждой фразы.',
        'Alternate long lead notes with short answers. Hold the last note of each phrase.'],
    'techno.0':['Повторяй одну или две ноты шестнадцатыми. Двигай фильтр на дорожке, сохраняя рисунок.',
        'Repeat one or two notes in sixteenths. Keep the pattern steady as you move the track filter.'],
    'psy.1':['Сыграй быструю фразу от тоники к характерной ноте лада. Перед концом вставь короткий форшлаг.',
        'Play a fast phrase from the tonic to the colour note. Add a short grace note before the end.'],
    'tribal.1':['Стучи на одной клавише. Смещай акценты, меняя длину нот и пауз.',
        'Drum on a single key. Change note lengths and rests to shift the accents.'],
    'melodic.0':['Перебирай ноты аккорда шестнадцатыми. На дорожке плавно открывай фильтр.',
        'Arpeggiate the chord in sixteenths. Slowly open the track filter.'],
    'dubstep.0':['Держи бас, ритмично открывая и закрывая фильтр на дорожке. Получится воббл.',
        'Hold the bass and open and close the track filter rhythmically for a wobble.'],
    'trap.1':['Тяни бас 808. Перед следующей длинной нотой сыграй короткую соседнюю.',
        'Sustain the 808 bass. Use a quick neighbouring note before the next long one.'],
    'psydub.2':['Играй редкие длинные ноты. Соединяй их короткими переходами по соседним ступеням.',
        'Play sparse sustained notes. Connect them with short runs through neighbouring degrees.'],
    'smooth.0':['Веди мелодию как саксофон. За длинной нотой сыграй короткий подъезд к следующей.',
        'Phrase the melody like a saxophone. Follow a sustained note with a quick approach to the next.']
};
// Keep each source part and its style-specific playing instructions. Replace
// studio-device recipes with timbre or phrasing suggestions for SLOOP.
const instruments = [
    [/сайдчейном или LFO|sidechain or an LFO/gi,'паузы между аккордами','an LFO'],
    [/, с сайдчейном|, with sidechain/gi,', оставляя место для бочки',', leaving room for the kick'],
    [/Сверху Redux или Saturator/g,'Добавь перегруз',''],
    [/живой барабанный бит с пластинки|a live drum beat off a record/g,'ломаный бит на ударной дорожке','a syncopated beat on the drum track'],
    [/Electric или рояль|Electric or a grand piano|Electric(?! piano)/g,'тембр электропиано','an electric piano sound'],
    [/Drift или Operator|Drift or Operator|Analog или Drift|Analog or Drift|Wavetable или Drift|Wavetable or Drift|Analog или Operator|Analog or Operator|(?:Drift|Operator|Analog|Wavetable)/g,'синтезатор','a synth track'],
    [/Redux или Saturator|Redux or Saturator|Saturator или Pedal|Saturator or Pedal|Amp и Pedal|Amp and Pedal|Saturator|Pedal|Amp\b|Redux/g,'перегруз','overdrive'],
    [/Collision/g,'звонкий FM-тембр','a bell-like FM patch'],
    [/Arpeggiator или клип|Arpeggiator or a clip|Arpeggiator|arpeggiator/g,'ARP','ARP'],
    [/Echo/g,'Delay','Delay'],
    [/Beat Repeat/g,'повторы на шагах','step repeats'],
    [/Freq и Res автоматизацией|Freq and Res (?:by )?automation|automate Freq and Res/gi,'запиши изменения фильтра по шагам','set filter locks on individual steps'],
    [/с колесом Pitch|with (?:the )?Pitch wheel/gi,'с короткими переходами','with short runs'],
    [/на нов(?:ой|ую) дорожк[еу]/g,'на свободной дорожке',''],
    [/on a new track/gi,'','on a free track'],
    [/K[12]\b/g,'фильтр','filter'],
    [/Sidechain от бочки|Sidechain from the kick/gi,'Оставь паузы под бочку','Leave gaps for the kick']
];
function partText(raw, lang) {
    let s = bilingual(raw)[lang].split(/(?<=[.?!])\s+/).filter(sentence =>
        !/Simpler|Vocoder|Swing 16|гитару, если|guitar if|клип|a clip\b(?!.*ARP)/i.test(sentence)).join(' ');
    for (const [re,ru,eng] of instruments) s=s.replace(re,lang?eng:ru);
    return clean(s.replace(/синтезатор или синтезатор/g,'синтезатор')
        .replace(/a synth track or a synth track/g,'a synth track')
        .replace(/ в синтезатор(?![а-я])/g,' на синтезаторе')
        .replace(/на тембр электропиано или синтезатор/g,'тембром электропиано или синтезатора')
        .replace(/на тембр электропиано/g,'тембром электропиано')
        .replace(/органом или тембр электропиано/g,'тембром органа или электропиано')
        .replace(/перегруз и перегруз/g,'Добавь лёгкий перегруз')
        .replace(/overdrive and overdrive/g,'Add subtle overdrive')
        .replace(/Громкость качай паузы между аккордами/g,'Делай паузы между аккордами')
        .replace(/Запиши движение фильтра: запиши изменения фильтра по шагам/g,'Запиши движение фильтра по шагам')
        .replace(/Record the filter sweep: set filter locks on individual steps/g,'Set filter locks on individual steps')
        .replace(/an an electric piano sound/g,'an electric piano sound')
        .replace(/an electric piano sound stabs/g,'electric piano stabs'));
}
const sourceMoods=table('MOODS');
const moods=sourceMoods.map(([name,scale,_,intervals,colour,chordScale])=>({
    name:bilingual(name), scale:bilingual(scale), intervals, colour, chordScale:chordScale||intervals
}));
const degrees=['I','II','III','IV','V','VI','VII'];
const patterns=[...new Set(['PROGRESSIONS','MAIN_PATTERNS','SIDE_PATTERNS','JAZZ_PATTERNS']
    .flatMap(id=>table(id)))].map(label=>{
    const notes=label.split(' ').map(d=>degrees.indexOf(d.toUpperCase()));
    assert(notes.every(d=>d>=0));
    return {label,notes};
});
// Prefer roots explicitly named by a style. In a free transposition the
// selected mode supplies the chord qualities. For styles without a written
// progression, adapt a real SMK progression to start at the local tonic.
function progression(s,index) {
    const scale=moods[s.mood].chordScale;
    const roots=[];
    const named=(s.chords||'').match(/\b[A-G](?:b|#)?(?:maj|m)?\d*\b/g)||[];
    for(const chord of named){
        const pc=({C:0,D:2,E:4,F:5,G:7,A:9,B:11})[chord[0]]+(chord[1]==='b'?-1:chord[1]==='#'?1:0);
        const degree=scale.indexOf((pc+12-s.tonic)%12);
        if(degree>=0 && roots.at(-1)!==degree) roots.push(degree);
    }
    if(roots.length>=2)return roots.slice(0,8);
    const preferred=scale[2]===3?5:0;
    const fits=patterns.filter(p=>p.notes[0]===preferred);
    const notes=fits[index%fits.length].notes;
    return notes.map(d=>(d-preferred+7)%7);
}
const allStyles=table('STYLES');
for (const block of source.matchAll(/^STYLES\.push\(([\s\S]*?)\);\s*$/gm))
    allStyles.push(...vm.runInNewContext('['+block[1]+']', {}, {timeout:500,
        contextCodeGeneration:{strings:false, wasm:false}}));
const styles=allStyles.map((s,i)=>{
    const play=s.play.map((raw,k)=>(gestures[s.id+'.'+k]||bilingual(raw)).map(clean));
    const tips=s.parts.map(part=>[0,1].map(l=>partText(s[part],l)));
    const tracks=s.parts.map(part=>keySlots[part]);
    return {id:s.id,name:bilingual(s.name),mood:s.mood,tonic:s.tonic,tempo:s.tempo,
        play,parts:s.parts,tracks,tips,degrees:progression(s,i)};
});

const labels={
    tonic:['Тоника','Tonic'], home:['Опорные звуки','Chord tones'], up:['Гамма вверх','Ascending scale'],
    down:['Гамма вниз','Descending scale'], chord:['Главный аккорд','Home chord'], steady:['Ровный пульс','Steady pulse'],
    motif:['Повтор мотива','Repeat a motif'], landing:['Возвращение','Landing'], thirds:['Пары через ступень','Skip a step'],
    chords3:['Три аккорда','Three chords'], arp:['Арпеджио','Arpeggio'], over:['Две руки','Both hands'],
    colour:['Краска лада','Colour tone'], breath:['Дыхание фразы','Leave space'], loud:['Контраст штриха','Articulation'],
    cadence:['Каденция','Cadence'], bass:['Бас и аккорд','Bass and chord'], wide:['Октава','An octave'],
    sequence:['Секвенция','Sequence'], combo:['Серия 16','Combo 16'], fire:['Огонь','Fire'], fast:['Скорость','Speed'],
    combo2:['Серия 32','Combo 32'],space:['Космос','Space'],combo4:['Серия 64','Combo 64'],
    virtuoso:['Виртуоз','Virtuoso'],legend:['Легенда','Legend']
};
const tasks=table('COACH').map(([id,points,text,why])=>{
    let goal=bilingual(text),tip=bilingual(why);
    if(id==='up') tip=['В этом ладу играй %S. Пройди гамму по подсветке, чтобы запомнить клавиши.',
        'The scale contains %S. Follow the lights to learn the key positions.'];
    if(id==='thirds')tip=['Пропускай одну ступень между звуками пары. В семиступенном ладу это терции.',
        'Skip one scale degree between the two notes. In a seven-note scale these are thirds.'];
    if(id==='chords3'){
        goal=['Сыграй три разных аккорда на круге.','Play three different chords from the wheel.'];
        tip=['Нажми сектор, чтобы увидеть расположение нот. Сыграй аккорд на клавишах.',
             'Tap a sector to see the fingering. Play the chord on the keys.'];
    }
    if(id==='colour')tip=['Задержись на %C, затем перейди на ближайший звук главного аккорда.',
        'Linger on %C, then resolve to the closest home chord tone.'];
    if(id==='loud'){
        goal=['Сыграй четыре короткие ноты, затем четыре длинные.','Play four short notes followed by four long notes.'];
        tip=['На FM-1 меняй длительность. Сначала отпускай клавишу быстрее четверти секунды, затем держи не меньше полсекунды.',
            'On FM-1 use note length for contrast. First release each key in under 250 ms, then hold for at least 500 ms.'];
    }
    if(id.startsWith('combo')){
        const count={combo:16,combo2:32,combo4:64}[id];
        goal=['Сыграй '+count+(count===16?' нот':' ноты')+' лада подряд в одном ритме.','Play '+count+' scale notes in a steady rhythm.'];
        tip=['Сохраняй интервалы между ударами. Чужая нота сбрасывает серию, сбой ритма сокращает её вдвое.',
            'Keep the time between strikes even. Outside notes reset your streak. Uneven timing halves it.'];
    }
    if(id==='virtuoso'||id==='legend'){
        const count=id==='legend'?6:4;
        goal=['Доведи шкалу до космоса и удерживай '+count+' из семи признаков мастерства.',
            'Reach space on the meter and keep '+count+' of the seven playing skills.'];
        tip=['Играй чисто и ровно, используй пять ступеней, охвати октаву, сыграй двумя руками, возьми три аккорда и сыграй шестнадцать нот за четыре секунды.',
            'Play cleanly and evenly, use five notes, span an octave, use both hands, play three chords and play sixteen notes in four seconds.'];
    }
    return {id,points,name:labels[id],goal:goal.map(clean),tip:tip.map(clean)};
});
const qualities=table('QUALITIES');
const chords=table('QUALITY_ORDER').map(name=>[name,qualities[name]]);
for(const [rows,n] of [[styles,67],[moods,18],[tasks,27],[chords,29]]){
    assert.equal(rows.length,n);
    if(rows[0].id)assert.equal(new Set(rows.map(x=>x.id)).size,n);
}
for(const pair of [
    ...styles.flatMap(s=>[s.name,...s.play,...s.tips]), ...moods.flatMap(m=>[m.name,m.scale]),
    ...tasks.flatMap(t=>[t.name,t.goal,t.tip])]){
    assert(pair && pair[0].length && pair[1].length,JSON.stringify(pair));
    assert(!/[а-яё]/iu.test(pair[1]),JSON.stringify(pair));
    assert(!/Ableton|Max for Live|SMK|Operator|Wavetable|Drift|MIDI effect|\bK[1-8]\b|колес[аоу]|Pitch wheel|Vocoder|личны[йе]/iu.test(pair.join(' ')),JSON.stringify(pair));
}
const data=JSON.stringify({schema:1,version,styles,moods,tasks,patterns,chords})+'\n';
if(option==='--check'){
    assert(fs.readFileSync(output,'utf8')===data,'Regenerate the local jam.json');
}else{
    fs.mkdirSync(path.dirname(output),{recursive:true});
    fs.writeFileSync(output,data);
}
console.log(JSON.stringify({version,styles:styles.length,moods:moods.length,tasks:tasks.length,
    qualities:chords.length,patterns:patterns.length,parts:styles.reduce((sum,s)=>sum+s.parts.length,0),
    bytes:Buffer.byteLength(data),check:!!option}));
