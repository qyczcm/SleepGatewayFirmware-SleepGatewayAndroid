#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <sys/time.h>
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "nvs.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "host/ble_hs.h"
#include "host/util/util.h"
#include "gateway.h"

#define NO_CONN BLE_HS_CONN_HANDLE_NONE
#define NOW (esp_timer_get_time()/1000)
#define TAG "sleep-ble"
typedef struct {
    char key[16]; // address type, colon, 12 hex digits
    uint16_t conn, start, end, write, notify, cccd, stop;
    int64_t due, last, deadline, retry;
    unsigned failures, phase, good, bad;
    uint8_t buf[160];
    int used, seq;
    bool subscribed, streaming;
} peer_t;
static peer_t beds[BED_COUNT];
static peer_t *pending;
static uint8_t own;
static int64_t listing;
static struct ble_npl_callout tick;
static QueueHandle_t commands;
static nvs_handle_t nvs;
static const ble_uuid16_t service=BLE_UUID16_INIT(0xffe0);
static int gap(struct ble_gap_event *,void *);

void central_command(const char *s) {
    char cmd[64];
    snprintf(cmd,sizeof cmd,"%s",s);
    xQueueSend(commands,cmd,0);
}
static void status(peer_t *b) {
    char suffix[24];
    snprintf(suffix,sizeof suffix,"bed%02d/status",(int)(b-beds)+1);
    const char *state=!b->key[0]?"unbound":b->streaming?"streaming":b->subscribed?"stale":
        (pending==b || b->conn!=NO_CONN)?"connecting":"disconnected";
    send_event(suffix,true,"{\"state\":\"%s\",\"key\":\"%s\",\"crc_bad\":%u}",state,b->key,b->bad);
}
static void reset_peer(peer_t *b) {
    unsigned tries=b->failures;
    memset(&b->conn,0,sizeof(*b)-offsetof(peer_t,conn));
    b->conn=NO_CONN; b->seq=-1;
    b->retry=NOW+(tries>=5?30000:1000<<tries)+(b-beds)*137;
    b->failures=tries<5?tries+1:5;
    status(b);
}
static void drop(peer_t *b) {
    if(b->conn!=NO_CONN) ble_gap_terminate(b->conn,BLE_ERR_REM_USER_CONN_TERM);
}
static void report(peer_t *b,sample_t *s) {
    int64_t now=NOW;
    if(b->last && now-b->last<5000 && b->seq==s->seq) return;
    b->good=(b->last && now-b->last<5000)?b->good+1:1;
    b->last=now; b->seq=s->seq; b->phase=4; b->failures=0;
    if(!b->streaming && b->good>=2) {b->streaming=true; status(b);}
    if(hospital_report((unsigned)(b-beds),s))return;
    int8_t rssi=0;
    ble_gap_conn_rssi(b->conn,&rssi);
    int bed=b-beds+1;
    char suffix[24],hr[16]="null",rr[16]="null",ts[24]="null";
    snprintf(suffix,sizeof suffix,"bed%02d/data",bed);
    if(s->hr10>0) snprintf(hr,sizeof hr,"%d.%d",s->hr10/10,s->hr10%10);
    if(s->rr>0) snprintf(rr,sizeof rr,"%d",s->rr);
    struct timeval tv;
    gettimeofday(&tv,NULL);
    if(tv.tv_sec>1700000000) snprintf(ts,sizeof ts,"%lld",(long long)tv.tv_sec*1000+tv.tv_usec/1000);
    send_event(suffix,false,"{\"bed\":\"bed%02d\",\"key\":\"%s\",\"ts_ms\":%s,\"seq\":%d,"
        "\"stm\":\"%d.%d.%d\",\"occupied\":%s,\"motion\":%s,\"posture_code\":%d,"
        "\"pressure\":%d,\"hr_bpm\":%s,\"rr_rpm\":%s,\"supply_mv_raw\":%d,\"battery_pct_raw\":%d,\"rssi\":%d}",
        bed,b->key,ts,s->seq,s->version[0],s->version[1],s->version[2],s->status&1?"false":"true",
        s->status&2?"true":"false",(s->status>>2)&15,s->pressure,hr,rr,s->mv,s->pct,(int)rssi);
    ESP_LOGI(TAG,"bed %d BASE seq=%d",bed,s->seq);
}
static void switch_base(peer_t *b) {
    if(b->phase==3 && NOW<b->deadline) return;
    const char set[]="\xd5\x5dSTMPROTO=2";
    if(!ble_gattc_write_flat(b->conn,b->write,set,sizeof set-1,NULL,NULL)) {
        b->phase=3; b->deadline=NOW+15000;
    }
}
static void receive(peer_t *b,struct os_mbuf *om) {
    uint8_t raw[518]={0};
    int len=OS_MBUF_PKTLEN(om);
    if(len<=0 || len>=sizeof raw || os_mbuf_copydata(om,0,len,raw)) return;
    const char *text=(char*)raw+((raw[0]==0xd5 && raw[1]==0x5d)?2:0);
    if(!strncmp(text,"STMPROTO=",9)) {
        if(text[9]=='0'||text[9]=='1') switch_base(b);
        return;
    }
    // Walk the byte stream, including fragmented and concatenated notifications.
    for(int i=0;i<len;i++) {
        b->buf[b->used++]=raw[i];
        while(b->used>=3) {
            uint8_t *p=b->buf;
            int n=p[2]+5;
            int skip=1;
            if(p[0]==0xc5 && p[1]==0x5c && (n==25 || n==100 || n==120)) {
                if(b->used<n) break;
                sample_t s;
                if(decode_base(p,n,&s)) {report(b,&s); skip=n;}
                else if(n!=25 && modbus(p,n)==0) {switch_base(b);skip=n;}
                else b->bad++;
            }
            b->used-=skip;
            memmove(p,p+skip,b->used);
        }
    }
}
static int subscribed(uint16_t h,const struct ble_gatt_error *err,struct ble_gatt_attr *a,void *arg) {
    peer_t *b=arg;
    if(h!=b->conn) return 0;
    if(err->status) drop(b);
    else {b->subscribed=true; b->due=NOW+1600; status(b);}
    return 0;
}
static int descriptor(uint16_t h,const struct ble_gatt_error *err,uint16_t val,const struct ble_gatt_dsc *d,void *arg) {
    peer_t *b=arg;
    if(h!=b->conn) return 0;
    if(!err->status) {
        if(ble_uuid_u16(&d->uuid.u)==0x2902) b->cccd=d->handle;
    } else {
        uint16_t enable=1;
        if(err->status!=BLE_HS_EDONE || !b->cccd ||
           ble_gattc_write_flat(h,b->cccd,&enable,2,subscribed,b)) drop(b);
    }
    return 0;
}
static int characteristic(uint16_t h,const struct ble_gatt_error *e,const struct ble_gatt_chr *c,void *arg) {
    peer_t *b=arg;
    if(h!=b->conn) return 0;
    if(!e->status) {
        if(b->notify && !b->stop) b->stop=c->def_handle-1;
        if(ble_uuid_u16(&c->uuid.u)==0xffe3) b->write=c->val_handle;
        if(ble_uuid_u16(&c->uuid.u)==0xffe4) b->notify=c->val_handle;
    } else if(e->status!=BLE_HS_EDONE || !b->notify || !b->write ||
        ble_gattc_disc_all_dscs(h,b->notify,b->stop?b->stop:b->end,descriptor,b)) drop(b);
    return 0;
}
static int svc(uint16_t h,const struct ble_gatt_error *e,const struct ble_gatt_svc *s,void *arg) {
    peer_t *b=arg;
    if(h!=b->conn) return 0;
    if(!e->status) {b->start=s->start_handle;b->end=s->end_handle;}
    else if(e->status!=BLE_HS_EDONE || !b->start ||
        ble_gattc_disc_all_chrs(h,b->start,b->end,characteristic,b)) drop(b);
    return 0;
}
static int mtu_done(uint16_t h,const struct ble_gatt_error *e,uint16_t mtu,void *arg) {
    peer_t *b=arg;
    if(h!=b->conn) return 0;
    ESP_LOGI(TAG,"conn=%u MTU=%u",h,ble_att_mtu(h));
    if(ble_gattc_disc_svc_by_uuid(h,&service.u,svc,b)) drop(b);
    return 0;
}
static void address(char key[16],const ble_addr_t *a) {
    const uint8_t *v=a->val;
    snprintf(key,16,"%u:%02X%02X%02X%02X%02X%02X",a->type%10u,v[5],v[4],v[3],v[2],v[1],v[0]);
}
// A CH592 advertises FFE0 + manufacturer D7 07; the name arrives separately.
static struct seen { char key[16]; int64_t at; bool named; } seen[24];
static int64_t diagnostic;
static unsigned packets, responses, matches;
static void identify(const struct ble_gap_disc_desc *d,const char *key) {
    bool service_ok=false, vendor=false;
    char name[20]={0};
    packets++;
    if(d->event_type==BLE_HCI_ADV_RPT_EVTYPE_SCAN_RSP) responses++;
    for(int i=0;i<d->length_data;) {
        int n=d->data[i++];
        if(!n || i+n>d->length_data) break;
        const uint8_t *v=d->data+i+1;
        int type=d->data[i],len=n-1;
        if(type==2||type==3) {
            for(int j=0;j+1<len;j+=2) if(v[j]==0xe0 && v[j+1]==0xff) service_ok=true;
        }
        if(type==0xff && len>=4 && v[0]==0xd7 && v[1]==7) vendor=true;
        if((type==8||type==9) && len>=4 && (v[0]|32)=='w' && (v[1]|32)=='m' && v[2]=='1' && v[3]=='_') {
            for(int j=0;j<len && j<19;j++){
                char c=v[j];
                name[j]=(c>='0'&&c<='9')||(c>='A'&&c<='Z')||(c>='a'&&c<='z')?c:'_';
            }
        }
        i+=n;
    }
    if(!name[0] && !(service_ok && vendor)) return;
    int64_t now=NOW;
    struct seen *slot=seen;
    for(int i=0;i<24;i++) {
        if(!strcmp(seen[i].key,key)){slot=seen+i;break;}
        if(seen[i].at<slot->at)slot=seen+i;
    }
    if(!strcmp(slot->key,key)){
        if((slot->named&&!name[0]) || (now-slot->at<3000 && (!name[0]||slot->named))) return;
    }
    strcpy(slot->key,key);
    slot->at=now;slot->named=name[0]!=0;
    matches++;
    if(!name[0]) strcpy(name,"WM1_????");
    ESP_LOGI(TAG,"match %s %s %d dBm %s",key,name,d->rssi,slot->named?"name":"FFE0+D707");
    if(now<listing)send_event("found",false,"{\"key\":\"%s\",\"name\":\"%s\",\"rssi\":%d}",key,name,d->rssi);
}
static void found(const struct ble_gap_disc_desc *d) {
    char key[16];
    address(key,&d->addr);
    if(NOW<listing || NOW<diagnostic)identify(d,key);
    if(pending) return;
    for(int i=0;i<BED_COUNT;i++) {
        peer_t *b=&beds[i];
        if(b->conn!=NO_CONN || NOW<b->retry || strcmp(b->key,key)) continue;
        if(ble_gap_disc_cancel()) return;
        pending=b;
        if(ble_gap_connect(own,&d->addr,7000,NULL,gap,b)) {pending=NULL;reset_peer(b);}
        else status(b);
        return;
    }
}
static int gap(struct ble_gap_event *ev,void *arg) {
    peer_t *b=arg;
    switch(ev->type) {
    case BLE_GAP_EVENT_DISC: found(&ev->disc);break;
    case BLE_GAP_EVENT_CONNECT:
        pending=NULL;
        if(ev->connect.status) {reset_peer(b);break;}
        b->conn=ev->connect.conn_handle;
        b->due=NOW+12000;
        if(!b->key[0]) drop(b);
        else if(ble_gattc_exchange_mtu(b->conn,mtu_done,b)) mtu_done(b->conn,NULL,0,b);
        break;
    case BLE_GAP_EVENT_DISCONNECT:
        if(b && b->conn==ev->disconnect.conn.conn_handle) reset_peer(b);
        break;
    case BLE_GAP_EVENT_NOTIFY_RX:
        if(b && ev->notify_rx.attr_handle==b->notify) receive(b,ev->notify_rx.om);
        break;
    }
    return 0;
}
static void command(char *cmd) {
    if(!strcmp(cmd,"scan")) {ESP_LOGI(TAG,"MQTT scan received");memset(seen,0,sizeof seen);listing=NOW+15000;return;}
    if(!strcmp(cmd,"list")) {
        send_event("status",true,"online");
        for(int i=0;i<BED_COUNT;i++) status(&beds[i]);
        return;
    }
    if(strlen(cmd)<3 || cmd[0]<'1'||cmd[0]>'3'||cmd[1]!=' ') return;
    int slot=cmd[0]-'1';
    char *key=cmd+2;
    if(!strcmp(key,"-")) *key=0;
    else if(strlen(key)!=14 || key[1]!=':' || !strchr("01",key[0]) ||
        strspn(key+2,"0123456789ABCDEF")!=12) return;
    peer_t *b=&beds[slot];
    for(int i=0;i<BED_COUNT;i++) if(*key && slot!=i && !strcmp(key,beds[i].key)) {
        send_event("error",false,"duplicate");return;
    }
    if(!strcmp(b->key,key)) {status(b);return;}
    if(*key && b->key[0]) {send_event("error",false,"occupied");return;}
    char tag[]="bed1";tag[3]=cmd[0];
    if(nvs_set_str(nvs,tag,key) || nvs_commit(nvs)) {send_event("error",false,"storage");return;}
    strcpy(b->key,key);
    if(pending==b) ble_gap_conn_cancel();
    if(b->conn!=NO_CONN) drop(b);
    b->retry=0;b->failures=0;b->bad=0;
    status(b);
}
// All peer state changes occur on the NimBLE host queue.
static void update(struct ble_npl_event *event) {
    char cmd[64];
    while(xQueueReceive(commands,cmd,0)) command(cmd);
    static int64_t heartbeat;
    if(NOW>=heartbeat) {command("list");heartbeat=NOW+10000;}
    bool scan=NOW<listing || NOW<diagnostic;
    if((listing && NOW>=listing)||(diagnostic && NOW>=diagnostic)){
        ESP_LOGI(TAG,"scan packets=%u responses=%u reports=%u",packets,responses,matches);
        packets=responses=matches=0;
        if(NOW>=listing)listing=0;
        if(NOW>=diagnostic)diagnostic=0;
    }
    for(int i=0;i<BED_COUNT;i++) {
        peer_t *b=&beds[i];
        if(!b->key[0]) continue;
        if(b->conn==NO_CONN) {if(NOW>=b->retry) scan=true;continue;}
        if(!b->subscribed) {if(NOW>b->due) drop(b); continue;}
        if(b->streaming && NOW-b->last>5000) {b->streaming=false;b->good=0;status(b);}
        if(b->phase<2 && NOW>b->due) {
            const char query[]="\xd5\x5dGETSTMPROTO";
            ble_gattc_write_flat(b->conn,b->write,query,sizeof query-1,NULL,NULL);
            b->phase++; b->due=NOW+6000;
        }
    }
    if(!pending && scan && !ble_gap_disc_active()) {
        struct ble_gap_disc_params p={.itvl=128,.window=96,.passive=0,.filter_duplicates=0};
        int rc=ble_gap_disc(own,3500,&p,gap,NULL);
        if(rc)ESP_LOGW(TAG,"scan rc=%d",rc);
    }
    ble_npl_callout_reset(&tick,ble_npl_time_ms_to_ticks32(250));
}
static void sync_host(void) {
    if(ble_hs_id_infer_auto(0,&own)) {ESP_LOGE(TAG,"BLE address unavailable");return;}
    diagnostic=NOW+12000;
    pending=NULL;
    for(int i=0;i<BED_COUNT;i++) reset_peer(&beds[i]);
    ble_npl_callout_reset(&tick,1);
}
static void host(void *arg) {nimble_port_run();nimble_port_freertos_deinit();}
void central_start(void) {
    commands=xQueueCreate(12,64);
    assert(commands);
    ESP_ERROR_CHECK(nvs_open("beds",NVS_READWRITE,&nvs));
    for(int i=0;i<BED_COUNT;i++) {
        char tag[]="bed1";tag[3]+=i;
        size_t n=sizeof beds[i].key;
        nvs_get_str(nvs,tag,beds[i].key,&n);
    }
    ESP_ERROR_CHECK(nimble_port_init());
    ble_hs_cfg.sync_cb=sync_host;
    ble_npl_callout_init(&tick,nimble_port_get_dflt_eventq(),update,NULL);
    nimble_port_freertos_init(host);
}

