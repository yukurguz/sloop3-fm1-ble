#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-only
// Local development only. From the fork root:
//   node android/tools/export_smk.cjs <SMK checkout> [--check|--variants]
// Use a trusted SMK Trainer checkout. This executes its JS generators. Neither
// the source JS nor any songs, files or progress from Max enter the APK.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const repo = path.resolve(__dirname, '../..');
const output = path.join(repo, 'build/live/lessons/course/lessons.json');
const low = 53, high = 79; // F3..G5 in KEYS OFF, OCT 0, no transpose
const seed = 20261117;

// White keys from app/harmony.c, pad order from app/midi.c. SMK uses 43
// for tom 2. GM_IN would turn both 41 and 43 into the same low tom.
const white = [0, 2, 4, 6, 7, 9, 11, 12, 14, 16, 18, 19, 21, 23, 24, 26];
const gm = [36, 35, 38, 39, 42, 46, 44, 37, 40, 41, 48, 49, 51, 70, 63, 56];

function generator(root) {
    const folder = fs.existsSync(path.join(root, 'smk_trainer.js')) ? root : path.join(root, 'trainer');
    const ctx = vm.createContext({}, { codeGeneration: { strings: false, wasm: false } });
    function run(code, filename) {
        vm.runInContext(code, ctx, { filename, timeout: 10000 });
    }
    // No Task, File, patcher, LiveAPI, node modules or sprite data. No paint
    // call. A fixed clock also makes the initial in-script generation stable.
    run('const mgraphics = { init(){}, redraw(){} };' +
        'const SPRITES = { frog:{pal:[],frames:[]}, slime:{pal:[],frames:[]} };' +
        'Date = class extends Date { constructor() { super(' + (seed - 1) + '); } };', 'host');
    for (const name of ['smk_trainer.js', 'lang_en.js', 'lang_en_rules.js']) {
        run(fs.readFileSync(path.join(folder, name), 'utf8'), name);
    }
    ctx.useKeyboard({low, high});
    ctx.drillSeed = seed;
    for (const l of ctx.LESSONS) if (l.gen) ctx.renew(l);
    ctx.lang = 'en';
    return ctx;
}

// Prefer the bilingual source text before the original 5x7 renderer puts it
// into capitals. Generated titles and drills may only have translated parts.
function translator(t) {
    const pairs = new Map();
    for (const [ru, en] of Object.entries(t.EN)) {
        const caps = t.caps(ru);
        if (!pairs.has(caps) || pairs.get(caps)[0] === caps) pairs.set(caps, [ru, en]);
    }
    function text(raw, english) {
        const pair = pairs.get(raw);
        if (pair) return pair[Number(english)];
        const title = /^(.+?) (\d+): (.+)$/.exec(raw);
        if (title) return text(title[1], english) + ' ' + title[2] + ' · ' + text(title[3], english);
        let s = english ? t.english(raw) : raw;
        s = s.replace(t.WORD, word => t.CHORD_NAME.test(word) || /^(?:[IViv]+|BPM|MIDI)$/.test(word)
            ? word : word.toLowerCase());
        return s.replace(/([.!?] )([a-zа-яё])/gu, word => word.toUpperCase());
    }
    return (raw, english, heading = false) => text(raw, english).trim()
        .replace(/:\s+/g, heading ? ' · ' : ' — ').replace(/;\s+/g, ', ')
        .replace(/один пэд/gi, 'одна клавиша').replace(/два пэда/gi, 'две клавиши')
        .replace(/\bpads?\b/gi, word => word.toLowerCase() === 'pads' ? 'keys' : 'key')
        .replace(/to A new/g, 'to a new')
        .replace(/^(?![iv]+\b)[a-zа-яё]/u, ch => ch.toUpperCase());
}

// Use the same physical positions, display names and hold masks as SLOOP and
// TrainerLayout. Bass presets may transpose by octaves, so these labels only
// use pitch classes. Black keys have sharp names in the Android display.
const pitches = ['C','C♯','D','D♯','E','F','F♯','G','G♯','A','A♯','B'];
const drums = ['KICK','KICK 2','SNARE','CLAP','HAT','OPEN','PEDAL','RIM',
    'SNR 2','TOM L','TOM H','CRASH','RIDE','SHAKE','CONGA','BELL'];
const keys = mask => Array.from({length:27}, (_, i) => i).filter(k => mask & (1 << k));
const notes = mask => keys(mask).map(k => pitches[(low+k)%12]).join(' + ');

