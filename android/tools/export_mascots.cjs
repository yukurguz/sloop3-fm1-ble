#!/usr/bin/env node
// Local debug assets only. Run with Node 22+ and a trusted SMK Trainer checkout:
//   node android/tools/export_mascots.cjs <SMK checkout> [--all]
// Uses only the owner's original pose, palette and figure functions. The
// generated sprite sheets inherit SMK's terms and stay under ignored build/.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {crc32, deflateSync} = require('node:zlib');
const assert = require('node:assert/strict');
const checkout = process.argv.slice(2).find(a=>!a.startsWith('--')) ||
                 process.env.SMK_TRAINER_ROOT;
assert(checkout, 'Provide the SMK checkout path or set SMK_TRAINER_ROOT.');
// --all uses a separate build tree, keeping existing seven-pair exports intact.
const full = process.argv.includes('--all');
const out = path.resolve(__dirname, full ? '../../build/studio/stage/course/mascots'
                                       : '../../build/live/lessons/course/mascots');
const source = fs.readFileSync(path.join(checkout, 'trainer/smk_trainer.js'), 'utf8');
const legacy = ['psy', 'lofi', 'synthwave', 'trance', 'house', 'dubstep', 'futurebass'];
const tile = 64, feet = 56, columns = 8, phases = 64, stride = full ? 100 : 98;
const atlasW = columns * tile, atlasH = tile * Math.ceil(stride * 2 / columns);
let width=atlasW, height=atlasH;
let rgba;
function block(start, end) {
    const from = source.indexOf(start), to = source.indexOf(end, from);
    assert(from >= 0 && to > from, 'Unsupported SMK source layout: ' + start);
    return source.slice(from, to);
}
let index = 0, color = 0, cols = columns;
const art = vm.createContext({
    SX:0, SY:0, SW:tile, SH:tile, clock:0, beats:0, mood:1, lastOn:-1000,
    mgraphics: {
        set_source_rgba(r,g,b) {
            color = (Math.round(r*255) << 24 | Math.round(g*255) << 16 |
                     Math.round(b*255) << 8 | 255) >>> 0;
        },
        rectangle(x,y,w,h) {
            assert(x >= 0 && y >= 0 && x+w <= art.SW && y+h <= art.SH);
            const u = index % cols * art.SW + x, v = (index / cols | 0) * art.SH + y;
            for (let j=0; j<h; j++)
                for (let i=0; i<w; i++)
                    rgba.writeUInt32BE(color, ((v+j)*width + u+i)*4);
        },
        fill() {}
    }
});
vm.runInContext([
    block('var COLORS = []', 'var wraps = {}'),
    block('var DANCE_FLOOR =', 'var NOTE_SHAPE ='),
    block('function drawEye(', 'var G = SH - 18;'),
    block('var STYLES = [', '// Which shape a track of the style takes'),
    block('var G = SH - 18;', 'var DANCER_ZOOM ='),
    block('var DANCER_ZOOM =', 'function drawTroupe(')
].join('\n'), art, {timeout:1000});
const styles = full ? Array.from(art.STYLES, st => st.id) : legacy;
if (full) {
    assert.equal(new Set(styles).size, 67);
    for(const style of styles) {
        assert(/^[a-z0-9]+$/.test(style));
        assert(art.TROUPES[style] && typeof art.SCENES[style]==='function',style);
    }
}
const manifest=[];

