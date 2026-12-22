// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Each notify packet is an independently decodable mono IMA ADPCM block. */
final class BleIma {
    static final int RATE=14706, SAMPLES=209, BYTES=116;
    static final int MAX_BLOCKS=6*3600*RATE/SAMPLES;
    private static final int[] ADJUST={-1,-1,-1,-1,2,4,6,8};
    private static final int[] STEP={
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,
        97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,
        658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,
        3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,
        12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767};
    private BleIma(){}
    static int crc(byte[] p){
        int crc=0xffff;
        for(int i=0;i<114;i++){
            crc^=(p[i]&255)<<8;
            for(int j=0;j<8;j++)crc=(crc<<1)^((crc&0x8000)!=0?0x1021:0);
        }
        return crc&0xffff;
    }
    // One IMA code, shared with the USB stem decoder. The signed sample
    // occupies the low half and the new step index occupies the high half.
    static int next(int predictor,int index,int code){
        int step=STEP[index],delta=step>>3;
        if((code&1)!=0)delta+=step>>2;
        if((code&2)!=0)delta+=step>>1;
        if((code&4)!=0)delta+=step;
        predictor+=((code&8)==0?delta:-delta);
        predictor=Math.max(-32768,Math.min(32767,predictor));
        index=Math.max(0,Math.min(88,index+ADJUST[code&7]));
        return (predictor&0xffff)|(index<<16);
    }
    // firstFrame32 does not wrap during a six-hour take. Cross-checking
    // both fields disambiguates seq16 wraps and rejects corrupt timelines.
    static int decode(byte[] p,short[] out){
        if(p==null || p.length!=BYTES || (p[9]&0xfe)!=0 || (p[8]&255)>88 ||
                Protocol.u16(p,114)!=crc(p))return -1;
        int frame=Protocol.u32(p,2),block=frame/SAMPLES;
        if(frame<0 || frame%SAMPLES!=0 || (block&65535)!=Protocol.u16(p,0))return -1;
        int predictor=out[0]=(short)Protocol.u16(p,6), index=p[8]&255;
        for(int j=0;j<SAMPLES-1;j++){
            int code=(p[10+j/2]>>((j&1)*4))&15;
            int state=next(predictor,index,code);
            predictor=out[j+1]=(short)state;
            index=state>>>16;
        }
        return block;
    }
}