function instructions(l, rows, en) {
    const pick = (ru, eng) => en ? eng : ru;
    const first = notes(rows[0][0]);
    const group = l.id.split('/')[0];
    // School and search display these before the player starts an attempt.
    // Only LessonVariants knows the actual first notes and key at run time.
    if (l.gen) {
        const previews = [
            ['Сыграй двенадцать нот на белых клавишах. Держи ровный пульс.',
             'Play twelve notes on the white keys. Keep a steady pulse.'],
            ['Играй по одной ноте на белых и чёрных клавишах. Отключи QNT.',
             'Play one note at a time on the white and black keys. Turn QNT off.'],
            ['Бери пары белых клавиш вместе. Попробуй узнать терции, квинты, сексты и октавы.',
             'Play each pair of white keys together. Listen for thirds, fifths, sixths and octaves.'],
            ['Сыграй десять трезвучий до мажора в новом порядке.',
             'Play ten triads from C major in a fresh order.'],
            ['В новой мажорной тональности начни и закончи тоникой. Между ними сыграй шесть аккордов.',
             'Begin and end on the tonic of a new major key. Play six chords between them.'],
            ['Разучи четыре аккорда и повтори всю последовательность дважды.',
             'Learn four chords and play the progression twice.'],
            ['В каждом обращении бери ноту после / внизу. Играй все три ноты одновременно.',
             'Keep the note after / lowest in each inversion. Play all three notes together.'],
            ['Левой играй бас, правой одновременно бери три ноты аккорда.',
             'Play the bass with the left hand and the three chord tones together with the right.'],
            ['Сыграй десять септаккордов. Бери четыре ноты каждого аккорда вместе.',
             'Play ten seventh chords. Press all four keys together for each one.'],
            ['Сыграй гамму вверх и обратно восьмыми. Верхнюю ноту возьми один раз.',
             'Play a scale up and back in eighth notes. Play the top note once.'],
            ['На дорожке 5 разучи новый бит из шестнадцати шагов. Одновременные удары бери вместе.',
             'Learn a new 16-step beat on track 5. Strike pairs together.']
        ];
        assert(group==='drill' && previews[l.index],l.id);
        return previews[l.index][Number(en)];
    }
    const widest = Math.max(...rows.map(r => keys(r[0]).length));
    if (l.kind === 'drums') {
        const used = rows.reduce((all, r) => all|r[0], 0);
        const positions = white.flatMap((key, i) => used & bit(key) ? [(i+1) + ' ' + drums[i]] : []).join(', ');
        if (l.id === 'virtuoso/5')
            return pick('Дорожка 5. Сначала KICK и HAT вместе, затем HAT, KICK, HAT. Повтори три раза.',
                'Track 5. Start with KICK and HAT together, then HAT, KICK, HAT. Play the pattern three times.');
        const joint = widest > 1 ? pick(' Бери пары вместе.', ' Strike pairs together.') : '';
        return pick('SLOOP · дорожка 5. Номера белых клавиш слева — ',
            'SLOOP · track 5. White keys numbered from the left — ') + positions + '.' + joint;
    }
    if (l.kind === 'melody') {
        const rests = rows.some(r => r[3] < r[1]);
        return pick('Начни с ' + first + '. Послушай пример на телефоне. ', 'Start on ' + first + '. Listen to the preview. ') +
            (rests ? pick('Отпускай клавиши на паузах.', 'Release the keys during rests.')
                   : pick('Повтори на FM-1 в том же ритме.', 'Match the rhythm on the FM-1.'));
    }
    if (l.kind === 'hold' || l.kind === 'walk') {
        const fixed = notes(rows[1][2]);
        if (singingBass(l)) return pick(
            'Левой пройди от F до F на октаву вниз за восемь нот. Правой начни с ' + fixed + '. Меняй аккорд каждые четыре ноты.',
            'Descend from F to F in eight notes with the left hand. Start on ' + fixed + ' with the right. Change chords every four notes.');
        return l.kind === 'walk'
            ? pick('Сначала удерживай ' + fixed + ' правой рукой. Левой меняй бас. Следи за сменой аккорда.',
                'Start by holding ' + fixed + ' with your right hand. Play bass with your left. Watch for chord changes.')
            : pick('Сначала удерживай ' + fixed + ' левой рукой. Правой играй мелодию по подсветке.',
                'Start by holding ' + fixed + ' with your left hand. Follow the melody with your right.');
    }
    if (l.kind === 'bass') {
        const root = first.split(' + ')[0];
        if (bassLadder(l)) return pick(
            'Начни с баса ' + root + '. Левой шагай по соседним ступеням. Правой бери три верхние ноты. В фа мажоре си-бемоль показан как A♯.',
            'Start with ' + root + ' in the bass. Move your left hand stepwise and play the three upper notes with your right. B flat in F major appears as A♯.');
        return pick('Первый бас — ' + root + '. Бери нижнюю ноту левой рукой, а остальные одновременно правой.',
            'First bass note — ' + root + '. Play the lowest key with your left hand and the rest together with your right.');
    }
    switch (l.id) {
    case 'novice/0':
        return pick('Начни с до, пятой белой клавиши слева. На FM-1 ярко горит нужная клавиша, слабее — следующая.',
            'Start on C, the fifth white key from the left on FM-1. Play the bright key now. The dim one comes next.');
    case 'novice/1':
        return pick('Подойдёт любая из дорожек 1–4 в SLOOP с выключенным ARP. Начни с C и играй по подсветке.',
            'Use any of tracks 1–4 in SLOOP with ARP off. Start on C and follow the lights.');
    case 'novice/4':
        return pick('В SLOOP оставь CHORD выключенным. Нажми C, E и G вместе, затем отпусти все три клавиши.',
            'Keep CHORD off in SLOOP. Press C, E and G together, then release all three.');
    case 'novice/5':
        return pick('Сыграй C + E + G и затем A + C + E. Послушай, как мажор сменяется минором.',
            'Play C + E + G, then A + C + E. Listen to the change from major to minor.');
    }
    if (l.kind === 'chords') {
        const symbols = l.data.split(/\s+/);
        if (commonC(l)) {
            return pick('Оставь C нажатой. Для C добавь E и G, для F — F и A. Меняй только две верхние ноты.',
                'Keep C down. Add E and G for C, F and A for F. Move only the two upper notes.');
        }
        if (group === 'c-prog') {
            const seq = symbols.slice(0,4).join(' → ');
            return pick('Сыграй на FM-1 два раза подряд. ', 'Play twice on the FM-1. ') + seq;
        }
        if (group === 'circle') {
            const seq = symbols.slice(0,3).join(' → ');
            return pick('Начни с ' + seq + '. Следи за сменой нижней ноты.',
                'Start with ' + seq + '. Listen to the lowest note as each chord changes.');
        }
        if (widest >= 5) {
            return pick('Раздели аккорд между руками. Левой бери две нижние ноты, правой — остальные.',
                'Split the chord between your hands. Take the two lowest notes with your left hand and the rest with your right.');
        }
        if (l.data.includes('/')) {
            const bass = first.split(' + ')[0];
            return pick('Буква после / указывает бас. Начни с ' + symbols[0] + ', внизу ' + bass + '. Нажми ноты вместе.',
                'The letter after / is the bass. Start on ' + symbols[0] + ' with ' + bass + ' lowest. Press the notes together.');
        }
        return pick('Первый аккорд ' + symbols[0] + ' — ' + first + '. Играй все подсвеченные клавиши вместе.',
            'First chord ' + symbols[0] + ' — ' + first + '. Press all the lit keys together.');
    }
    if (group === 'c-black') {
        if (l.index < 5) return pick('Найди пару чёрных над C и D. Ми-бемоль на экране обозначен D♯.',
            'Find the pair of black keys above C and D. E flat appears as D♯ on screen.');
        if (l.index < 10) return pick('Найди три чёрные между F и B. На экране это F♯, G♯ и A♯.',
            'Find the three black keys between F and B. The screen shows F♯, G♯ and A♯.');
        if (l.index >= 25 && l.index < 30) return pick('Сыграй бемоли по подсветке. Ре-бемоль на экране — C♯, ми-бемоль — D♯.',
            'Follow the lights for flat notes. The screen shows D flat as C♯ and E flat as D♯.');
        return pick('Начни с ' + first + '. В SLOOP оставь QNT выключенным, чтобы слышать все полутоны.',
            'Start on ' + first + '. Keep QNT off in SLOOP to hear every semitone.');
    }
    if (widest > 1) {
        if (rows.some(r => keys(r[0]).length === 1)) {
            return pick('Начни с ' + first + '. Когда загорятся две клавиши, нажми их одновременно.',
                'Start on ' + first + '. When two keys light up together, play them at once.');
        }
        if (widest === 3)
            return pick('Бери три ноты сразу. Левой рукой веди нижний голос, правой — верхние два.',
                'Play three notes at once. Take the low voice with your left hand and the other two with your right.');
        const pair = keys(rows[0][0]);
        if (pair[1] - pair[0] === 12) {
            const pitch = pitches[(low + pair[0]) % 12];
            return pick('Начни с октавы. Нажми обе подсвеченные ' + pitch + ' вместе, по одной каждой рукой.',
                'Start with an octave. Play both lit ' + pitch + ' keys together, one with each hand.');
        }
        return pick('Первая пара — ' + first + '. Бери ноты вместе. Для широких интервалов используй обе руки.',
            'First pair — ' + first + '. Play both notes together. Use both hands for wide intervals.');
    }
    if (group === 'scales' || group === 'c-scales') {
        return pick('Начни с ' + first + '. Играй вверх и обратно по одной ноте. В SLOOP оставь QNT выключенным.',
            'Start on ' + first + '. Play up and back one note at a time. Keep QNT off in SLOOP.');
    }
    const sequence = rows.slice(0,3).map(r => notes(r[0])).join(' → ');
    return pick('Начни с ' + sequence + '. Продолжай по подсветке FM-1 в ровном темпе.',
        'Start with ' + sequence + '. Follow the FM-1 lights at a steady pace.');
}

