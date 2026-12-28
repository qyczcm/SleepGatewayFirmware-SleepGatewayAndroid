#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "driver/gpio.h"
#include "esp_wifi.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_timer.h"
#include "esp_netif_sntp.h"
#include "esp_crt_bundle.h"
#include "nvs_flash.h"
#include "mqtt_client.h"
#include "network_provisioning/manager.h"
#include "network_provisioning/scheme_ble.h"
#include "wifi_rollback.h"
#include "gateway.h"

typedef struct {char uri[128], user[64], pass[96], id[25];} config_t;
// Prefix stays byte-compatible with the JSON 1.0.x NVS blob.
typedef struct {
    config_t broker;
    uint16_t gateway, sensors[BED_COUNT];
    uint8_t management;
} profile_t;
static profile_t active, staged;
#define cfg (active.broker)
#define WARD_URI "mqtt://192.168.0.2:1883"
static bool management_enabled(void) {return !active.gateway || active.management;}
static char events[64];
static nvs_handle_t storage;
static esp_mqtt_client_handle_t mqtt;
static volatile bool online, setup, accepted, done, failed, ready;
#define UPLINK "/wm/sxu/200/wifi/pub"
static char root[48], will[128], cmd_topic[64], client_id[48];
static volatile bool awaiting_ack;
typedef struct {char suffix[24], body[384]; bool retain, binary; int64_t at;} message_t;
static QueueHandle_t tx;

// Return true in hospital mode even if offline: never fall back to JSON.
bool hospital_report(unsigned slot,const sample_t *sample) {
    if(!active.gateway)return false;
    ESP_LOGI("sleep-ble","bed %u BASE seq=%d",slot+1,sample->seq);
    if(online && slot<BED_COUNT) {
        message_t m={.binary=true,.at=esp_timer_get_time()};
        if(hospital_encode((uint8_t*)m.body,active.gateway,active.sensors[slot],sample)) {
            if(xQueueSend(tx,&m,0)!=pdTRUE) ESP_LOGW("mqtt","binary queue full");

        }
    }
    return true;
}

void send_event(const char *suffix, bool retain, const char *fmt, ...) {
    if(!online || !management_enabled()) return;
    message_t m={.retain=retain,.at=esp_timer_get_time()};
    snprintf(m.suffix,sizeof m.suffix,"%s",suffix);
    va_list args;
    va_start(args,fmt);
    int size=vsnprintf(m.body,sizeof m.body,fmt,args);
    va_end(args);
    if(size>0 && size<sizeof m.body) xQueueSend(tx,&m,0);
}

static void mqtt_cb(void *arg,esp_event_base_t base,int32_t id,void *data) {
    esp_mqtt_event_handle_t e=data;
    if(id==MQTT_EVENT_CONNECTED) {
        online=true;
        awaiting_ack=true;
        if(management_enabled()){
            esp_mqtt_client_subscribe(mqtt,cmd_topic,1);
            central_command("list");
        }
        ESP_LOGI("mqtt","online uplink=%s",UPLINK);
    } else if(id==MQTT_EVENT_DISCONNECTED) online=false;
    else if(id==MQTT_EVENT_PUBLISHED && awaiting_ack) {
        awaiting_ack=false;
        ESP_LOGI("mqtt","first QoS1 acknowledgement id=%d",e->msg_id);
    }
    else if(id==MQTT_EVENT_DATA && management_enabled() && !e->retain && e->topic_len==strlen(cmd_topic) &&
            !memcmp(e->topic,cmd_topic,e->topic_len) && e->data_len==e->total_data_len &&
            e->data_len>0 && e->data_len<64 && !memchr(e->data,0,e->data_len)) {
        char cmd[64]={0};
        memcpy(cmd,e->data,e->data_len);
        central_command(cmd);
    }
}

static void network_event(void *arg,esp_event_base_t base,int32_t id,void *data) {
    if(base==WIFI_EVENT && id==WIFI_EVENT_STA_DISCONNECTED && !setup) esp_wifi_connect();
    if(base!=NETWORK_PROV_EVENT) return;
    if(id==NETWORK_PROV_WIFI_CRED_SUCCESS) accepted=true;
    if(id==NETWORK_PROV_WIFI_CRED_FAIL) failed=true;
    if(id==NETWORK_PROV_END) done=true;
}

static uint16_t number(const char *str) {
    if(!str || !*str || strlen(str)>5 || strspn(str,"0123456789")!=strlen(str))return 0;
    unsigned long n=strtoul(str,NULL,10);
    return n<=65535?(uint16_t)n:0;
}
static bool valid_profile(const profile_t *profile) {
    if(!profile->gateway)return !profile->management && strcmp(profile->broker.uri,WARD_URI)!=0;
    if(strcmp(profile->broker.uri,WARD_URI) || profile->management>1 ||
       number(profile->broker.id)!=profile->gateway || profile->broker.id[0]=='0')return false;
    for(int i=0;i<BED_COUNT;i++) {
        if(!profile->sensors[i])return false;
        for(int j=0;j<i;j++)if(profile->sensors[i]==profile->sensors[j])return false;
    }
    return true;
}

