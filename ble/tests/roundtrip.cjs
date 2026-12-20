// SPDX-License-Identifier: GPL-3.0-only
'use strict';
const {spawn}=require('node:child_process');
const fs=require('node:fs');
const assert=require('node:assert/strict');
const {once}=require('node:events');
const rl=require('node:readline');
const {Link,crc32,hex,SERVICE,IO}=require('../../web/projects.js');
const args=process.platform==='win32'?['wsl.exe','-d','Ubuntu-22.04','--','./build/ble/sim_peer']:['./build/ble/sim_peer'];
const peer=spawn(args[0],args.slice(1),{stdio:['pipe','pipe','inherit']});
const exit=once(peer,'exit');
const lines=rl.createInterface({input:peer.stdout})[Symbol.asyncIterator]();
async function tx(line) {
  peer.stdin.write(line+'\n');
  const {value,done}=await lines.next();
  if(done) throw new Error('simulator ended unexpectedly');
  return value;
}
let ack,packets=0;
const io={
  async writeValueWithResponse(p) {
    assert(p.length<=20);
    const b=Buffer.from(await tx(Buffer.from(p).toString('hex')),'hex');
    ack=new DataView(b.buffer,b.byteOffset,b.byteLength); packets++;
  },
  async readValue(){return ack;}
};
const link=new Link(io,async()=>{});
const auth=()=>link.auth('123456');
const err=async(fn,code)=>assert.rejects(fn,e=>e.code===code);
function uuid(id){return Buffer.from(id.replaceAll('-',''),'hex').reverse().toString('hex');}
async function run() {
  assert.equal(await tx('!u'),uuid(SERVICE)+uuid(IO));
  assert.equal(crc32(Buffer.from('123456789')),0xcbf43926);
  await err(()=>link.get(),1);
  for(let i=0;i<3;i++) await err(()=>link.auth('123457'),1);
  await err(auth,1);
  await tx('!d'); await auth(); await err(()=>link.get(),4);
  const ops=await tx('!p');
  await tx('!e'); await err(()=>link.get(),8);
  const orig=await link.get();
  const files=process.argv.slice(2).map(f=>new Uint8Array(fs.readFileSync(f)));
  if(!files.length) {
    const copy=orig.slice();
    new DataView(copy.buffer).setFloat32(5,121,true);
    files.push(copy);
  }
  await err(()=>link.call(4,255,255,0,0,0,0),5);
  await link.call(4,16,0,0,0,0,0);
  await err(()=>link.call(5,1,0,0),5);
  await err(()=>link.call(6),3);
  await link.call(5,0,0,...new Array(16).fill(0));
  await err(()=>link.call(6),6);
  await err(()=>link.stage(orig.slice(0,32)),7);
  await link.call(4,20,0,0,0,0,0);
  await link.call(5,0,0,1,2,3);
  assert.equal(await tx('!d'),ops);
  await err(()=>link.call(5,3,0,4),1);
  await auth();
  assert.deepEqual(await link.get(),orig);
  await link.stage(files[0]);
  await err(()=>link.call(5,0,0,1),3);
  await link.call(8);
  assert.equal(await tx('!s'),ops);
  await link.stage(files[0]);
  assert.equal(await tx('!d'),ops);
  await auth(); assert.equal(await tx('!s'),ops);
  assert.deepEqual(await link.get(),orig);
  await link.stage(files[0]); await tx('!e');
  assert.equal(await tx('!s'),ops);
  await assert.rejects(()=>link.confirm(),/Ошибка записи/);
  assert.deepEqual(await link.get(),orig);
  await link.stage(files[0]); await tx('!f');
  await assert.rejects(()=>link.confirm(),/Ошибка записи/);
  assert.deepEqual(await link.get(),orig);
  console.log('PASS: ATT UUIDs, PIN lockout, empty store, bounds/order, CRC, truncation, cancel, link loss, flash read error and aborted write');
  for (const data of files) {
    const hash=await link.stage(data);
    assert.equal(hash,hex(crc32(data)));
    assert.equal((await link.call(7))[0],4);
    await tx('!s'); await link.confirm(); await tx('!d'); await auth();
    assert.equal(Number(await tx('!r')),data.length);
    assert.deepEqual(await link.get(),data);
    console.log('PASS: upload > physical approval > reconnect > SLOOP load > download, identical',data.length,'bytes');
  }
  console.log('PASS:',packets,'ATT write/read pairs');
}
(async()=>{
  try {await run();} finally {peer.stdin.end();}
  assert.equal((await exit)[0],0);
})().catch(e=>{console.error(e);process.exitCode=1;});