// Keep an entire tune in one register, including when a single high note
// would otherwise reverse the melody. For wide contrapuntal exercises preserve
// intervals by transposing the whole line and tell the player. For independent
// interval pairs keep the key and move the whole pair by octaves as needed.
function phraseShift(l, steps) {
    // F3 to D4 with a doubled bass above fits. The written C3 is below
    // the first FM-1 key and C4 to A4 would exceed G5 in the right hand.
    if (bassLadder(l)) return 5;
    // The first two four-note groups descend by a full octave while a
    // chord occupies the high register. End the descent on the lowest F.
    if (singingBass(l)) return l.id==='c-voices/20' ? 5 : 8;
    if (l.kind !== 'notes' && l.kind !== 'melody') return null;
    const pitches = steps.flatMap(s => s.show);
    const min = low - Math.min(...pitches), max = high - Math.max(...pitches);
    const down = Math.ceil(min / 12), up = Math.floor(max / 12);
    if (down <= up) return 12 * Math.max(down, Math.min(up, 0));
    if (l.id.startsWith('c-voices/') || l.id === 'virtuoso/0') {
        assert(min <= max, l.id + ' exceeds the keyboard');
        return Math.max(min, Math.min(0, max));
    }
    assert.notEqual(l.kind, 'melody', l.id + ' needs manual phrasing');
    return null;
}