// Security 1 custom endpoint. Stage broker settings until Wi-Fi succeeds.
static esp_err_t configure(uint32_t sid,const uint8_t *in,ssize_t len,uint8_t **out,ssize_t *size,void *ctx) {
    ready=false;
    char buf[384]={0};
    if(len<=0 || len>=sizeof buf || memchr(in,0,len)) return ESP_ERR_INVALID_ARG;
    memcpy(buf,in,len);
    char *cur=buf,*uri=strsep(&cur,"\n"),*user=strsep(&cur,"\n"),*pass=strsep(&cur,"\n"),*id=strsep(&cur,"\n");
    bool ok=id && *id && strlen(id)<sizeof cfg.id &&
        strspn(id,"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-")==strlen(id)
        && (!strncmp(uri,"mqtts://",8)||!strncmp(uri,"mqtt://",7)) && !strchr(uri,'@')
        && strlen(uri)<sizeof cfg.uri && strlen(user)<sizeof cfg.user && strlen(pass)<sizeof cfg.pass;
    if(ok) {
        staged=(profile_t){0};
        strcpy(staged.broker.uri,uri); strcpy(staged.broker.user,user); strcpy(staged.broker.pass,pass); strcpy(staged.broker.id,id);
    }
    // Hospital extension: H1, sensor1, sensor2, sensor3, management flag.
    if(ok && cur) {
        char *version=strsep(&cur,"\n");
        staged.gateway=number(id);
        for(int i=0;i<BED_COUNT;i++)staged.sensors[i]=number(strsep(&cur,"\n"));
        ok=!strcmp(version,"H1") && staged.gateway && cur && (!strcmp(cur,"0")||!strcmp(cur,"1"));
        if(ok)staged.management=cur[0]=='1';
    }
    ok=ok && valid_profile(&staged);
    // If the first ward provisioning fails, do not silently resume a public JSON profile.
    if(ok && staged.gateway) {
        ok=nvs_set_u8(storage,"ward_pending",1)==ESP_OK && nvs_commit(storage)==ESP_OK;
    }
    ready=ok;
    *out=(uint8_t*)strdup(ok?"OK":"NO");
    *size=2;
    return *out?ESP_OK:ESP_ERR_NO_MEM;
}

static void provision(void) {
    setup=true;
    ESP_ERROR_CHECK(wifi_rollback_begin());
    network_prov_mgr_config_t pc={.scheme=network_prov_scheme_ble,
        .scheme_event_handler=NETWORK_PROV_EVENT_HANDLER_NONE,.network_prov_wifi_conn_cfg={.wifi_conn_attempts=3}};
    ESP_ERROR_CHECK(network_prov_mgr_init(pc));
    ESP_ERROR_CHECK(network_prov_mgr_endpoint_create("sleep-config"));
    uint8_t mac[6];
    ESP_ERROR_CHECK(esp_read_mac(mac,ESP_MAC_WIFI_STA));
    char name[20];
    snprintf(name,sizeof name,"Sleep-%02X%02X%02X",mac[3],mac[4],mac[5]);
    ESP_ERROR_CHECK(network_prov_mgr_start_provisioning(NETWORK_PROV_SECURITY_1,NULL,name,NULL));
    ESP_ERROR_CHECK(network_prov_mgr_endpoint_register("sleep-config",configure,NULL));
    ESP_LOGI("setup","Provision %s",name);
    for(int i=0; !done; i++) {
        if(i==1800 || failed) {network_prov_mgr_stop_provisioning(); failed=false;}
        if(i>1900) esp_restart();
        vTaskDelay(pdMS_TO_TICKS(100));
    }
    ESP_ERROR_CHECK(network_prov_mgr_deinit());
    if(accepted && ready) {
        ESP_ERROR_CHECK(nvs_set_blob(storage,"config",&staged,sizeof staged));
        ESP_ERROR_CHECK(nvs_commit(storage));
        ESP_ERROR_CHECK(wifi_rollback_commit());
        ESP_ERROR_CHECK(nvs_set_u8(storage,"ward_pending",0));
        ESP_ERROR_CHECK(nvs_commit(storage));
    }
    esp_restart(); // rollback_restore runs on every boot if not committed
}

