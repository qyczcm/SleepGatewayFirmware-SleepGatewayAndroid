#include "gateway.h"
uint16_t modbus(const uint8_t *p, size_t n) {
    uint16_t crc=0xffff;
    while(n--) {
        crc ^= *p++;
        for(int i=0;i<8;i++) crc=(crc>>1)^((crc&1)?0xa001:0);
    }
    return crc;
}
static int le16(const uint8_t *p) {return p[0]+256*p[1];}
bool decode_base(const uint8_t *p, size_t n, sample_t *out) {
    if(n!=25 || p[0]!=0xc5 || p[1]!=0x5c || p[2]!=20 || p[7]!=1 ||
       le16(p+23)!=modbus(p,23)) return false;
    *out=(sample_t){.status=p[8], .pressure=p[9], .hr10=le16(p+10), .rr=p[12],
        .pct=p[13], .mv=le16(p+14), .version={p[16],p[17],p[18]}, .seq=p[22]};
    return true;
}

// Hospital server reads all uint16 fields little-endian, including vital signs.
static void put_le(uint8_t *p, unsigned v) {p[0]=v; p[1]=v>>8;}
bool hospital_encode(uint8_t out[HOSPITAL_SIZE], uint16_t gateway, uint16_t sensor, const sample_t *sample) {
    if(!out || !sample || !gateway || !sensor || (unsigned)sample->pressure>255 ||
       (unsigned)sample->rr>255 || (unsigned)sample->hr10>65535) return false;
    for(int i=0;i<HOSPITAL_SIZE;i++)out[i]=0;
    out[0]=0xc5; out[1]=0x5c; out[2]=0x4b;
    put_le(out+3,gateway);
    put_le(out+5,sensor);
    put_le(out+7,sample->pressure);
    put_le(out+71,sample->rr*10u);
    put_le(out+73,sample->hr10);
    out[75]=base_posture(sample);
    // 76..77: no separate respiratory pressure in the current BASE decoder.
    put_le(out+78,modbus(out,78));
    return true;
}