// Choose the same compact voicing for every step with the same held hand.
// The moving part stays strictly on its own side even when doubling a pitch.
function movingHand(s, shift) {
    const above = (pc, first) => first + (pc - first % 12 + 12) % 12;
    const below = (pc, last) => last - (last % 12 - pc + 12) % 12;
    const fixed = s.hold.map(pc => (pc+shift)%12).map(pc => s.under ? below(pc, high) : above(pc, low));
    const pitch = (s.pcs[0]+shift)%12;
    const moving = s.under ? below(pitch, Math.min(...fixed) - 1)
                           : above(pitch, Math.max(...fixed) + 1);
    const options = [];
    for (let m=moving; m>=low && m<=high; m+=s.under ? -12 : 12)
        options.push(fixed.concat(m));
    return options;
}

function bit(key) {
    assert(Number.isInteger(key) && key >= 0 && key < 27, 'Invalid FM-1 key ' + key);
    return 1 << key;
}

// In these five lessons the common C must stay depressed across the change.
// Root-position F would put the C in the wrong octave for this task.
function commonC(l) {
    return l.id.startsWith('c-chords/') && l.index < 5;
}

function bassLadder(l) {
    return l.id.startsWith('c-bass/') && l.index >= 10 && l.index < 15;
}

function singingBass(l) {
    return l.id==='c-voices/20' || l.id==='c-voices/21';
}

// SMK's guide can double the inversion bass an octave above, although its
// evaluator accepts the compact shape. Keep the marked note lowest and
// each chord tone exactly once. Am/G still has four distinct pitches.
function grips(s) {
    const bottom = s.bass >= 0 ? s.bass : s.chord.root;
    const pcs = s.pcs.map(pc => (pc - bottom + 12) % 12).sort((a,b) => a-b);
    const possibilities = [60,48,72].map(n => n+bottom)
        .filter(n => n>=low && n+pcs.at(-1)<=high);
    assert(possibilities.length);
    return possibilities.map(bass => pcs.map(n => n + bass));
}

// Choose registers for a whole line together. Greedily starting on middle C
// caused the descending C–B–A–G–F–E–D exercise to jump an octave. For a
// walking hand, preserve the contour inside each held chord first.
function connect(steps, choices, moving=false) {
    let paths = [{cost:0, notes:[]}];
    const voice = moving ? -1 : 0;
    for (const [i,s] of steps.entries()) {
        const weight = moving && i && s.hold.join()===steps[i-1].hold.join() ? 4 : 1;
        const options = choices(s);
        assert(options.length);
        paths = options.map(shape => paths.map(({cost, notes}) => {
            const distance = notes.length ? Math.abs(shape.at(voice) - notes.at(-1).at(voice)) : 0;
            const jump = Math.max(0,distance-7);
            return {cost:cost+weight*distance*distance+20*jump*jump, notes:notes.concat([shape])};
        }).sort((a,b)=>a.cost-b.cost)[0]);
    }
    return paths.sort((a,b)=>a.cost-b.cost)[0].notes;
}