void app_main(void) {
    ESP_ERROR_CHECK(nvs_flash_init());
    ESP_ERROR_CHECK(nvs_open("sleepgate",NVS_READWRITE,&storage));
    ESP_ERROR_CHECK(esp_netif_init());
    ESP_ERROR_CHECK(esp_event_loop_create_default());
    esp_netif_create_default_wifi_sta();
    wifi_init_config_t init=WIFI_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_wifi_init(&init));
    ESP_ERROR_CHECK(esp_wifi_set_mode(WIFI_MODE_STA));
    bool recovered;
    ESP_ERROR_CHECK(wifi_rollback_restore(&recovered));
    ESP_ERROR_CHECK(esp_event_handler_register(WIFI_EVENT,ESP_EVENT_ANY_ID,network_event,NULL));
    ESP_ERROR_CHECK(esp_event_handler_register(NETWORK_PROV_EVENT,ESP_EVENT_ANY_ID,network_event,NULL));
    gpio_config_t button={.pin_bit_mask=1ULL<<28,.mode=GPIO_MODE_INPUT,.pull_up_en=GPIO_PULLUP_ENABLE};
    ESP_ERROR_CHECK(gpio_config(&button));
    uint8_t force=0;
    nvs_get_u8(storage,"setup",&force);
    uint8_t pending=0;
    nvs_get_u8(storage,"ward_pending",&pending);
    size_t sz=sizeof active;
    setup=force || pending || nvs_get_blob(storage,"config",&active,&sz)!=ESP_OK ||
        (sz!=sizeof active && sz!=sizeof cfg) || !valid_profile(&active);
    if(force) {ESP_ERROR_CHECK(nvs_set_u8(storage,"setup",0)); ESP_ERROR_CHECK(nvs_commit(storage));}
    ESP_ERROR_CHECK(esp_wifi_start());
    if(setup) provision();
    ESP_ERROR_CHECK(esp_wifi_connect());
    if(!active.gateway) {
        esp_sntp_config_t clock_cfg=ESP_NETIF_SNTP_DEFAULT_CONFIG("pool.ntp.org");
        ESP_ERROR_CHECK(esp_netif_sntp_init(&clock_cfg));
    }
    snprintf(root,sizeof root,"sleep/v1/%s",cfg.id);
    if(active.gateway)snprintf(events,sizeof events,"%s/events",root);
    else strcpy(events,UPLINK);
    snprintf(will,sizeof will,"{\"gateway_id\":\"%s\",\"event\":\"status\",\"state\":\"offline\"}",cfg.id);
    snprintf(cmd_topic,sizeof cmd_topic,"%s/cmd",root);
    snprintf(client_id,sizeof client_id,"sleep-%s",cfg.id);
    esp_mqtt_client_config_t mc={
        .broker.address.uri=cfg.uri,
        .credentials.client_id=client_id,
        .credentials.username=cfg.user[0]?cfg.user:NULL,
        .credentials.authentication.password=cfg.pass[0]?cfg.pass:NULL,
        .session.last_will={.topic=management_enabled()?events:NULL,.msg=management_enabled()?will:NULL,.qos=1,.retain=0},
        .session.keepalive=25,
    };
    if(!strncmp(cfg.uri,"mqtts:",6)) mc.broker.verification.crt_bundle_attach=esp_crt_bundle_attach;
    tx=xQueueCreate(16,sizeof(message_t));
    mqtt=esp_mqtt_client_init(&mc);
    assert(tx && mqtt);
    central_start();
    ESP_ERROR_CHECK(esp_mqtt_client_register_event(mqtt,ESP_EVENT_ANY_ID,mqtt_cb,NULL));
    ESP_ERROR_CHECK(esp_mqtt_client_start(mqtt));
    int64_t held=0;
    while(true) {
        message_t m;
        if(xQueueReceive(tx,&m,pdMS_TO_TICKS(100)) && online && esp_timer_get_time()-m.at<5000000) {
            if(m.binary) {
                if(esp_mqtt_client_enqueue(mqtt,UPLINK,m.body,HOSPITAL_SIZE,1,false,true)<0)
                    ESP_LOGW("mqtt","binary enqueue failed");
                continue;
            }
            // Only internal event labels and validated gateway IDs enter the envelope.
            // Preserve the original telemetry fields at the top level.
            char payload[512];
            int n;
            if(m.body[0]=='{') {
                n=snprintf(payload,sizeof payload,"{\"gateway_id\":\"%s\",\"event\":\"%s\",%s",
                           cfg.id,m.suffix,m.body+1);
            } else {
                n=snprintf(payload,sizeof payload,"{\"gateway_id\":\"%s\",\"event\":\"%s\",\"%s\":\"%s\"}",
                           cfg.id,m.suffix,!strcmp(m.suffix,"status")?"state":"error",m.body);
            }
            // A shared topic must never retain a single bed's last sample.
            if(n<=0 || n>=sizeof payload ||
               esp_mqtt_client_enqueue(mqtt,events,payload,n,m.retain?1:0,false,true)<0)
                ESP_LOGW("mqtt","uplink failed: %s",m.suffix);
        }
        if(gpio_get_level(GPIO_NUM_28)) held=0;
        else if(!held) held=esp_timer_get_time();
        else if(esp_timer_get_time()-held>5000000) {
            ESP_ERROR_CHECK(nvs_set_u8(storage,"setup",1));
            ESP_ERROR_CHECK(nvs_commit(storage));
            ESP_LOGI("setup","Release BOOT to restart");
            while(!gpio_get_level(GPIO_NUM_28)) vTaskDelay(pdMS_TO_TICKS(100));
            esp_restart();
        }
    }
}