// A small RGBA encoder keeps the export independent of Android or Max.
function chunk(tag, data) {
    const buf = Buffer.alloc(12 + data.length);
    buf.writeUInt32BE(data.length, 0);
    buf.write(tag, 4);
    data.copy(buf, 8);
    buf.writeUInt32BE(crc32(buf.subarray(4, 8+data.length)), 8+data.length);
    return buf;
}
function png() {
    const header = Buffer.alloc(13);
    header.writeUInt32BE(width,0); header.writeUInt32BE(height,4);
    header[8] = 8; header[9] = 6;
    const row = width*4, raw = Buffer.alloc((row+1)*height);
    for (let y=0; y<height; y++) rgba.copy(raw, y*(row+1)+1, y*row, (y+1)*row);
    return Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'),chunk('IHDR',header),
        chunk('IDAT',deflateSync(raw,{level:9})),chunk('IEND',Buffer.alloc(0))]);
}
fs.mkdirSync(out, {recursive:true});
// Preserve a previous private export only on an actual change. Never add
// the copies to the asset directory or copy source MIDI/catalogue contents.
const copyRoot=path.resolve(out,'../../mascot-backups',String(Date.now()));
function writeAsset(name,bytes){
    const file=path.join(out,name);
    if(fs.existsSync(file)){
        if(fs.readFileSync(file).equals(Buffer.from(bytes)))return;
        fs.mkdirSync(copyRoot,{recursive:true});
        fs.copyFileSync(file,path.join(copyRoot,name),fs.constants.COPYFILE_EXCL);
    }
    fs.writeFileSync(file,bytes);
}
const bgW=124, bgH=159;
function scene(style, number) {
    width=bgW*4; height=bgH*4; cols=4; rgba=Buffer.alloc(width*height*4);
    art.SW=bgW; art.SH=bgH; art.G=bgH-18;
    const unique=new Set();
    for(index=0;index<16;index++) {
        const level=index>>2;
        art.clock=(index%4)*3; art.beats=index%4; art.mood=level;
        art.SCENES[style](level); art.flush();
        let hash=0,pixels=0;
        for(let y=0;y<bgH;y++){
            const row=((level*bgH+y)*width+(index%4)*bgW)*4;
            hash=crc32(rgba.subarray(row,row+bgW*4),hash);
            for(let x=0;x<bgW;x++) if(rgba[row+x*4+3]) pixels++;
        }
        assert(pixels>bgW*bgH*.8,'empty scene '+style+' level '+level);
        unique.add(hash);
    }
    const bytes=png();
    writeAsset('scene'+number+'.png',bytes);
    return unique.size;
}
for (const [number,style] of styles.entries()) {
    cols=columns; width=atlasW; height=atlasH; rgba=Buffer.alloc(width*height*4);
    art.SW=tile; art.SH=tile; art.G=feet;
    const troupe = art.TROUPES[style];
    const beats = troupe.dance[0] * troupe.poses.length;
    assert([4,8,16,24].includes(beats),style+":"+beats);
    const unique = new Set();
    for (let actor=0; actor<2; actor++) {
        const look = troupe.cast[actor];
        for (let i=0; i<stride; i++) {
            index = actor * stride + i;
            art.clock = i;
            const half = i>=phases+2;
            art.dance.phase = (half?2*(i-phases-2):Math.max(0,i-1)) * beats / phases;
            art.mood = i>=98 ? -1 : half ? 0 : 2;
            art.lastOn = half ? i-6 : -1000;
            const frame = art.troupePose(troupe, !!actor, 0);
            const pose = i===0 ? art.POSES.stand :
                         i===phases+1 ? art.POSES[actor ? 'vee' : 'up2'] : frame.pose;
            const center = tile/2 + (i===0 || i===phases+1 ? 0 : frame.travel);
            const fig = art.figure(look, pose, center);
            for (const layer of ['Back','Legs','Body','Arms','Head','Face','Hands']) {
                art['figure' + layer](look, fig, -1);
                art.flush();
            }
            // Every pose must be nonempty and leave a transparent edge.
            const u=index%columns*tile, v=(index/columns|0)*tile;
            let count=0, hash=0;
            for (let y=0; y<tile; y++) {
                const at = ((v+y)*width + u)*4;
                hash = crc32(rgba.subarray(at, at+tile*4), hash);
                for (let x=0; x<tile; x++) if (rgba[at+4*x+3]) {
                    assert(x && y && x<tile-1 && y<tile-1, 'clipped '+style+' pose '+i);
                    count++;
                }
            }
            assert(count>60);
            unique.add(hash);
        }
    }
    assert(unique.size>=10, 'not enough unique poses for '+style);
    const bytes = png();
    writeAsset((full ? 'pair'+number:style)+'.png',bytes);
    const backdrops=full ? scene(style,number) : 0;
    manifest.push(style+'\t'+beats);
    console.log(number,style, beats+' beats', stride*2+' frames', unique.size+' unique',
                bytes.length+' B',backdrops+' unique scenes');
}
if(full) writeAsset('stages.txt',manifest.join('\n')+'\n');
console.log('PASS', styles.length+' SMK pairs from smk_trainer.js, in', out);