function bassGrips(t,s) {
    // Keep the low root plus the complete right-hand chord. Where a second
    // bass register fits, invert the upper hand to retain the root doubling.
    const base = t.keyboardVoicing(s);
    const root = base[0]+12;
    if (root+12>high) return [base];
    return [base, [...s.chord.intervals,12].map(n=>root+n)];
}

function arrange(t, lesson, steps, shift, bpm) {
    const unit = 60000 / (bpm * (lesson.rhythm || 1));
    const pedal = commonC(lesson);
    const smooth = lesson.kind==='chords' && (
        (lesson.id.startsWith('c-inv/') && (lesson.index>=35 || (lesson.index>=20 && lesson.index<25)))
        || ['chords/6','poly/6','c-chroma/25','c-chroma/29'].includes(lesson.id)
        || lesson.id.startsWith('c-voices/'));
    const linked = smooth ? connect(steps, grips)
        : steps[0].hold ? connect(steps, s=>movingHand(s,shift || 0), true)
        : lesson.kind==='bass' && !bassLadder(lesson) ? connect(steps, s=>bassGrips(t,s)) : null;
    let previous = 0;
    return steps.map((s, index) => {
        let keys;
        if (s.drums) {
            keys = s.drums.map(note => white[gm.indexOf(note === 43 ? 48 : note)]);
        } else if (pedal) {
            assert(['C', 'F'].includes(s.label));
            keys = s.label === 'C' ? [7,11,14] : [7,12,16];
        } else if (bassLadder(lesson)) {
            const root = 48 + s.bass + shift;
            keys = [0,s.chord.intervals[1],7,12].map(n => root+n-low);
        } else {
            const pitches = linked ? linked[index]
                : lesson.kind === 'chords' && s.bass >= 0 ? grips(s)[0] : shift === null
                ? t.keyboardVoicing(s) : s.show.map(n => n + shift);
            keys = pitches.map(n => n - low);
        }
        const mask = keys.reduce((a, k) => a | bit(k), 0);
        const stationary = pedal ? bit(7) : s.hold ? mask ^ bit(keys[keys.length - 1]) : 0;
        // Only a continuation carries over. A fresh chord must be struck.
        const hold = stationary === previous ? stationary : 0;
        previous = stationary;
        const start = s.tune ? s.at : index;
        const ms = beats => Math.round((start + beats) * unit) - Math.round(start * unit);
        const step = [mask, ms(s.span || 1), hold];
        if (s.tune) step.push(ms(s.sound));
        return step;
    });
}

