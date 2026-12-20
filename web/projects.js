// SPDX-License-Identifier: GPL-3.0-only
// Browser and native simulator share these exact bytes on the wire.
'use strict';
const SERVICE='fa13e001-2a54-49d6-91c7-8c11aa35f458';
const IO='fa13e002-2a54-49d6-91c7-8c11aa35f458';
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms));
function crc32(data) {
  let x=-1;
  for(const b of data) {
    x^=b;
    for(let i=0;i<8;i++) x=(x>>>1)^((x&1)?0xedb88320:0);
  }
  return (~x)>>>0;
}
const hex=n=>n.toString(16).padStart(8,'0').toUpperCase();
const u16=n=>[n&255,n>>>8&255];
const u32=n=>[...u16(n),...u16(n>>>16)];
const read16=(b,i=0)=>b[i]|(b[i+1]<<8);
const read32=(b,i=0)=>(read16(b,i)|(read16(b,i+2)<<16))>>>0;
const messages=['','Проверь код на экране FM-1. После трёх ошибок подключись заново.',
  'Неизвестная команда.','Начни передачу заново.','В памяти нет сохранённого проекта.',
  'Ошибка размера или порядка фрагментов.','Контрольная сумма не совпала.',
  'FM-1 отклонил формат проекта.','Не удалось прочитать память FM-1.'];
function checkFile(bytes) {
  if(bytes.length<16 || bytes.length>52992 || read32(bytes)!==0x4a504247 || !bytes[4] || bytes[4]>17)
    throw new Error('Нужен проект SLOOP 3.4.4 в формате .s3p до 52 992 байт.');
}
class Link {
  constructor(io,sleep=pause) { this.io=io; this.seq=0; this.sleep=sleep; }
  async call(op,...body) {
    const id=this.seq=(this.seq+1)&255;
    await this.io.writeValueWithResponse(Uint8Array.of(id,op,...body));
    // A zero-length characteristic means that the foreground task is still busy.
    for(let retry=0; retry<120; retry++) {
      const v=await this.io.readValue();
      const b=new Uint8Array(v.buffer,v.byteOffset,v.byteLength);
      if(!b.length) { await this.sleep(25); continue; }
      if(b.length<3 || b.length>20 || b[0]!==id || b[1]!==op) throw new Error('Ответ от другого запроса. Подключись заново.');
      if(b[2]) throw Object.assign(new Error(messages[b[2]] || 'Ошибка передачи.'),{code:b[2]});
      return b.slice(3);
    }
    throw new Error('Нет ответа от FM-1. Переподключись и проверь сохранённый проект.');
  }
  async auth(pin) {
    if(!/^[1-9][0-9]{5}$/.test(pin)) throw new Error('Введи шесть цифр с FM-1.');
    if((await this.call(1,...u32(+pin)))[0]!==1) throw new Error('Версия протокола не поддерживается.');
  }
  async get(progress=()=>{}) {
    const header=await this.call(2);
    const n=read16(header);
    if(header.length!==6 || n<16 || n>52992) throw new Error('Некорректный размер проекта.');
    const out=new Uint8Array(n);
    for(let i=0;i<n;) {
      const data=await this.call(3,...u16(i));
      if(data.length!==Math.min(17,n-i)) throw new Error('Неполный фрагмент.');
      out.set(data,i); i+=data.length; progress(i/n);
    }
    if(crc32(out)!==read32(header,2)) throw new Error(messages[6]);
    checkFile(out);
    return out;
  }
  async stage(data,progress=()=>{}) {
    checkFile(data);
    const crc=crc32(data);
    await this.call(4,...u16(data.length),...u32(crc));
    for(let i=0;i<data.length;i+=16) {
      const part=data.subarray(i,i+16);
      const ack=await this.call(5,...u16(i),...part);
      if(ack.length!==2 || read16(ack)!==i+part.length) throw new Error('FM-1 не подтвердил приём.');
      progress((i+part.length)/data.length);
    }
    await this.call(6);
    return hex(crc);
  }
  async confirm() {
    for(let i=0;i<100;i++) {
      const [phase]=await this.call(7);
      if(phase===6) return;
      if(phase===7) throw new Error('Ошибка записи. Проверь предыдущую версию на FM-1.');
      if(phase!==4 && phase!==5) throw new Error('Загрузка отменена или время подтверждения истекло.');
      await this.sleep(420);
    }
    throw new Error('Нет подтверждения. Проверь проект на FM-1.');
  }
}
if(typeof module!=='undefined') module.exports={Link,crc32,hex,SERVICE,IO};
