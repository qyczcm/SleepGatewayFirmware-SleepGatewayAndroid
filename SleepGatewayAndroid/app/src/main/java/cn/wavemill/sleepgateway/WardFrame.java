package cn.wavemill.sleepgateway;

/** MQTT payload in hospital mode. Addresses/pressure are LE, tenths are BE. */
final class WardFrame {
    final int gateway,sensor,pressure,resp10,heart10,posture;
    private static final String[] POSTURES={"无人","仰卧","左侧卧","右侧卧","体动","体位异常","按压异常待核实"};
    static String postureLabel(int code){
        return code>=0 && code<POSTURES.length ? POSTURES[code] : "未知睡姿";
    }
    private static int le(byte[] a,int i){return (a[i]&255)|((a[i+1]&255)<<8);}
    private static int be(byte[] a,int i){return ((a[i]&255)<<8)|(a[i+1]&255);}
    private WardFrame(byte[] a){
        gateway=le(a,3);sensor=le(a,5);pressure=le(a,7);
        resp10=be(a,71);heart10=be(a,73);posture=a[75]&255;
    }
    static WardFrame parse(byte[] a){
        if(a==null||a.length!=80||(a[0]&255)!=197||a[1]!=92||a[2]!=75)return null;
        int crc=0xffff;
        for(int i=0;i<78;i++){
            crc^=a[i]&255;
            for(int j=0;j<8;j++)crc=(crc>>>1)^((crc&1)==0?0:0xa001);
        }
        return crc==le(a,78)?new WardFrame(a):null;
    }
    static int number(String value){
        if(!value.matches("[0-9]{1,5}"))return 0;
        int n=Integer.parseInt(value);
        return n<=65535?n:0;
    }
}