function purpose(l, text, en) {
    const pick = (ru, english) => en ? english : ru;
    const is = (group, from, to) => l.id.startsWith(group + '/') && l.index >= from && l.index <= to;
    if (is('c-notes',0,4)) return pick(
        'До, ре и ми идут подряд. На FM-1 это пятая, шестая и седьмая белые клавиши слева.',
        'C, D and E are adjacent. Count white keys 5, 6 and 7 from the left on the FM-1.');
    if (is('c-black',0,4)) return pick(
        'У первой пары чёрных клавиш имена C♯ и D♯. D♯ и ми-бемоль звучат одинаково.',
        'The first pair of black keys is C♯ and D♯. D♯ and E flat sound the same.');
    if (is('c-black',10,14) || l.id === 'scales/2') return pick(
        'Пять звуков пентатоники дают короткие фразы для импровизации. Запомни их расположение на FM-1.',
        'Learn the five notes of the pentatonic scale on the FM-1 to improvise short phrases.');
    if (is('c-black',25,29)) return pick(
        'Пять чёрных клавиш в октаве можно назвать и диезами, и бемолями. На экране телефона показаны диезы.',
        'The same five black keys in an octave can be named with sharps or flats. The phone displays sharps.');
    if (is('c-beats',20,24)) return pick(
        'Прислушайся к открытому хэту OPEN на шестой белой клавише. Сохраняй его ритм, добавляя другие удары.',
        'Listen for the open hi-hat on white key 6, labelled OPEN. Keep its pulse as the other hits come in.');
    if (is('c-inv',5,9) || is('c-voices',30,34)) return pick(
        'Смена нижней ноты меняет звучание аккорда. Следи за самой левой клавишей каждой группы.',
        'Changing the lowest note changes the sound of the chord. Watch the leftmost key in each group.');
    if (is('c-voices',15,19) || l.id === 'poly/3') return pick(
        'Удержанный бас называют органным пунктом. На FM-1 держи его пальцем, пока движется верхний голос.',
        'A sustained bass is called a pedal point. Hold the key with your finger as the upper voice moves.');
    if (is('c-keys',0,39)) return text(l.why,en).split('. ')[0] + pick(
        '. Найди каждый аккорд на клавишах FM-1.', '. Find each chord on the FM-1 keyboard.');
    if (is('c-bass',10,14)) return pick(
        'Слушай, как бас меняет высоту при каждой смене аккорда. Нужный регистр показывает подсветка.',
        'Listen for the pitch of the bass as the chords change. The lights show which octave to use.');
    switch (l.id) {
    case 'novice/0': return pick(
        'Семь ступеней до мажора играются на белых клавишах. Восьмая нота снова до, октавой выше.',
        'C major uses seven white keys. The eighth note is C again, one octave higher.');
    case 'drill/1': return pick('Диез повышает ноту на полутон, бемоль понижает её на полутон.',
        'A sharp raises a note by one semitone. A flat lowers it by one semitone.');
    case 'drill/4': return pick('Возьми знакомые шесть аккордов в другой тональности, чтобы привыкнуть к чёрным клавишам.',
        'Play the same six chords in a different key to get used to the black keys.');
    case 'drill/7': return pick('Тренируй согласованность рук. Левой бери бас, правой аккорд.',
        'Coordinate both hands by playing the bass on the left and the chord on the right.');
    case 'melody/13': return pick('Разучи две части в темпе 50%. Когда получится сыграть ровно, выбери 75%, затем 100%.',
        'Learn both parts at 50% speed. Once you can play them steadily, try 75% and then 100%.');
    case 'scales/6': return pick('В соль мажоре один диез. Найди F♯ между F и G.',
        'G major has one sharp. Find F♯ between F and G.');
    case 'scales/7': return pick('В фа мажоре один бемоль. Си-бемоль на телефоне обозначен A♯.',
        'F major has one flat. The phone displays B flat as A♯.');
    case 'c-voices/39': return pick(
        'В этом упражнении три голоса звучат вместе. Слушай, как меняется каждый при переходе между аккордами.',
        'Three parts sound together here. Listen to how each part moves when the chords change.');
    case 'virtuoso/5': return pick(
        'В каждом повторе три удара хэта и два удара бочки. Первый удар у них общий.',
        'Each repeat has three hi-hats and two kicks. They share the first hit.');
    case 'circle/0': return pick('От C к G, затем к D. Основной тон каждого следующего аккорда отстоит на квинту вверх.',
        'Move from C to G and then D. Each new chord root is a fifth higher.');
    case 'circle/2': return pick('Ля минор и до мажор используют те же белые клавиши. Слушай, как меняется тоника.',
        'A minor and C major use the same white keys. Listen for the change of tonic.');
    case 'circle/3': return pick('Сыграй аккорды соль мажора. В этой тональности вместо F звучит F♯.',
        'Play the chords of G major. This key uses F♯ in place of F.');
    case 'circle/4': return pick('В фа мажоре вместо B звучит си-бемоль. На экране он обозначен A♯.',
        'In F major, B becomes B flat. The screen shows it as A♯.');
    case 'circle/5': return pick('В ре мажоре два диеза. Найди F♯ и C♯ в группах подсвеченных клавиш.',
        'D major has two sharps. Look for F♯ and C♯ in the lit groups.');
    case 'circle/8': return pick('Повтори связь ii–V–I в до мажоре, си-бемоль мажоре и ля-бемоль мажоре.',
        'Play the ii–V–I progression in C major, B flat major and A flat major.');
    default: return text(l.why,en);
    }
}

