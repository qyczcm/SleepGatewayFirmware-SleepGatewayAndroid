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