function exportLesson(t, l, text) {
    const stage = l.song ? {id:'compositions'} : t.GROUPS[l.group];
    const steps = t.buildSteps(l);
    assert(steps.length, l.id + ' has no events');
    const shift = phraseShift(l, steps);
    const bpm = l.tempo || 100;
    const row = {id:l.id, stageId:stage.id, kind:l.kind, bpm};
    row.steps = arrange(t, l, steps, shift, bpm);
    if (l.kind === 'chords') {
        // Only slash chords constrain the lowest note. Keep the exported
        // voicing as a guide without rejecting other valid inversions.
        assert(steps.length <= 31, l.id + ' exceeds bassSteps bit mask');
        row.bassSteps = steps.reduce((mask,s,i) => s.bass>=0 ? mask|(1<<i) : mask, 0);
    }
    for (const en of [false, true]) {
        const suffix = en ? 'En' : '';
        row['stage' + suffix] = l.song ? (en ? 'Compositions' : 'Композиции') : text(stage.title, en, true);
        let title = text(l.title, en, true);
        if (stage.id === 'c-black' && l.index>=5 && l.index<10)
            title = title.split(' · ')[0] + (en ? ' · group of three' : ' · группа из трёх');
        if (stage.id === 'c-beats' && l.index>=20 && l.index<25 && !row.steps.some(r => r[0] & bit(white[3])))
            title = title.split(' · ')[0] + (en ? ' · open hat and snare' : ' · открытый хэт и снейр');
        if (l.id === 'virtuoso/4') title = en ? 'ii–V–I in six keys' : 'ii–V–I в шести тональностях';
        if (l.id === 'virtuoso/5') title = en ? 'Three hi-hats and two kicks' : 'Три хэта и две бочки';
        if (l.id === 'c-voices/39') title = en ? 'Voices 40 · three parts' : 'Голоса 40 · трёхголосие';
        row['title' + suffix] = title;
        let hint = instructions(l, row.steps, en);
        if (shift % 12) hint += en ? ' Transposed up by ' + (shift === 1 ? 'one semitone.' : shift + ' semitones.')
            : ' Для FM-1 вся фраза поднята на ' + (shift === 1 ? 'полутон.' : shift + ' полутонов.');
        row['hint' + suffix] = hint;
        row['why' + suffix] = purpose(l, text, en);
    }
    if (shift) row.transpose = shift;
    if (l.rhythm) row.rhythm = l.rhythm;
    if (l.pts) row.points = l.pts;
    return row;
}

// Round-trip the actual exported bits through the original trainer's evaluator,
// including inversion, bass multiplicity, simultaneous drums and each hand.
function verify(t, originals, rows) {
    for (const [file, name, array] of [['app/harmony.c', 'WKEY', white], ['app/midi.c', 'GM_OUT', gm]]) {
        const c = fs.readFileSync(path.join(repo, file), 'utf8');
        const m = c.match(new RegExp('\\b' + name + '\\[16\\]\\s*=\\s*\\{([^}]+)\\}'));
        assert(m && m[1].split(',').map(Number).join() === array.join(), 'Check FM-1 mapping ' + name);
    }
    const counts = {}, used = new Set();
    let total = 0, sustained = 0, rests = 0;
    for (const [i, row] of rows.entries()) {
        const l = originals[i];
        assert.equal(row.id, l.id);
        counts[row.kind] = (counts[row.kind] || 0) + 1;
        for (const name of ['stage', 'title', 'hint', 'why']) {
            assert(row[name] && row[name + 'En'] && !/[А-ЯЁа-яё]/.test(row[name + 'En']), l.id + ' ' + name);
            for (const field of [name, name+'En']) {
                assert(!/ableton|\b(?:max|live|jsui|SMK|pads?)\b|аблетон|эйблтон|драм.рэк|пэд|сектор|кликни|перетащи|click the|drag the/i.test(row[field]), l.id + ' ' + field);
            }
        }
        const original = t.buildSteps(l);
        assert.equal(original.length, row.steps.length);
        if (bassLadder(l) || singingBass(l) || ['chords/6','c-inv/20','c-voices/34'].includes(l.id)) {
            const line = row.steps.map(s=>keys(s[0])[0]);
            if (singingBass(l)) assert.equal(line[0]-line[7],12,l.id+' octave descent');
            for(let j=1; j<(bassLadder(l) ? line.length : singingBass(l) ? 8 : 7); j++) {
                const gap = line[j]-line[j-1];
                assert(Math.abs(gap)<=2 && (bassLadder(l) ? gap!==0 : gap<0), l.id+' bass contour');
            }
        }
        if (l.kind === 'chords') {
            const expected = l.data.split(/\s+/).reduce((m,s,i) => s.includes('/') ? m|(1<<i) : m, 0);
            assert.equal(row.bassSteps,expected,l.id+' slash chord metadata');
        }
        let elapsed = 0, units = 0, prevMask = 0, prevFixed = 0;
        for (const [j, [mask, duration, hold, gate]] of row.steps.entries()) {
            const at = row.id + ' #' + j, s = original[j];
            assert(Number.isInteger(mask) && mask > 0 && mask < (1 << 27), at);
            assert((hold & mask) === hold && (hold & prevMask) === hold && hold !== mask, at);
            assert(Number.isInteger(duration) && duration > 0, at);
            if (s.tune) {
                assert(Number.isInteger(gate) && gate > 0 && gate <= duration, at);
                if (gate < duration) rests++;
            }
            const notes = [];
            for (let k = 0; k < 27; k++) if (mask & bit(k)) {
                used.add(k);
                const pitch = s.drums ? gm[white.indexOf(k)] : low + k - (row.transpose || 0);
                notes.push(s.drums && pitch === 48 ? 43 : pitch);
            }
            t.held = notes.sort((a, b) => a - b);
            assert.equal(t.matchStep(s), 1, at + ' rejected by SMK');
            if (row.kind === 'notes' || s.tune) {
                assert.equal(t.held.length, s.show.length, at);
                assert.equal(t.held.at(-1) - t.held[0], Math.max(...s.show) - Math.min(...s.show), at);
            }
            let fixed = commonC(l) ? bit(7) : 0;
            if (l.kind === 'chords' && s.bass >= 0) {
                assert.equal(notes.length, s.pcs.length, at+' doubled inversion');
                assert(notes.at(-1)-notes[0] < 12, at+' wide inversion');
            }
            if (s.hold) {
                const hand = s.under ? notes.slice(1) : notes.slice(0, -1);
                for (const pitch of hand) fixed |= bit(pitch - low + (row.transpose || 0));
                if (j && s.hold.join() === original[j-1].hold.join()) assert.equal(fixed, prevFixed, at);
            }
            assert.equal(hold, prevFixed === fixed ? fixed : 0, at);
            prevFixed = fixed;
            prevMask = mask;
            elapsed += duration;
            units += s.span || 1;
            total++;
            if (hold) sustained++;
        }
        assert.equal(elapsed, Math.round(units * 60000 / (row.bpm * (row.rhythm || 1))), row.id);
    }
    assert.equal(used.size, 27);
    assert.equal(new Set(rows.map(l => l.id)).size, rows.length);
    assert.deepEqual(counts, {notes:223, chords:310, bass:43, hold:43, walk:19, drums:70, melody:18});
    assert.equal(rows.filter(x => x.stageId === 'compositions').length, 1);
    return {trainer:t.VERSION, seed, lessons:rows.length, stages:new Set(rows.map(l => l.stageId)).size,
        counts, steps:total, keys:used.size, sustained, rests};
}

// Deterministic test vectors only. Keep the generated attempts out of the
// APK. LessonVariantsTest compares the real Android generator to these.
function variants(t) {
    const drills = t.LESSONS.filter(l => l.gen);
    assert.deepEqual(Array.from(drills, l => l.id), Array.from({length:14}, (_,n) => 'drill/'+n));
    assert.deepEqual(Array.from(drills.slice(11), l => l.kind), ['tour','tour','tour']);
    const keyboard = drills.slice(0,11);
    let start = seed;
    for (let run = 0; run < 512; run++) {
        t.drillSeed = start;
        for (const l of keyboard) {
            const before = t.drillSeed;
            t.renew(l);
            const steps = t.buildSteps(l);
            const rows = arrange(t, l, steps, phraseShift(l, steps), l.tempo || 100);
            for (const [i, [mask]] of rows.entries()) {
                const s = steps[i];
                t.held = keys(mask).map(k => s.drums ? gm[white.indexOf(k)] : low+k);
                assert.equal(t.matchStep(s), 1, l.id+' seed '+before);
            }
            console.log([l.id,before,rows.map(r => r.join(',')).join('|')].join('\t'));
        }
        start = (start*48271)%2147483647;
    }
}

function main(args) {
    const [root, option] = args;
    if (!root || root.startsWith('-') || args.length > 2 || (option && !['--check','--variants'].includes(option))) {
        throw new Error('Usage: node android/tools/export_smk.cjs <SMK checkout> [--check|--variants]');
    }
    const t = generator(path.resolve(root));
    if (option === '--variants') return variants(t);
    const source = t.LESSONS.filter(l => l.kind !== 'tour' && l.clipPart === undefined);
    source.push(t.COMPOSITIONS.find(l => l.id === 'compositions/0' && !l.clipNames && !l.catalog && !l.imported));
    const text = translator(t);
    const data = JSON.stringify(source.map(l => exportLesson(t, l, text))) + '\n';
    const report = verify(t, source, JSON.parse(data));
    if (option === '--check') {
        assert(fs.readFileSync(output, 'utf8') === data, 'Rebuild the course with export_smk.cjs');
    } else {
        fs.mkdirSync(path.dirname(output), {recursive:true});
        fs.writeFileSync(output, data);
    }
    console.log(JSON.stringify(report));
    console.log(option === '--check' ? 'verified' : 'wrote', output, Buffer.byteLength(data), 'bytes');
}
main(process.argv.slice(2));
